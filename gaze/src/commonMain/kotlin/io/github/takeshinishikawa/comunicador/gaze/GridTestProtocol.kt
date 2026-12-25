package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.port.Clock
import kotlin.random.Random

/** O que o teste da grade pede para falar (o texto é de quem fala). */
enum class GridPrompt {
    /** Posição do celular e a única regra: olhar cada ponto que acender. */
    PREPARATION,
    /** O celular precisa ficar em pé (retrato). */
    WRONG_ORIENTATION,
    NO_FACE,
    /** Faltaram amostras no ponto: de novo. */
    RETRY_POINT,
    CALIBRATION_RESTART,
    CALIBRATION_GAVE_UP,
    /** Respiro entre a calibração e o teste. */
    TRIAL_INTRO,
    /** Vários alvos seguidos sem sinal: encerra com o que houver. */
    SIGNAL_LOST,
    /** Mexer a cabeça e voltar, para provocar deriva. */
    DRIFT_MOVE,
    DRIFT_LOOK,
    /** O celular girou no meio: volte para retrato. */
    INTERRUPTED,
    FINISHED,
}

/** Saída do teste da grade. Mesmo contrato de [GuidedOutput]: ao fim de cada fala, [GridTestProtocol.onSpeechDone]. */
interface GridTestOutput {
    fun say(id: Int, prompt: GridPrompt)
    fun stopSpeech()

    /** Um ponto acendeu ([GuidedBeep.TARGET]) ou o teste acabou ([GuidedBeep.END]). Nunca acerto/erro: só no fim. */
    fun beep(beep: GuidedBeep)
}

/** Modelo avaliado: nº de pontos da calibração (5 ou 9) e variante do sinal. */
data class GridModelId(val points: Int, val variant: SignalVariant)

/** Um modelo em todas as fases, sempre sobre as **mesmas amostras** dos outros modelos. */
data class GridModelResult(
    val id: GridModelId,
    val degree: Int,
    /** Erro estimado pela própria calibração (LOO), para comparar com o medido. */
    val looErrorCm: Float,
    val trial: GridScore,
    /** Depois de mexer a cabeça, sem corrigir. `null`/vazio nos três = a parte da deriva não rodou. */
    val driftUncorrected: GridScore? = null,
    /** Corrigido com **1** fixação no centro: uma pontuação por fixação colhida (uma só diria mais da sorte que do método). */
    val driftOneFixation: List<GridScore> = emptyList(),
    /** Corrigido com a média das 3 fixações. */
    val driftThreeFixations: GridScore? = null,
)

/** Resultado do teste da grade: só agregados. */
data class GridTestResult(
    val cells: GridCells,
    /** Área medida (`null` se nem a calibração começou). */
    val screen: ScreenGeometry?,
    /** Vazio = nada medido (a calibração falhou ou o teste foi interrompido antes do 1º alvo contar). */
    val models: List<GridModelResult>,
    val calibrationRestarts: Int,
    /** Alvos sem amostras (teste e teste depois da deriva). */
    val trialSkipped: Int,
    val driftSkipped: Int,
    /** Parou antes por falta de sinal (alvos previstos da fase interrompida contam como não acerto). */
    val signalLost: Boolean,
    /**
     * Ponto sem amostras na última tentativa que falhou, só quando a calibração falhou de vez. `null` = calibrou (mesmo que
     * num recomeço, ver [calibrationRestarts]), nenhuma tentativa falhou, ou o que falhou por último foi o ajuste do modelo.
     */
    val failedPoint: GridTarget?,
    /** Pose da cabeça no teste e depois de mexer: mostra quanta deriva houve de fato. */
    val headTrial: HeadPoseSummary,
    val headDrift: HeadPoseSummary,
    val rejectedNoFace: Int,
    val rejectedEyesClosed: Int,
    val rejectedLowConfidence: Int,
    val interruptions: Int,
    val pauses: Int,
    /** Do Começar ao fim, com falas e pausas. */
    val durationMillis: Long,
)

/**
 * Teste da grade 3×4 no laboratório (TK-064), em **retrato**, guiado por voz e feito para ser **rápido**: há uma única
 * regra ("olhe cada ponto que acender"), dita uma vez; os pontos se seguem só com um bipe e a voz volta apenas quando
 * algo muda. Uma execução responde três perguntas que pediriam várias:
 *
 * - **5 × 9 pontos:** a calibração colhe 9; o modelo de 5 usa o centro e os cantos dessa mesma coleta.
 * - **Com × sem blendshapes:** as duas variantes sobre as mesmas amostras.
 * - **Deriva, 1 × 3 fixações:** depois de mexer a cabeça, os mesmos 12 alvos são pontuados sem correção, com 1 fixação
 *   no centro (cada uma das 3, em separado) e com a média das 3 (separadas por outro ponto, para serem olhares
 *   independentes).
 *
 * Etapas: preparação → espera retrato e rosto → calibração (9) → teste (24 alvos) → mexer a cabeça → 5 pontos da deriva
 * → 12 alvos → fim. Falta de amostras: na calibração refaz o ponto por voz e recomeça no máximo
 * [Config.maxCalibrationRestarts] vezes; no teste pula o alvo e, com [Config.maxConsecutiveSkips] pulados seguidos,
 * encerra; a espera por retrato e rosto também tem limite ([Config.maxWaitMillis], [Config.maxWaitAfterTrialMillis]) e
 * câmera parada pausa ([PauseReason.NO_FRAMES]) — nunca fica preso, e o teste já feito nunca se perde. Girar ou pausar
 * recomeça a fase (calibração, ou deriva se o teste já acabou), porque o celular ou a cabeça podem ter mudado de lugar.
 * Fala inaudível pausa ([PauseReason.NO_VOICE]).
 *
 * Tempo de coleta pelos `tsNanos` dos quadros; o resto por [clock]. Uma thread por vez.
 */
class GridTestProtocol(
    private val clock: Clock,
    private val output: GridTestOutput,
    seed: Long,
    initialRotation: Int,
    private val config: Config = Config(),
) {
    data class Config(
        val cells: GridCells = GridCells(),
        /** Passadas pelas 12 células no teste (2 = 24 alvos) e depois da deriva. */
        val trialRepeats: Int = 2,
        val driftRepeats: Int = 1,
        val calibration: GridCalibrationCollector.Config = GridCalibrationCollector.Config(),
        /** Alvo do teste: 0,5 s para o olho chegar + 0,8 s medidos. */
        val target: GridCalibrationCollector.Config = GridCalibrationCollector.Config(
            pointMillis = 1_300L, settleMillis = 500L, minSamples = 6, maxAttemptsPerPoint = 2, skipFailedPoints = true,
        ),
        val driftPoint: GridCalibrationCollector.Config = GridCalibrationCollector.Config(
            pointMillis = 1_200L, settleMillis = 400L, minSamples = 6,
        ),
        val maxCalibrationRestarts: Int = 1,
        val maxConsecutiveSkips: Int = 3,
        /** Tempo para mexer a cabeça e voltar. */
        val driftMoveMillis: Long = 3_000L,
        val gapAfterSpeechMillis: Long = 200L,
        /** Rosto visível, em retrato, antes de colher. */
        val readyMillis: Long = 700L,
        /** Espera até o 1º aviso (rosto ou posição) e entre avisos. */
        val waitWarnMillis: Long = 4_000L,
        val reminderMillis: Long = 8_000L,
        /** Limite da espera por retrato e rosto: antes de calibrar e com o teste já feito (encerra com o que há). */
        val maxWaitMillis: Long = 45_000L,
        val maxWaitAfterTrialMillis: Long = 20_000L,
        /** Sem nenhum quadro da câmera durante a coleta: pausa. */
        val noFramesMillis: Long = 3_000L,
        val speechTimeoutMillis: Long = 30_000L,
    ) {
        init {
            require(trialRepeats >= 1 && driftRepeats >= 1 && maxConsecutiveSkips >= 1) { "parâmetros inválidos" }
        }
    }

    enum class Step {
        NOT_STARTED, PREPARATION, WAIT_READY, CALIBRATION, TRIAL_INTRO, TRIAL, DRIFT_MOVE, DRIFT_POINTS, DRIFT_TRIAL, PAUSED, FINISHED,
    }

    enum class PauseReason { USER, NO_VOICE, NO_FRAMES }

    var step: Step = Step.NOT_STARTED
        private set
    var pauseReason: PauseReason? = null
        private set
    var speaking: Boolean = false
        private set
    var rotation: Int = initialRotation
        private set

    /** Área onde os pontos aparecem; quem desenha atualiza. Congelada em cada calibração. */
    var screen: ScreenGeometry? = null

    /** Só em [Step.FINISHED]. */
    var result: GridTestResult? = null
        private set

    /** O teste dos 24 alvos já acabou: sair agora não deve descartá-lo ([endEarly]). */
    val hasTrial: Boolean get() = trial != null

    /** Quadros estão sendo colhidos agora. */
    val collecting: Boolean get() = step in COLLECTION_STEPS && !speaking && afterSpeech == null

    /** Ponto na tela: o alvo atual, ou o centro enquanto espera (o olho já fica lá). */
    val displayTarget: GridTarget? get() = when (step) {
        Step.CALIBRATION, Step.TRIAL, Step.DRIFT_POINTS, Step.DRIFT_TRIAL -> collector?.currentTarget
        Step.PREPARATION, Step.WAIT_READY, Step.TRIAL_INTRO -> CENTER
        else -> null
    }

    /** Em retrato e com a tela já redesenhada em pé. */
    val portrait: Boolean get() = rotation == 0 && (screen?.let { it.heightPx > it.widthPx } ?: false)

    /** Fração dos pontos já colhidos (0…1). */
    val progress: Float get() {
        if (step == Step.FINISHED) return 1f
        val done = (calibrations?.let { CALIBRATION_TARGETS.size } ?: 0) + (trial?.let { trialCells.size } ?: 0) +
            (if (driftModels != null) DRIFT_TARGETS.size else 0) + (collector?.pointIndex ?: 0)
        return done.toFloat() / (CALIBRATION_TARGETS.size + trialCells.size + DRIFT_TARGETS.size + driftCells.size)
    }

    private val trialCells: List<Int>
    private val driftCells: List<Int>

    init {
        val random = Random(seed)
        trialCells = config.cells.shuffled(config.trialRepeats, random)
        driftCells = config.cells.shuffled(config.driftRepeats, random)
    }

    private class Phase(val samples: List<GridPointSample>, val skipped: Int, val framesInCell: FloatArray)
    private class DriftModels(val one: List<List<CalibrationModel?>>, val three: List<CalibrationModel?>)

    private var collector: GridCalibrationCollector? = null
    private var partScreen: ScreenGeometry? = null
    private var calibrations: List<GridCalibration>? = null
    private var models: List<Pair<GridModelId, CalibrationModel>> = emptyList()
    private var frames = FrameTally(0)
    private var trial: Phase? = null
    private var driftModels: DriftModels? = null
    private var drift: Phase? = null
    private var signalLost = false
    private var failedPoint: GridTarget? = null

    /** A pessoa já ouviu o pedido e teve tempo de mexer a cabeça (senão não há deriva para medir). */
    private var moved = false

    private var restarts = 0
    private var interruptions = 0
    private var pauses = 0
    private var rejectedNoFace = 0
    private var rejectedEyesClosed = 0
    private var rejectedLowConfidence = 0
    private var poseTrial = PoseSeries()
    private var poseDrift = PoseSeries()

    private var speechId = 0
    private var speechStartNanos = 0L
    private var speechDoneNanos = 0L
    private var afterSpeech: (() -> Unit)? = null
    private var startedNanos = 0L
    private var pausedFrom = Step.NOT_STARTED
    private var moveStartNanos = NONE
    private var readySinceNanos = NONE
    private var waitSinceNanos = NONE
    private var lastFrameNanos = NONE
    private var lastReminderNanos = NONE

    fun start() {
        if (step != Step.NOT_STARTED) return
        startedNanos = clock.nowNanos()
        prepare()
    }

    /** Ver [GuidedOrientationProtocol.onSpeechDone]. */
    fun onSpeechDone(id: Int, audible: Boolean = true) {
        if (id != speechId || !speaking) return
        speaking = false
        speechDoneNanos = clock.nowNanos()
        if (!audible) pauseWith(PauseReason.NO_VOICE) // sem efeito depois do fim
    }

    /** Girou. Fora de retrato, no meio de uma fase, ela recomeça quando voltar. */
    fun onRotation(rotationDegrees: Int) {
        if (rotationDegrees == rotation) return
        rotation = rotationDegrees
        readySinceNanos = NONE
        if (step == Step.NOT_STARTED || step == Step.PREPARATION || step == Step.WAIT_READY || step == Step.PAUSED || step == Step.FINISHED) return
        interruptions++
        dropCollector()
        output.stopSpeech()
        step = Step.WAIT_READY
        lastReminderNanos = clock.nowNanos()
        speak(GridPrompt.INTERRUPTED) { waitReady() }
    }

    fun onTick() = poll(null)

    fun onFrame(f: FaceFeatures) {
        lastFrameNanos = clock.nowNanos()
        poll(f)
        if (!collecting) return
        val c = collector ?: return
        when (step) {
            Step.TRIAL -> poseTrial.add(f)
            Step.DRIFT_TRIAL -> poseDrift.add(f)
            else -> Unit
        }
        val point = c.pointIndex
        val attempt = c.attempt
        val target = c.currentTarget
        c.onFrame(f)
        if (c.lastFrameAccepted && target != null && step == Step.TRIAL) {
            frames.add(models, f, config.cells, config.cells.cellAt(target.xFrac, target.yFrac))
        }
        if (c.state == GridCalibrationCollector.State.RUNNING && c.pointIndex == point && c.attempt == attempt) return
        // O alvo acabou: colhido, para refazer ou pulado.
        frames.close(commit = c.collected.lastOrNull()?.target === target)
        when (c.state) {
            GridCalibrationCollector.State.FAILED -> onPointsFailed(target)
            GridCalibrationCollector.State.DONE -> onPointsDone(c)
            GridCalibrationCollector.State.RUNNING -> when {
                c.consecutiveSkips >= config.maxConsecutiveSkips -> onSignalLost(c)
                c.attempt > 1 && (step == Step.CALIBRATION || step == Step.DRIFT_POINTS) ->
                    speak(GridPrompt.RETRY_POINT) { output.beep(GuidedBeep.TARGET) }
                else -> output.beep(GuidedBeep.TARGET)
            }
        }
    }

    /** Toque na tela, app em segundo plano ou falha da câmera ([PauseReason.NO_FRAMES]). */
    fun pause(reason: PauseReason = PauseReason.USER) = pauseWith(reason)

    fun resume() {
        if (step != Step.PAUSED) return
        pauseReason = null
        if (pausedFrom == Step.PREPARATION) prepare() else waitReady()
    }

    /** Encerra na pausa com o teste já feito ([hasTrial]), sem a parte da deriva. */
    fun endEarly() {
        if (step == Step.PAUSED && hasTrial) finish(GridPrompt.FINISHED)
    }

    private fun pauseWith(reason: PauseReason) {
        if (step == Step.PAUSED || step == Step.FINISHED || step == Step.NOT_STARTED) return
        output.stopSpeech()
        speaking = false
        afterSpeech = null
        dropCollector()
        pauses++
        pauseReason = reason
        pausedFrom = step
        step = Step.PAUSED
    }

    // --- fala e espera -----------------------------------------------------------------------------------------

    private fun speak(prompt: GridPrompt, then: () -> Unit) {
        speechId++
        speaking = true
        speechStartNanos = clock.nowNanos()
        afterSpeech = then
        output.say(speechId, prompt)
    }

    private fun poll(f: FaceFeatures?) {
        val now = clock.nowNanos()
        if (speaking && now - speechStartNanos >= config.speechTimeoutMillis * MILLI) {
            speaking = false
            speechDoneNanos = now
        }
        val action = afterSpeech
        if (!speaking && action != null && now - speechDoneNanos >= config.gapAfterSpeechMillis * MILLI) {
            afterSpeech = null
            action()
        }
        if (speaking || afterSpeech != null) return
        when (step) {
            Step.WAIT_READY -> checkReady(f, now)
            Step.CALIBRATION, Step.TRIAL, Step.DRIFT_POINTS, Step.DRIFT_TRIAL ->
                if (now - lastFrameNanos >= config.noFramesMillis * MILLI) pauseWith(PauseReason.NO_FRAMES)
            Step.DRIFT_MOVE -> if (moveStartNanos != NONE && now - moveStartNanos >= config.driftMoveMillis * MILLI) {
                moveStartNanos = NONE
                moved = true
                speak(GridPrompt.DRIFT_LOOK) { waitReady() }
            }
            else -> Unit
        }
    }

    private fun prepare() {
        step = Step.PREPARATION
        speak(GridPrompt.PREPARATION) { waitReady() }
    }

    /** Espera retrato e rosto; depois segue para a calibração ou, com o teste já feito, para a deriva. */
    private fun waitReady() {
        step = Step.WAIT_READY
        readySinceNanos = NONE
        waitSinceNanos = clock.nowNanos()
    }

    private fun checkReady(f: FaceFeatures?, now: Long) {
        // Só quadros dizem se há rosto; sem quadro, vale o que se sabia.
        if (!portrait || (f != null && !f.facePresent)) {
            readySinceNanos = NONE
        } else if (f != null) {
            if (readySinceNanos == NONE) readySinceNanos = now
            if (now - readySinceNanos >= config.readyMillis * MILLI) {
                when {
                    trial == null -> startCalibration()
                    !moved -> askDriftMove()
                    else -> startDriftPoints()
                }
                return
            }
        }
        // Avisos e limite contam desde o começo da espera: rosto que pisca no quadro não zera nada.
        val waited = now - waitSinceNanos
        val limit = if (trial == null) config.maxWaitMillis else config.maxWaitAfterTrialMillis
        if (waited >= limit * MILLI) {
            if (models.isEmpty()) finish(GridPrompt.CALIBRATION_GAVE_UP) else onSignalLost(null)
            return
        }
        // Celular visivelmente deitado: avisa já; o resto (rosto, tela ainda larga) espera um pouco antes.
        val warnDue = rotation != 0 || waited >= config.waitWarnMillis * MILLI
        val reminderDue = lastReminderNanos == NONE || now - lastReminderNanos >= config.reminderMillis * MILLI
        if (warnDue && reminderDue) remind(if (portrait) GridPrompt.NO_FACE else GridPrompt.WRONG_ORIENTATION, now)
    }

    private fun remind(prompt: GridPrompt, now: Long) {
        lastReminderNanos = now
        speak(prompt) {}
    }

    // --- fases -------------------------------------------------------------------------------------------------

    private fun startCalibration() {
        partScreen = screen
        calibrations = null
        models = emptyList()
        begin(Step.CALIBRATION, GridCalibrationCollector(CALIBRATION_TARGETS, config.calibration))
    }

    private fun startTrial() {
        poseTrial = PoseSeries()
        begin(Step.TRIAL, targetCollector(trialCells))
    }

    private fun startDriftPoints() {
        driftModels = null
        poseDrift = PoseSeries()
        begin(Step.DRIFT_POINTS, withNeutral(DRIFT_TARGETS, config.driftPoint))
    }

    private fun askDriftMove() {
        step = Step.DRIFT_MOVE
        moveStartNanos = NONE
        speak(GridPrompt.DRIFT_MOVE) { moveStartNanos = clock.nowNanos() }
    }

    private fun begin(next: Step, c: GridCalibrationCollector) {
        collector = c
        frames = FrameTally(models.size)
        step = next
        output.beep(GuidedBeep.TARGET)
    }

    private fun targetCollector(cells: List<Int>) = withNeutral(cells.map(config.cells::target), config.target)

    /** Coleta com o neutro de olho aberto da calibração. */
    private fun withNeutral(targets: List<GridTarget>, c: GridCalibrationCollector.Config): GridCalibrationCollector {
        val cal = calibrations?.first()
        return GridCalibrationCollector(targets, c, cal?.neutralOpenness ?: Float.NaN, cal?.neutralBlink ?: Float.NaN)
    }

    private fun onPointsDone(c: GridCalibrationCollector) {
        when (step) {
            Step.CALIBRATION -> onCalibrated(c)
            Step.TRIAL -> {
                trial = closePhase(c)
                askDriftMove()
            }
            Step.DRIFT_POINTS -> {
                val centers = c.collected.filter { it.target.isCenter }
                dropCollector()
                driftModels = DriftModels(
                    one = models.map { (_, m) -> centers.map { DriftCorrection.correct(m, it) } },
                    three = models.map { (_, m) -> DriftCorrection.correct(m, centers) },
                )
                // Direto para os alvos: a regra é a mesma, não há o que falar.
                begin(Step.DRIFT_TRIAL, targetCollector(driftCells))
            }
            Step.DRIFT_TRIAL -> {
                drift = closePhase(c)
                finish(GridPrompt.FINISHED)
            }
            else -> Unit
        }
    }

    private fun onCalibrated(c: GridCalibrationCollector) {
        val samples = c.collected
        val s = partScreen ?: return
        val five = GridRegression.fitBoth(samples.filter { it.target in FIVE_POINTS }, s, neutralOpenness = c.neutralOpenness, neutralBlink = c.neutralBlink)
        val nine = GridRegression.fitBoth(samples, s, neutralOpenness = c.neutralOpenness, neutralBlink = c.neutralBlink)
        dropCollector()
        if (five == null || nine == null) return calibrationFailed(null)
        failedPoint = null // o recomeço deu certo
        calibrations = listOf(five, nine)
        models = listOf(5 to five, 9 to nine).flatMap { (n, cal) ->
            SignalVariant.entries.mapNotNull { v -> cal.forVariant(v)?.let { GridModelId(n, v) to it } }
        }
        step = Step.TRIAL_INTRO
        speak(GridPrompt.TRIAL_INTRO) { startTrial() }
    }

    private fun onPointsFailed(target: GridTarget?) {
        if (step == Step.CALIBRATION) {
            dropCollector()
            calibrationFailed(target)
        } else {
            onSignalLost(null)
        }
    }

    private fun calibrationFailed(point: GridTarget?) {
        failedPoint = point
        if (restarts >= config.maxCalibrationRestarts) return finish(GridPrompt.CALIBRATION_GAVE_UP)
        restarts++
        // Volta pela espera: se o rosto saiu do quadro, avisa em vez de gastar outra calibração às cegas.
        step = Step.WAIT_READY
        waitSinceNanos = clock.nowNanos()
        speak(GridPrompt.CALIBRATION_RESTART) { waitReady() }
    }

    /** Encerra com o que houver: melhor um resultado parcial agora que minutos olhando pontos que não medem nada. */
    private fun onSignalLost(c: GridCalibrationCollector?) {
        signalLost = true
        when (step) {
            Step.TRIAL -> trial = c?.let(::closePhase)
            Step.DRIFT_TRIAL -> drift = c?.let(::closePhase)
            else -> Unit
        }
        finish(GridPrompt.SIGNAL_LOST)
    }

    private fun closePhase(c: GridCalibrationCollector): Phase {
        val p = Phase(c.collected.toList(), c.skipped.size, frames.fractions())
        dropCollector()
        return p
    }

    private fun dropCollector() {
        collector?.let {
            rejectedNoFace += it.rejectedNoFace
            rejectedEyesClosed += it.rejectedEyesClosed
            rejectedLowConfidence += it.rejectedLowConfidence
        }
        collector = null
    }

    private fun finish(prompt: GridPrompt) {
        dropCollector()
        result = GridTestResult(
            cells = config.cells,
            screen = partScreen,
            // Sem nenhum alvo do teste (interrompido depois de calibrar) não há o que pontuar: 0/24 pareceria erro do modelo.
            models = if (trial == null) emptyList() else models.mapIndexed(::score),
            calibrationRestarts = restarts,
            trialSkipped = trial?.skipped ?: 0,
            driftSkipped = drift?.skipped ?: 0,
            signalLost = signalLost,
            failedPoint = failedPoint,
            headTrial = poseTrial.summary(),
            headDrift = poseDrift.summary(),
            rejectedNoFace = rejectedNoFace,
            rejectedEyesClosed = rejectedEyesClosed,
            rejectedLowConfidence = rejectedLowConfidence,
            interruptions = interruptions,
            pauses = pauses,
            durationMillis = (clock.nowNanos() - startedNanos) / MILLI,
        )
        step = Step.FINISHED
        output.beep(GuidedBeep.END)
        speak(prompt) {}
    }

    private fun score(i: Int, entry: Pair<GridModelId, CalibrationModel>): GridModelResult {
        val (id, model) = entry
        fun scoreOf(m: CalibrationModel?, p: Phase?, cells: List<Int>, fraction: Float = Float.NaN): GridScore? =
            if (m == null || p == null) null else GridScore.of(m, p.samples, cells, config.cells, fraction)
        val d = driftModels
        return GridModelResult(
            id = id,
            degree = model.degree,
            looErrorCm = model.looMeanErrorCm,
            trial = GridScore.of(model, trial?.samples.orEmpty(), trialCells, config.cells, trial?.framesInCell?.get(i) ?: Float.NaN),
            driftUncorrected = scoreOf(model, drift, driftCells),
            driftOneFixation = d?.one?.get(i).orEmpty().mapNotNull { scoreOf(it, drift, driftCells) },
            driftThreeFixations = scoreOf(d?.three?.get(i), drift, driftCells),
        )
    }

    /** Quadros na célula certa por modelo, no teste; os de um alvo só contam se ele foi colhido ([close]). */
    private class FrameTally(private val n: Int) {
        private val pendingIn = IntArray(n)
        private val totalIn = IntArray(n)
        private var pending = 0
        private var total = 0

        fun add(models: List<Pair<GridModelId, CalibrationModel>>, f: FaceFeatures, cells: GridCells, cell: Int) {
            pending++
            for (i in 0 until n) {
                val m = models[i].second
                val p = m.predict(f) ?: continue
                if (cells.cellAt(p.xCm / m.screen.widthCm, p.yCm / m.screen.heightCm) == cell) pendingIn[i]++
            }
        }

        fun close(commit: Boolean) {
            if (commit) {
                total += pending
                for (i in 0 until n) totalIn[i] += pendingIn[i]
            }
            pending = 0
            pendingIn.fill(0)
        }

        fun fractions(): FloatArray = FloatArray(n) { if (total == 0) Float.NaN else totalIn[it].toFloat() / total }
    }

    private class PoseSeries {
        private val z = FloatSeries()
        private val yaw = FloatSeries()
        private val pitch = FloatSeries()

        fun add(f: FaceFeatures) {
            if (!f.facePresent) return
            z.add(f.headZ)
            yaw.add(f.headYaw)
            pitch.add(f.headPitch)
        }

        fun summary() = HeadPoseSummary(z.median(), yaw.median(), pitch.median(), z.size)
    }

    companion object {
        private const val MILLI = 1_000_000L
        private const val NONE = Long.MIN_VALUE
        private val CENTER = GridTarget(0.5f, 0.5f)
        private val FIVE_POINTS = GridLayouts.fivePoints().toSet()
        private val CALIBRATION_TARGETS = GridLayouts.ninePoints()

        /** Três fixações no centro, separadas por outros pontos: olhares independentes. */
        private val DRIFT_TARGETS = listOf(CENTER, GridTarget(0.2f, 0.25f), CENTER, GridTarget(0.8f, 0.75f), CENTER)
        private val COLLECTION_STEPS = setOf(Step.CALIBRATION, Step.TRIAL, Step.DRIFT_POINTS, Step.DRIFT_TRIAL)
    }
}
