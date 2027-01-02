package io.github.takeshinishikawa.comunicador.wiring

import io.github.takeshinishikawa.comunicador.core.model.EventCode
import io.github.takeshinishikawa.comunicador.core.port.Clock
import io.github.takeshinishikawa.comunicador.core.port.SafeLog
import io.github.takeshinishikawa.comunicador.core.ui.AppScreen
import io.github.takeshinishikawa.comunicador.safety.AlertKind
import io.github.takeshinishikawa.comunicador.safety.DeviceAlert
import io.github.takeshinishikawa.comunicador.safety.DeviceAlertRules
import io.github.takeshinishikawa.comunicador.safety.DevicePort
import io.github.takeshinishikawa.comunicador.safety.DeviceReading
import io.github.takeshinishikawa.comunicador.safety.VoiceHealth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

/**
 * Bateria, carregador, calor, campainha sem som, voz sem som ou ausente: lê o aparelho em [background] com o app à frente, mostra em [shown] e fala o que
 * a [DeviceAlertRules] manda. Mesma thread do [AppController]. Leitura que trava só para os avisos.
 *
 * @param callOnAlarm toca o som curto no canal de alarme, ou devolve `null` se a campainha toca ou alguém fala ou é guiado
 * (calibração, trava): outro canal, mas o som tiraria o olhar do ponto.
 * @param speak começa a falar, ou devolve `null` se o canal está ocupado; avisa o fim, menos se a fala for cortada.
 */
class DeviceAlerts(
    private val device: DevicePort,
    private val background: CoroutineContext,
    private val visible: StateFlow<Boolean>,
    private val voiceState: StateFlow<VoiceState>,
    private val clock: Clock,
    private val scope: CoroutineScope,
    private val log: SafeLog,
    private val callOnAlarm: () -> Job?,
    private val speak: (text: String, onEnd: () -> Unit) -> Job?,
) {
    private val rules = DeviceAlertRules()
    private val current = MutableStateFlow<DeviceAlert?>(null)
    val shown: StateFlow<DeviceAlert?> = current.asStateFlow()

    /** Uma ida ao aparelho por vez: leitura de antes de aumentar o volume não chega depois dele. */
    private val turn = Mutex()
    private var voice: Job? = null
    private var saying: AlertKind? = null
    private var sayingSince = 0L

    /** Na última leitura, fora da tomada. */
    var unplugged = false
        private set

    /** A última leitura do aparelho; campo que não deu para ler vem `null`. */
    var reading = DeviceReading()
        private set

    val isSpeaking: Boolean get() = voice?.isActive == true

    init {
        scope.launch {
            visible.collectLatest { inFront ->
                if (!inFront) return@collectLatest
                rules.unwatched()
                while (true) {
                    refresh(raise = false)
                    delay(READ_MILLIS)
                }
            }
        }
    }

    fun raiseVolume() {
        scope.launch { refresh(raise = true) }
    }

    fun dismiss(kind: AlertKind) {
        rules.dismiss(kind)
        if (saying == kind) hush()
        publish()
    }

    fun reopened() {
        rules.reopened(nowMillis())
        publish()
    }

    /** Cala o aviso em curso; se ainda valer, sai inteiro depois, até o limite de tentativas da regra. */
    fun hush() {
        voice?.cancel()
    }

    private suspend fun refresh(raise: Boolean) = turn.withLock {
        val reading = withContext(background) {
            if (raise) safely { device.raiseMutedVolumes() }
            safely { device.read() }
        }
        this.reading = reading ?: DeviceReading()
        reading?.plugged?.let { unplugged = !it }
        rules.update(this.reading.copy(voice = voiceState.value.health), nowMillis(), afterRaise = raise)
        publish()
        if (visible.value) talk()
    }

    private suspend fun <T> safely(block: () -> T): T? =
        try {
            block()
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            log.event(EventCode.APP_ERROR)
            null
        }

    private fun publish() {
        current.value = rules.shown(nowMillis())
    }

    private fun talk() {
        if (isSpeaking) {
            if (nowMillis() - sayingSince < VOICE_LIMIT_MILLIS) return
            hush() // voz que não termina: fica o visual
            saying?.let { rules.said(it, nowMillis()) }
            return
        }
        val kind = rules.toSay(nowMillis()) ?: return
        if (kind == AlertKind.SILENT_VOICE || kind == AlertKind.NO_VOICE) {
            voice = callOnAlarm() ?: return
            rules.said(kind, nowMillis()) // já ao começar: cortado, este som não se repete
        } else {
            voice = speak(kind.text) { rules.said(kind, nowMillis()) } ?: return
        }
        voice?.invokeOnCompletion { cancelled -> if (cancelled != null) rules.cut(kind, nowMillis()) }
        saying = kind
        sayingSince = nowMillis()
    }

    private val VoiceState.health: VoiceHealth?
        get() = when (this) {
            VoiceState.CHECKING -> null
            VoiceState.READY -> VoiceHealth.READY
            VoiceState.TO_DOWNLOAD, VoiceState.TO_INSTALL -> VoiceHealth.MISSING
            VoiceState.NOT_ANSWERING -> VoiceHealth.NOT_ANSWERING
        }

    private fun nowMillis() = clock.nowNanos() / 1_000_000L

    private companion object {
        const val READ_MILLIS = 2_000L
        const val VOICE_LIMIT_MILLIS = 20_000L
    }
}

/**
 * Tocar na faixa leva aos Ajustes, onde está o que fazer. Na calibração e no editor de frases não: um toque sem querer jogaria fora o que
 * está em curso.
 */
fun DeviceAlert.leadsToPace(screen: AppScreen): Boolean =
    kind == AlertKind.NO_VOICE && screen != AppScreen.CALIBRATION && screen != AppScreen.PHRASE_EDITOR

/** Onde o toque não resolve, a faixa não o promete. */
fun DeviceAlert.textOn(screen: AppScreen): String =
    if (kind == AlertKind.NO_VOICE && !leadsToPace(screen)) text.replace("Toque aqui para resolver.", "O botão está nos Ajustes.") else text
