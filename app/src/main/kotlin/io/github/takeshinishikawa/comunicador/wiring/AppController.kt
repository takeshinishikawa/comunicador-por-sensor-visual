package io.github.takeshinishikawa.comunicador.wiring

import io.github.takeshinishikawa.comunicador.communication.GroupedKeyboard
import io.github.takeshinishikawa.comunicador.communication.WordPredictor
import io.github.takeshinishikawa.comunicador.core.model.AccessMode
import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.model.BellPhase
import io.github.takeshinishikawa.comunicador.core.model.CalibrationKey
import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.DirectionMode
import io.github.takeshinishikawa.comunicador.core.model.EventCode
import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.model.GazeAvailability
import io.github.takeshinishikawa.comunicador.core.model.GazeUnavailableReason
import io.github.takeshinishikawa.comunicador.core.model.PerfState
import io.github.takeshinishikawa.comunicador.core.port.BellPort
import io.github.takeshinishikawa.comunicador.core.port.CalibrationRepository
import io.github.takeshinishikawa.comunicador.core.port.Clock
import io.github.takeshinishikawa.comunicador.core.port.DraftRepository
import io.github.takeshinishikawa.comunicador.core.port.FeatureSource
import io.github.takeshinishikawa.comunicador.core.port.LearnedWordsRepository
import io.github.takeshinishikawa.comunicador.core.port.PhraseRepository
import io.github.takeshinishikawa.comunicador.core.port.PhraseStorage
import io.github.takeshinishikawa.comunicador.core.port.SettingsRepository
import io.github.takeshinishikawa.comunicador.core.ui.AppEffect
import io.github.takeshinishikawa.comunicador.core.ui.AppScreen
import io.github.takeshinishikawa.comunicador.core.ui.AppUiState
import io.github.takeshinishikawa.comunicador.core.ui.CalibrationUi
import io.github.takeshinishikawa.comunicador.core.ui.CueKind
import io.github.takeshinishikawa.comunicador.core.ui.PositionUi
import io.github.takeshinishikawa.comunicador.core.ui.UiAction
import io.github.takeshinishikawa.comunicador.data.PhraseBackup
import io.github.takeshinishikawa.comunicador.gaze.AppDirectionReading
import io.github.takeshinishikawa.comunicador.gaze.CalibratedDirectionEstimator
import io.github.takeshinishikawa.comunicador.gaze.CalibrationGuide
import io.github.takeshinishikawa.comunicador.gaze.DirectionCalibration
import io.github.takeshinishikawa.comunicador.gaze.DirectionCalibrationCodec
import io.github.takeshinishikawa.comunicador.gaze.PositionGuard
import io.github.takeshinishikawa.comunicador.gaze.RestCenteringParams
import io.github.takeshinishikawa.comunicador.interaction.SpeechUpdate
import io.github.takeshinishikawa.comunicador.interaction.TalkSession
import io.github.takeshinishikawa.comunicador.safety.DevicePort
import io.github.takeshinishikawa.comunicador.safety.FailureHistory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.CoroutineContext

/** A câmera vista daqui: os quadros e o que a calibração e a faixa de estado precisam saber dela. */
interface CameraPort : FeatureSource {
    /** Largura e altura do quadro, depois do primeiro. */
    val frameSize: Pair<Int, Int>?
    val isFailing: Boolean

    /** A velocidade medida agora; `null` antes da primeira coleta. */
    val perf: PerfState?
}

/**
 * Liga as peças: quadros, toque, tempo, voz, campainha e disco de um lado; [TalkSession] e as telas do outro. Sem Android,
 * para o caminho inteiro rodar em teste.
 *
 * **Uma thread só, a de [scope]:** toda entrada pública é chamada nela, e é nela que a sessão, o estimador e o roteiro de
 * calibração andam. [scope] precisa de `SupervisorJob` e de um tratador de exceção: uma peça que falha não leva as outras.
 * Quem é lento (disco, voz, câmera) suspende.
 *
 * **Se algo falhar, o toque e a campainha seguem:** nada aqui espera câmera, voz ou disco para responder ao toque.
 *
 * **Trava de posição** ([PositionGuard]): todo quadro passa por ela antes do estimador. Fora do lugar da calibração nenhum quadro chega à
 * sessão, e [position] diz o que mostrar. O toque e a campainha não passam por ela. É dela também o pedido de olhar para o meio.
 *
 * @param log também conta as falhas, para o [diagnosis].
 * @param learnedWords o que o teclado aprendeu; com [background], onde o dicionário é lido, é tudo do [WordMemory].
 * @param drafts onde o texto ainda não falado espera o app voltar; é tudo da [DraftMemory].
 * @param failures a marca de "na tela" e o que ela conta da última vez.
 * @param copyFiles os arquivos da cópia das frases; com [today], o dia AAAA-MM-DD, é tudo da [PhraseCopy].
 * @param light a luz do lugar; é tudo do [PlacementDesk] e da [DiagnosisDesk].
 * @param device bateria, tomada, calor e volume da campainha; é tudo dos [DeviceAlerts], que só falam com o canal livre, e do [BellCheck].
 */
class AppController(
    private val phrases: PhraseRepository,
    private val settings: SettingsRepository,
    private val calibrations: CalibrationRepository,
    private val bell: BellPort,
    voice: VoiceOutput,
    private val camera: CameraPort,
    private val clock: Clock,
    private val scope: CoroutineScope,
    private val log: CountingLog,
    learnedWords: LearnedWordsRepository,
    drafts: DraftRepository,
    background: CoroutineContext,
    device: DevicePort,
    private val failures: FailureHistory,
    copyFiles: CopyFiles,
    today: () -> String,
    light: LightPort,
) {
    private val predictor = WordPredictor()
    private val session = TalkSession(phrases.tree.value, settings.settings.value, GroupedKeyboard(predictor))
    private val current = MutableStateFlow(session.state)
    val state: StateFlow<AppUiState> = current.asStateFlow()

    private val meter = GazeMeter()
    private val measured = MutableStateFlow(GazeMeasurement())

    /** Atualizada só com a tela Ajustes aberta. */
    val measurement: StateFlow<GazeMeasurement> = measured.asStateFlow()

    private val correction = MutableStateFlow(REST_CORRECTION)

    /** O descanso torto é descontado ([RestCenteringParams])? Desligado por padrão; só para o teste no aparelho: em RAM, nunca gravado. */
    val restCorrection: StateFlow<Boolean> = correction.asStateFlow()

    /** A voz em português do celular: pronta, ou o que falta. */
    val voiceState: StateFlow<VoiceState> = voice.state

    /** A voz que faltava chegou, e quem cuida ainda não a ouviu. */
    private var voiceArrived = false

    private val shownPosition = MutableStateFlow<PositionUi?>(null)

    /** O olhar está parado porque o celular saiu do lugar, ou até conferir o centro; `null` = não está. */
    val position: StateFlow<PositionUi?> = shownPosition.asStateFlow()

    private val placing = PlacementDesk(light, scope, log)

    /** Como pôr o celular, ao vivo, antes de calibrar; quem a mostra é quem a coleta. `null` = não serve agora. */
    val placement: StateFlow<PositionUi?> = placing.shown

    private val openedAt = clock.nowNanos()
    private val calls = BellTally()
    private val stops = StopTally(log)
    private var unheardPhrases = 0
    private val diagnosing = DiagnosisDesk(light, scope, log, ::diagnose)

    /** Como o app está, para quem cuida; quem o mostra é quem o coleta. `null` = ainda não há leitura. */
    val diagnosis: StateFlow<Diagnosis?> = diagnosing.shown

    private val desk = VoiceDesk(voice, scope, log) { session.state.settings }
    private val guide = CalibrationGuide(GuideOutput(), CalibrationGuide.Config(variant = AppDirectionReading.VARIANT))
    private val guard = PositionGuard(GuardOutput())

    /** A fala da trava em curso. */
    private var guardVoice: Job? = null

    /** O aviso de lado fraco em curso, e a calibração dele se a trava o cortou: falta dizê-lo inteiro ([repeatWeakWarning]). */
    private var weakVoice: Job? = null
    private var weakUnheard: DirectionCalibration? = null
    private val tracking = TrackingController(camera, { camera.isFailing }, clock, scope, log, ::onFrame)
    private val visible = MutableStateFlow(false)

    /** O que o aparelho precisa que alguém faça antes de o app parar. */
    val alerts = DeviceAlerts(device, background, visible, voice.state, clock, scope, log, { if (voiceIsFree()) desk.attentionOnAlarm() else null }) { text, onEnd ->
        if (voiceIsFree()) desk.guide(text, attention = true) { onEnd() } else null
    }

    /** O teste da campainha, oferecido ao abrir e nos Ajustes. */
    val bellCheck = BellCheck(bell, device, background, clock, scope, log)

    /** O app falhou várias vezes seguidas: a câmera não liga até alguém pedir. Toque, voz e campainha seguem. */
    private var safeMode = failures.isRepeating
    private var cameraPermitted = false
    private val restart = RestartNotice(failures.reopened, safeMode) { text, onEnd ->
        // Sem o olhar, este é o único chamado da pessoa: não pode depender do volume da voz.
        if (voiceIsFree()) desk.guide(text, attention = true, onAlarm = safeMode) { onEnd() } else null
    }
    private val words = WordMemory(predictor, learnedWords, background, scope, log) { feed { onWordsChanged() } }
    private val draft = DraftMemory(drafts, scope, log) { saved -> feed { onUnspoken(saved) } }

    /** Mexeram nos ajustes nesta abertura: o que o disco ainda trouxer é mais velho. */
    private var settingsTouched = false

    /** Idem para as frases: editadas, quem manda é a sessão. */
    private var phrasesTouched = false
    private var shownCalibration: CalibrationUi? = null

    /** A cópia das frases e dos ajustes em arquivo. */
    val copy = PhraseCopy(
        copyFiles, today, phrases, settings, background, scope,
        showPace = { if (session.state.screen != AppScreen.PACE) feed { onAction(UiAction.OpenPace, clock.nowNanos()) } },
        restore = ::restore,
    )

    // Calibração da posição atual. `ready` = já se sabe se ela existe.
    private var rotation = 0
    private var key: CalibrationKey? = null
    private var ready = false
    private var estimator: CalibratedDirectionEstimator? = null
    private var loading: Job? = null
    private var ignoreFramesUntil = Long.MIN_VALUE

    /** O modo para o qual a calibração em uso foi escolhida. Mudou na sessão, por toque, disco ou cópia? [modeChanged]. */
    private var mode = session.state.settings.directionMode

    /** As desta abertura, como foram medidas, para a volta de um giro valer na hora e mesmo com o disco falhando. Quem as lê passa por [fitted]. */
    private val known = HashMap<CalibrationKey, DirectionCalibration>()

    init {
        // Nesta ordem: a árvore lida chega à sessão antes da notícia de que já dá para editar.
        scope.launch { phrases.tree.collect { tree -> if (!phrasesTouched) feed { onPhrases(tree) } } }
        scope.launch { phrases.storage.collect { now -> feed { onPhraseStorage(now) } } }
        scope.launch { settings.settings.collect { saved -> if (!settingsTouched) feed { onSettings(saved) } } }
        scope.launch {
            bell.state.collect { now ->
                calls.onState(now)
                if (now.isActive) {
                    hushForBell()
                    bellCheck.close()
                }
                feed { onBell(now) }
            }
        }
        scope.launch { bell.testing.collect { if (it) hushForBell() } }
        scope.launch {
            var mute = false
            voiceState.collect { now ->
                if (now == VoiceState.CHECKING) return@collect
                voiceArrived = mute && now == VoiceState.READY
                mute = now.isMute
                introduceVoice()
            }
        }
        scope.launch { tickForever() }
        words.start()
        draft.start()
    }

    // region Entradas

    fun act(action: UiAction) {
        onTouched()
        if (action is UiAction.UpdateSettings) settingsTouched = true
        if (action == UiAction.LeaveSafeMode) leaveSafeMode()
        // O resumo compara com as frases de agora, e a mensagem é do que acabou de ser feito: chegar aos Ajustes ou ir editar começa limpo.
        if (action == UiAction.OpenPace || action == UiAction.OpenPhraseEditor) copy.dismiss()
        guarded { guard.touched(clock.nowNanos()) }
        val before = session.state.settings
        val done = feed(byTouch = true) { onAction(action, clock.nowNanos()) } != null
        if (!done && action == UiAction.RingBell) ring(byTouch = true)
        if (!done && action == UiAction.SilenceBell) bell.silence()
        if (action is UiAction.UpdateSettings) sampleIfVoiceChanged(before)
    }

    private fun ring(byTouch: Boolean) {
        calls.asked(byTouch)
        bell.ring()
    }

    /** O que o app diz por conta própria não fala por cima da campainha. A frase da pessoa, sim. */
    private fun hushForBell() {
        alerts.hush()
        restart.hush()
        desk.stopSample()
    }

    /** Quem muda a voz a ouve na hora, sem tirar a vez de ninguém. */
    private fun sampleIfVoiceChanged(before: AppSettings) {
        val now = session.state.settings
        val changed = now.speechRate != before.speechRate || now.speechPitch != before.speechPitch
        if (changed && voiceIsFree()) desk.sample(VOICE_SAMPLE)
    }

    /** Uma vez, com o app à frente: a voz pode ter chegado enquanto quem cuida a baixava, em outra tela. Canal ocupado: não insiste. */
    private fun introduceVoice() {
        if (!voiceArrived || !visible.value) return
        voiceArrived = false
        if (voiceIsFree()) desk.sample(VOICE_SAMPLE)
    }

    /**
     * Troca as frases e os ajustes que têm botão pelos da cópia, já na sessão, como se quem cuida os tivesse mudado. As duas gravações começam antes
     * das de qualquer toque seguinte, e cada uma grava o valor mais novo.
     */
    private fun restore(backup: PhraseBackup): Deferred<Boolean> {
        phrasesTouched = true
        settingsTouched = true
        val before = session.state.settings
        val adjusts = backup.settingsOver(before)
        feed { onPhrases(backup.phrases) }
        feed { onSettings(adjusts) }
        sampleIfVoiceChanged(before)
        return scope.async(start = CoroutineStart.UNDISPATCHED) {
            val adjusted = async(start = CoroutineStart.UNDISPATCHED) { settings.update(adjusts) }
            phrases.save(backup.phrases)
            adjusted.await() && phrases.storage.value == PhraseStorage.READY
        }
    }

    /** Alguém tocou na tela, em qualquer lugar. */
    fun onTouched() = restart.touched()

    private fun leaveSafeMode() = guarded {
        if (!safeMode) return@guarded
        safeMode = false
        failures.forgive()
        tracking.onPermission(cameraPermitted)
        refreshAvailability()
    }

    /** O app está à frente. Fora dela a câmera desliga; voz e campainha seguem. */
    fun onVisible(isVisible: Boolean) {
        visible.value = isVisible
        failures.onScreen(isVisible)
        guarded {
            tracking.onForeground(isVisible)
            if (isVisible && estimator == null) key?.let(::load)
            if (!isVisible) {
                guide.cancel()
                if (guard.suspended && !guard.checkingCenter) {
                    // Cala a trava e esquece dela: na volta o celular pode estar no lugar, e o aviso de antes seria falso.
                    key?.let { use(known[it]) }
                } else {
                    guard.unwatched() // ninguém viu o que mudou: na volta o centro é conferido, mesmo que valesse
                }
            }
            publishCalibration()
            refreshAvailability()
        }
        updateDiagnosis(refresh = false) // fora de vista não há [tickForever] para desligar o sensor de luz
        introduceVoice()
    }

    fun onCameraPermission(granted: Boolean) = guarded {
        cameraPermitted = granted
        tracking.onPermission(granted && !safeMode)
        refreshAvailability()
    }

    /** @param degrees rotação da tela: 0, 90, 180 ou 270. */
    fun onRotation(degrees: Int) = guarded {
        if (degrees == rotation) return@guarded
        rotation = degrees
        // Os quadros que já estavam a caminho são da posição antiga.
        ignoreFramesUntil = clock.nowNanos() + ROTATION_SETTLE_MILLIS * NANOS_PER_MILLI
        refreshKey()
        guide.rotated(clock.nowNanos())
        publishCalibration()
        refreshAvailability()
    }

    fun resetMeasurement() {
        meter.reset()
        measured.value = meter.summary()
    }

    /** Liga ou desliga a correção do descanso, na mesma calibração. Trocar zera a medição: ela nunca mistura as duas. */
    fun setRestCorrection(on: Boolean) = guarded {
        if (on == correction.value) return@guarded
        correction.value = on
        guard.calibration?.let(::readWith)
        resetMeasurement()
        refreshAvailability()
    }

    /**
     * Aberto de novo, e não só de volta à frente ou refeito num giro: a correção do descanso volta ao padrão, e o aviso dispensado, à
     * tela. Convida a testar a campainha, menos no processo que nasceu de uma queda. Do modo seguro, sai sozinho só aqui, se as falhas já são antigas.
     */
    fun onReopened() {
        setRestCorrection(REST_CORRECTION)
        alerts.reopened()
        if (!failures.reopened) bellCheck.opened()
        if (!failures.isRepeating) leaveSafeMode()
    }

    // endregion

    private suspend fun tickForever() {
        var ticks = 0
        while (true) {
            if (!visible.value && session.state.speaking == null) visible.first { it }
            delay(TICK_MILLIS)
            guarded { tracking.onTick() }
            guarded {
                refreshKey()
                updateGuard()
                guard.onTick(clock.nowNanos())
            }
            guarded {
                refreshAvailability()
                guide.onTick(clock.nowNanos())
                publishCalibration()
                repeatWeakWarning()
            }
            guarded { if (visible.value) restart.onTick(clock.nowNanos() / NANOS_PER_MILLI) }
            feed { onTick(clock.nowNanos()) }
            tickBellCheck()
            val refresh = ++ticks % MEASURE_TICKS == 0
            if (refresh && session.state.screen == AppScreen.PACE) measured.value = meter.summary()
            updateDiagnosis(refresh)
        }
    }

    private fun updateDiagnosis(refresh: Boolean) = guarded { diagnosing.update(visible.value, refresh, clock.nowNanos()) }

    private fun diagnose(): Diagnosis {
        val now = session.state
        val perf = camera.perf.takeIf { tracking.status() == Tracking.READY || tracking.status() == Tracking.NO_FACE } // parada, é a velocidade de antes
        val read = perf?.takeIf { it.inferenceP50Millis.isFinite() } // sem nenhum quadro lido, 0 por segundo não é medida
        return Diagnosis(
            openMillis = (clock.nowNanos() - openedAt) / NANOS_PER_MILLI,
            afterFailure = failures.reopened,
            dwellMillis = now.settings.dwellMillis,
            directions = now.settings.directionMode,
            gazeCalls = calls.byGaze,
            touchCalls = calls.byTouch,
            resumedCalls = calls.resumed,
            unansweredCalls = calls.unanswered,
            voice = voiceState.value,
            unheardPhrases = unheardPhrases,
            gazeWorks = if (now.gaze == GazeAvailability.Starting) null else now.gaze == GazeAvailability.Available,
            gazeOffReason = (now.gaze as? GazeAvailability.Unavailable)?.reason,
            calibration = calibrationHealth(),
            fps = read?.measuredFps,
            faceReadMillisHalf = read?.inferenceP50Millis,
            faceReadMillis95 = read?.inferenceP95Millis?.known(),
            batteryPercent = alerts.reading.batteryPercent,
            plugged = alerts.reading.plugged,
            heat = alerts.reading.thermalStatus,
            cameraStops = stops.camera,
            faceReadStops = stops.faceRead,
            otherFailures = log.count(EventCode.APP_ERROR),
        )
    }

    private fun calibrationHealth(): CalibrationHealth? {
        if (!ready) return null
        val used = fitted(key?.let(known::get)) ?: return CalibrationHealth.MISSING
        return if (Direction.DOWN in AppDirectionReading.weakSides(used)) CalibrationHealth.WEAK_DOWN else CalibrationHealth.GOOD
    }

    private fun tickBellCheck() {
        val room = visible.value && alerts.shown.value == null && session.state.hasRoomForBellCheck()
        bellCheck.tick(room, alerts.unplugged)
    }

    private fun onFrame(features: FaceFeatures) {
        stops.onFrame(tracking.status())
        val now = clock.nowNanos()
        if (now < ignoreFramesUntil) return
        updateGuard()
        guard.onFrame(features, now) // antes de tudo: este mesmo quadro já pode não valer
        refreshAvailability()
        placing.onFrame(features, now)
        diagnosing.onFrame(features, now)
        if (guide.isActive) {
            guide.onFrame(features, now)
            publishCalibration()
            return
        }
        val estimator = estimator ?: return
        if (guard.suspended) return
        val sample = estimator.update(features)
        val counts = session.state.gaze == GazeAvailability.Available && session.state.screen in MEASURED_SCREENS
        val effects = feed { onGaze(sample) }.orEmpty()
        if (!counts) return
        val seen = sample.direction != Direction.UNKNOWN
        val counted = meter.onFrame(
            features.tsNanos,
            horizontal = if (seen) estimator.lastNormalizedHorizontal else Float.NaN,
            vertical = if (seen) estimator.lastVerticalFromCalibration else Float.NaN,
            verticalUsed = if (seen) estimator.lastNormalizedVertical else Float.NaN,
        )
        meter.onLid(features, counted, closed = estimator.lastEyesClosed)
        if (effects.isNotEmpty()) {
            val spoke = effects.any { it is AppEffect.Speak }
            meter.onGazeCommand(
                selected = spoke || AppEffect.Cue(CueKind.SELECTED) in effects,
                spoke = spoke,
                rang = AppEffect.RingBell in effects,
            )
        }
    }

    // region Calibração e estado do olhar

    private fun refreshKey() {
        val (width, height) = camera.frameSize ?: return
        val new = CalibrationKey(rotation, width, height)
        if (new == key) return
        key = new
        loading?.cancel()
        val calibration = known[new]
        use(calibration)
        if (calibration != null) return
        ready = false
        load(new)
    }

    /**
     * Procura a calibração gravada de [new], mais de uma vez: o disco lento ou com erro responde como se não houvesse, e quem
     * só usa o olhar não consegue pedir de novo. Da segunda vez em diante a tela já convida a calibrar.
     */
    private fun load(new: CalibrationKey) {
        loading?.cancel()
        loading = scope.launch {
            for (wait in LOAD_WAITS_MILLIS) {
                delay(wait)
                val stored = read(new)
                if (key != new || estimator != null) return@launch // girou ou calibrou enquanto o disco respondia
                if (stored != null) known[new] = stored
                if (stored != null || !ready) use(stored)
                refreshAvailability()
                if (stored != null) {
                    warnIfWeak(stored)
                    return@launch
                }
            }
        }
    }

    /** [calibration] como o modo em uso a lê: no só vertical, sem o horizontal. `null` = não serve para ele, e a tela convida a calibrar. */
    private fun fitted(calibration: DirectionCalibration?): DirectionCalibration? {
        val usable = calibration?.takeIf { CalibrationGuide.isUsable(it, mode) } ?: return null
        return if (mode == DirectionMode.TWO_VERTICAL && !usable.irisOnly.horizontal.isOff) usable.verticalOnly() else usable
    }

    /**
     * Quem cuida trocou as direções do olhar, ou o disco ou uma cópia as trouxe. A calibração que já há vale se servir; senão, falta calibrar.
     * Da coleta que acabou de falhar só pelos lados, aproveita-se o resto: ninguém precisa medir de novo.
     */
    private fun modeChanged() {
        mode = session.state.settings.directionMode
        val measured = guide.verticalOfFailed?.takeIf { mode == DirectionMode.TWO_VERTICAL }
        if (measured != null) key?.let { keep(it, measured) }
        if (ready) use(key?.let(known::get)) // senão, quem ainda lê o disco a usa
        if (guide.isCollecting) startCalibration() else guide.cancel()
        publishCalibration()
        refreshAvailability()
    }

    /** Guarda uma calibração recém-medida, em RAM e no disco. */
    private fun keep(key: CalibrationKey, calibration: DirectionCalibration) {
        known[key] = calibration
        scope.launch { calibrations.save(key, DirectionCalibrationCodec.encode(calibration)) }
    }

    /**
     * A gravada pode ser de quando os blendshapes decidiam o lado fraco. Vale a regra da coleta: só o de baixo fraco, usa e avisa;
     * outro, [read] a recusa. Aqui o aviso é só por voz: a tela da coleta deixaria a pessoa sem o olhar a cada abertura.
     */
    private fun warnIfWeak(stored: DirectionCalibration) {
        val used = fitted(stored)
        if (used == null || Direction.DOWN !in AppDirectionReading.weakSides(used) || guide.isActive) return
        weakVoice = desk.guide("Na calibração guardada, olhar para baixo está fraco. Para refazer, abra Ajustes e toque em Calibrar o olhar de novo.")
    }

    /** A trava não espera o aviso: cortado por ela, sai inteiro quando o olhar volta a valer, se a calibração ainda for aquela. */
    private fun repeatWeakWarning() {
        val stored = weakUnheard ?: return
        if (stored !== key?.let(known::get) || session.state.gaze != GazeAvailability.Available) return
        if (desk.isGuiding || desk.isSpeakingPhrase || bell.state.value.isActive) return
        weakUnheard = null
        warnIfWeak(stored)
    }

    /** `null` também para a que a leitura do app não aceita em modo nenhum: é como não haver, e a tela convida a calibrar. */
    private suspend fun read(new: CalibrationKey): DirectionCalibration? =
        try {
            withTimeoutOrNull(LOAD_LIMIT_MILLIS) { calibrations.load(new) }?.let(DirectionCalibrationCodec::decode)
                ?.takeIf { stored -> AppSettings.OFFERED_MODES.any { CalibrationGuide.isUsable(stored, it) } }
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            log.event(EventCode.APP_ERROR)
            null
        }

    /** @param fresh acabou de ser medida; as outras a trava confere antes de o olhar valer. */
    private fun use(calibration: DirectionCalibration?, fresh: Boolean = false) {
        ready = true
        val used = fitted(calibration)
        guard.watch(used, fresh)
        readWith(used)
    }

    /** Estimador novo na mesma posição: [calibration] é a do disco, ou ela com o centro refeito pela trava. */
    private fun readWith(calibration: DirectionCalibration?) {
        meter.onCalibration(calibration)
        estimator = calibration?.let { AppDirectionReading.estimator(it, restCorrection = correction.value) }
        // Outra calibração, outra leitura: o que o olhar já tinha juntado não vale mais.
        feed { onGazeAvailability(GazeAvailability.Starting) }
    }

    private fun refreshAvailability() {
        val status = tracking.status()
        stops.onStatus(status)
        val now = if (safeMode) SAFE_MODE else when (status) {
            Tracking.OFF, Tracking.STARTING -> GazeAvailability.Starting
            Tracking.NO_PERMISSION -> NO_PERMISSION
            Tracking.CAMERA_ERROR -> CAMERA_ERROR
            Tracking.NO_FRAMES -> NO_FRAMES
            // Falta calibrar vem antes de rosto ausente: é o que tem conserto por toque.
            Tracking.NO_FACE, Tracking.READY -> when {
                !ready -> GazeAvailability.Starting
                estimator == null -> NOT_CALIBRATED
                // Travado, o que resolve é pôr o celular no lugar, com ou sem rosto à vista.
                guard.locked -> OUT_OF_PLACE
                status == Tracking.NO_FACE -> NO_FACE
                guard.checkingCenter -> CENTER_CHECK
                guard.suspended -> OUT_OF_PLACE
                else -> GazeAvailability.Available
            }
        }
        if (now != session.state.gaze) feed { onGazeAvailability(now) }
        publishPosition()
        updatePlacement(status)
    }

    /** Falta calibrar, e ninguém está calibrando; ou a calibração acabou de falhar. Sem câmera não há o que orientar. */
    private fun updatePlacement(status: Tracking = tracking.status()) {
        val failed = guide.ui?.failed == true
        val sees = !safeMode && (status == Tracking.STARTING || status == Tracking.NO_FACE || status == Tracking.READY)
        val serves = sees && (failed || (session.state.gaze == NOT_CALIBRATED && !guide.isActive))
        placing.update(serves, failed, clock.nowNanos())
    }

    private fun startCalibration() {
        val now = clock.nowNanos()
        if (safeMode) return guide.fail("O olhar está desligado. Volte às frases e toque na faixa de cima.", now, mode)
        when (tracking.status()) {
            Tracking.NO_PERMISSION -> guide.fail("Falta permitir a câmera.", now, mode)
            Tracking.CAMERA_ERROR, Tracking.NO_FRAMES -> guide.fail("A câmera não está funcionando.", now, mode)
            else -> guide.start(now, mode)
        }
    }

    private fun publishCalibration() {
        guard.calibrating = guide.isActive
        val ui = guide.ui
        if (ui == shownCalibration) return
        shownCalibration = ui
        feed { onCalibration(ui) }
        updatePlacement()
    }

    private inner class GuideOutput : CalibrationGuide.Output {
        override fun say(id: Int, text: String) {
            desk.guide(text) { heard ->
                guarded {
                    guide.speechEnded(id, heard, clock.nowNanos())
                    publishCalibration()
                }
            }
        }

        override fun stopVoice() = desk.stopGuide()

        override fun beep(beep: CalibrationGuide.Beep) = desk.beep(
            when (beep) {
                CalibrationGuide.Beep.TARGET_DONE -> Beep.TARGET_DONE
                CalibrationGuide.Beep.FINISHED -> Beep.FINISHED
                CalibrationGuide.Beep.FAILED -> Beep.FAILED
            },
        )

        override fun calibrated(calibration: DirectionCalibration) {
            val key = key ?: return
            keep(key, calibration)
            use(calibration, fresh = true)
        }
    }

    /** O que a trava precisa saber de fora dela. */
    private fun updateGuard() {
        val now = session.state
        guard.bellRinging = now.bell.phase == BellPhase.RINGING // entre repetições cabe um acerto
        guard.personSpeaking = now.speaking != null || desk.isSpeakingPhrase
        guard.adjusting = now.screen == AppScreen.PACE || now.screen == AppScreen.PHRASE_EDITOR
        guard.paused = now.screen == AppScreen.PAUSE
        guard.touchOnly = now.settings.accessMode == AccessMode.TOUCH_ONLY
        guard.guidanceSpeaking = weakVoice?.isActive == true
    }

    /** Para um aviso do aparelho ou um exemplo da voz, que nunca cortam ninguém. No meio de um acerto da trava ele tiraria a pessoa do ponto que ela olha. */
    private fun voiceIsFree(): Boolean {
        val look = guard.scene?.look
        val adjusting = look != null && (guard.locked || look == Direction.UP)
        return !desk.isSpeakingPhrase && !desk.isGuiding && !guide.isActive && !adjusting && !bell.state.value.isActive && !bell.testing.value
    }

    private fun publishPosition() {
        val shown = session.state.gaze == OUT_OF_PLACE || session.state.gaze == CENTER_CHECK
        shownPosition.value = guard.scene?.takeIf { shown }?.let { scene ->
            val offers = guard.suggestsCalibration
            PositionUi(
                // Quem oferece calibrar é a faixa de estado, com o botão; no meio, que é estreito, fica só o que fazer com o celular.
                message = if (offers && scene.look == null) "Ponha o celular na frente do rosto." else scene.message,
                look = scene.look,
                mold = scene.mold?.mark,
                outline = scene.outline?.mark,
                arrow = scene.arrow?.direction,
                offersCalibration = offers,
            )
        }
    }

    private inner class GuardOutput : PositionGuard.Output {
        override fun say(id: Int, text: String, attention: Boolean) {
            if (weakVoice?.isActive == true) weakUnheard = key?.let(known::get)
            // Sem câmera, pôr o celular no lugar não resolve; o que fazer está na faixa de estado.
            val message = if (attention && tracking.status() in NO_CAMERA) "A câmera do celular parou. Veja a tela." else text
            guardVoice = desk.guide(message, attention) { heard ->
                guarded { guard.speechEnded(id, heard, clock.nowNanos()) }
            }
        }

        override fun stopVoice() {
            guardVoice?.cancel()
        }

        override fun beep(beep: PositionGuard.Beep) = desk.beep(
            when (beep) {
                PositionGuard.Beep.GUIDE -> Beep.GUIDE
                PositionGuard.Beep.SEEN -> Beep.TARGET_DONE
                PositionGuard.Beep.BACK -> Beep.FINISHED
            },
        )

        override fun resume(calibration: DirectionCalibration) = readWith(calibration)
    }

    // endregion

    /** Uma entrada da sessão, com o que ela mandou fazer. `null` = a sessão falhou nesta entrada. @param byTouch alguém tocou; o resto é do olhar. */
    private fun feed(byTouch: Boolean = false, input: TalkSession.() -> List<AppEffect>): List<AppEffect>? {
        val effects = try {
            session.input()
        } catch (e: Exception) {
            log.event(EventCode.APP_ERROR)
            return null
        }
        current.value = session.state
        draft.onChanged(session.unspoken)
        effects.forEach { guarded { run(it, byTouch) } }
        if (session.state.settings.directionMode != mode) guarded { modeChanged() }
        return effects
    }

    private fun run(effect: AppEffect, byTouch: Boolean) {
        when (effect) {
            is AppEffect.Speak -> {
                // A frase corta a fala da trava, que não teria notícia do fim.
                updateGuard()
                guard.onTick(clock.nowNanos())
                desk.phrase(effect.text, effect.alertCaregiver) { heard ->
                    if (!heard) unheardPhrases++ // cortada por outra, nem chega aqui
                    feed { onSpeech(if (heard) SpeechUpdate.Finished(effect.text) else SpeechUpdate.Failed(effect.text)) }
                }
            }
            AppEffect.StopSpeech -> desk.stopPhrase()
            AppEffect.RingBell -> ring(byTouch)
            AppEffect.SilenceBell -> bell.silence()
            is AppEffect.Cue -> when (effect.kind) {
                CueKind.SELECTED -> desk.beep(Beep.SELECTED)
                // Com a campainha tocando ninguém ouviria, e a ordem atrapalha quem espera ajuda.
                // O aviso do aparelho não segura o olhar: o pedido o corta, e ele sai inteiro depois.
                CueKind.LOOK_AT_CENTER -> if (!desk.isSpeakingPhrase && (!desk.isGuiding || alerts.isSpeaking || restart.isSpeaking) && !bell.state.value.isActive) {
                    guard.doubtCenter()
                    refreshAvailability()
                }
            }
            AppEffect.StartCalibration -> {
                startCalibration()
                publishCalibration()
            }
            AppEffect.CancelCalibration -> {
                guide.cancel()
                publishCalibration()
            }
            is AppEffect.RedoTarget -> {
                guide.redo(effect.direction, clock.nowNanos())
                publishCalibration()
            }
            is AppEffect.SaveSettings -> save(effect.settings)
            is AppEffect.SavePhrases -> {
                phrasesTouched = true
                // Sem esperar a vez: o repositório já tem as frases novas quando a cópia em arquivo as confere.
                scope.launch(start = CoroutineStart.UNDISPATCHED) { phrases.save(effect.tree) }
                copy.phrasesChanged()
            }
            is AppEffect.LearnPhrase -> words.learn(effect.text)
            AppEffect.ForgetWords -> words.forget()
        }
    }

    private fun save(new: AppSettings) {
        scope.launch(start = CoroutineStart.UNDISPATCHED) { settings.update(new) }
    }

    private inline fun guarded(block: () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            log.event(EventCode.APP_ERROR)
        }
    }

    private companion object {
        /** Desligada até o aparelho decidir: ajuda quem descansa torto, mas quem descansa muito trêmulo fala sozinho mais vezes. */
        const val REST_CORRECTION = false
        const val NANOS_PER_MILLI = 1_000_000L
        const val TICK_MILLIS = 200L
        const val MEASURE_TICKS = 5

        /** Ninguém confunde com um pedido da pessoa. */
        const val VOICE_SAMPLE = "Esta é a voz do comunicador."
        const val LOAD_LIMIT_MILLIS = 3_000L
        val LOAD_WAITS_MILLIS = longArrayOf(0L, 3_000L, 10_000L, 30_000L)
        const val ROTATION_SETTLE_MILLIS = 500L

        /**
         * Na calibração e nos Ajustes o olhar não comanda, e contar diluiria a taxa. No teclado ele comanda, mas a medição é a do
         * descanso no sim ou não e nas frases, como a tela Ajustes diz: escrever no meio a mudaria.
         */
        val MEASURED_SCREENS = setOf(AppScreen.PHRASES, AppScreen.QUICK_PANEL, AppScreen.PAUSE)

        val NO_CAMERA = setOf(Tracking.NO_PERMISSION, Tracking.CAMERA_ERROR, Tracking.NO_FRAMES)
        val SAFE_MODE = GazeAvailability.Unavailable(GazeUnavailableReason.SAFE_MODE)
        val NO_PERMISSION = GazeAvailability.Unavailable(GazeUnavailableReason.NO_PERMISSION)
        val CAMERA_ERROR = GazeAvailability.Unavailable(GazeUnavailableReason.CAMERA_ERROR)
        val NO_FRAMES = GazeAvailability.Unavailable(GazeUnavailableReason.NO_FRAMES)
        val NO_FACE = GazeAvailability.Unavailable(GazeUnavailableReason.NO_FACE)
        val OUT_OF_PLACE = GazeAvailability.Unavailable(GazeUnavailableReason.OUT_OF_PLACE)
        val CENTER_CHECK = GazeAvailability.Unavailable(GazeUnavailableReason.CENTER_CHECK)
        val NOT_CALIBRATED = GazeAvailability.Unavailable(GazeUnavailableReason.NOT_CALIBRATED)
    }
}
