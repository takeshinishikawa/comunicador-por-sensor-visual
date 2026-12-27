package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.port.Clock
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.roundToInt
import kotlin.random.Random

/** O que o teste do olhar fala, com o [text] (PT-BR, curto): quem testa está sozinho e não lê a tela. */
enum class LookPrompt(val text: String) {
    PREPARATION(
        "Teste do olhar. Celular em pé, no suporte, a uns quarenta centímetros. Cabeça parada. " +
            "A cada bipe acende um ponto: olhe para ele até o próximo.",
    ),
    WRONG_ORIENTATION("Deixe o celular em pé."),
    NO_FACE("Não vejo seu rosto. Ajuste o celular."),
    RETRY_POINT("Não vi seus olhos. De novo."),
    CALIBRATION_RESTART("Não deu certo. Vamos recomeçar."),
    CALIBRATION_GAVE_UP("Não consegui calibrar. Confira a luz e se o rosto aparece inteiro."),
    STILL_INTRO("Pisque à vontade. Agora siga os pontos."),
    HAND(
        "Agora use a mão. Segure o celular pelas laterais e tire do suporte. Depois do bipe, olhe sempre o ponto do meio e " +
            "deslize o celular devagar: para um lado e para o outro, depois para cima e para baixo. Sem girar e sem inclinar.",
    ),

    /** O pedido inteiro já foi ouvido e a etapa recomeçou (giro ou pausa). */
    HAND_AGAIN("De novo, com o celular na mão. Depois do bipe, olhe o ponto do meio e deslize o celular devagar, sem girar."),
    HAND_MORE("Mais um pouco, com movimentos maiores. Não gire o celular."),
    HAND_UNSEEN("Não vi bem seus olhos. Continue mais um pouco, olhando o ponto do meio."),
    RETURN("Pronto. Ponha o celular de volta no suporte, meio palmo mais para o lado, e solte. Depois siga os pontos."),
    ARROWS(
        "Agora as direções. Quando a seta acender, olhe para fora do celular, para onde ela aponta, até o próximo bipe. " +
            "Quando for o ponto do meio, olhe para ele.",
    ),

    /** Vários alvos seguidos sem sinal: encerra com o que houver. */
    SIGNAL_LOST("Perdi seus olhos várias vezes. Encerrei o teste."),
    INTERRUPTED("O celular girou. Volte para em pé."),
    FINISHED("Pronto. Pode fotografar os resultados."),
}

/** Giro da seta que aponta para esta direção, em graus no sentido horário a partir de "para cima". */
val EightWay.clockwiseDegrees: Float get() = (atan2(dx.toDouble(), dy.toDouble()) * 180 / PI).roundToInt().toFloat()

/** Saída do teste do olhar. Mesmo contrato de [GuidedOutput]: ao fim de cada fala, [LookTestProtocol.onSpeechDone]. */
interface LookTestOutput {
    fun say(id: Int, prompt: LookPrompt)
    fun stopSpeech()

    /** Um alvo acendeu ou a etapa da mão começou ([GuidedBeep.TARGET]), ou o teste acabou ([GuidedBeep.END]). Nunca acerto/erro. */
    fun beep(beep: GuidedBeep)
}

/** Resultado do teste do olhar: só agregados. */
data class LookTestResult(
    /** Área medida (`null` se nem a calibração começou). */
    val screen: ScreenGeometry?,
    /** `null` = nada medido (a calibração falhou ou o teste acabou antes dos alvos parados). */
    val look: LookResult?,
    /** Só desta execução ([EightWayRuns] soma); `null` = etapa não feita. */
    val eightWay: EightWayScore?,
    val calibrationRestarts: Int,
    /** Alvos sem amostras em cada etapa. */
    val stillSkipped: Int,
    val movedSkipped: Int,
    val arrowsSkipped: Int,
    /** Parou antes por falta de sinal. */
    val signalLost: Boolean,
    /** A pessoa saiu na pausa. */
    val endedEarly: Boolean,
    /**
     * Ponto sem amostras na última tentativa que falhou, só quando a calibração falhou de vez. `null` = calibrou (mesmo que
     * num recomeço), nenhuma tentativa falhou, ou o que falhou por último foi o ajuste do modelo.
     */
    val failedPoint: GridTarget?,
    /** `false` = a espera pelo celular ao lado e parado chegou ao limite (medido como estava); `null` = etapa não começou. */
    val movedSettled: Boolean?,
    val rejectedNoFace: Int,
    val rejectedEyesClosed: Int,
    val rejectedLowConfidence: Int,
    val interruptions: Int,
    val pauses: Int,
    /** Do Começar ao fim, com falas e pausas. */
    val durationMillis: Long,
)

/**
 * Teste do olhar no laboratório (TK-228), em **retrato**, guiado por voz, para quem testa **sozinho**. Colhe as amostras de
 * [LookTrial] e [EightWayTrial]; a conta é feita uma vez, no fim.
 *
 * Etapas: 9 pontos → 24 alvos parados → **celular na mão** ([HeadMotion]) → devolver ao suporte meio palmo ao lado e assentar
 * ([MovementWatcher]) → 12 alvos → 3 rodadas de centro + 8 setas → fim. Um bipe por alvo; voz só quando algo muda.
 *
 * - **Celular na mão:** acaba com [HeadMotion.hasEnough], que aqui inclui ≥ [Config.handMillis] aceitos. Sem isso, pede mais **uma** vez
 *   (valem as duas tentativas juntas, ou a 2ª sozinha) e segue; [Config.handMaxMillis] limita cada tentativa mesmo sem rosto. Sem
 *   o bastante, a mudança 1 fica não medida.
 * - **Toque** ([onTouch]) não pausa com a mão no celular (etapas da mão e da devolução, e a espera por elas); [pause] pausa sempre.
 * - **Pausa e giro** não perdem etapa pronta e nunca misturam posições ([restartStage]): nos 9 pontos ou nos 24 alvos, volta aos 9
 *   pontos; com o celular na mão, refaz só essa etapa, sem os quadros anteriores; na devolução, pede de novo; nos 12 alvos, espera
 *   assentar e refaz os 12; nas setas, refaz as setas. Girar o celular na mão é provável: depois de [Config.maxHandTurns] giros a
 *   etapa é deixada (mudança 1 não medida) em vez de repetir sem fim.
 * - **Nunca fica preso:** toda fala e toda espera têm limite; câmera parada na coleta pausa ([PauseReason.NO_FRAMES]); fala
 *   inaudível pausa ([PauseReason.NO_VOICE]). Falta de amostras: na calibração refaz o ponto por voz e recomeça no máximo
 *   [Config.maxCalibrationRestarts] vezes; nos alvos, pula e, com [Config.maxConsecutiveSkips] seguidos, encerra com o que houver.
 *
 * Tempo de coleta pelos `tsNanos` dos quadros; o resto por [clock]. Uma thread por vez.
 */
class LookTestProtocol(
    private val clock: Clock,
    private val output: LookTestOutput,
    seed: Long,
    initialRotation: Int,
    private val config: Config = Config(),
) {
    data class Config(
        val calibration: GridCalibrationCollector.Config = GridCalibrationCollector.Config(),
        /** Alvo e seta: 0,5 s para o olho chegar + 0,8 s medidos. */
        val target: GridCalibrationCollector.Config = GridCalibrationCollector.Config(
            pointMillis = 1_300L, settleMillis = 500L, minSamples = 6, maxAttemptsPerPoint = 2, skipFailedPoints = true,
        ),
        val maxCalibrationRestarts: Int = 1,
        val maxConsecutiveSkips: Int = 3,
        /** Da fala ao bipe: tirar o celular do suporte. */
        val grabMillis: Long = 3_000L,
        /** Tempo **aceito** com o celular na mão, por tentativa. */
        val handMillis: Long = 8_000L,
        /** Limite de relógio de cada tentativa, com ou sem rosto. */
        val handMaxMillis: Long = 12_000L,
        val maxHandTurns: Int = 2,
        /** Celular parado, já ao lado, antes dos 12 alvos; e o limite dessa espera (sem rosto, avisa e espera mais uma vez). */
        val settleMillis: Long = 1_500L,
        /** Mínimo depois do pedido de devolver: um celular parado na mão, já ao lado, pareceria no suporte. */
        val minReturnMillis: Long = 3_500L,
        val maxSettleMillis: Long = 10_000L,
        val gapAfterSpeechMillis: Long = 200L,
        /** Rosto visível, em retrato, antes de colher. */
        val readyMillis: Long = 700L,
        /** Espera até o 1º aviso (rosto ou posição) e entre avisos. */
        val waitWarnMillis: Long = 4_000L,
        val reminderMillis: Long = 8_000L,
        /** Limite da espera por retrato e rosto: antes dos alvos parados prontos e depois (encerra com o que há). */
        val maxWaitMillis: Long = 45_000L,
        val maxWaitAfterStillMillis: Long = 20_000L,
        /** Sem nenhum quadro da câmera durante a coleta: pausa. */
        val noFramesMillis: Long = 3_000L,
        val speechTimeoutMillis: Long = 30_000L,
    ) {
        init {
            require(maxConsecutiveSkips >= 1 && maxHandTurns >= 0) { "parâmetros inválidos" }
            require(handMillis in 1..handMaxMillis && settleMillis in 1..maxSettleMillis && minReturnMillis in 0..maxSettleMillis) { "tempos inválidos" }
        }
    }

    enum class Step {
        NOT_STARTED, PREPARATION, WAIT_READY, CALIBRATION, STILL_INTRO, STILL,
        /** Pedido e tempo de pegar o celular. */
        HAND_ASK, HAND,
        /** Pedido de devolver e espera assentar. */
        RETURN, MOVED, ARROWS_INTRO, ARROWS, PAUSED, FINISHED,
    }

    enum class PauseReason { USER, NO_VOICE, NO_FRAMES }

    /** De onde se retoma. */
    enum class Stage { CALIBRATION, HAND, RETURN, MOVED, ARROWS }

    var step: Step = Step.NOT_STARTED
        private set
    var pauseReason: PauseReason? = null
        private set
    var speaking: Boolean = false
        private set
    var rotation: Int = initialRotation
        private set

    /** Área onde os alvos aparecem; quem desenha atualiza. Congelada em cada calibração. */
    var screen: ScreenGeometry? = null

    /** Só em [Step.FINISHED]. */
    var result: LookTestResult? = null
        private set

    /** Os 24 alvos parados já acabaram: sair agora não deve descartá-los ([endEarly]). */
    val hasStill: Boolean get() = still != null

    /** Quadros estão sendo colhidos agora. */
    val collecting: Boolean get() = step in COLLECTION_STEPS && !speaking && afterSpeech == null

    /** A etapa que uma pausa ou um giro faz recomeçar agora. */
    val restartStage: Stage get() = when {
        still == null -> Stage.CALIBRATION
        !handDone -> Stage.HAND
        !returned -> Stage.RETURN
        moved == null -> Stage.MOVED
        else -> Stage.ARROWS
    }

    /** Ponto na tela: o alvo atual, ou o centro enquanto espera (o olho já fica lá). Nas setas, ver [displayArrow]. */
    val displayTarget: GridTarget? get() = when (step) {
        Step.CALIBRATION, Step.STILL, Step.MOVED, Step.ARROWS -> collector?.currentTarget
        Step.NOT_STARTED, Step.PAUSED, Step.FINISHED -> null
        else -> CENTER
    }

    /** Direção da seta em [displayTarget]; `null` = o alvo é um ponto. */
    val displayArrow: EightWay? get() =
        if (step == Step.ARROWS) collector?.let { arrowOrder.getOrNull(it.pointIndex) }?.takeIf { it != EightWay.CENTER } else null

    /** Em retrato e com a tela já redesenhada em pé. */
    val portrait: Boolean get() = rotation == 0 && (screen?.let { it.heightPx > it.widthPx } ?: false)

    /** Fração do teste já feita (0…1); só muda de um alvo para o outro. */
    val progress: Float get() {
        if (step == Step.FINISHED) return 1f
        val done = (if (calibration != null) CALIBRATION_TARGETS.size else 0) + (if (still != null) stillTargets.size else 0) +
            (if (handDone) HAND_WEIGHT else 0) + (if (moved != null) movedTargets.size else 0) + (collector?.pointIndex ?: 0)
        return done.toFloat() / (CALIBRATION_TARGETS.size + stillTargets.size + HAND_WEIGHT + movedTargets.size + arrowOrder.size)
    }

    private val stillTargets: List<GridTarget>
    private val movedTargets: List<GridTarget>
    private val arrowOrder: List<EightWay>

    init {
        val random = Random(seed)
        stillTargets = stillOrder(random)
        movedTargets = CELLS.shuffled(1, random).map(CELLS::target)
        arrowOrder = arrowOrder(random)
    }

    private class Phase(val samples: List<GridPointSample>, val skipped: Int)

    /** Coleta em curso; pública só para a ferramenta de replay contar os quadros recusados por motivo. Ninguém de fora lhe entrega quadros. */
    var collector: GridCalibrationCollector? = null
        private set
    private var partScreen: ScreenGeometry? = null
    private var calibration: List<GridPointSample>? = null
    private var neutralOpenness = Float.NaN
    private var neutralBlink = Float.NaN
    private var still: Phase? = null
    private var motion: HeadMotion? = null
    private var handDone = false
    private var returned = false
    private var moved: Phase? = null
    private var movedSettled: Boolean? = null
    private var eightWay: EightWayScore? = null
    private var arrowsSkipped = 0
    private var signalLost = false
    private var endedEarly = false
    private var failedPoint: GridTarget? = null

    private var handExplained = false
    private var handTurns = 0
    private var handAttempt = 0

    /** Só os quadros da tentativa atual; [motion] tem os de todas. Pública pelo mesmo motivo de [collector]. */
    var attemptMotion: HeadMotion? = null
        private set
    private var handSinceNanos = NONE
    private var grabSinceNanos = NONE
    private var watcher: MovementWatcher? = null
    private var settleSinceNanos = NONE
    private var settleWarned = false

    /** O toque em curso começou com a mão no celular; `null` = nenhum toque começado. */
    private var touchWhileHandling: Boolean? = null

    private var restarts = 0
    private var interruptions = 0
    private var pauses = 0
    private var rejectedNoFace = 0
    private var rejectedEyesClosed = 0
    private var rejectedLowConfidence = 0

    private var speechId = 0
    private var speechStartNanos = 0L
    private var speechDoneNanos = 0L
    private var afterSpeech: (() -> Unit)? = null
    private var startedNanos = 0L
    private var pausedFrom = Step.NOT_STARTED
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

    /** Girou no meio de uma etapa: ela recomeça quando voltar a retrato. */
    fun onRotation(rotationDegrees: Int) {
        if (rotationDegrees == rotation) return
        rotation = rotationDegrees
        readySinceNanos = NONE
        if (step == Step.NOT_STARTED || step == Step.PREPARATION || step == Step.WAIT_READY || step == Step.PAUSED || step == Step.FINISHED) return
        interruptions++
        dropUnfinished()
        if (restartStage == Stage.HAND && ++handTurns > config.maxHandTurns) handDone = true
        output.stopSpeech()
        step = Step.WAIT_READY
        lastReminderNanos = clock.nowNanos()
        speak(LookPrompt.INTERRUPTED) { waitReady() }
    }

    fun onTick() = poll(null)

    fun onFrame(f: FaceFeatures) {
        val now = clock.nowNanos()
        lastFrameNanos = now
        poll(f)
        val w = watcher
        when {
            step == Step.RETURN && !speaking && afterSpeech == null && w != null -> {
                val settled = w.update(f, now) // sempre, para não perder o que se moveu antes do mínimo
                if (settled && now - settleSinceNanos >= config.minReturnMillis * MILLI) startMoved(settled = true)
            }
            !collecting -> Unit
            step == Step.HAND -> onHandFrame(f)
            else -> onPointFrame(f)
        }
    }

    /** O dedo encostou na tela. O toque vale pela etapa em que começou: ver [onTouch]. */
    fun onTouchDown() {
        touchWhileHandling = handling
    }

    /** Toque completo (dedo solto): pausa, menos se ele começou com a mão no celular (segurar encosta na tela). */
    fun onTouch() {
        val ignored = touchWhileHandling ?: handling
        touchWhileHandling = null
        if (!ignored) pause()
    }

    private val handling: Boolean get() = step == Step.HAND_ASK || step == Step.HAND || step == Step.RETURN ||
        (step == Step.WAIT_READY && (restartStage == Stage.HAND || restartStage == Stage.RETURN))

    /** Voltar do sistema, app em segundo plano ou falha da câmera ([PauseReason.NO_FRAMES]). */
    fun pause(reason: PauseReason = PauseReason.USER) = pauseWith(reason)

    fun resume() {
        if (step != Step.PAUSED) return
        pauseReason = null
        if (pausedFrom == Step.PREPARATION) prepare() else waitReady()
    }

    /** Encerra na pausa com os alvos parados prontos ([hasStill]); o resto fica não medido. */
    fun endEarly() {
        if (step != Step.PAUSED || !hasStill) return
        endedEarly = true
        finish(LookPrompt.FINISHED)
    }

    private fun pauseWith(reason: PauseReason) {
        if (step == Step.PAUSED || step == Step.FINISHED || step == Step.NOT_STARTED) return
        output.stopSpeech()
        speaking = false
        afterSpeech = null
        dropUnfinished()
        pauses++
        pauseReason = reason
        pausedFrom = step
        step = Step.PAUSED
    }

    /** O que uma etapa interrompida já colheu não vale: a posição pode ter mudado. */
    private fun dropUnfinished() {
        dropCollector()
        watcher = null
        attemptMotion = null
        if (!handDone) motion = null
    }

    // --- fala e espera -----------------------------------------------------------------------------------------

    private fun speak(prompt: LookPrompt, then: () -> Unit) {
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
            Step.HAND_ASK -> if (grabSinceNanos != NONE && now - grabSinceNanos >= config.grabMillis * MILLI) startHandAttempt()
            Step.CALIBRATION, Step.STILL, Step.HAND, Step.RETURN, Step.MOVED, Step.ARROWS -> when {
                now - lastFrameNanos >= config.noFramesMillis * MILLI -> pauseWith(PauseReason.NO_FRAMES)
                step == Step.HAND && now - handSinceNanos >= config.handMaxMillis * MILLI -> endHandAttempt()
                step == Step.RETURN && now - settleSinceNanos >= config.maxSettleMillis * MILLI -> onSettleLimit()
            }
            else -> Unit
        }
    }

    private fun prepare() {
        step = Step.PREPARATION
        speak(LookPrompt.PREPARATION) { waitReady() }
    }

    /** Espera retrato e rosto; depois segue de [restartStage]. */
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
                when (restartStage) {
                    Stage.CALIBRATION -> startCalibration()
                    Stage.HAND -> askHand()
                    Stage.RETURN -> askReturn()
                    Stage.MOVED -> waitSettled()
                    Stage.ARROWS -> askArrows()
                }
                return
            }
        }
        // Avisos e limite contam desde o começo da espera: rosto que pisca no quadro não zera nada.
        val waited = now - waitSinceNanos
        val limit = if (still == null) config.maxWaitMillis else config.maxWaitAfterStillMillis
        if (waited >= limit * MILLI) {
            if (calibration == null) finish(LookPrompt.CALIBRATION_GAVE_UP) else onSignalLost(null)
            return
        }
        // Celular visivelmente deitado: avisa já; o resto (rosto, tela ainda larga) espera um pouco antes.
        val warnDue = rotation != 0 || waited >= config.waitWarnMillis * MILLI
        val reminderDue = lastReminderNanos == NONE || now - lastReminderNanos >= config.reminderMillis * MILLI
        if (warnDue && reminderDue) {
            lastReminderNanos = now
            speak(if (portrait) LookPrompt.NO_FACE else LookPrompt.WRONG_ORIENTATION) {}
        }
    }

    // --- celular na mão e de volta -----------------------------------------------------------------------------

    private fun askHand() {
        step = Step.HAND_ASK
        grabSinceNanos = NONE
        handAttempt = 0
        motion = newMotion()
        speak(if (handExplained) LookPrompt.HAND_AGAIN else LookPrompt.HAND) {
            handExplained = true
            grabSinceNanos = clock.nowNanos()
        }
    }

    private fun startHandAttempt() {
        step = Step.HAND
        handAttempt++
        attemptMotion = newMotion()
        handSinceNanos = clock.nowNanos()
        output.beep(GuidedBeep.TARGET)
    }

    private fun newMotion() = HeadMotion(neutralOpenness, neutralBlink, HeadMotion.Config(minMillis = config.handMillis))

    private fun onHandFrame(f: FaceFeatures) {
        val all = motion ?: return
        val now = attemptMotion ?: return
        all.onFrame(f)
        now.onFrame(f)
        when {
            all.hasEnough -> finishHand()
            now.acceptedMillis >= config.handMillis -> endHandAttempt()
        }
    }

    /** Acabou o tempo da tentativa sem o bastante em tudo o que foi colhido. */
    private fun endHandAttempt() {
        // Os quadros quase parados da 1ª tentativa encolhem a faixa p10–p90: a 2ª pode bastar sozinha.
        attemptMotion?.takeIf { it.hasEnough }?.let {
            motion = it
            return finishHand()
        }
        val m = motion ?: return
        if (handAttempt >= MAX_HAND_ATTEMPTS) return finishHand()
        // Variação que baste ou pouco tempo aceito: o que faltou foi ver os olhos, não mover mais.
        val unseen = m.hasSpan || m.acceptedMillis < config.handMillis / 2
        speak(if (unseen) LookPrompt.HAND_UNSEEN else LookPrompt.HAND_MORE) { startHandAttempt() }
    }

    private fun finishHand() {
        handDone = true
        attemptMotion = null
        askReturn()
    }

    private fun askReturn() {
        step = Step.RETURN
        watcher = null
        speak(LookPrompt.RETURN) { waitSettled() }
    }

    /** Espera o celular ficar parado ao lado da posição da calibração. */
    private fun waitSettled() {
        step = Step.RETURN
        settleWarned = false
        watchPhone()
    }

    private fun watchPhone() {
        watcher = MovementWatcher(TestMovement.PHONE_ASIDE, calibration?.firstNotNullOfOrNull { it.pose }, config.settleMillis)
        settleSinceNanos = clock.nowNanos()
    }

    private fun onSettleLimit() {
        if (settleWarned || watcher?.seesFace == true) return startMoved(settled = false)
        settleWarned = true
        speak(LookPrompt.NO_FACE) { watchPhone() }
    }

    private fun startMoved(settled: Boolean) {
        returned = true
        movedSettled = settled
        watcher = null
        begin(Step.MOVED, targetCollector(movedTargets))
    }

    // --- alvos -------------------------------------------------------------------------------------------------

    private fun startCalibration() {
        partScreen = screen
        calibration = null
        begin(Step.CALIBRATION, GridCalibrationCollector(CALIBRATION_TARGETS, config.calibration))
    }

    private fun askArrows() {
        step = Step.ARROWS_INTRO
        speak(LookPrompt.ARROWS) { begin(Step.ARROWS, targetCollector(arrowOrder.map { it.target() })) }
    }

    private fun begin(next: Step, c: GridCalibrationCollector) {
        collector = c
        step = next
        output.beep(GuidedBeep.TARGET)
    }

    /** Coleta com o neutro de olho aberto da calibração. */
    private fun targetCollector(targets: List<GridTarget>) = GridCalibrationCollector(targets, config.target, neutralOpenness, neutralBlink)

    private fun onPointFrame(f: FaceFeatures) {
        val c = collector ?: return
        val point = c.pointIndex
        val attempt = c.attempt
        val target = c.currentTarget
        c.onFrame(f)
        if (c.state == GridCalibrationCollector.State.RUNNING && c.pointIndex == point && c.attempt == attempt) return
        // O alvo acabou: colhido, para refazer ou pulado.
        when (c.state) {
            GridCalibrationCollector.State.FAILED -> { // só na calibração: nos alvos, pula
                dropCollector()
                calibrationFailed(target)
            }
            GridCalibrationCollector.State.DONE -> onPointsDone(c)
            GridCalibrationCollector.State.RUNNING -> when {
                c.consecutiveSkips >= config.maxConsecutiveSkips -> onSignalLost(c)
                c.attempt > 1 && step == Step.CALIBRATION -> speak(LookPrompt.RETRY_POINT) { output.beep(GuidedBeep.TARGET) }
                else -> output.beep(GuidedBeep.TARGET)
            }
        }
    }

    private fun onPointsDone(c: GridCalibrationCollector) {
        when (step) {
            Step.CALIBRATION -> onCalibrated(c)
            Step.STILL -> {
                still = closePhase(c)
                askHand()
            }
            Step.MOVED -> {
                moved = closePhase(c)
                askArrows()
            }
            Step.ARROWS -> {
                closeArrows(c)
                finish(LookPrompt.FINISHED)
            }
            else -> Unit
        }
    }

    private fun onCalibrated(c: GridCalibrationCollector) {
        val samples = c.collected.toList()
        val s = partScreen ?: return
        dropCollector()
        if (GridRegression.fit(samples, s, SignalVariant.IRIS_ONLY) == null) return calibrationFailed(null)
        failedPoint = null // o recomeço deu certo
        calibration = samples
        neutralOpenness = c.neutralOpenness
        neutralBlink = c.neutralBlink
        step = Step.STILL_INTRO
        speak(LookPrompt.STILL_INTRO) { begin(Step.STILL, targetCollector(stillTargets)) }
    }

    private fun calibrationFailed(point: GridTarget?) {
        failedPoint = point
        if (restarts >= config.maxCalibrationRestarts) return finish(LookPrompt.CALIBRATION_GAVE_UP)
        restarts++
        // Volta pela espera: se o rosto saiu do quadro, avisa em vez de gastar outra calibração às cegas.
        step = Step.WAIT_READY
        waitSinceNanos = clock.nowNanos()
        speak(LookPrompt.CALIBRATION_RESTART) { waitReady() }
    }

    /** Encerra com o que houver: melhor um resultado parcial agora que minutos olhando pontos que não medem nada. */
    private fun onSignalLost(c: GridCalibrationCollector?) {
        signalLost = true
        when (step) {
            Step.STILL -> still = c?.let(::closePhase)
            Step.MOVED -> moved = c?.let(::closePhase)
            Step.ARROWS -> c?.let(::closeArrows)
            else -> Unit
        }
        finish(LookPrompt.SIGNAL_LOST)
    }

    private fun closePhase(c: GridCalibrationCollector): Phase {
        val p = Phase(c.collected.toList(), c.skipped.size)
        dropCollector()
        return p
    }

    private fun closeArrows(c: GridCalibrationCollector) {
        arrowsSkipped = c.skipped.size
        eightWay = partScreen?.let { EightWayTrial.score(it, EightWayTrial.rounds(arrowOrder, c)) }
        dropCollector()
    }

    private fun dropCollector() {
        collector?.let {
            rejectedNoFace += it.rejectedNoFace
            rejectedEyesClosed += it.rejectedEyesClosed
            rejectedLowConfidence += it.rejectedLowConfidence
        }
        collector = null
    }

    private fun finish(prompt: LookPrompt) {
        dropCollector()
        val s = partScreen
        val nine = calibration
        val parked = still
        result = LookTestResult(
            screen = s,
            look = if (s == null || nine == null || parked == null) {
                null
            } else {
                LookTrial.evaluate(s, nine, parked.samples, moved?.samples.orEmpty(), motion, CENTER)
            },
            eightWay = eightWay,
            calibrationRestarts = restarts,
            stillSkipped = parked?.skipped ?: 0,
            movedSkipped = moved?.skipped ?: 0,
            arrowsSkipped = arrowsSkipped,
            signalLost = signalLost,
            endedEarly = endedEarly,
            failedPoint = failedPoint,
            movedSettled = movedSettled,
            rejectedNoFace = rejectedNoFace,
            rejectedEyesClosed = rejectedEyesClosed,
            rejectedLowConfidence = rejectedLowConfidence,
            interruptions = interruptions,
            pauses = pauses,
            durationMillis = (clock.nowNanos() - startedNanos) / MILLI,
        )
        motion = null // os quadros já viraram agregados
        step = Step.FINISHED
        output.beep(GuidedBeep.END)
        speak(prompt) {}
    }

    companion object {
        private const val MILLI = 1_000_000L
        private const val NONE = Long.MIN_VALUE
        private const val MAX_HAND_ATTEMPTS = 2

        /** Peso da etapa da mão na barra de progresso, em alvos. */
        private const val HAND_WEIGHT = 9
        private val CENTER = GridTarget(0.5f, 0.5f)
        private val CELLS = GridCells()
        private val CALIBRATION_TARGETS = GridLayouts.ninePoints()
        private val COLLECTION_STEPS = setOf(Step.CALIBRATION, Step.STILL, Step.HAND, Step.MOVED, Step.ARROWS)

        /** 12 células da 3×4 uma vez e 6 áreas da 2×3 duas (uma em cada metade), embaralhadas, sem repetir um alvo em seguida. */
        internal fun stillOrder(random: Random): List<GridTarget> {
            val areas = (0 until LookTrial.AREAS.count).map(LookTrial.AREAS::target)
            val cells = (0 until CELLS.count).map(CELLS::target).shuffled(random)
            return cells.chunked(cells.size / 2).map { (it + areas).shuffled(random) }.joined()
        }

        /** Cada rodada: o centro e as 8 direções embaralhadas; a 1ª nunca é a última da rodada anterior. */
        internal fun arrowOrder(random: Random): List<EightWay> {
            val sides = EightWay.entries - EightWay.CENTER
            return List(EightWayTrial.ROUNDS) { sides.shuffled(random) }.joined().chunked(sides.size).flatMap { listOf(EightWay.CENTER) + it }
        }

        /** Emenda os blocos; um que comece como o anterior acabou manda o 1º para o fim. */
        private fun <T> List<List<T>>.joined(): List<T> = fold(emptyList()) { all, block ->
            all + if (all.isNotEmpty() && block.first() == all.last()) block.drop(1) + block.first() else block
        }
    }
}
