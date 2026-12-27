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
        "Agora o celular sai do suporte. Segure pelas laterais, com a tela de frente para o rosto. Um bipe guia: quanto mais rápido, " +
            "mais perto do lugar certo. Só o celular anda, sem girar; a cabeça fica parada.",
    ),

    /** O pedido inteiro já foi ouvido e a etapa recomeçou (giro ou pausa). */
    HAND_AGAIN("De novo, com o celular na mão. Siga o bipe e deslize sem girar."),

    // O lado é sempre o de quem olha para a tela: quem segura pode estar atrás dela. Mesmos sinais de [PhoneCue].
    AT_MIDDLE("Deixe o celular na frente do rosto, como estava no suporte."),
    AT_RIGHT("Leve o celular para o lado direito de quem olha, uns quatro dedos."),
    AT_LEFT("Agora para o lado esquerdo de quem olha, passando do meio."),
    AT_TOP("Volte ao meio e suba o celular, uns quatro dedos."),
    AT_BOTTOM("Agora desça o celular, passando do meio."),
    HOLD("Pare aí. Olhe o ponto do meio até o bipe."),
    MORE_RIGHT("Mais para o lado direito de quem olha."),
    MORE_LEFT("Mais para o lado esquerdo de quem olha."),
    MORE_UP("Um pouco mais para cima."),
    MORE_DOWN("Um pouco mais para baixo."),
    CLOSER("Mais perto do rosto."),
    FARTHER("Mais longe do rosto."),
    TURNED("Você girou o celular. Volte a tela de frente para o rosto e deslize, sem girar."),
    FACE_LOST("Não vejo o rosto. Volte o celular para a frente dele."),
    MOVED_AWAY("Saiu do lugar. Vamos de novo."),
    EYES_UNSEEN("Não vi os olhos. Olhe o ponto do meio até o bipe."),
    NEXT_POSITION("Tudo bem, vamos para a próxima."),
    HAND_SKIPPED("Tudo bem, vamos seguir sem esta parte."),
    RETURN("Pronto. Ponha o celular no suporte, meio palmo para o lado direito de quem olha. O bipe guia de novo."),
    RELEASE("Isso. Solte o celular e siga os pontos."),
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

/** Onde o celular tem de ficar: as 5 posições medidas com ele na mão, nesta ordem, e a devolução ao suporte. */
enum class PhonePlace(internal val side: PhoneSide?, internal val prompt: LookPrompt) {
    MIDDLE(null, LookPrompt.AT_MIDDLE),
    RIGHT(PhoneSide.RIGHT, LookPrompt.AT_RIGHT),
    LEFT(PhoneSide.LEFT, LookPrompt.AT_LEFT),
    TOP(PhoneSide.UP, LookPrompt.AT_TOP),
    BOTTOM(PhoneSide.DOWN, LookPrompt.AT_BOTTOM),
    STAND(PhoneSide.RIGHT, LookPrompt.RETURN),
    ;

    companion object {
        /** As que se medem com o celular na mão. */
        val HAND: List<PhonePlace> = entries - STAND
    }
}

/** Por que uma posição ficou sem medida. */
enum class PlaceLoss { TIME, TURNED, MOVED_AWAY, EYES }

/** A etapa do celular na mão: quantas das [planned] posições foram medidas e por que as outras não. */
data class HandPlaces(val measured: Int, val lost: List<PlaceLoss>, val planned: Int = PhonePlace.HAND.size)

/** Saída do teste do olhar. Mesmo contrato de [GuidedOutput]: ao fim de cada fala, [LookTestProtocol.onSpeechDone]. */
interface LookTestOutput {
    fun say(id: Int, prompt: LookPrompt)
    fun stopSpeech()

    /**
     * Um alvo acendeu ou uma posição com o celular na mão acabou de ser medida ([GuidedBeep.TARGET]), o guia ([GuidedBeep.GUIDE], a
     * cada 200 a 900 ms, mais rápido perto do lugar) ou o teste acabou ([GuidedBeep.END]). Nunca acerto/erro.
     */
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
    /** `null` = a etapa da mão não chegou ao fim. */
    val hand: HandPlaces?,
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
 * Etapas: 9 pontos → 24 alvos parados → **celular na mão** (5 posições paradas, [HeadMotion]) → devolver ao suporte meio palmo ao
 * lado e assentar ([MovementWatcher]) → 12 alvos → 3 rodadas de centro + 8 setas → fim. Um bipe por alvo; voz só quando algo muda.
 *
 * - **Celular na mão:** em cada [PhonePlace], a voz diz o lugar, o [PhoneGuide] leva até ele com bipe, correções faladas e o molde na
 *   tela ([guide]), a voz manda parar e só então se mede, olhando o ponto do meio. Só a posição medida inteira entra ([HeadMotion.append]);
 *   nada do trajeto. Os 4 lados partem da posição do meio medida **na mão**. O bipe e a voz bastam: quem segura pode não ver a tela.
 * - **Limites da mão:** [Config.guideMaxMillis] de guia por posição, [Config.maxLeaves] voltas de quem sai do lugar e uma repetição sem
 *   ver os olhos; depois, a posição fica perdida. Com [MAX_LOST] perdidas não dá mais para medir: segue sem a mudança 1. A fala que diz o
 *   lugar não gasta o limite; a correção gasta, e não trava o guia: encaixou, ela é cortada.
 * - **Devolução:** o mesmo guia até o suporte, "solte", e [Config.settleMillis] parado; em [Config.returnMaxMillis], mede como estiver.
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
        /** Da explicação à 1ª posição: tirar o celular do suporte. */
        val grabMillis: Long = 5_000L,
        /** Tempo aceito em cada posição e na soma delas (4 das 5 bastam). */
        val placeMillis: Long = 2_200L,
        val handMillis: Long = 8_000L,
        /** Guia: no lugar por este tempo = encaixou. */
        val fitMillis: Long = 500L,
        val guideMaxMillis: Long = 25_000L,
        /** Correção falada: silêncio antes dela; giro seguido e silêncio antes do aviso de giro. */
        val cueMillis: Long = 4_000L,
        val turnedMillis: Long = 1_000L,
        val turnedCueMillis: Long = 2_000L,
        /** Medida: do fim do "pare aí" ao 1º quadro; fora do lugar por tanto = saiu; sem completar em tanto = não viu os olhos. */
        val eyeSettleMillis: Long = 500L,
        val leftMillis: Long = 300L,
        val maxLeaves: Int = 2,
        val eyesUnseenMillis: Long = 6_000L,
        val maxHandTurns: Int = 2,
        /** Devolução: encaixe, celular parado já sem a mão, e o limite de tudo. */
        val returnFitMillis: Long = 1_000L,
        val settleMillis: Long = 1_500L,
        val returnMaxMillis: Long = 30_000L,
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
            require(placeMillis in 1..eyesUnseenMillis && handMillis <= placeMillis * (PhonePlace.HAND.size - MAX_LOST + 1)) { "tempos inválidos" }
            require(fitMillis < guideMaxMillis && returnFitMillis + settleMillis < returnMaxMillis) { "tempos inválidos" }
        }
    }

    enum class Step {
        NOT_STARTED, PREPARATION, WAIT_READY, CALIBRATION, STILL_INTRO, STILL,
        /** Pedido e tempo de pegar o celular; guia até uma posição; parado nela, medindo. */
        HAND_ASK, HAND_GUIDE, HAND,
        /** Guia até o suporte e espera assentar. */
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
    val collecting: Boolean get() = step in COLLECTION_STEPS && !speaking && afterSpeech == null && (step != Step.HAND || attemptMotion != null)

    /** A fala em curso. */
    val spoken: LookPrompt? get() = if (speaking) prompt else null

    /** Onde o celular tem de ficar agora; `null` fora da mão e da devolução. */
    val place: PhonePlace? get() = guiding?.place

    /** Molde ([PhoneGuide.target]) e contorno do rosto na tela agora; `null` = nada disso a desenhar (na medida, só o ponto do meio). */
    val guide: PhoneGuide? get() = guiding?.takeIf { it.active }?.guide

    /** O celular está no lugar pedido: a folga do encaixe com o molde na tela, a da medida depois dele. */
    val inPlace: Boolean get() = guiding?.let { if (it.active) it.guide.fits else it.guide.holds } ?: false

    /**
     * Para onde o **celular** anda: o último lado que a voz disse, para a seta nunca contradizer a fala; `null` depois de encaixar,
     * ao passar do lugar ou se a voz não disse lado.
     */
    val phoneArrow: PhoneSide? get() = guiding?.takeIf { it.active && !it.guide.fits }?.let { g -> g.said?.takeIf { g.guide.cue != it.back } }

    /** A etapa que uma pausa ou um giro faz recomeçar agora. */
    val restartStage: Stage get() = when {
        still == null -> Stage.CALIBRATION
        !handDone -> Stage.HAND
        !returned -> Stage.RETURN
        moved == null -> Stage.MOVED
        else -> Stage.ARROWS
    }

    /**
     * Ponto na tela: o alvo atual, ou o centro enquanto espera (o olho já fica lá), menos na explicação da mão e com o [guide].
     * Nas setas, ver [displayArrow].
     */
    val displayTarget: GridTarget? get() = when (step) {
        Step.CALIBRATION, Step.STILL, Step.MOVED, Step.ARROWS -> collector?.currentTarget
        Step.NOT_STARTED, Step.PAUSED, Step.FINISHED, Step.HAND_ASK -> null
        else -> CENTER.takeIf { guide == null }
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
    private var places: HandPlaces? = null
    private val lost = mutableListOf<PlaceLoss>()
    private var measured = 0

    /** O meio com o celular na mão: de onde partem os 4 lados. */
    private var middle: PhonePose? = null
    private var guiding: Guiding? = null

    /** Só os quadros da posição em medida; [motion] tem os das que ficaram completas. Pública pelo mesmo motivo de [collector]. */
    var attemptMotion: HeadMotion? = null
        private set
    private var grabSinceNanos = NONE
    private var watcher: MovementWatcher? = null

    /** O toque em curso começou com a mão no celular; `null` = nenhum toque começado. */
    private var touchWhileHandling: Boolean? = null

    private var restarts = 0
    private var interruptions = 0
    private var pauses = 0
    private var rejectedNoFace = 0
    private var rejectedEyesClosed = 0
    private var rejectedLowConfidence = 0

    private var speechId = 0
    private var prompt: LookPrompt? = null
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
        val g = guiding
        when {
            g != null -> onGuidedFrame(g, f, now)
            !collecting -> Unit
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

    private val handling: Boolean get() = step in HANDLING_STEPS ||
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
        cutSpeech()
        dropUnfinished()
        pauses++
        pauseReason = reason
        pausedFrom = step
        step = Step.PAUSED
    }

    /** O que uma etapa interrompida já colheu não vale: a posição pode ter mudado. */
    private fun dropUnfinished() {
        dropCollector()
        guiding = null
        watcher = null
        attemptMotion = null
        if (!handDone) motion = null
    }

    // --- fala e espera -----------------------------------------------------------------------------------------

    /** Corta a fala em curso. Com [then], o roteiro espera a fala acabar; sem, segue durante ela (correções do guia). */
    private fun speak(prompt: LookPrompt, then: (() -> Unit)?) {
        if (speaking) output.stopSpeech()
        this.prompt = prompt
        speechId++
        speaking = true
        speechStartNanos = clock.nowNanos()
        afterSpeech = then
        output.say(speechId, prompt)
    }

    private fun cutSpeech() {
        output.stopSpeech()
        speaking = false
        afterSpeech = null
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
        val g = guiding
        g?.count(now)
        if (afterSpeech != null) return
        when (step) {
            Step.WAIT_READY -> checkReady(f, now)
            Step.HAND_ASK -> if (grabSinceNanos != NONE && now - grabSinceNanos >= config.grabMillis * MILLI) goTo(PhonePlace.MIDDLE)
            Step.CALIBRATION, Step.STILL, Step.HAND_GUIDE, Step.HAND, Step.RETURN, Step.MOVED, Step.ARROWS -> when {
                now - lastFrameNanos >= config.noFramesMillis * MILLI -> pauseWith(PauseReason.NO_FRAMES)
                g == null -> if (step == Step.RETURN && now - grabSinceNanos >= config.returnMaxMillis * MILLI) startMoved(settled = false)
                step == Step.HAND_GUIDE && g.usedNanos >= config.guideMaxMillis * MILLI ->
                    losePlace(g, if (g.guide.turned || g.toldTurned) PlaceLoss.TURNED else PlaceLoss.TIME)
                step == Step.RETURN && g.usedNanos >= config.returnMaxMillis * MILLI -> startMoved(settled = false)
                step == Step.HAND && attemptMotion == null -> if (now - speechDoneNanos >= config.eyeSettleMillis * MILLI) startMeasuring(now)
                step == Step.HAND && now - g.measuringSinceNanos >= config.eyesUnseenMillis * MILLI -> onEyesUnseen(g)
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
                    Stage.MOVED -> watchStand()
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

    /** Uma posição, ou a devolução, em curso. */
    private class Guiding(val place: PhonePlace, target: GuideTarget) {
        val guide = PhoneGuide(target)

        /** Levando ao lugar, com o molde na tela; `false` = parado nele. */
        var active = true

        /** Tempo gasto do limite; [counting] `false` = parado (a voz diz o lugar, ou já se mede). */
        var usedNanos = 0L
            private set
        var counting = false
        private var countedNanos = NONE

        var fitSinceNanos = NONE
        var outSinceNanos = NONE
        var turnedSinceNanos = NONE
        var beepNanos = NONE
        var measuringSinceNanos = NONE
        var leaves = 0
        var eyesUnseen = false

        /** Último lado que a voz disse. */
        var said: PhoneSide? = place.side

        /** A última correção foi a de giro. */
        var toldTurned = false

        /** Último quadro com rosto. */
        var seen: FaceFeatures? = null

        /** Pose dos quadros aceitos (só no meio). */
        val poses = List(6) { FloatSeries() }

        fun count(now: Long) {
            if (counting && countedNanos != NONE) usedNanos += now - countedNanos
            countedNanos = now
        }

        fun keepPose(f: FaceFeatures) {
            poses[0].add(f.faceX)
            poses[1].add(f.faceY)
            poses[2].add(f.headZ)
            poses[3].add(f.headYaw)
            poses[4].add(f.headPitch)
            poses[5].add(f.headRoll)
        }

        fun medianPose(): PhonePose = poses.map { it.median() }.let { PhonePose(it[0], it[1], it[2], it[3], it[4], it[5]) }
    }

    private fun askHand() {
        step = Step.HAND_ASK
        grabSinceNanos = NONE
        motion = newMotion()
        lost.clear()
        measured = 0
        middle = null
        speak(if (handExplained) LookPrompt.HAND_AGAIN else LookPrompt.HAND) {
            handExplained = true
            grabSinceNanos = clock.nowNanos()
        }
    }

    private fun newMotion() = HeadMotion(neutralOpenness, neutralBlink, HeadMotion.Config(minMillis = config.handMillis))

    /** Pose da calibração, a do centro; `null` = a câmera não deu a posição da cabeça, e não há como guiar. */
    private fun calibrated(): PhonePose? = calibration?.firstNotNullOfOrNull { PhonePose.of(it.pose) }

    private fun goTo(place: PhonePlace) {
        val home = calibrated() ?: return finishHand()
        step = Step.HAND_GUIDE
        val g = Guiding(place, place.side?.let { GuideTarget.side(it, middle ?: home) } ?: GuideTarget.middle(home))
        guiding = g
        speak(place.prompt) { g.counting = true }
    }

    private fun onGuidedFrame(g: Guiding, f: FaceFeatures, now: Long) {
        g.guide.update(f)
        if (g.guide.seesFace) g.seen = f
        if (g.active) leadPhone(g, now) else holdPhone(g, f, now)
    }

    /** Leva o celular ao lugar: encaixe, correções faladas e bipe. */
    private fun leadPhone(g: Guiding, now: Long) {
        val guide = g.guide
        g.fitSinceNanos = since(guide.fits, g.fitSinceNanos, now)
        g.turnedSinceNanos = since(guide.turned, g.turnedSinceNanos, now)
        if (afterSpeech != null) return // a voz ainda diz o lugar
        val fitMillis = if (g.place == PhonePlace.STAND) config.returnFitMillis else config.fitMillis
        if (lasted(g.fitSinceNanos, now, fitMillis)) return onFit(g)
        if (speaking) return
        val turned = lasted(g.turnedSinceNanos, now, config.turnedMillis) && lasted(speechDoneNanos, now, config.turnedCueMillis)
        if ((turned || lasted(speechDoneNanos, now, config.cueMillis)) && !guide.fits) {
            g.said = guide.cue?.side
            g.toldTurned = guide.turned
            return speak(guide.cue?.prompt ?: LookPrompt.FACE_LOST, null)
        }
        if (guide.seesFace && (g.beepNanos == NONE || now - g.beepNanos >= beepGapNanos(guide.error))) {
            g.beepNanos = now
            output.beep(GuidedBeep.GUIDE)
        }
    }

    private fun since(holds: Boolean, sinceNanos: Long, now: Long): Long = if (!holds) NONE else if (sinceNanos == NONE) now else sinceNanos

    private fun lasted(sinceNanos: Long, now: Long, millis: Long): Boolean = sinceNanos != NONE && now - sinceNanos >= millis * MILLI

    private fun onFit(g: Guiding) {
        g.active = false
        g.fitSinceNanos = NONE
        g.outSinceNanos = NONE
        if (g.place != PhonePlace.STAND) {
            g.counting = false
            step = Step.HAND
            return speak(LookPrompt.HOLD) {}
        }
        // Só a 1ª fala fica fora do limite: quem sai e volta sem parar não estica a devolução.
        g.counting = g.leaves > 0
        speak(LookPrompt.RELEASE) {
            g.counting = true
            watcher = standWatcher()
        }
    }

    /** No lugar: confere se ficou nele e mede (na mão) ou espera assentar (no suporte). */
    private fun holdPhone(g: Guiding, f: FaceFeatures, now: Long) {
        g.outSinceNanos = since(!g.guide.holds, g.outSinceNanos, now)
        if (lasted(g.outSinceNanos, now, config.leftMillis)) return onLeft(g)
        if (g.place == PhonePlace.STAND) {
            if (watcher?.update(f, now) == true) startMoved(settled = true)
            return
        }
        val m = attemptMotion ?: return
        // Fora do lugar por um instante não entra; sem rosto ou sem pose, quem recusa (e conta) é o coletor.
        if (!g.guide.holds && PhonePose.hasPose(f)) return
        if (m.onFrame(f) && g.place == PhonePlace.MIDDLE) g.keepPose(f)
        if (m.acceptedMillis >= config.placeMillis) onMeasured(g, m)
    }

    /** O que já se mediu nesta posição não vale. */
    private fun onLeft(g: Guiding) {
        attemptMotion = null
        watcher = null
        g.poses.forEach { it.clear() }
        g.active = true
        g.said = null
        g.leaves++
        val why = if (g.guide.seesFace) LookPrompt.MOVED_AWAY else LookPrompt.FACE_LOST
        if (g.place == PhonePlace.STAND) {
            g.counting = true
            afterSpeech = null
            return speak(why, null)
        }
        if (g.leaves > config.maxLeaves) return losePlace(g, PlaceLoss.MOVED_AWAY)
        step = Step.HAND_GUIDE
        speak(why) { g.counting = true }
    }

    private fun startMeasuring(now: Long) {
        guiding?.measuringSinceNanos = now
        attemptMotion = newMotion()
    }

    private fun onEyesUnseen(g: Guiding) {
        attemptMotion = null
        g.poses.forEach { it.clear() }
        if (g.eyesUnseen) return losePlace(g, PlaceLoss.EYES)
        g.eyesUnseen = true
        speak(LookPrompt.EYES_UNSEEN) {}
    }

    private fun onMeasured(g: Guiding, m: HeadMotion) {
        attemptMotion = null
        if (motion?.append(m) == true) measured++
        if (g.place == PhonePlace.MIDDLE) middle = g.medianPose()
        output.beep(GuidedBeep.TARGET)
        nextPlace(g)
    }

    private fun losePlace(g: Guiding, why: PlaceLoss) {
        lost += why
        if (g.place == PhonePlace.MIDDLE) middle = g.seen?.let(PhonePose::of)
        guiding = null
        step = Step.HAND_GUIDE
        when {
            lost.size >= MAX_LOST -> speak(LookPrompt.HAND_SKIPPED) { finishHand() }
            g.place == PhonePlace.HAND.last() -> finishHand()
            else -> speak(LookPrompt.NEXT_POSITION) { nextPlace(g) }
        }
    }

    private fun nextPlace(g: Guiding) {
        if (g.place == PhonePlace.HAND.last()) finishHand() else goTo(PhonePlace.HAND[PhonePlace.HAND.indexOf(g.place) + 1])
    }

    private fun finishHand() {
        handDone = true
        places = HandPlaces(measured, lost.toList())
        askReturn()
    }

    private fun askReturn() {
        step = Step.RETURN
        guiding = calibrated()?.let { Guiding(PhonePlace.STAND, GuideTarget.stand(it)) }
        speak(LookPrompt.RETURN) {
            guiding?.counting = true
            grabSinceNanos = clock.nowNanos()
        }
    }

    /** Já devolvido (recomeço dos 12 alvos): só confere se está no lugar e parado; se não estiver, guia. */
    private fun watchStand() {
        step = Step.RETURN
        grabSinceNanos = clock.nowNanos()
        watcher = standWatcher()
        guiding = calibrated()?.let { Guiding(PhonePlace.STAND, GuideTarget.stand(it)) }?.apply {
            active = false
            counting = true
        }
    }

    private fun standWatcher() =
        MovementWatcher(TestMovement.PHONE_ASIDE, calibration?.firstNotNullOfOrNull { it.pose }, config.settleMillis)

    /** Bipe do guia: 200 ms no lugar, 900 ms de [FAR_ERROR] folgas de distância em diante. */
    private fun beepGapNanos(error: Float): Long =
        ((NEAR_BEEP_MILLIS + (FAR_BEEP_MILLIS - NEAR_BEEP_MILLIS) * ((error - 1f) / (FAR_ERROR - 1f)).coerceIn(0f, 1f)) * MILLI).toLong()

    private val PhoneCue.side: PhoneSide? get() = when (this) {
        PhoneCue.RIGHT -> PhoneSide.RIGHT
        PhoneCue.LEFT -> PhoneSide.LEFT
        PhoneCue.UP -> PhoneSide.UP
        PhoneCue.DOWN -> PhoneSide.DOWN
        PhoneCue.CLOSER, PhoneCue.FARTHER, PhoneCue.DO_NOT_TURN -> null
    }

    /** Quem passou do lugar volta por aqui. */
    private val PhoneSide.back: PhoneCue get() = when (this) {
        PhoneSide.RIGHT -> PhoneCue.LEFT
        PhoneSide.LEFT -> PhoneCue.RIGHT
        PhoneSide.UP -> PhoneCue.DOWN
        PhoneSide.DOWN -> PhoneCue.UP
    }

    private val PhoneCue.prompt: LookPrompt get() = when (this) {
        PhoneCue.RIGHT -> LookPrompt.MORE_RIGHT
        PhoneCue.LEFT -> LookPrompt.MORE_LEFT
        PhoneCue.UP -> LookPrompt.MORE_UP
        PhoneCue.DOWN -> LookPrompt.MORE_DOWN
        PhoneCue.CLOSER -> LookPrompt.CLOSER
        PhoneCue.FARTHER -> LookPrompt.FARTHER
        PhoneCue.DO_NOT_TURN -> LookPrompt.TURNED
    }

    private fun startMoved(settled: Boolean) {
        returned = true
        movedSettled = settled
        guiding = null
        watcher = null
        if (speaking) cutSpeech()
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
            hand = places,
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

        /** Posições perdidas que encerram a etapa da mão: com 3 das 5 não se chega aos [Config.handMillis]. */
        private const val MAX_LOST = 2
        private const val NEAR_BEEP_MILLIS = 200f
        private const val FAR_BEEP_MILLIS = 900f
        private const val FAR_ERROR = 5f

        /** Peso da etapa da mão na barra de progresso, em alvos. */
        private const val HAND_WEIGHT = 9
        private val CENTER = GridTarget(0.5f, 0.5f)
        private val CELLS = GridCells()
        private val CALIBRATION_TARGETS = GridLayouts.ninePoints()
        private val HANDLING_STEPS = setOf(Step.HAND_ASK, Step.HAND_GUIDE, Step.HAND, Step.RETURN)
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
