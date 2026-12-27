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

    /** Pede a [orientation] da parte [part] (1 = primeira; a ordem alterna entre execuções). */
    data class AskOrientation(val orientation: TestOrientation, val part: Int = 1) : GuidedPrompt
    data class WrongOrientation(val expected: TestOrientation) : GuidedPrompt
    data object NoFace : GuidedPrompt
    data object CalibrationIntro : GuidedPrompt

    /**
     * Alvo da calibração ou do teste. [Direction.CENTER] = o ponto no meio da tela; os lados pedem o olhar **além da
     * borda** ("para fora do celular"), como no modo por direção do produto. [repeat] = nova tentativa da calibração
     * porque faltaram amostras (rosto fora, olhos fechados).
     */
    data class LookAt(val target: Direction, val repeat: Boolean) : GuidedPrompt

    /**
     * Lado de um alvo do **teste** (fala curta: a introdução já explicou "para fora do celular"). Depois do bipe de
     * acerto/erro não há fala: o bipe já diz que o alvo acabou e o ponto do centro acende.
     */
    data class TrialCue(val target: Direction) : GuidedPrompt

    /** Depois de um lado da calibração: volte ao ponto do centro. */
    data object ReturnToCenter : GuidedPrompt

    /** Lado com amplitude abaixo do mínimo: refazer só ele. */
    data class RedoSide(val target: Direction) : GuidedPrompt
    data object CalibrationRestart : GuidedPrompt

    /** A calibração falhou mais que [GuidedOrientationProtocol.Config.maxCalibrationRestarts] vezes: a parte fica sem medida. */
    data object CalibrationGaveUp : GuidedPrompt
    data object TrialIntro : GuidedPrompt

    /** Centro instável antes de um alvo do teste (até 3 tentativas por alvo). */
    data object LookCenter : GuidedPrompt

    /**
     * [GuidedOrientationProtocol.Config.maxConsecutiveDiscards] alvos seguidos descartados por centro instável: a parte
     * termina antes (o resumo mostra "centro instável" e o diagnóstico do centro) e o roteiro segue.
     */
    data object CenterUnstable : GuidedPrompt
    data class OrientationDone(val orientation: TestOrientation) : GuidedPrompt

    /**
     * O aparelho girou no meio da calibração ou do teste (inclusive 90° ↔ 270°, [flipped]: continua na orientação
     * pedida, mas a câmera trocou de lado): volte para [expected], deixe parado, e a calibração da parte recomeça.
     */
    data class Interrupted(val expected: TestOrientation, val flipped: Boolean = false) : GuidedPrompt
    data object Resumed : GuidedPrompt

    /** Teste de movimento: faça [movement] (desfazendo o anterior) e pare. */
    data class Move(val movement: TestMovement) : GuidedPrompt

    /** Teste de movimento: a medida da etapa vai começar; fique assim e olhe o ponto do centro. */
    data object HoldStill : GuidedPrompt

    /**
     * Teste de movimento, já calibrado: o aparelho girou. Volte à rotação da calibração; a etapa é repetida, sem recalibrar.
     * Também é o lembrete dessa espera.
     */
    data object MoveInterrupted : GuidedPrompt

    /** A câmera parou de enviar quadros e o roteiro pausou: quem está olhando o ponto precisa ouvir, não ler. */
    data object CameraStopped : GuidedPrompt
    data object Finished : GuidedPrompt

    /** O roteiro acabou com parte por fazer; o que ficou pronto está em [GuidedOrientationProtocol.results]. */
    data class EndedEarly(val reason: GuidedOrientationProtocol.EndReason) : GuidedPrompt
}

/** Bipes curtos do teste: alvo apareceu, acerto, erro (ou tempo esgotado), fim de uma parte e guia do celular (só no teste do olhar). */
enum class GuidedBeep { TARGET, HIT, MISS, END, GUIDE }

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

/**
 * Diagnóstico do centro no descanso do teste, por variante: fração dos quadros de descanso com cada eixo no centro
 * ([CenterStabilityPolicy], com o piso de ruído), mediana de |sinal calibrado| de cada eixo (compare com o limiar
 * [threshold]) e fração sem sinal (sem rosto, sinal ausente ou olho fechado). Só agregados; `NaN` sem quadros.
 */
data class CenterAxisStats(
    val horizontalFraction: Float,
    val verticalFraction: Float,
    val horizontalMedianAbs: Float,
    val verticalMedianAbs: Float,
    val noSignalFraction: Float,
    val threshold: Float,
)

/** Medianas da pose da cabeça numa parte (quadros com rosto da calibração final e do teste); `NaN` sem quadros. */
data class HeadPoseSummary(
    val headZMedian: Float,
    val yawMedian: Float,
    val pitchMedian: Float,
    val frames: Int,
    val faceXMedian: Float = Float.NaN,
    val faceYMedian: Float = Float.NaN,
)

/** Resultado de uma orientação do roteiro: só agregados. */
data class OrientationResult(
    val orientation: TestOrientation,
    /** Rotação da tela durante a parte (a calibração e o teste valem para ela). */
    val rotationDegrees: Int,
    /** `null` = a calibração falhou mais que o limite de recomeços e a parte ficou sem teste. */
    val calibration: DirectionCalibration?,
    /** Lados refeitos e quantas vezes (pela variante principal). */
    val redoneSides: Map<Direction, Int>,
    /** Lados que a variante principal não reconhece, depois das novas tentativas (aceitos para o teste seguir). */
    val weakSides: Set<Direction>,
    /** Lados fracos de cada variante calibrada. */
    val weakSidesByVariant: Map<SignalVariant, Set<Direction>>,
    val calibrationRestarts: Int,
    val results: List<DirectionAccuracyTrial.VariantResult>,
    val discarded: Int,
    val discardedByDirection: Map<Direction, Int>,
    /** Avisos "olhe para o centro" durante o teste. */
    val centerPrompts: Int,
    /** Posição na ordem da execução (0 = primeira parte). */
    val partIndex: Int = 0,
    /** Giros que interromperam a parte (inclusive 90° ↔ 270°). */
    val interruptions: Int = 0,
    /** Pausas na parte (botão, segundo plano, falta de voz ou câmera parada). */
    val pauses: Int = 0,
    /** Pausas por falta de voz (a fala caiu em texto + bipe numa etapa de coleta). */
    val noVoicePauses: Int = 0,
    /** Fração dos quadros de descanso do teste em que cada variante estava no centro (`NaN` sem quadros). */
    val centerFractionByVariant: Map<SignalVariant, Float> = emptyMap(),
    val headPose: HeadPoseSummary = HeadPoseSummary(Float.NaN, Float.NaN, Float.NaN, 0),
    /** A parte terminou antes por centro instável ([GuidedPrompt.CenterUnstable]). */
    val stoppedForUnstableCenter: Boolean = false,
    /** Alvos que não chegaram a rodar porque a parte terminou antes (contam como não acerto em `/20`). */
    val targetsNotRun: Int = 0,
    /** Avisos de centro pulados por terem caído logo depois de outro ([GuidedOrientationProtocol.Config.centerPromptGapMillis]). */
    val skippedCenterPrompts: Int = 0,
    /** Diagnóstico do centro no descanso, por variante pontuada. */
    val centerAxes: Map<SignalVariant, CenterAxisStats> = emptyMap(),
    /** Só no teste de movimento; `null` no guiado e na calibração que falhou. */
    val movement: MovementStage? = null,
) {
    val calibrationFailed: Boolean get() = calibration == null
}

/**
 * Roteiro guiado **retrato × paisagem** (L04): tudo por voz, para a pessoa não desviar o olhar para ler.
 *
 * Sequência: preparação → pedir a 1ª orientação de [order] (avisa e espera se estiver em outra) → calibração guiada por
 * voz (centro, cima, baixo, esquerda, direita, com "volte ao centro" depois de cada lado; lado fraco da variante principal é refeito por voz até
 * [Config.maxRedoPerSide] vezes; mais de [Config.maxCalibrationRestarts] falhas → aviso e a parte fica sem medida) →
 * teste de 20 alvos ([DirectionAccuracyTrial], até 3 tentativas de centro por alvo com aviso por voz; cada alvo é falado
 * curto antes de o tempo dele correr; o bipe de acerto/erro é a deixa para voltar ao centro, sem fala; 3 alvos seguidos
 * descartados encerram a parte) → 2ª orientação
 * → recalibrar → teste → fim. Quem usa alterna [order] entre execuções (retrato→paisagem / paisagem→retrato).
 *
 * **Alvos além da borda:** os lados não são pontos na tela; a voz pede "olhe para a esquerda, para fora do celular" e a
 * tela só mostra uma seta na borda daquele lado (pontos na tela ficavam a ~3° do centro, perto do ruído). O centro
 * continua sendo o ponto no meio da tela.
 *
 * **Centro neutro:** o alvo só aparece com centro estável nas **duas** variantes pontuadas ([CenterStabilityPolicy]
 * sobre o sinal calibrado de cada uma, com piso de ruído), para a regra não favorecer nenhuma; a fração de quadros de descanso em que
 * cada variante estava no centro sai separada em [OrientationResult.centerFractionByVariant].
 *
 * **Interrupções:** qualquer giro durante a calibração ou o teste (inclusive 90° ↔ 270°, que troca o lado da câmera)
 * para a parte, avisa por voz e refaz a calibração dela. Fala que caiu em texto + bipe ([onSpeechDone] com
 * `audible = false`) numa etapa de coleta **pausa** o roteiro ([pauseReason] = [PauseReason.NO_VOICE]): nunca se colhe
 * com texto novo na tela.
 *
 * **Nunca fica preso:** a espera por orientação e rosto (também a de depois de um giro) tem limite
 * ([Config.maxWaitMillis]); no limite o roteiro acaba com as partes já prontas ([endReason] = [EndReason.WAIT_LIMIT]).
 * Sem nenhum quadro por [Config.noFramesMillis] durante a coleta, pausa e avisa por voz ([PauseReason.NO_FRAMES]). Sair
 * na pausa com uma parte pronta também acaba com o que há ([endEarly]).
 *
 * **Fala antes da coleta:** nenhuma coleta (alvo da calibração, descanso do teste, retomada) começa antes de a fala
 * terminar **e** passar [Config.gapAfterSpeechMillis] (200 ms) pelo [clock]. Os tempos internos da coleta e do teste
 * são os `tsNanos` dos quadros (só diferenças), então relógio e câmera não precisam ter a mesma base.
 *
 * **Teste de movimento** ([movement], TK-221): mesma máquina com uma orientação só; as partes viram etapas (parado e depois de
 * cada movimento) sobre a **mesma** calibração. O alvo começa com o olhar parado ([StillGaze]), sem comparar com o neutro, e
 * são pontuadas 4 leituras (duas variantes, com e sem compensação de pose). A espera pelo movimento tem limite
 * ([MovementPlan.maxWaitMillis]). Giro na calibração ou na medida parada recalibra; depois, a etapa é repetida na rotação da
 * calibração.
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
    /** Ordem das partes; quem usa alterna entre execuções. */
    order: List<TestOrientation> = listOf(TestOrientation.PORTRAIT, TestOrientation.LANDSCAPE),
    /** Teste de movimento em vez de retrato × paisagem ([order] e [Config.trial] não valem); `null` = teste guiado. */
    private val movement: MovementPlan? = null,
) {
    init {
        require(order.isNotEmpty() && order.distinct().size == order.size) { "ordem inválida" }
    }

    data class Config(
        /** Fim da fala → coleta. 200 ms: o motor só avisa o fim depois de tocar; o alvo do teste conta a partir do bipe. */
        val gapAfterSpeechMillis: Long = 200L,
        /** Orientação certa e rosto visto, sem interrupção, antes de seguir (a câmera reinicia ao girar). */
        val orientationSettleMillis: Long = 1_000L,
        /** Intervalo entre lembretes de orientação errada ou rosto fora durante a espera. */
        val reminderMillis: Long = 8_000L,
        /** Sem rosto na orientação certa por este tempo → aviso por voz. */
        val noFaceWarnMillis: Long = 5_000L,
        /**
         * Limite da espera por orientação e rosto, contado do fim da fala que a abre (rosto que pisca no quadro não
         * zera). Maior que o da grade (45 s): aqui a pessoa vira o celular no suporte. Depois dele nenhum lembrete
         * começa; o que já está em curso termina antes (pior caso: mais [speechTimeoutMillis]).
         */
        val maxWaitMillis: Long = 60_000L,
        /** Sem nenhum quadro da câmera durante a coleta: pausa. */
        val noFramesMillis: Long = 3_000L,
        val maxRedoPerSide: Int = 2,
        /** Recomeços de calibração (coleta falhou) por parte; a falha seguinte desiste da parte. */
        val maxCalibrationRestarts: Int = 3,
        /** Fala sem conclusão por este tempo conta como concluída (proteção contra motor travado). */
        val speechTimeoutMillis: Long = 30_000L,
        val estimator: CalibratedDirectionEstimator.Config = CalibratedDirectionEstimator.Config(),
        /**
         * Teste no roteiro: descanso 0,5 s (1º: 1 s) e espera pelo centro 2,5 s por tentativa (antes 1 s / 2 s / 3 s);
         * tempo do alvo (3 s), estável 300 ms e centro estável 300 ms iguais aos de [DirectionAccuracyTrial.Config].
         */
        val trial: DirectionAccuracyTrial.Config = DirectionAccuracyTrial.Config(
            firstRestMillis = 1_000L,
            restMillis = 500L,
            maxCenterWaitMillis = 2_500L,
            pauseForCenterPrompt = true,
            pauseBeforeTarget = true,
        ),
        val centerPolicy: CenterStabilityPolicy = CenterStabilityPolicy(),
        /**
         * Alvos **seguidos** descartados por centro instável que encerram a parte (nunca laço: cada descarte custa até
         * 3 tentativas com aviso; sem este limite, 20 alvos davam ~40 avisos "olhe para o centro" e vários minutos).
         */
        val maxConsecutiveDiscards: Int = 3,
        /**
         * Intervalo mínimo entre o fim de um aviso de centro e o próximo: aviso que cairia antes disso é pulado (a
         * tentativa conta igual, sem fala), para o "olhe para o centro" nunca sair em sequência.
         */
        val centerPromptGapMillis: Long = 2_500L,
    ) {
        init {
            require(gapAfterSpeechMillis >= 0 && orientationSettleMillis >= 0 && reminderMillis > 0) { "tempos inválidos" }
            require(maxWaitMillis > orientationSettleMillis && noFramesMillis > 0) { "limites de espera inválidos" }
            require(maxRedoPerSide >= 0 && maxCalibrationRestarts >= 0) { "limites negativos" }
            require(maxConsecutiveDiscards >= 1 && centerPromptGapMillis >= 0) { "limites do centro inválidos" }
            require(trial.pauseForCenterPrompt) { "o roteiro avisa o centro por voz: pauseForCenterPrompt obrigatório" }
            require(trial.pauseBeforeTarget) { "o roteiro fala cada alvo antes: pauseBeforeTarget obrigatório" }
        }
    }

    /** Etapa atual (para a interface e os testes). */
    enum class Step {
        NOT_STARTED, PREPARATION, ASK_ORIENTATION, WAIT_ORIENTATION, CALIBRATION_INTRO, CALIBRATION_PROMPT,
        CALIBRATING, TRIAL_INTRO, TRIAL, TRIAL_CUE, TRIAL_CENTER_PROMPT, ORIENTATION_DONE, PAUSED, FINISHED,

        /** Teste de movimento: a fala do movimento e a espera por ele. */
        MOVE_PROMPT, MOVE_WAIT,
    }

    /** Por que está em [Step.PAUSED]. */
    enum class PauseReason { USER, NO_VOICE, NO_FRAMES }

    /** Por que acabou com parte por fazer: a espera passou do limite, ou a pessoa saiu na pausa ([endEarly]). */
    enum class EndReason { WAIT_LIMIT, LEFT }

    /** No teste de movimento, a orientação do aparelho em [start]. */
    var orientations: List<TestOrientation> = order.toList()
        private set

    var pauseReason: PauseReason? = null
        private set

    /** Só em [Step.FINISHED]; `null` = o roteiro foi até o fim. */
    var endReason: EndReason? = null
        private set

    var step: Step = Step.NOT_STARTED
        private set

    /** Orientação em teste agora. */
    val orientation: TestOrientation get() = orientations[orientationIndex]

    var rotation: Int = initialRotation
        private set

    /** O aparelho está como a parte pede; já calibrado (etapa de movimento), só serve a rotação da calibração. */
    val rotationOk: Boolean get() = if (stageIndex > 0) rotation == partRotation else orientation.matches(rotation)

    /** `true` enquanto uma fala está em curso. */
    var speaking: Boolean = false
        private set

    /** Resultados das orientações já terminadas, na ordem. */
    val results: List<OrientationResult> get() = finished

    /** Lado pedido (seta na borda) ou [Direction.CENTER] (ponto do centro) na calibração/teste; `null` fora da coleta. */
    val displayTarget: Direction?
        get() = when (step) {
            Step.CALIBRATION_PROMPT, Step.CALIBRATING ->
                if (lastPrompt == GuidedPrompt.ReturnToCenter) Direction.CENTER else collector?.currentTarget?.takeIf { it != Direction.UNKNOWN }
            Step.TRIAL_INTRO, Step.TRIAL, Step.TRIAL_CUE, Step.TRIAL_CENTER_PROMPT -> trial?.currentTarget ?: Direction.CENTER
            else -> null
        }

    /** `true` se a coleta está valendo agora (alvo aceso); falso enquanto fala ou espera. */
    val collecting: Boolean
        get() = (step == Step.CALIBRATING && collector?.awaitingStart == false) || step == Step.TRIAL

    /** Esperando a pessoa girar o aparelho para [orientation]. */
    val waitingForOrientation: Boolean get() = step == Step.ASK_ORIENTATION || step == Step.WAIT_ORIENTATION

    /** Partes do roteiro: orientações ou etapas do teste de movimento. */
    private val partCount: Int get() = if (movement == null) orientations.size else 1 + movement.moves.size
    private val partIndex: Int get() = if (movement == null) orientationIndex else stageIndex

    /** Progresso geral 0…1 (calibração = 1/4 de cada parte; teste = 3/4). */
    val progress: Float
        get() {
            val perOrientation = when (step) {
                Step.CALIBRATION_PROMPT, Step.CALIBRATING -> 0.25f * ((collector?.targetIndex ?: 0) / 5f)
                Step.TRIAL_INTRO, Step.TRIAL, Step.TRIAL_CUE, Step.TRIAL_CENTER_PROMPT ->
                    0.25f + 0.75f * ((trial?.let { (it.finishedTargets + it.discarded).toFloat() / it.targets.size } ?: 0f))
                Step.ORIENTATION_DONE -> 1f
                else -> 0f
            }
            return if (step == Step.FINISHED) 1f else ((partIndex + perOrientation) / partCount).coerceIn(0f, 1f)
        }

    private val finished = ArrayList<OrientationResult>(2)
    private var orientationIndex = 0

    private var speechId = 0
    private var speechStartNanos = 0L
    private var speechDoneNanos = 0L
    private var afterSpeech: (() -> Unit)? = null
    private var lastPrompt: GuidedPrompt? = null

    private var settleStartNanos = NONE
    private var lastReminderNanos = NONE
    private var noFaceSinceNanos = NONE
    private var waitSinceNanos = NONE

    /** Último quadro ou, se depois dele, o último instante sem coleta (fala, pausa): a câmera pode reiniciar nesse tempo. */
    private var framelessSinceNanos = NONE

    private var collector: DirectionCalibrationCollector? = null
    private var calibration: DirectionCalibration? = null
    private val redoCount = HashMap<Direction, Int>()
    private var calibrationRestarts = 0
    private var partRotation = initialRotation
    private var interruptions = 0
    private var pauses = 0
    private var noVoicePauses = 0
    private val headZ = FloatSeries()
    private val headYaw = FloatSeries()
    private val headPitch = FloatSeries()
    private val faceX = FloatSeries()
    private val faceY = FloatSeries()

    /** Teste de movimento: 0 = parado, 1… = depois do movimento de mesmo número. */
    private var stageIndex = 0
    private var readings: MovementReadings? = null
    private var watcher: MovementWatcher? = null
    private var moveSinceNanos = NONE
    private var moveFaceWarned = false
    private var moveSettled = true

    private var trial: DirectionAccuracyTrial? = null
    private var blendEstimator: CalibratedDirectionEstimator? = null
    private var irisEstimator: CalibratedDirectionEstimator? = null
    private var centerPrompts = 0
    private var skippedCenterPrompts = 0
    private var restFrames = 0
    private var restCenteredBlend = 0
    private var restCenteredIris = 0
    private var lastTrialPhase = DirectionAccuracyTrial.Phase.REST
    private var lastFinishedTargets = 0
    private var lastDiscarded = 0
    private var consecutiveDiscards = 0
    private var centerPromptDoneNanos = NONE
    private var awaitingCenterPromptEnd = false
    private val restAxes = Array(2) { RestAxes() }

    private var pausedFrom: Step = Step.NOT_STARTED

    fun start() {
        if (step != Step.NOT_STARTED) return
        if (movement != null) {
            orientations = listOf(if (TestOrientation.LANDSCAPE.matches(rotation)) TestOrientation.LANDSCAPE else TestOrientation.PORTRAIT)
        }
        step = Step.PREPARATION
        speak(GuidedPrompt.Preparation) { askOrientation() }
    }

    /**
     * A fala [id] terminou (concluída, falhou ou foi parada). Falas antigas são ignoradas. [audible] = `false` quando
     * nenhuma voz falou (a cadeia caiu em texto + bipe): numa etapa de coleta o roteiro pausa com
     * [PauseReason.NO_VOICE], porque a pessoa teria de ler.
     */
    fun onSpeechDone(id: Int, audible: Boolean = true) {
        if (id != speechId || !speaking) return
        speaking = false
        speechDoneNanos = clock.nowNanos()
        markCenterPromptEnd()
        if (!audible && step in COLLECTION_STEPS) {
            noVoicePauses++
            pauseWith(PauseReason.NO_VOICE)
        }
    }

    fun onRotation(rotationDegrees: Int) {
        if (rotationDegrees == rotation) return
        rotation = rotationDegrees
        settleStartNanos = NONE
        if (step in COLLECTION_STEPS) interrupt()
    }

    /** Qualquer giro na calibração ou no teste: para tudo, avisa e refaz a calibração da parte quando voltar. */
    private fun interrupt() {
        interruptions++
        output.stopSpeech()
        speaking = false
        afterSpeech = null
        dropPart()
        step = Step.WAIT_ORIENTATION
        lastReminderNanos = clock.nowNanos()
        speak(
            if (stageIndex > 0) GuidedPrompt.MoveInterrupted
            else GuidedPrompt.Interrupted(orientation, flipped = orientation.matches(rotation)),
        ) {
            waitSinceNanos = clock.nowNanos()
        }
    }

    /** A parte recomeça: calibração nova, menos depois de um movimento, quando a etapa é repetida com a mesma. */
    private fun dropPart() {
        collector = null
        trial = null
        if (stageIndex == 0) calibration = null
    }

    fun onTick() {
        poll(null)
    }

    fun onFrame(f: FaceFeatures) {
        poll(f)
        if (speaking || afterSpeech != null) return
        if ((step == Step.CALIBRATING || step == Step.TRIAL) && f.facePresent) {
            headZ.add(f.headZ)
            headYaw.add(f.headYaw)
            headPitch.add(f.headPitch)
            faceX.add(f.faceX)
            faceY.add(f.faceY)
        }
        when (step) {
            Step.CALIBRATING -> onCalibrationFrame(f)
            Step.TRIAL -> onTrialFrame(f)
            else -> Unit
        }
    }

    /**
     * Pausa pelo botão, app em segundo plano ou falha da câmera ([PauseReason.NO_FRAMES], avisada por voz): para a fala;
     * [resume] recomeça a etapa atual do começo (depois de um movimento, pede o movimento e refaz os alvos da etapa).
     */
    fun pause(reason: PauseReason = PauseReason.USER) = pauseWith(reason)

    private fun pauseWith(reason: PauseReason) {
        if (step == Step.PAUSED || step == Step.FINISHED || step == Step.NOT_STARTED) return
        output.stopSpeech()
        speaking = false
        afterSpeech = null
        pausedFrom = step
        pauses++
        pauseReason = reason
        step = Step.PAUSED
        // Continuar ou sair falam por cima desta fala; o fim dela não muda nada na pausa.
        if (reason == PauseReason.NO_FRAMES) speak(GuidedPrompt.CameraStopped) {}
    }

    /** Sair na pausa sem perder as partes já prontas: acaba com o que há. Sem nenhuma parte pronta, não faz nada. */
    fun endEarly() {
        if (step != Step.PAUSED || finished.isEmpty()) return
        // Pausado na fala final da última parte, nada ficou por fazer: é um teste inteiro.
        finish(if (finished.size < partCount) EndReason.LEFT else null)
    }

    fun resume() {
        if (step != Step.PAUSED) return
        pauseReason = null
        // Girou durante a pausa (até 90° ↔ 270°): a parte em curso recomeça pela orientação (calibração nova).
        if (pausedFrom in COLLECTION_STEPS && rotation != partRotation) {
            interruptions++
            dropPart()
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
            Step.TRIAL_INTRO, Step.TRIAL, Step.TRIAL_CUE, Step.TRIAL_CENTER_PROMPT -> {
                val t = trial
                if (stageIndex > 0) {
                    // Na pausa a pessoa pode ter desfeito o movimento: a etapa recomeça como no giro, para não misturar posições.
                    dropPart()
                    startMove()
                } else if (t == null || pausedFrom == Step.TRIAL_INTRO) {
                    startTrial()
                } else {
                    t.restartCurrentTarget()
                    lastTrialPhase = t.phase
                    resetEstimators()
                    readings?.reset()
                    step = Step.TRIAL_INTRO
                    speak(GuidedPrompt.Resumed) { step = Step.TRIAL }
                }
            }
            Step.MOVE_PROMPT, Step.MOVE_WAIT -> startMove()
            Step.ORIENTATION_DONE -> nextPartOrFinish()
            else -> askOrientation()
        }
    }

    // --- fala --------------------------------------------------------------------------------------------------

    private fun markCenterPromptEnd() {
        if (awaitingCenterPromptEnd) {
            awaitingCenterPromptEnd = false
            centerPromptDoneNanos = speechDoneNanos
        }
    }

    private fun speak(prompt: GuidedPrompt, then: () -> Unit) {
        awaitingCenterPromptEnd = prompt == GuidedPrompt.LookCenter || prompt == GuidedPrompt.ReturnToCenter
        speechId++
        speaking = true
        speechStartNanos = clock.nowNanos()
        afterSpeech = then
        lastPrompt = prompt
        output.say(speechId, prompt)
    }

    /** Roda a ação pendente depois da fala + intervalo; cuida da espera pela orientação e da câmera parada. */
    private fun poll(f: FaceFeatures?) {
        val now = clock.nowNanos()
        if (f != null || !collecting) framelessSinceNanos = now
        if (speaking && now - speechStartNanos >= config.speechTimeoutMillis * MILLI) {
            speaking = false
            speechDoneNanos = now
            markCenterPromptEnd()
        }
        if (!speaking) {
            val action = afterSpeech
            if (action != null && now - speechDoneNanos >= config.gapAfterSpeechMillis * MILLI) {
                afterSpeech = null
                action()
            }
        }
        if (step == Step.WAIT_ORIENTATION && !speaking && afterSpeech == null) waitOrientation(f, now)
        if (step == Step.MOVE_WAIT && !speaking && afterSpeech == null) waitMove(f, now)
        if (collecting && now - framelessSinceNanos >= config.noFramesMillis * MILLI) pauseWith(PauseReason.NO_FRAMES)
    }

    // --- orientação --------------------------------------------------------------------------------------------

    private fun askOrientation() {
        // No teste de movimento vale a orientação em que o aparelho já está: só confere e segue.
        if (movement != null) return beginWait()
        step = Step.ASK_ORIENTATION
        speak(GuidedPrompt.AskOrientation(orientation, part = orientationIndex + 1)) { beginWait() }
    }

    private fun beginWait() {
        step = Step.WAIT_ORIENTATION
        settleStartNanos = NONE
        noFaceSinceNanos = NONE
        lastReminderNanos = NONE
        waitSinceNanos = clock.nowNanos()
    }

    private fun waitOrientation(f: FaceFeatures?, now: Long) {
        val overdue = now - waitSinceNanos >= config.maxWaitMillis * MILLI
        // Passado o limite, nenhum lembrete começa: com fala demorada, um emendaria no outro e o fim nunca chegaria.
        checkOrientationAndFace(f, now, mayRemind = !overdue)
        // Depois da conferência: quem ficou pronto agora segue.
        if (overdue && step == Step.WAIT_ORIENTATION) finish(EndReason.WAIT_LIMIT)
    }

    private fun checkOrientationAndFace(f: FaceFeatures?, now: Long, mayRemind: Boolean) {
        if (!rotationOk) {
            settleStartNanos = NONE
            noFaceSinceNanos = NONE
            if (mayRemind && (lastReminderNanos == NONE || now - lastReminderNanos >= config.reminderMillis * MILLI)) {
                lastReminderNanos = now
                speak(if (stageIndex > 0) GuidedPrompt.MoveInterrupted else GuidedPrompt.WrongOrientation(orientation)) {}
            }
            return
        }
        if (f == null) return // só quadros decidem se o rosto está visível
        if (!f.facePresent) {
            settleStartNanos = NONE
            if (noFaceSinceNanos == NONE) noFaceSinceNanos = now
            val warnDue = mayRemind && now - noFaceSinceNanos >= config.noFaceWarnMillis * MILLI &&
                (lastReminderNanos == NONE || now - lastReminderNanos >= config.reminderMillis * MILLI)
            if (warnDue) {
                lastReminderNanos = now
                speak(GuidedPrompt.NoFace) {}
            }
            return
        }
        noFaceSinceNanos = NONE
        if (settleStartNanos == NONE) settleStartNanos = now
        if (now - settleStartNanos >= config.orientationSettleMillis * MILLI) {
            if (stageIndex > 0) startMove() else startCalibration()
        }
    }

    // --- calibração --------------------------------------------------------------------------------------------

    private fun startCalibration() {
        collector = DirectionCalibrationCollector(DirectionCalibrationCollector.Config(pacedByCaller = true, estimator = config.estimator))
        calibration = null
        redoCount.clear()
        partRotation = rotation
        clearPose()
        step = Step.CALIBRATION_INTRO
        speak(GuidedPrompt.CalibrationIntro) { promptCalibrationTarget(repeat = false) }
    }

    private fun clearPose() {
        for (s in listOf(headZ, headYaw, headPitch, faceX, faceY)) s.clear()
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
            DirectionCalibrationCollector.State.RUNNING -> if (c.awaitingStart) {
                val afterSide = c.attempt == 1 && c.targetIndex > 0 && c.targets[c.targetIndex - 1] != Direction.CENTER
                if (afterSide) {
                    step = Step.CALIBRATION_PROMPT
                    speak(GuidedPrompt.ReturnToCenter) { promptCalibrationTarget(repeat = false) }
                } else {
                    promptCalibrationTarget(repeat = c.attempt > 1)
                }
            }
            DirectionCalibrationCollector.State.FAILED -> {
                collector = null
                if (calibrationRestarts >= config.maxCalibrationRestarts) {
                    finishOrientation(null)
                } else {
                    calibrationRestarts++
                    step = Step.CALIBRATION_INTRO
                    speak(GuidedPrompt.CalibrationRestart) { startCalibration() }
                }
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

    // --- movimento ---------------------------------------------------------------------------------------------

    /** Pede o movimento da etapa e espera ele parar; na rotação errada, primeiro espera a da calibração. */
    private fun startMove() {
        val plan = movement ?: return
        if (rotation != partRotation) {
            interruptions++
            return askOrientation()
        }
        val move = plan.moves[stageIndex - 1]
        moveFaceWarned = false
        step = Step.MOVE_PROMPT
        speak(GuidedPrompt.Move(move)) {
            step = Step.MOVE_WAIT
            watcher = MovementWatcher(move, calibration?.neutralPose, plan.settleMillis)
            moveSinceNanos = clock.nowNanos()
        }
    }

    private fun waitMove(f: FaceFeatures?, now: Long) {
        val plan = movement ?: return
        val w = watcher ?: return
        val done = f != null && w.update(f, now)
        if (!done && now - moveSinceNanos < plan.maxWaitMillis * MILLI) return
        if (!done && !w.seesFace && !moveFaceWarned) {
            // O celular pode ter saído de frente do rosto: avisa e espera só mais uma vez.
            moveFaceWarned = true
            speak(GuidedPrompt.NoFace) { moveSinceNanos = clock.nowNanos() }
            return
        }
        moveSettled = done
        startTrial()
    }

    // --- teste -------------------------------------------------------------------------------------------------

    private fun startTrial() {
        val cal = calibration ?: return startCalibration()
        trial = DirectionAccuracyTrial(
            seed + partIndex, scoreBlendshapes = cal.blendshapes != null,
            config = movement?.trial ?: config.trial, scoreCompensated = movement != null,
        )
        val blend = CalibratedDirectionEstimator(cal, SignalVariant.BLENDSHAPES, config.estimator)
        val iris = CalibratedDirectionEstimator(cal, SignalVariant.IRIS_ONLY, config.estimator)
        blendEstimator = blend
        irisEstimator = iris
        if (movement != null) {
            val params = PoseCompensationParams.forScreen(movement.screenLongSideCm, partRotation)
            readings = MovementReadings(cal, blend, iris, config.estimator, params)
            clearPose() // a pose de cada etapa é a da medida, não a da calibração
        }
        centerPrompts = 0
        skippedCenterPrompts = 0
        restFrames = 0
        restCenteredBlend = 0
        restCenteredIris = 0
        lastTrialPhase = DirectionAccuracyTrial.Phase.REST
        lastFinishedTargets = 0
        lastDiscarded = 0
        consecutiveDiscards = 0
        restAxes.forEach { it.clear() }
        step = Step.TRIAL_INTRO
        speak(if (stageIndex > 0) GuidedPrompt.HoldStill else GuidedPrompt.TrialIntro) { step = Step.TRIAL }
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
        // Centro neutro: as duas variantes pontuadas precisam estar no centro (nenhuma decide sozinha); cada eixo pelo
        // sinal calibrado ou pelo piso de ruído do neutro (CenterStabilityPolicy).
        val policy = config.centerPolicy
        val centeredBlend = t.scoreBlendshapes && policy.isCentered(blend)
        val centeredIris = policy.isCentered(iris)
        if (t.phase == DirectionAccuracyTrial.Phase.REST) {
            restFrames++
            if (centeredBlend) restCenteredBlend++
            if (centeredIris) restCenteredIris++
            if (t.scoreBlendshapes) restAxes[0].add(blend, policy)
            restAxes[1].add(iris, policy)
        }
        val r = readings
        if (r == null) {
            t.onFrame(f.tsNanos, b, i, (!t.scoreBlendshapes || centeredBlend) && centeredIris)
        } else {
            val still = r.update(f)
            t.onFrame(f.tsNanos, b, i, still, r.blendDirection, r.irisDirection)
            if (t.phase == DirectionAccuracyTrial.Phase.CUE) r.centerAccepted()
        }
        if (t.discarded > lastDiscarded) {
            lastDiscarded = t.discarded
            consecutiveDiscards++
            if (consecutiveDiscards >= config.maxConsecutiveDiscards && t.phase != DirectionAccuracyTrial.Phase.DONE) {
                // Centro instável há vários alvos: encerra a parte em vez de seguir pedindo o centro.
                return finishOrientation(t, centerUnstable = true)
            }
        }
        if (t.finishedTargets > lastFinishedTargets) {
            consecutiveDiscards = 0
            lastFinishedTargets = t.finishedTargets
            val primaryVariant = if (t.scoreBlendshapes) SignalVariant.BLENDSHAPES else SignalVariant.IRIS_ONLY
            // Movimento: vale qualquer leitura, para o bipe não depender de uma delas.
            val hit = if (movement != null) t.anyLastHit else t.lastHit(primaryVariant)
            output.beep(if (hit) GuidedBeep.HIT else GuidedBeep.MISS)
        }
        val phase = t.phase
        if (phase == DirectionAccuracyTrial.Phase.TARGET && lastTrialPhase != DirectionAccuracyTrial.Phase.TARGET) {
            output.beep(GuidedBeep.TARGET)
        }
        lastTrialPhase = phase
        when (phase) {
            DirectionAccuracyTrial.Phase.CUE -> {
                // O lado é falado antes; o tempo do alvo só corre depois da fala (+ intervalo), com bipe.
                val target = t.currentTarget ?: return
                step = Step.TRIAL_CUE
                speak(GuidedPrompt.TrialCue(target)) {
                    t.beginTargetAfterCue()
                    output.beep(GuidedBeep.TARGET)
                    lastTrialPhase = t.phase
                    step = Step.TRIAL
                }
            }
            // Fim do alvo: o bipe de acerto/erro já diz "volte ao centro" (introdução); sem fala, o descanso começa já.
            DirectionAccuracyTrial.Phase.REST -> Unit
            DirectionAccuracyTrial.Phase.HOLD -> {
                val sinceLast = if (centerPromptDoneNanos == NONE) Long.MAX_VALUE else clock.nowNanos() - centerPromptDoneNanos
                if (sinceLast < config.centerPromptGapMillis * MILLI) {
                    // Aviso de centro há pouco: não repete em sequência; a nova tentativa começa sem fala.
                    skippedCenterPrompts++
                    t.resumeAfterCenterPrompt()
                    lastTrialPhase = t.phase
                } else {
                    centerPrompts++
                    step = Step.TRIAL_CENTER_PROMPT
                    speak(GuidedPrompt.LookCenter) {
                        t.resumeAfterCenterPrompt()
                        lastTrialPhase = t.phase
                        step = Step.TRIAL
                    }
                }
            }
            DirectionAccuracyTrial.Phase.DONE -> finishOrientation(t)
            else -> Unit
        }
    }

    /**
     * Fecha a parte; [t] `null` = calibração desistida (sem teste). [centerUnstable] = encerrada antes por alvos
     * seguidos descartados ([Config.maxConsecutiveDiscards]); os alvos que faltavam ficam em
     * [OrientationResult.targetsNotRun].
     */
    private fun finishOrientation(t: DirectionAccuracyTrial?, centerUnstable: Boolean = false) {
        val cal = if (t == null) null else calibration ?: return
        fun fraction(n: Int) = if (restFrames == 0) Float.NaN else n.toFloat() / restFrames
        val pose = HeadPoseSummary(headZ.median(), headYaw.median(), headPitch.median(), headZ.size, faceX.median(), faceY.median())
        val result = OrientationResult(
            orientation = orientation,
            rotationDegrees = partRotation,
            calibration = cal,
            redoneSides = HashMap(redoCount),
            weakSides = cal?.weakSides(config.estimator) ?: emptySet(),
            weakSidesByVariant = cal?.let { c ->
                SignalVariant.entries.filter { c.forVariant(it) != null }.associateWith { c.weakSides(it, config.estimator) }
            } ?: emptyMap(),
            calibrationRestarts = calibrationRestarts,
            results = t?.results() ?: emptyList(),
            discarded = t?.discarded ?: 0,
            discardedByDirection = t?.discardedByDirection ?: emptyMap(),
            centerPrompts = centerPrompts,
            partIndex = partIndex,
            interruptions = interruptions,
            pauses = pauses,
            noVoicePauses = noVoicePauses,
            centerFractionByVariant = if (t == null) emptyMap() else buildMap {
                if (t.scoreBlendshapes) put(SignalVariant.BLENDSHAPES, fraction(restCenteredBlend))
                put(SignalVariant.IRIS_ONLY, fraction(restCenteredIris))
            },
            headPose = pose,
            stoppedForUnstableCenter = centerUnstable,
            skippedCenterPrompts = skippedCenterPrompts,
            targetsNotRun = if (t == null) 0 else (t.targets.size - t.finishedTargets - t.discarded).coerceAtLeast(0),
            centerAxes = if (t == null) emptyMap() else buildMap {
                if (t.scoreBlendshapes) put(SignalVariant.BLENDSHAPES, restAxes[0].stats(config.centerPolicy.threshold))
                put(SignalVariant.IRIS_ONLY, restAxes[1].stats(config.centerPolicy.threshold))
            },
            movement = if (movement == null || cal == null) null else MovementStage(
                movement = if (stageIndex == 0) null else movement.moves[stageIndex - 1],
                poseChange = cal.neutralPose?.takeIf { it.isUsable && pose.frames > 0 }?.let {
                    NeutralPose(
                        headYaw = pose.yawMedian - it.headYaw, headPitch = pose.pitchMedian - it.headPitch,
                        headZ = pose.headZMedian - it.headZ, faceX = pose.faceXMedian - it.faceX, faceY = pose.faceYMedian - it.faceY,
                    )
                },
                centerShift = readings?.centerShift() ?: emptyMap(),
                settled = stageIndex == 0 || moveSettled,
            ),
        )
        finished += result
        trial = null
        collector = null
        output.beep(GuidedBeep.END)
        output.orientationFinished(result)
        step = Step.ORIENTATION_DONE
        // Entre as etapas do teste de movimento, a próxima fala já é o próximo movimento.
        if (movement != null && t != null && !centerUnstable) return nextPartOrFinish()
        val closing = when {
            t == null -> GuidedPrompt.CalibrationGaveUp
            centerUnstable -> GuidedPrompt.CenterUnstable
            else -> GuidedPrompt.OrientationDone(orientation)
        }
        speak(closing) { nextPartOrFinish() }
    }

    private fun nextPartOrFinish() {
        if (movement != null) {
            // Sem calibração não há o que comparar: acaba aqui.
            if (calibration == null || stageIndex >= movement.moves.size) return finish(null)
            stageIndex++
            interruptions = 0
            pauses = 0
            noVoicePauses = 0
            startMove()
            return
        }
        if (orientationIndex + 1 < orientations.size) {
            orientationIndex++
            calibration = null
            calibrationRestarts = 0
            interruptions = 0
            pauses = 0
            noVoicePauses = 0
            centerPrompts = 0
            askOrientation()
        } else {
            finish(null)
        }
    }

    /** Fim do roteiro; [reason] `null` = todas as partes rodaram. */
    private fun finish(reason: EndReason?) {
        collector = null
        trial = null
        pauseReason = null
        endReason = reason
        step = Step.FINISHED
        speak(if (reason == null) GuidedPrompt.Finished else GuidedPrompt.EndedEarly(reason)) {}
    }

    private companion object {
        const val NONE = Long.MIN_VALUE
        const val MILLI = 1_000_000L
        val COLLECTION_STEPS = setOf(
            Step.CALIBRATION_INTRO, Step.CALIBRATION_PROMPT, Step.CALIBRATING,
            Step.TRIAL_INTRO, Step.TRIAL, Step.TRIAL_CUE, Step.TRIAL_CENTER_PROMPT, Step.MOVE_PROMPT, Step.MOVE_WAIT,
        )
    }
}

/** Agregados do centro no descanso de uma variante (para [CenterAxisStats]); só em RAM. */
internal class RestAxes {
    private var frames = 0
    private var hCentered = 0
    private var vCentered = 0
    private var noSignal = 0
    private val hAbs = FloatSeries()
    private val vAbs = FloatSeries()

    fun add(e: CalibratedDirectionEstimator, policy: CenterStabilityPolicy) {
        frames++
        val h = e.lastNormalizedHorizontal
        val v = e.lastNormalizedVertical
        if (h.isNaN() || v.isNaN() || e.lastEyesClosed) noSignal++
        if (policy.horizontalCentered(e)) hCentered++
        if (policy.verticalCentered(e)) vCentered++
        hAbs.add(kotlin.math.abs(h))
        vAbs.add(kotlin.math.abs(v))
    }

    fun clear() {
        frames = 0
        hCentered = 0
        vCentered = 0
        noSignal = 0
        hAbs.clear()
        vAbs.clear()
    }

    fun stats(threshold: Float): CenterAxisStats {
        fun frac(n: Int) = if (frames == 0) Float.NaN else n.toFloat() / frames
        return CenterAxisStats(frac(hCentered), frac(vCentered), hAbs.median(), vAbs.median(), frac(noSignal), threshold)
    }
}

/** Série de floats em RAM (só para medianas de uma parte); valores não finitos são ignorados. Nunca gravada. */
internal class FloatSeries {
    private var values = FloatArray(256)
    var size: Int = 0
        private set

    fun add(v: Float) {
        if (!v.isFinite()) return
        if (size == values.size) values = values.copyOf(size * 2)
        values[size++] = v
    }

    fun addAll(other: FloatSeries) {
        for (i in 0 until other.size) add(other.values[i])
    }

    fun clear() {
        size = 0
    }

    fun median(): Float {
        if (size == 0) return Float.NaN
        val sorted = values.copyOf(size)
        sorted.sort()
        return if (size % 2 == 1) sorted[size / 2] else (sorted[size / 2 - 1] + sorted[size / 2]) / 2f
    }
}
