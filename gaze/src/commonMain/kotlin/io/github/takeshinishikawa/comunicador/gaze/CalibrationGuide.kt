package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.DirectionMode
import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.model.StoredCalibration
import io.github.takeshinishikawa.comunicador.core.ui.CalibrationUi

/**
 * Roteiro por voz da calibração do app: fala para onde olhar, espera a fala acabar, colhe com
 * [DirectionCalibrationCollector], dá um bipe e segue. Sem tela, áudio nem corrotina: quem usa entrega quadros e tempo,
 * fala o que [Output] pedir e mostra [ui].
 *
 * - **Sem voz funciona igual:** a instrução está em [ui]; se ninguém ouviu, há [Config.readMillis] para ler.
 * - **Toda espera tem limite:** fala que não termina, rosto ou quadros que não vêm, e o roteiro inteiro. Quando estoura,
 *   termina numa falha com motivo, que some sozinha: ninguém fica preso nesta tela.
 * - **Lado fraco** (na leitura de [Config.variant]) é refeito sozinho uma vez. Se sobrar só o de baixo, a calibração já vale
 *   ([Output.calibrated]) e a tela oferece refazer por [Config.choiceMillis]; outro lado fraco é falha, e o que valia antes continua valendo. Estourar um
 *   limite enquanto só o de baixo é refeito dá no mesmo que ele sair fraco de novo: a coleta já completa não se perde.
 * - **Só vertical** ([DirectionMode.TWO_VERTICAL] em [start]): pede só meio, cima e baixo. Aí BAIXO é metade do que a pessoa tem: fraco, é
 *   falha, também quando um limite estoura.
 * - **Celular baixo, alto, de lado ou torto** ([PhoneAdvice]): dito uma vez, antes do primeiro alvo, com um tempo curto para
 *   arrumar ([Config.adviceMillis]). Só orienta: com o celular como estava, a calibração segue. Bem posto, não gasta tempo nenhum.
 * - **Sem a posição do rosto a calibração não vale:** é a referência de [PositionGuard]. O meio é refeito, e depois falha com motivo.
 * - **Duas bases de tempo:** `nowNanos` é o `Clock`; a coleta anda pelo `tsNanos` dos quadros.
 *
 * Uma thread por vez. Quem usa chama [start] de novo (ou [rotated]) quando a tela gira.
 */
class CalibrationGuide(private val output: Output, private val config: Config = Config()) {
    /** O que o roteiro manda fazer. Nenhuma chamada pode reentrar no roteiro antes de voltar. */
    interface Output {
        /** Fala [text] e, no fim (ou na falha), chama [speechEnded] com o mesmo [id]. */
        fun say(id: Int, text: String)

        /** Para a fala do roteiro. */
        fun stopVoice()
        fun beep(beep: Beep)

        /** Calibração pronta para usar e guardar. */
        fun calibrated(calibration: DirectionCalibration)
    }

    enum class Beep { TARGET_DONE, FINISHED, FAILED }

    data class Config(
        val collector: DirectionCalibrationCollector.Config = DirectionCalibrationCollector.Config(pacedByCaller = true, requirePose = true),
        /** Leitura que decide o lado fraco: a que quem usa vai usar; `null` = a principal da calibração. */
        val variant: SignalVariant? = null,
        /** Do fim da fala ao começo da coleta. */
        val afterSpeechMillis: Long = 200L,
        /** Mínimo com a instrução na tela quando nenhuma voz falou. */
        val readMillis: Long = 1_800L,
        /** Fala que não termina: desiste dela. Depois da primeira, as próximas só têm [hungSpeechLimitMillis]. */
        val speechLimitMillis: Long = 10_000L,
        val hungSpeechLimitMillis: Long = 3_000L,
        /** Sem quadro por este tempo no meio de um alvo, o alvo recomeça. */
        val frameGapMillis: Long = 1_000L,
        /** Espera por rosto ou quadros: avisa depois de [faceHintMillis] e falha em [faceLimitMillis]. */
        val faceHintMillis: Long = 1_500L,
        val faceLimitMillis: Long = 15_000L,
        val totalLimitMillis: Long = 90_000L,
        /** Quanto ficam na tela a oferta de refazer e a falha. */
        val choiceMillis: Long = 12_000L,
        val failureMillis: Long = 30_000L,
        /** Depois do conselho de posição: espera até tanto, ou até o celular mexer e parar por [adviceStillMillis]. */
        val adviceMillis: Long = 5_000L,
        val adviceStillMillis: Long = 1_000L,
    ) {
        init {
            require(collector.requirePose) { "sem a posição do rosto não há trava" }
            require(collector.pacedByCaller) { "a coleta precisa esperar a fala" }
        }
    }

    private enum class Phase { IDLE, SPEAKING, ADVISING, BEFORE_TARGET, WAITING_FACE, COLLECTING, CHOOSING, FAILED }

    private var phase = Phase.IDLE
    private var mode = DEFAULT_MODE
    private var collector = DirectionCalibrationCollector(config.collector)
    private val redone = HashSet<Direction>()
    private var startedAt = 0L
    private var phaseAt = 0L
    private var beginAt = 0L
    private var lastFrameAt = NEVER
    private var lastFaceAt = NEVER
    private var hinted = false
    private var voiceHung = false
    private var speechId = 0

    // Como o celular está posto, visto durante "Vamos calibrar.".
    private val yaw = FloatSeries()
    private val pitch = FloatSeries()
    private val roll = FloatSeries()
    private var advised = false
    private val still = StillPose()
    private var moved = false

    /** O que mostrar; `null` = nada em curso. */
    var ui: CalibrationUi? = null
        private set

    val isActive: Boolean get() = phase != Phase.IDLE

    /** Pedindo ou colhendo alvos, e não à espera de uma decisão. */
    val isCollecting: Boolean get() = isActive && phase != Phase.CHOOSING && phase != Phase.FAILED

    /**
     * A coleta que acabou de falhar só por ESQUERDA e/ou DIREITA, já sem o horizontal: serve para [DirectionMode.TWO_VERTICAL] sem medir de
     * novo. `null` = a falha foi outra, ou não há falha à mostra.
     */
    val verticalOfFailed: DirectionCalibration?
        get() {
            val weak = ui?.weakSides.orEmpty()
            if (phase != Phase.FAILED || weak.isEmpty() || !SIDEWAYS.containsAll(weak)) return null
            return collector.result?.takeIf { isUsable(it, DirectionMode.TWO_VERTICAL) }?.verticalOnly()
        }

    /** Começa do zero, mesmo com outra coleta em curso. Vale para [mode] até o próximo [start]; só [DirectionMode.TWO_VERTICAL] muda o roteiro. */
    fun start(nowNanos: Long, mode: DirectionMode = DEFAULT_MODE) {
        this.mode = mode
        advised = false
        begin(nowNanos, "Vamos calibrar.")
    }

    /** A tela girou: a coleta recomeça na posição nova; um resultado à espera de decisão é da posição antiga e fecha. */
    fun rotated(nowNanos: Long) {
        when (phase) {
            Phase.IDLE -> Unit
            Phase.CHOOSING, Phase.FAILED -> cancel()
            else -> begin(nowNanos, "O celular girou.")
        }
    }

    /** Refaz um lado e mantém o resto. Sem coleta terminada para aproveitar, ou para o centro ou um lado que o modo não colhe, começa do zero. */
    fun redo(side: Direction, nowNanos: Long) {
        val waitingDecision = phase == Phase.CHOOSING || phase == Phase.FAILED
        if (!waitingDecision || collector.state != DirectionCalibrationCollector.State.DONE || side == Direction.CENTER || side !in collector.targets) {
            start(nowNanos, mode)
            return
        }
        startedAt = nowNanos
        collector.redo(side)
        prompt(nowNanos, "De novo.")
    }

    /** Sai na hora. O que [Output.calibrated] já entregou continua valendo. */
    fun cancel() {
        if (phase == Phase.IDLE) return
        close()
        output.stopVoice()
    }

    /** Termina já em falha, com o motivo que quem usa conhece (ex.: sem permissão da câmera). Como em [start], [redo] e [rotated] passam a valer para [mode]. */
    fun fail(message: String, nowNanos: Long, mode: DirectionMode = this.mode) {
        if (mode != this.mode) {
            this.mode = mode
            collector = newCollector() // a coleta do outro modo não se aproveita
        }
        fail(message, emptySet(), nowNanos)
    }

    /** A fala [id] acabou; [audible] = alguma voz falou. Notícia de fala antiga é ignorada. */
    fun speechEnded(id: Int, audible: Boolean, nowNanos: Long) {
        if (id != speechId || (phase != Phase.SPEAKING && phase != Phase.ADVISING)) return
        val read = if (audible) nowNanos else maxOf(nowNanos, phaseAt + config.readMillis * NANOS_PER_MILLI)
        beginAt = read + config.afterSpeechMillis * NANOS_PER_MILLI
        if (phase == Phase.SPEAKING) phase = Phase.BEFORE_TARGET
    }

    fun onFrame(f: FaceFeatures, nowNanos: Long) {
        if (phase == Phase.IDLE) return
        lastFrameAt = nowNanos
        if (f.facePresent) lastFaceAt = nowNanos
        if (!advised && f.facePresent) {
            yaw.add(f.headYaw)
            pitch.add(f.headPitch)
            roll.add(f.headRoll)
        }
        if (phase == Phase.ADVISING && still.update(f, nowNanos)) moved = true
        if (phase == Phase.COLLECTING) collect(f, nowNanos) else onTick(nowNanos)
    }

    /** O tempo andou, com ou sem quadros: chame a cada ~100–250 ms. */
    fun onTick(nowNanos: Long) {
        val inPhase = (nowNanos - phaseAt) / NANOS_PER_MILLI
        when (phase) {
            Phase.IDLE -> return
            Phase.CHOOSING -> if (inPhase >= config.choiceMillis) close()
            Phase.FAILED -> if (inPhase >= config.failureMillis) close()
            else -> if ((nowNanos - startedAt) / NANOS_PER_MILLI >= config.totalLimitMillis) {
                giveUp("Demorou demais. Confira a luz e a posição do celular.", nowNanos)
                return
            }
        }
        when (phase) {
            Phase.SPEAKING -> if (inPhase >= if (voiceHung) config.hungSpeechLimitMillis else config.speechLimitMillis) {
                voiceHung = true
                output.stopVoice()
                beginAt = nowNanos
                phase = Phase.BEFORE_TARGET
            }
            Phase.ADVISING -> {
                val limit = if (voiceHung) config.hungSpeechLimitMillis else config.speechLimitMillis
                if (beginAt == NEVER && inPhase >= limit) {
                    voiceHung = true
                    output.stopVoice()
                    beginAt = nowNanos
                }
                val settled = moved && still.millis(nowNanos) >= config.adviceStillMillis
                if (beginAt != NEVER && nowNanos >= beginAt && (settled || since(beginAt, nowNanos) >= config.adviceMillis)) prompt(nowNanos)
            }
            Phase.BEFORE_TARGET -> if (nowNanos >= beginAt && !advise(nowNanos)) {
                if (seesFace(nowNanos)) beginTarget(nowNanos) else waitForFace(nowNanos)
            }
            Phase.WAITING_FACE -> when {
                seesFace(nowNanos) -> if (hinted) prompt(nowNanos) else beginTarget(nowNanos)
                inPhase >= config.faceLimitMillis -> giveUp(
                    if (since(lastFrameAt, nowNanos) < config.frameGapMillis) "Não vi o rosto. Fique de frente para a câmera."
                    else "A câmera não mandou imagem.",
                    nowNanos,
                )
                !hinted && inPhase >= config.faceHintMillis -> {
                    hinted = true
                    tell("Não vejo seu rosto. Fique de frente para a câmera.")
                }
            }
            Phase.COLLECTING -> if (since(lastFrameAt, nowNanos) >= config.frameGapMillis) {
                collector.restartCurrentTarget()
                waitForFace(nowNanos)
            }
            else -> Unit
        }
    }

    private fun newCollector() = DirectionCalibrationCollector(config.collector.copy(verticalOnly = mode == DirectionMode.TWO_VERTICAL))

    private fun begin(nowNanos: Long, opening: String) {
        collector = newCollector()
        redone.clear()
        voiceHung = false
        startedAt = nowNanos
        lastFrameAt = NEVER
        lastFaceAt = NEVER
        listOf(yaw, pitch, roll).forEach { it.clear() }
        prompt(nowNanos, opening)
    }

    /** `true` = há o que arrumar na posição do celular, e o roteiro espera um pouco antes do primeiro alvo. */
    private fun advise(nowNanos: Long): Boolean {
        if (advised) return false
        advised = true
        val advice = if (yaw.size < MIN_POSES) null else PhoneAdvice.of(yaw.median(), pitch.median(), roll.median())
        if (advice == null) return false
        phase = Phase.ADVISING
        phaseAt = nowNanos
        beginAt = NEVER
        still.reset()
        moved = false
        tell(advice.text)
        return true
    }

    private fun prompt(nowNanos: Long, opening: String? = null) {
        val target = collector.currentTarget
        val text = listOfNotNull(opening, instruction(target)).joinToString(" ")
        phase = Phase.SPEAKING
        phaseAt = nowNanos
        ui = CalibrationUi(target, instruction(target))
        output.say(++speechId, text)
    }

    /** Fala e mostra algo que não é instrução de alvo; o fim desta fala não move o roteiro. */
    private fun tell(text: String) {
        ui = CalibrationUi(null, text)
        output.say(++speechId, text)
    }

    private fun beginTarget(nowNanos: Long) {
        collector.beginTarget()
        phase = Phase.COLLECTING
        phaseAt = nowNanos
    }

    private fun waitForFace(nowNanos: Long) {
        phase = Phase.WAITING_FACE
        phaseAt = nowNanos
        hinted = false
    }

    private fun collect(f: FaceFeatures, nowNanos: Long) {
        val target = collector.currentTarget
        collector.onFrame(f)
        when {
            collector.state == DirectionCalibrationCollector.State.FAILED ->
                fail(
                    if (collector.lacksPose) "Não consegui ver a posição do rosto. Fique de frente para a câmera."
                    else "Não consegui ver bem os olhos. Confira a luz e a posição do celular.",
                    nowNanos,
                )
            collector.state == DirectionCalibrationCollector.State.DONE -> decide(nowNanos)
            !collector.awaitingStart -> onTick(nowNanos) // o limite do roteiro inteiro vale também com quadros chegando
            collector.currentTarget == target -> prompt(nowNanos, "De novo.")
            else -> {
                output.beep(Beep.TARGET_DONE)
                prompt(nowNanos)
            }
        }
    }

    private fun decide(nowNanos: Long) {
        val calibration = checkNotNull(collector.result)
        val weak = weakSidesOf(calibration)
        val again = weak.firstOrNull { it !in redone }
        when {
            weak.isEmpty() -> {
                close()
                output.beep(Beep.FINISHED)
                output.calibrated(calibration)
                output.say(++speechId, "Pronto.")
            }
            // Três ou quatro lados fracos não são azar de um alvo: refazer um por um só gastaria o tempo da pessoa.
            again != null && weak.size <= MAX_AUTO_REDO -> {
                redone += again
                output.beep(Beep.TARGET_DONE)
                collector.redo(again)
                prompt(nowNanos, "De novo.")
            }
            isUsable(weak, mode) -> acceptWithoutDown(calibration, nowNanos)
            else -> fail("Alguns lados ficaram fracos. Olhe bem para a borda da tela.", weak, nowNanos)
        }
    }

    /** Os lados fracos entre os que o modo usa. */
    private fun weakSidesOf(calibration: DirectionCalibration): Set<Direction> =
        calibration.weakSides(config.variant ?: calibration.primaryVariant, config.collector.estimator).usedIn(mode)

    private fun acceptWithoutDown(calibration: DirectionCalibration, nowNanos: Long) {
        phase = Phase.CHOOSING
        phaseAt = nowNanos
        output.beep(Beep.FINISHED)
        output.calibrated(calibration)
        tell("Pronto, mas olhar para baixo ficou fraco.")
        ui = CalibrationUi(
            step = null,
            message = "Já dá para usar, mas olhar para baixo ficou fraco: o que estiver embaixo pode precisar do toque. " +
                "Refaça esse lado, ou espere e as frases abrem sozinhas.",
            weakSides = ONLY_DOWN,
        )
    }

    /** Um limite estourou no meio desta coleta. Se ela já tinha terminado e só faltava melhorar o lado de baixo, vale. */
    private fun giveUp(message: String, nowNanos: Long) {
        val collected = collector.result
        if (collected != null && weakSidesOf(collected).let { it == ONLY_DOWN && isUsable(it, mode) }) acceptWithoutDown(collected, nowNanos)
        else fail(message, nowNanos)
    }

    private fun fail(message: String, weakSides: Set<Direction>, nowNanos: Long) {
        phase = Phase.FAILED
        phaseAt = nowNanos
        output.beep(Beep.FAILED)
        tell("Não deu certo. $message")
        ui = CalibrationUi(null, message, failed = true, weakSides = weakSides)
    }

    private fun close() {
        phase = Phase.IDLE
        ui = null
        speechId++
    }

    private fun seesFace(nowNanos: Long) = since(lastFaceAt, nowNanos) < FRESH_FACE_MILLIS

    private fun since(instant: Long, nowNanos: Long): Long =
        if (instant == NEVER) Long.MAX_VALUE else (nowNanos - instant) / NANOS_PER_MILLI

    companion object {
        private const val NEVER = Long.MIN_VALUE
        private const val NANOS_PER_MILLI = 1_000_000L
        private const val FRESH_FACE_MILLIS = 500L
        private const val MAX_AUTO_REDO = 2
        private const val MIN_POSES = 5
        private val ONLY_DOWN = setOf(Direction.DOWN)

        /** O roteiro de sempre, com os quatro lados. */
        private val DEFAULT_MODE = DirectionMode.THREE
        private val SIDEWAYS = setOf(Direction.LEFT, Direction.RIGHT)

        private fun Set<Direction>.usedIn(mode: DirectionMode) = if (mode == DirectionMode.TWO_VERTICAL) this - SIDEWAYS else this

        /**
         * Uma calibração com estes lados fracos ainda vale em [mode]? Só sem nenhum, ou só com o de baixo (com aviso). Em
         * [DirectionMode.TWO_VERTICAL], ESQUERDA e DIREITA não importam e BAIXO é obrigatório.
         */
        fun isUsable(weakSides: Set<Direction>, mode: DirectionMode = DEFAULT_MODE): Boolean =
            weakSides.usedIn(mode).let { it.isEmpty() || (it == ONLY_DOWN && mode != DirectionMode.TWO_VERTICAL) }

        /**
         * Esta calibração, recém-colhida ou guardada, serve para o app em [mode]? Também precisa da posição do rosto, sem a qual não há
         * [PositionGuard]. A só vertical não serve para quatro lados; a de quatro lados que serve para [DirectionMode.TWO_VERTICAL] ainda
         * lê os lados: passe-a por [DirectionCalibration.verticalOnly] antes de usar.
         */
        fun isUsable(calibration: DirectionCalibration, mode: DirectionMode = DEFAULT_MODE): Boolean =
            isUsable(AppDirectionReading.weakSides(calibration), mode) && calibration.neutralPose?.isUsable == true

        private fun instruction(target: Direction): String = when (target) {
            Direction.UP -> "Olhe para cima."
            Direction.DOWN -> "Olhe para baixo."
            Direction.LEFT -> "Olhe para a esquerda."
            Direction.RIGHT -> "Olhe para a direita."
            Direction.CENTER, Direction.UNKNOWN -> "Olhe para o meio."
        }
    }
}

/**
 * [DirectionCalibration] ↔ [StoredCalibration]: só os agregados (medianas, desvios e a pose do neutro). A ordem dos números
 * é a do [encode]; mudou a ordem ou o sentido de um deles, suba [SCHEMA].
 */
object DirectionCalibrationCodec {
    const val SCHEMA: Int = 1
    private const val SIZE = 26

    fun encode(c: DirectionCalibration): StoredCalibration {
        val usesBlendshapes = c.blendshapes?.horizontalSource == HorizontalSource.BLENDSHAPES
        val pose = c.neutralPose
        return StoredCalibration(
            SCHEMA,
            axis(c.irisOnly.horizontal) + axis(c.irisOnly.vertical) + axis(c.blendshapes?.vertical) + axis(c.horizontalBlendshapes) +
                listOf(if (usesBlendshapes) 1f else 0f, c.neutralOpenness, c.neutralBlink, c.downOpenness, c.downBlink) +
                if (pose == null) List(5) { Float.NaN } else listOf(pose.headYaw, pose.headPitch, pose.headZ, pose.faceX, pose.faceY),
        )
    }

    /** `null` se é de outra versão ou se faltam os números sem os quais o olhar sairia torto. */
    fun decode(stored: StoredCalibration): DirectionCalibration? {
        val v = stored.values
        if (stored.schema != SCHEMA || v.size != SIZE) return null
        val horizontal = axis(v, 0) ?: return null
        val vertical = axis(v, 4) ?: return null
        val blendVertical = axis(v, 8)
        val blendHorizontal = axis(v, 12)
        val usesBlendshapes = v[16] == 1f
        if (usesBlendshapes && blendHorizontal == null) return null
        return DirectionCalibration(
            blendshapes = blendVertical?.let {
                if (usesBlendshapes) VariantCalibration(checkNotNull(blendHorizontal), it, HorizontalSource.BLENDSHAPES)
                else VariantCalibration(horizontal, it)
            },
            irisOnly = VariantCalibration(horizontal, vertical),
            neutralOpenness = v[17],
            neutralBlink = v[18],
            downOpenness = v[19],
            downBlink = v[20],
            horizontalBlendshapes = blendHorizontal,
            neutralPose = NeutralPose(v[21], v[22], v[23], v[24], v[25]).takeIf { it.isUsable },
        )
    }

    private fun axis(a: AxisCalibration?): List<Float> =
        if (a == null) List(4) { Float.NaN } else listOf(a.neutral, a.positive, a.negative, a.neutralMad)

    private fun axis(v: List<Float>, from: Int): AxisCalibration? =
        AxisCalibration(v[from], v[from + 1], v[from + 2], v[from + 3]).takeIf { it.isFinite() }
}
