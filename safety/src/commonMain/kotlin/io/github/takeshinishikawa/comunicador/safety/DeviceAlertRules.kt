package io.github.takeshinishikawa.comunicador.safety

/** O aparelho numa leitura; `null` = não deu para saber. */
data class DeviceReading(
    val batteryPercent: Int? = null,
    val plugged: Boolean? = null,
    /** Calor SEVERE ou pior: o Android já está freando o aparelho. */
    val overheated: Boolean? = null,
    /** O canal de alarme, o da campainha, está em zero ou mudo. */
    val alarmMuted: Boolean? = null,
    /** Não Perturbe em silêncio total: nem alarme toca. */
    val totalSilence: Boolean? = null,
)

/** Pode ser lento: chame fora da thread da tela. */
interface DevicePort {
    fun read(): DeviceReading

    /** Tenta; o aparelho pode recusar. Quem diz se deu certo é a leitura seguinte. */
    fun raiseAlarmVolume()
}

/** Do mais ao menos urgente. @property text o que a faixa mostra e a voz fala; [SILENT_BELL] só mostra. */
enum class AlertKind(val text: String) {
    OVERHEATED("Celular muito quente. Ele pode desligar. Deixe em lugar fresco."),
    BATTERY_CRITICAL("Bateria quase no fim. Ligue o carregador agora."),
    BATTERY_LOW("Bateria baixa. Ligue o carregador."),
    UNPLUGGED("Carregador desconectado. Confira o cabo e a tomada."),
    SILENT_BELL("Campainha sem som. Toque aqui para aumentar o volume."),
}

/**
 * O aviso à mostra.
 * @property canRaiseVolume tocar nele aumenta o volume da campainha.
 * @property onTop ganha do estado do olhar; `false` = só aparece quando a faixa diria que está tudo bem.
 */
data class DeviceAlert(val kind: AlertKind, val text: String, val canRaiseVolume: Boolean, val onTop: Boolean)

/**
 * Que aviso mostrar e qual falar, a partir das leituras do aparelho. Sem relógio, voz nem tela: quem usa entrega leitura e tempo.
 *
 * Cada aviso é falado uma vez por ocorrência (da causa surgir até sumir) e nunca de novo antes de [REPEAT_MILLIS]. Causa que volta
 * antes de [REPEAT_MILLIS], como cabo com mau contato, continua a mesma na tela: nem de novo por cima de tudo, nem desfaz o dispensar
 * (menos [AlertKind.SILENT_BELL]). O que esperava a vez e perdeu a causa não é falado. Dispensado, volta com nova ocorrência ou [reopened].
 */
class DeviceAlertRules {
    private class Occurrence(var since: Long) {
        var dismissed = false
        var said = false
        var cuts = 0
        var cutAt = -RETRY_MILLIS
        var endedAt = 0L
    }

    private val going = HashMap<AlertKind, Occurrence>()

    /** A última de cada aviso que acabou, para reconhecer a causa que volta logo. */
    private val ended = HashMap<AlertKind, Occurrence>()
    private val saidAt = HashMap<AlertKind, Long>()

    /** Cada campo é o último conhecido: uma leitura que falha não encerra nem recomeça um aviso. */
    private var known = DeviceReading()
    private var raiseFailed = false

    /** A última leitura desde [unwatched] dizia "na tomada". */
    private var sawPlugged = false

    /** @param afterRaise é a primeira leitura depois de tentar aumentar o volume. */
    fun update(reading: DeviceReading, nowMillis: Long, afterRaise: Boolean = false) {
        val wasPlugged = sawPlugged
        sawPlugged = reading.plugged ?: sawPlugged
        known = DeviceReading(
            reading.batteryPercent ?: known.batteryPercent, reading.plugged ?: known.plugged, reading.overheated ?: known.overheated,
            reading.alarmMuted ?: known.alarmMuted, reading.totalSilence ?: known.totalSilence,
        )
        val unplugged = known.plugged == false
        val battery = known.batteryPercent?.takeIf { unplugged } ?: 100
        for (kind in AlertKind.entries) {
            val happening = when (kind) {
                AlertKind.OVERHEATED -> known.overheated == true
                AlertKind.BATTERY_CRITICAL -> battery <= CRITICAL_PERCENT
                AlertKind.BATTERY_LOW -> battery <= LOW_PERCENT
                AlertKind.UNPLUGGED -> unplugged && (wasPlugged || kind in going) // só quando se vê sair da tomada
                AlertKind.SILENT_BELL -> known.alarmMuted == true || known.totalSilence == true
            }
            if (!happening) {
                going.remove(kind)?.let { ended[kind] = it.apply { endedAt = nowMillis } }
            } else if (kind !in going) {
                going[kind] = resumed(kind, nowMillis) ?: Occurrence(nowMillis)
            }
        }
        raiseFailed = AlertKind.SILENT_BELL in going && (raiseFailed || afterRaise)
    }

    private fun resumed(kind: AlertKind, nowMillis: Long): Occurrence? = ended.remove(kind)
        ?.takeIf { kind != AlertKind.SILENT_BELL && nowMillis - it.endedAt < REPEAT_MILLIS }
        ?.apply { said = false } // o intervalo entre falas é o de [saidAt]

    /** Ninguém leu o aparelho por um tempo (segundo plano): o cabo tirado nesse meio não é avisado. */
    fun unwatched() {
        sawPlugged = false
    }

    fun dismiss(kind: AlertKind) {
        going[kind]?.dismissed = true
    }

    /** App aberto de novo: o que segue acontecendo volta à tela, sem ser falado outra vez. */
    fun reopened(nowMillis: Long) {
        raiseFailed = false
        ended.clear()
        going.values.forEach {
            it.since = nowMillis
            it.dismissed = false
        }
    }

    /** O que falta falar; `null` = nada. Segue sendo o mesmo até [said]; depois de [cut], ele e os menos urgentes esperam [RETRY_MILLIS]. */
    fun toSay(nowMillis: Long): AlertKind? = current()
        .filter { (kind, it) -> kind != AlertKind.SILENT_BELL && !it.said && going.none { (other, o) -> other <= kind && nowMillis - o.cutAt < RETRY_MILLIS } }
        .filter { (kind, _) -> nowMillis - (saidAt[kind] ?: -REPEAT_MILLIS) >= REPEAT_MILLIS }
        .keys.minOrNull()

    /** Falado até o fim, ou nenhuma voz falou: nos dois casos não insiste. */
    fun said(kind: AlertKind, nowMillis: Long) {
        // Quem ouviu que está quase no fim não precisa ouvir depois que está baixa.
        val covered = if (kind == AlertKind.BATTERY_CRITICAL) listOf(kind, AlertKind.BATTERY_LOW) else listOf(kind)
        covered.forEach {
            (going[it] ?: ended[it])?.apply {
                said = true
                cuts = 0
            }
            saidAt[it] = nowMillis
        }
    }

    /** Cortado no meio: sai inteiro depois. Na [MAX_CUTS]ª vez conta como falado, e fica só na tela. */
    fun cut(kind: AlertKind, nowMillis: Long) {
        val it = (going[kind] ?: ended[kind])?.takeUnless { it.said } ?: return
        it.cutAt = nowMillis
        if (++it.cuts >= MAX_CUTS) said(kind, nowMillis)
    }

    /** O mais novo, por [FRESH_MILLIS]; depois a campainha sem som, até corrigir ou dispensar; por fim o mais urgente. */
    fun shown(nowMillis: Long): DeviceAlert? {
        val alerts = current()
        val fresh = alerts.filter { (kind, it) -> kind != AlertKind.SILENT_BELL && nowMillis - it.since < FRESH_MILLIS }
        val kind = fresh.keys.minWithOrNull(compareByDescending<AlertKind> { fresh.getValue(it).since }.thenBy { it })
            ?: AlertKind.SILENT_BELL.takeIf { it in alerts }
            ?: alerts.keys.minOrNull()
            ?: return null
        val silentBell = kind == AlertKind.SILENT_BELL
        val text = when {
            silentBell && known.totalSilence == true -> "Campainha sem som. Desligue o Não Perturbe do celular."
            silentBell && raiseFailed -> "Ainda sem som. Desligue o Não Perturbe ou aumente o alarme nos ajustes."
            else -> kind.text
        }
        return DeviceAlert(kind, text, canRaiseVolume = silentBell && known.totalSilence != true, onTop = silentBell || kind in fresh)
    }

    /** Sem os dispensados e sem "bateria baixa" quando já está quase no fim. */
    private fun current(): Map<AlertKind, Occurrence> =
        going.filter { (kind, it) -> !it.dismissed && !(kind == AlertKind.BATTERY_LOW && AlertKind.BATTERY_CRITICAL in going) }

    companion object {
        const val LOW_PERCENT = 20
        const val CRITICAL_PERCENT = 10
        const val REPEAT_MILLIS = 300_000L
        const val FRESH_MILLIS = 20_000L
        const val RETRY_MILLIS = 20_000L
        const val MAX_CUTS = 3
    }
}
