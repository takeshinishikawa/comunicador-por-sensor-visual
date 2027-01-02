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
    /** O canal de mídia, o das frases, está em zero ou mudo. */
    val voiceMuted: Boolean? = null,
    /** Não vem do [DevicePort]: quem sabe é a cadeia de voz. */
    val voice: VoiceHealth? = null,
    /** O estado de calor do Android, de 0 (nenhum) a 6 (desligando); só para mostrar, quem avisa usa [overheated]. `null` também antes do Android 10. */
    val thermalStatus: Int? = null,
)

/** A voz em português do celular. */
enum class VoiceHealth { READY, MISSING, NOT_ANSWERING }

/** Pode ser lento: chame fora da thread da tela. */
interface DevicePort {
    fun read(): DeviceReading

    /** Aumenta o da campainha e o da voz, só o que estiver sem som. O aparelho pode recusar: quem diz se deu certo é a leitura seguinte. */
    fun raiseMutedVolumes()

    /** Aumenta só o da campainha: ao nível de [raiseMutedVolumes] ou, se já tinha som nele, ao máximo. Também pode ser recusado. */
    fun raiseBellVolume()

    /** O da campainha já está no máximo; `null` = não deu para saber. */
    fun isBellAtMaximum(): Boolean?
}

/** Do mais ao menos urgente. @property text o que a faixa mostra e a voz fala; [SILENT_BELL], [NO_VOICE] e [SILENT_VOICE] só mostram. */
enum class AlertKind(val text: String) {
    OVERHEATED("Celular muito quente. Ele pode desligar. Deixe em lugar fresco."),
    BATTERY_CRITICAL("Bateria quase no fim. Ligue o carregador agora."),
    BATTERY_LOW("Bateria baixa. Ligue o carregador."),
    UNPLUGGED("Carregador desconectado. Confira o cabo e a tomada."),
    SILENT_BELL("Campainha sem som. Toque aqui para aumentar o volume."),
    NO_VOICE("Celular sem voz em português. Toque aqui para resolver."),
    SILENT_VOICE("Voz sem som. Toque aqui para aumentar o volume."),
}

/**
 * O aviso à mostra.
 * @property canRaiseVolume tocar nele aumenta o volume do que está sem som.
 * @property onTop ganha do estado do olhar; `false` = só aparece quando a faixa diria que está tudo bem.
 */
data class DeviceAlert(val kind: AlertKind, val text: String, val canRaiseVolume: Boolean, val onTop: Boolean)

/**
 * Que aviso mostrar e qual falar, a partir das leituras do aparelho. Sem relógio, voz nem tela: quem usa entrega leitura e tempo.
 *
 * O ciclo de um aviso. Nele, "5 min" é [REPEAT_MILLIS], e a causa que continua só fica calada se fecharem o aviso com ela presente:
 * - **começa** com a causa: por cima de tudo por [FRESH_MILLIS] e falado uma vez; o que não chegou a ser falado e perdeu a causa não é mais;
 * - **fechado**, sai da tela e não fala enquanto essa causa durar; **a causa some**: sai da tela;
 * - **volta**: tem de ser falado de novo, 5 min depois da última fala. Com 5 min do último começo, recomeça na hora, mesmo fechado;
 *   antes disso fica como estava (à mostra ou fechado) e recomeça quando os completar, se a causa continuar;
 * - **oscila** (cabo com mau contato): vale o mesmo, e nenhuma volta empurra esses prazos;
 * - **app reaberto**: recomeça o que segue acontecendo, sem nova fala, e esquece o resto.
 *
 * Sem som ([AlertKind.SILENT_BELL] e [AlertKind.SILENT_VOICE]): o mesmo ciclo, mas recomeçam a cada volta e ficam por cima até corrigir ou
 * fechar. Com as duas, a faixa é uma só; fechar fecha o que ela dizia, as duas ou uma. O
 * silêncio total conta como volta para a voz: quando acaba, ela reaparece e chama. A "fala" da voz sem som é um som curto no canal de alarme, que espera
 * enquanto ele também estiver mudo; a campainha sem som não chama ninguém.
 *
 * Sem voz em português ([AlertKind.NO_VOICE]): o ciclo e o som da voz sem som, entre as duas e numa faixa própria, que volume nenhum conserta.
 * Enquanto ela está à mostra, a voz sem som espera a vez, na faixa e no som.
 */
class DeviceAlertRules {
    private class Alert(var since: Long) {
        var active = true
        var closed = false
        var said = false

        /** A causa sumiu e voltou depois do último começo, e ninguém fechou o aviso desde a volta. */
        var returned = false
        var cuts = 0
        var cutAt = -RETRY_MILLIS

        fun begin(nowMillis: Long) {
            since = nowMillis
            closed = false
            returned = false
        }
    }

    /** Também os que acabaram: quando voltam, contam do mesmo começo. */
    private val seen = HashMap<AlertKind, Alert>()
    private val saidAt = HashMap<AlertKind, Long>()

    /** Cada campo é o último conhecido: uma leitura que falha não encerra nem recomeça um aviso. */
    private var known = DeviceReading()

    /** Seguiram sem som depois de tentar aumentar o volume. */
    private val raiseFailed = HashSet<AlertKind>()

    /** A última leitura desde [unwatched] dizia "na tomada". */
    private var sawPlugged = false

    /** @param afterRaise é a primeira leitura depois de tentar aumentar o volume. */
    fun update(reading: DeviceReading, nowMillis: Long, afterRaise: Boolean = false) {
        val wasPlugged = sawPlugged
        sawPlugged = reading.plugged ?: sawPlugged
        known = DeviceReading(
            reading.batteryPercent ?: known.batteryPercent, reading.plugged ?: known.plugged, reading.overheated ?: known.overheated,
            reading.alarmMuted ?: known.alarmMuted, reading.totalSilence ?: known.totalSilence,
            reading.voiceMuted ?: known.voiceMuted, reading.voice ?: known.voice,
        )
        val unplugged = known.plugged == false
        val battery = known.batteryPercent?.takeIf { unplugged } ?: 100
        for (kind in AlertKind.entries) {
            val happening = when (kind) {
                AlertKind.OVERHEATED -> known.overheated == true
                AlertKind.BATTERY_CRITICAL -> battery <= CRITICAL_PERCENT
                AlertKind.BATTERY_LOW -> battery <= LOW_PERCENT
                AlertKind.UNPLUGGED -> unplugged && (wasPlugged || seen[kind]?.active == true) // só quando se vê sair da tomada
                AlertKind.SILENT_BELL -> bellIsSilent()
                AlertKind.NO_VOICE -> known.voice == VoiceHealth.MISSING || known.voice == VoiceHealth.NOT_ANSWERING
                // No silêncio total a faixa só fala do Não Perturbe: fechá-la não pode fechar um aviso que ninguém viu.
                AlertKind.SILENT_VOICE -> known.voiceMuted == true && known.totalSilence != true
            }
            val alert = seen[kind]
            if (alert == null) {
                if (happening) seen[kind] = Alert(nowMillis)
                continue
            }
            if (happening && !alert.active) {
                alert.returned = true
                alert.said = false // o intervalo entre falas é o de [saidAt]
            }
            alert.active = happening
            if (happening && alert.returned && (kind in LASTING || nowMillis - alert.since >= REPEAT_MILLIS)) {
                alert.begin(nowMillis)
                alert.cuts = 0
            }
        }
        if (afterRaise) raiseFailed += SILENT
        raiseFailed.removeAll { seen[it]?.active != true }
    }

    /** Ninguém leu o aparelho por um tempo (segundo plano): o cabo tirado nesse meio não é avisado. */
    fun unwatched() {
        sawPlugged = false
    }

    /** Fecha só o que a faixa dizia: aviso que ninguém leu continua valendo. */
    fun dismiss(kind: AlertKind) {
        for (one in if (namesBoth(kind)) SILENT else setOf(kind)) seen[one]?.takeIf { it.active }?.apply {
            closed = true
            returned = false
        }
    }

    /** App aberto de novo: o que segue acontecendo volta à tela, sem ser falado outra vez. */
    fun reopened(nowMillis: Long) {
        raiseFailed.clear()
        seen.values.removeAll { !it.active }
        seen.values.forEach { it.begin(nowMillis) }
    }

    /**
     * O que falta falar, ou chamar por som se é [AlertKind.NO_VOICE] ou [AlertKind.SILENT_VOICE]; `null` = nada. Segue sendo o mesmo até [said];
     * depois de [cut], ele e os menos urgentes esperam [RETRY_MILLIS].
     */
    fun toSay(nowMillis: Long): AlertKind? = current()
        .filter { (kind, it) -> kind != AlertKind.SILENT_BELL && !it.said && seen.none { (other, o) -> o.active && other <= kind && nowMillis - o.cutAt < RETRY_MILLIS } }
        .filter { (kind, _) -> kind !in LASTING || !bellIsSilent() } // o som sai pelo canal de alarme
        .let { all -> if (isOpen(AlertKind.NO_VOICE)) all - AlertKind.SILENT_VOICE else all }
        .filter { (kind, _) -> nowMillis - (saidAt[kind] ?: -REPEAT_MILLIS) >= REPEAT_MILLIS }
        .keys.minOrNull()

    /** Falado até o fim, ou nenhuma voz falou: nos dois casos não insiste. */
    fun said(kind: AlertKind, nowMillis: Long) {
        // Quem ouviu que está quase no fim não precisa ouvir depois que está baixa.
        val covered = if (kind == AlertKind.BATTERY_CRITICAL) listOf(kind, AlertKind.BATTERY_LOW) else listOf(kind)
        covered.forEach {
            seen[it]?.apply {
                said = true
                cuts = 0
            }
            saidAt[it] = nowMillis
        }
    }

    /** Cortado no meio: sai inteiro depois. Na [MAX_CUTS]ª vez conta como falado, e fica só na tela. */
    fun cut(kind: AlertKind, nowMillis: Long) {
        val it = seen[kind]?.takeUnless { it.said } ?: return
        it.cutAt = nowMillis
        if (++it.cuts >= MAX_CUTS) said(kind, nowMillis)
    }

    /** O mais novo, por [FRESH_MILLIS]; depois o que tira o som ou a voz, até corrigir ou dispensar; por fim o mais urgente. */
    fun shown(nowMillis: Long): DeviceAlert? {
        val alerts = current()
        val fresh = alerts.filter { (kind, it) -> kind !in LASTING && nowMillis - it.since < FRESH_MILLIS }
        val kind = fresh.keys.minWithOrNull(compareByDescending<AlertKind> { fresh.getValue(it).since }.thenBy { it })
            ?: LASTING.firstOrNull { it in alerts }
            ?: alerts.keys.minOrNull()
            ?: return null
        val silent = kind in SILENT
        val text = when {
            silent && known.totalSilence == true -> "Campainha sem som. Desligue o Não Perturbe do celular."
            silent && kind in raiseFailed -> "Ainda sem som. Desligue o Não Perturbe ou aumente ${if (kind == AlertKind.SILENT_BELL) "o alarme" else "a mídia"} nos ajustes."
            namesBoth(kind) -> "Campainha e voz sem som. Toque aqui para aumentar o volume."
            kind == AlertKind.NO_VOICE && known.voice == VoiceHealth.NOT_ANSWERING -> "A voz do celular não respondeu. Toque aqui para resolver."
            else -> kind.text
        }
        return DeviceAlert(kind, text, canRaiseVolume = silent && known.totalSilence != true, onTop = kind in LASTING || kind in fresh)
    }

    private fun isOpen(kind: AlertKind) = seen[kind]?.run { active && !closed } == true

    private fun bellIsSilent() = known.alarmMuted == true || known.totalSilence == true

    /** A faixa de [kind] fala da campainha e da voz juntas. */
    private fun namesBoth(kind: AlertKind) = kind in SILENT && known.totalSilence != true && kind !in raiseFailed &&
        known.alarmMuted == true && known.voiceMuted == true

    /** Sem os fechados e sem "bateria baixa" quando já está quase no fim. */
    private fun current(): Map<AlertKind, Alert> =
        seen.filter { (kind, it) -> it.active && !it.closed && !(kind == AlertKind.BATTERY_LOW && seen[AlertKind.BATTERY_CRITICAL]?.active == true) }

    companion object {
        private val SILENT = setOf(AlertKind.SILENT_BELL, AlertKind.SILENT_VOICE)

        /** Por cima até corrigir ou fechar, nesta ordem: sem eles, o que a pessoa pede não chega a ninguém. */
        private val LASTING = listOf(AlertKind.SILENT_BELL, AlertKind.NO_VOICE, AlertKind.SILENT_VOICE)
        const val LOW_PERCENT = 20
        const val CRITICAL_PERCENT = 10
        const val REPEAT_MILLIS = 300_000L
        const val FRESH_MILLIS = 20_000L
        const val RETRY_MILLIS = 20_000L
        const val MAX_CUTS = 3
    }
}
