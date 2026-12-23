package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.port.Clock

/** Orientação de uso testada no roteiro guiado. Retrato = tela a 0°; paisagem = 90° ou 270° (os dois lados valem). */
enum class TestOrientation {
    PORTRAIT,
    LANDSCAPE,
    ;

    fun matches(rotationDegrees: Int): Boolean = when (this) {
        PORTRAIT -> rotationDegrees == 0
        LANDSCAPE -> rotationDegrees == 90 || rotationDegrees == 270
    }
}

/** O que o roteiro pede para falar. O texto (PT-BR) é de quem fala; aqui só a intenção, para testar a sequência. */
sealed interface GuidedPrompt {
    data object Preparation : GuidedPrompt
    data class AskOrientation(val orientation: TestOrientation) : GuidedPrompt
    data class WrongOrientation(val expected: TestOrientation) : GuidedPrompt
    data object NoFace : GuidedPrompt
    data object CalibrationIntro : GuidedPrompt

    /** Alvo da calibração; [repeat] = nova tentativa porque faltaram amostras (rosto fora, olhos fechados). */
    data class LookAt(val target: Direction, val repeat: Boolean) : GuidedPrompt

    /** Lado com amplitude abaixo do mínimo: refazer só ele. */
    data class RedoSide(val target: Direction) : GuidedPrompt
    data object CalibrationRestart : GuidedPrompt
    data object TrialIntro : GuidedPrompt

    /** Centro instável antes de um alvo do teste (até 3 tentativas por alvo). */
    data object LookCenter : GuidedPrompt
    data class OrientationDone(val orientation: TestOrientation) : GuidedPrompt

    /** O aparelho girou no meio da calibração ou do teste: volte para [expected] e a parte recomeça. */
    data class Interrupted(val expected: TestOrientation) : GuidedPrompt
    data object Resumed : GuidedPrompt
    data object Finished : GuidedPrompt
}

/** Bipes curtos do teste: alvo apareceu, acerto, erro (ou tempo esgotado) e fim de uma parte. */
enum class GuidedBeep { TARGET, HIT, MISS, END }

/**
 * Saída do roteiro, implementada por quem tem áudio e tela. [say] começa a falar e, ao terminar (de qualquer jeito:
 * concluída, falha ou motor de recurso), quem fala chama [GuidedOrientationProtocol.onSpeechDone] com o mesmo `id`.
 * [stopSpeech] interrompe a fala atual (pausa, interrupção); a conclusão dela é ignorada.
 */
interface GuidedOutput {
    fun say(id: Int, prompt: GuidedPrompt)
    fun stopSpeech()
    fun beep(beep: GuidedBeep)

    /** Uma orientação terminou (calibração + teste): quem chama junta fps/p95 e a ficha do aparelho. */
    fun orientationFinished(result: OrientationResult)
}

/** Resultado de uma orientação do roteiro: só agregados. */
data class OrientationResult(
    val orientation: TestOrientation,
    val rotationDegrees: Int,
    val calibration: DirectionCalibration,
    /** Lados refeitos e quantas vezes. */
    val redoneSides: Map<Direction, Int>,
    /** Lados que continuaram fracos depois das novas tentativas (aceitos para o teste seguir). */
    val weakSides: Set<Direction>,
    val calibrationRestarts: Int,
    val results: List<DirectionAccuracyTrial.VariantResult>,
    val discarded: Int,
    val discardedByDirection: Map<Direction, Int>,
    /** Avisos "olhe para o centro" durante o teste. */
    val centerPrompts: Int,
)

/**
 * Roteiro guiado **retrato × paisagem** (L04): tudo por voz, para a pessoa não desviar o olhar para ler.
 *
 * Sequência: preparação → pedir RETRATO (avisa e espera se estiver em outra orientação) → calibração guiada por voz
 * (centro, cima, baixo, esquerda, direita; lado fraco é refeito por voz até [Config.maxRedoPerSide] vezes) → teste de
 * 20 alvos ([DirectionAccuracyTrial], centro estável por [CenterStabilityPolicy], até 3 tentativas por alvo com aviso
 * por voz) → pedir PAISAGEM → recalibrar → teste → fim.
 *
 * **Fala antes da coleta:** nenhuma coleta (alvo da calibração, descanso do teste, retomada) começa antes de a fala
 * terminar **e** passar [Config.gapAfterSpeechMillis] (300 ms) pelo [clock]. Os tempos internos da coleta e do teste
 * são os `tsNanos` dos quadros (só diferenças), então relógio e câmera não precisam ter a mesma base.
 *
 * Quem usa chama [start], repassa cada quadro em [onFrame], a rotação da tela em [onRotation], chama [onTick] com
 * frequência (≥ 10 Hz; o roteiro anda mesmo sem quadros) e [onSpeechDone] ao fim de cada fala. [pause]/[resume] pelo
 * botão. Uma thread por vez. Nada é gravado: só os agregados de [results].
 */
class GuidedOrientationProtocol(
    private val clock: Clock,
    private val output: GuidedOutput,
    private val seed: Long,
    initialRotation: Int,
    private val config: Config = Config(),
) {
    data class Config(
        val gapAfterSpeechMillis: Long = 300L,
        /** Orientação certa e rosto visto, sem interrupção, antes de seguir (a câmera reinicia ao girar). */
        val orientationSettleMillis: Long = 1_000L,
        /** Intervalo entre lembretes de orientação errada ou rosto fora durante a espera. */
        val reminderMillis: Long = 8_000L,
        /** Sem rosto na orientação certa por este tempo → aviso por voz. */
        val noFaceWarnMillis: Long = 5_000L,
        val maxRedoPerSide: Int = 2,
        /** Fala sem conclusão por este tempo conta como concluída (proteção contra motor travado). */
        val speechTimeoutMillis: Long = 30_000L,
        val estimator: CalibratedDirectionEstimator.Config = CalibratedDirectionEstimator.Config(),
        val trial: DirectionAccuracyTrial.Config = DirectionAccuracyTrial.Config(pauseForCenterPrompt = true),
        val centerPolicy: CenterStabilityPolicy = CenterStabilityPolicy(),
    ) {
        init {
            require(gapAfterSpeechMillis >= 0 && orientationSettleMillis >= 0 && reminderMillis > 0) { "tempos inválidos" }
            require(maxRedoPerSide >= 0) { "maxRedoPerSide negativo" }
            require(trial.pauseForCenterPrompt) { "o roteiro avisa o centro por voz: pauseForCenterPrompt obrigatório" }
        }
    }

    /** Etapa atual (para a interface e os testes). */
    enum class Step {
        NOT_STARTED, PREPARATION, ASK_ORIENTATION, WAIT_ORIENTATION, CALIBRATION_INTRO, CALIBRATION_PROMPT,
        CALIBRATING, TRIAL_INTRO, TRIAL, TRIAL_CENTER_PROMPT, ORIENTATION_DONE, PAUSED, FINISHED,
    }

    val orientations: List<TestOrientation> = listOf(TestOrientation.PORTRAIT, TestOrientation.LANDSCAPE)

    var step: Step = Step.NOT_STARTED
        private set

    /** Orientação em teste agora. */
    val orientation: TestOrientation get() = orientations[orientationIndex]

    var rotation: Int = initialRotation
        private set

    /** `true` enquanto uma fala está em curso. */
    var speaking: Boolean = false
        private set

    /** Resultados das orientações já terminadas, na ordem. */
    val results: List<OrientationResult> get() = finished

    /** Ponto a desenhar: alvo da calibração/teste, centro no descanso; `null` fora da coleta. */
    val displayTarget: Direction?
        get() = when (step) {
            Step.CALIBRATION_PROMPT, Step.CALIBRATING -> collector?.currentTarget?.takeIf { it != Direction.UNKNOWN }
            Step.TRIAL_INTRO, Step.TRIAL, Step.TRIAL_CENTER_PROMPT -> trial?.currentTarget ?: Direction.CENTER
            else -> null
        }

    /** `true` se a coleta está valendo agora (alvo aceso); falso enquanto fala ou espera. */
    val collecting: Boolean
        get() = (step == Step.CALIBRATING && collector?.awaitingStart == false) || step == Step.TRIAL

    /** Esperando a pessoa girar o aparelho para [orientation]. */
    val waitingForOrientation: Boolean get() = step == Step.ASK_ORIENTATION || step == Step.WAIT_ORIENTATION

    /** Progresso geral 0…1 (calibração = 1/4 de cada orientação; teste = 3/4). */
    val progress: Float
        get() {
            val perOrientation = when (step) {
                Step.CALIBRATION_PROMPT, Step.CALIBRATING -> 0.25f * ((collector?.targetIndex ?: 0) / 5f)
                Step.TRIAL_INTRO, Step.TRIAL, Step.TRIAL_CENTER_PROMPT ->
                    0.25f + 0.75f * ((trial?.let { it.finishedTargets + it.discarded } ?: 0) / 20f)
                Step.ORIENTATION_DONE -> 1f
                else -> 0f
            }
            return if (step == Step.FINISHED) 1f else ((orientationIndex + perOrientation) / orientations.size).coerceIn(0f, 1f)
        }

    private val finished = ArrayList<OrientationResult>(2)
    private var orientationIndex = 0

    private var speechId = 0
    private var speechStartNanos = 0L
    private var speechDoneNanos = 0L
    private var afterSpeech: (() -> Unit)? = null

    private var settleStartNanos = NONE
    private var lastReminderNanos = NONE
    private var noFaceSinceNanos = NONE

    private var collector: DirectionCalibrationCollector? = null
    private var calibration: DirectionCalibration? = null
    private val redoCount = HashMap<Direction, Int>()
    private var calibrationRestarts = 0

    private var trial: DirectionAccuracyTrial? = null
    private var blendEstimator: CalibratedDirectionEstimator? = null
    private var irisEstimator: CalibratedDirectionEstimator? = null
    private var centerPrompts = 0
    private var lastTrialPhase = DirectionAccuracyTrial.Phase.REST
    private var lastFinishedTargets = 0

    private var pausedFrom: Step = Step.NOT_STARTED

    fun start() {
        if (step != Step.NOT_STARTED) return
        step = Step.PREPARATION
        speak(GuidedPrompt.Preparation) { askOrientation() }
    }

    /** A fala [id] terminou (concluída, falhou ou foi parada). Falas antigas são ignoradas. */
    fun onSpeechDone(id: Int) {
        if (id != speechId || !speaking) return
        speaking = false
        speechDoneNanos = clock.nowNanos()
    }

    fun onRotation(rotationDegrees: Int) {
        if (rotationDegrees == rotation) return
        rotation = rotationDegrees
        settleStartNanos = NONE
        val collectingStep = step in COLLECTION_STEPS
        if (collectingStep && !orientation.matches(rotationDegrees)) {
            output.stopSpeech()
            collector = null
            trial = null
            step = Step.WAIT_ORIENTATION
            lastReminderNanos = clock.nowNanos()
            speak(GuidedPrompt.Interrupted(orientation)) {}
        }
    }

    fun onTick() {
        poll(null)
    }

    fun onFrame(f: FaceFeatures) {
        poll(f)
        if (speaking || afterSpeech != null) return
        when (step) {
            Step.CALIBRATING -> onCalibrationFrame(f)
            Step.TRIAL -> onTrialFrame(f)
            else -> Unit
        }
    }

    /** Pausa pelo botão (ou app em segundo plano): para a fala; [resume] recomeça a etapa atual do começo. */
    fun pause() {
        if (step == Step.PAUSED || step == Step.FINISHED || step == Step.NOT_STARTED) return
        output.stopSpeech()
        speaking = false
        afterSpeech = null
        pausedFrom = step
        step = Step.PAUSED
    }

    fun resume() {
        if (step != Step.PAUSED) return
        // Girou durante a pausa: a parte em curso recomeça pela orientação (calibração nova).
        if (pausedFrom in COLLECTION_STEPS && !orientation.matches(rotation)) {
            collector = null
            trial = null
            askOrientation()
            return
        }
        when (pausedFrom) {
            Step.PREPARATION -> { step = Step.PREPARATION; speak(GuidedPrompt.Preparation) { askOrientation() } }
            Step.ASK_ORIENTATION, Step.WAIT_ORIENTATION -> askOrientation()
            Step.CALIBRATION_INTRO -> startCalibration()
            Step.CALIBRATION_PROMPT, Step.CALIBRATING -> {
                val c = collector
                if (c == null || c.state != DirectionCalibrationCollector.State.RUNNING) {
                    startCalibration()
                } else {
                    c.restartCurrentTarget()
                    step = Step.CALIBRATION_PROMPT
                    speak(GuidedPrompt.Resumed) { promptCalibrationTarget(repeat = false) }
                }
            }
            Step.TRIAL_INTRO -> startTrial()
            Step.TRIAL, Step.TRIAL_CENTER_PROMPT -> {
                val t = trial
                if (t == null) {
                    startTrial()
                } else {
                    t.restartCurrentTarget()
                    resetEstimators()
                    step = Step.TRIAL_INTRO
                    speak(GuidedPrompt.Resumed) { step = Step.TRIAL }
                }
            }
            Step.ORIENTATION_DONE -> nextOrientationOrFinish()
            else -> askOrientation()
        }
    }

    // --- fala --------------------------------------------------------------------------------------------------

    private fun speak(prompt: GuidedPrompt, then: () -> Unit) {
        speechId++
        speaking = true
        speechStartNanos = clock.nowNanos()
        afterSpeech = then
        output.say(speechId, prompt)
    }

    /** Roda a ação pendente depois da fala + intervalo; cuida da espera pela orientação. */
    private fun poll(f: FaceFeatures?) {
        val now = clock.nowNanos()
        if (speaking && now - speechStartNanos >= config.speechTimeoutMillis * MILLI) {
            speaking = false
            speechDoneNanos = now
        }
        if (!speaking) {
            val action = afterSpeech
            if (action != null && now - speechDoneNanos >= config.gapAfterSpeechMillis * MILLI) {
                afterSpeech = null
                action()
            }
        }
        if (step == Step.WAIT_ORIENTATION && !speaking && afterSpeech == null) waitOrientation(f, now)
    }

    // --- orientação --------------------------------------------------------------------------------------------

    private fun askOrientation() {
        step = Step.ASK_ORIENTATION
        speak(GuidedPrompt.AskOrientation(orientation)) {
            step = Step.WAIT_ORIENTATION
            settleStartNanos = NONE
            noFaceSinceNanos = NONE
            lastReminderNanos = NONE
        }
    }

    private fun waitOrientation(f: FaceFeatures?, now: Long) {
        if (!orientation.matches(rotation)) {
            settleStartNanos = NONE
            noFaceSinceNanos = NONE
            if (lastReminderNanos == NONE || now - lastReminderNanos >= config.reminderMillis * MILLI) {
                lastReminderNanos = now
                speak(GuidedPrompt.WrongOrientation(orientation)) {}
            }
            return
        }
        if (f == null) return // só quadros decidem se o rosto está visível
        if (!f.facePresent) {
            settleStartNanos = NONE
            if (noFaceSinceNanos == NONE) noFaceSinceNanos = now
            val warnDue = now - noFaceSinceNanos >= config.noFaceWarnMillis * MILLI &&
                (lastReminderNanos == NONE || now - lastReminderNanos >= config.reminderMillis * MILLI)
            if (warnDue) {
                lastReminderNanos = now
                speak(GuidedPrompt.NoFace) {}
            }
            return
        }
        noFaceSinceNanos = NONE
        if (settleStartNanos == NONE) settleStartNanos = now
        if (now - settleStartNanos >= config.orientationSettleMillis * MILLI) startCalibration()
    }

    // --- calibração --------------------------------------------------------------------------------------------

    private fun startCalibration() {
        collector = DirectionCalibrationCollector(DirectionCalibrationCollector.Config(pacedByCaller = true, estimator = config.estimator))
        calibration = null
        redoCount.clear()
        step = Step.CALIBRATION_INTRO
        speak(GuidedPrompt.CalibrationIntro) { promptCalibrationTarget(repeat = false) }
    }

    private fun promptCalibrationTarget(repeat: Boolean) {
        val c = collector ?: return
        step = Step.CALIBRATION_PROMPT
        speak(GuidedPrompt.LookAt(c.currentTarget, repeat)) { beginCollecting() }
    }

    private fun beginCollecting() {
        collector?.beginTarget()
        step = Step.CALIBRATING
    }

    private fun onCalibrationFrame(f: FaceFeatures) {
        val c = collector ?: return
        c.onFrame(f)
        when (c.state) {
            DirectionCalibrationCollector.State.RUNNING ->
                if (c.awaitingStart) promptCalibrationTarget(repeat = c.attempt > 1)
            DirectionCalibrationCollector.State.FAILED -> {
                calibrationRestarts++
                step = Step.CALIBRATION_INTRO
                speak(GuidedPrompt.CalibrationRestart) { startCalibration() }
            }
            DirectionCalibrationCollector.State.DONE -> onCalibrationDone(c)
        }
    }

    private fun onCalibrationDone(c: DirectionCalibrationCollector) {
        val result = c.result ?: return
        val weak = result.weakSides(config.estimator)
        val side = weak.firstOrNull { (redoCount[it] ?: 0) < config.maxRedoPerSide }
        if (side != null) {
            redoCount[side] = (redoCount[side] ?: 0) + 1
            c.redo(side)
            step = Step.CALIBRATION_PROMPT
            speak(GuidedPrompt.RedoSide(side)) { beginCollecting() }
            return
        }
        calibration = result
        startTrial()
    }

    // --- teste -------------------------------------------------------------------------------------------------

    private fun startTrial() {
        val cal = calibration ?: return startCalibration()
        trial = DirectionAccuracyTrial(seed + orientationIndex, scoreBlendshapes = cal.blendshapes != null, config = config.trial)
        blendEstimator = CalibratedDirectionEstimator(cal, SignalVariant.BLENDSHAPES, config.estimator)
        irisEstimator = CalibratedDirectionEstimator(cal, SignalVariant.IRIS_ONLY, config.estimator)
        centerPrompts = 0
        lastTrialPhase = DirectionAccuracyTrial.Phase.REST
        lastFinishedTargets = 0
        step = Step.TRIAL_INTRO
        speak(GuidedPrompt.TrialIntro) { step = Step.TRIAL }
    }

    private fun resetEstimators() {
        blendEstimator?.reset()
        irisEstimator?.reset()
    }

    private fun onTrialFrame(f: FaceFeatures) {
        val t = trial ?: return
        val blend = blendEstimator ?: return
        val iris = irisEstimator ?: return
        val b = blend.update(f).direction
        val i = iris.update(f).direction
        val primary = if (t.scoreBlendshapes) blend else iris
        val centered = config.centerPolicy.isCentered(primary.lastNormalizedHorizontal, primary.lastNormalizedVertical)
        t.onFrame(f.tsNanos, b, i, centered)
        if (t.finishedTargets > lastFinishedTargets) {
            lastFinishedTargets = t.finishedTargets
            val primaryVariant = if (t.scoreBlendshapes) SignalVariant.BLENDSHAPES else SignalVariant.IRIS_ONLY
            output.beep(if (t.lastHit(primaryVariant)) GuidedBeep.HIT else GuidedBeep.MISS)
        }
        val phase = t.phase
        if (phase == DirectionAccuracyTrial.Phase.TARGET && lastTrialPhase != DirectionAccuracyTrial.Phase.TARGET) {
            output.beep(GuidedBeep.TARGET)
        }
        lastTrialPhase = phase
        when (phase) {
            DirectionAccuracyTrial.Phase.HOLD -> {
                centerPrompts++
                step = Step.TRIAL_CENTER_PROMPT
                speak(GuidedPrompt.LookCenter) {
                    t.resumeAfterCenterPrompt()
                    lastTrialPhase = t.phase
                    step = Step.TRIAL
                }
            }
            DirectionAccuracyTrial.Phase.DONE -> finishOrientation(t)
            else -> Unit
        }
    }

    private fun finishOrientation(t: DirectionAccuracyTrial) {
        val cal = calibration ?: return
        val result = OrientationResult(
            orientation = orientation,
            rotationDegrees = rotation,
            calibration = cal,
            redoneSides = HashMap(redoCount),
            weakSides = cal.weakSides(config.estimator),
            calibrationRestarts = calibrationRestarts,
            results = t.results(),
            discarded = t.discarded,
            discardedByDirection = t.discardedByDirection,
            centerPrompts = centerPrompts,
        )
        finished += result
        trial = null
        collector = null
        calibrationRestarts = 0
        output.beep(GuidedBeep.END)
        output.orientationFinished(result)
        step = Step.ORIENTATION_DONE
        speak(GuidedPrompt.OrientationDone(orientation)) { nextOrientationOrFinish() }
    }

    private fun nextOrientationOrFinish() {
        if (orientationIndex + 1 < orientations.size) {
            orientationIndex++
            calibration = null
            askOrientation()
        } else {
            step = Step.FINISHED
            speak(GuidedPrompt.Finished) {}
        }
    }

    private companion object {
        const val NONE = Long.MIN_VALUE
        const val MILLI = 1_000_000L
        val COLLECTION_STEPS = setOf(
            Step.CALIBRATION_INTRO, Step.CALIBRATION_PROMPT, Step.CALIBRATING,
            Step.TRIAL_INTRO, Step.TRIAL, Step.TRIAL_CENTER_PROMPT,
        )
    }
}
