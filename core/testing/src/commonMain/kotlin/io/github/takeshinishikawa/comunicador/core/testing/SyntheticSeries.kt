package io.github.takeshinishikawa.comunicador.core.testing

import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.model.QualityFlags

/** Faixa do histograma de duração de piscadas: duração uniforme em [minMillis, maxMillis), escolhida por [weight]. */
data class BlinkBin(val minMillis: Long, val maxMillis: Long, val weight: Double) {
    init {
        require(minMillis in 1 until maxMillis) { "faixa de piscada inválida" }
        require(weight > 0.0) { "peso deve ser > 0" }
    }
}

/** Passo do roteiro de alvos: olhar fixo em ([gazeX], [gazeY]) (unidades de íris normalizada) por [durationMillis]. */
data class TargetStep(val gazeX: Float, val gazeY: Float, val durationMillis: Long) {
    init {
        require(durationMillis > 0) { "duração deve ser > 0" }
    }
}

/**
 * Fechamento de propósito dos olhos (ou descanso), a partir de [startMillis] e por [durationMillis], rampas incluídas
 * ([SyntheticParams.blinkRampMillis]). Fechado, a abertura vai a [open], o `eyeBlink*` a [blink] e o olhar vertical lido a
 * [gazeY]: com a pálpebra baixa a íris estimada desce, e um fechamento pode ser parcial. `NaN` = esse sinal não acompanha:
 * fica no que a pálpebra daria para o olhar lido (só um sinal denuncia o fechamento).
 */
data class ClosureStep(
    val startMillis: Long,
    val durationMillis: Long,
    val open: Float = 0.02f,
    val blink: Float = 0.9f,
    val gazeY: Float = Float.NaN,
) {
    init {
        require(startMillis >= 0 && durationMillis > 0) { "fechamento inválido" }
    }
}

/**
 * Parâmetros do gerador (ADR-008). Na F0 serão calibrados pelas estatísticas agregadas do laboratório (TK-033/036).
 *
 * Semântica das taxas: eventos por minuto de **tempo disponível** (fora do próprio evento e com rosto), processo de
 * Poisson discretizado por quadro; após cada evento há ao menos 1 quadro sem ele (dois eventos nunca se fundem). Desvios: em unidades de íris normalizada (íris) e graus (cabeça).
 */
data class SyntheticParams(
    val seed: Long = 1L,
    val fps: Int = 30,
    val durationMillis: Long = 60_000L,
    val startNanos: Long = 1_000_000_000L,
    /** σ do ruído por eixo do olhar (aplicado igual aos dois olhos). */
    val irisSigmaX: Float = 0.01f,
    val irisSigmaY: Float = 0.01f,
    val headSigmaYaw: Float = 0.5f,
    val headSigmaPitch: Float = 0.5f,
    val headSigmaRoll: Float = 0.3f,
    val blinksPerMinute: Double = 15.0,
    val blinkHistogram: List<BlinkBin> = listOf(BlinkBin(100, 200, 0.7), BlinkBin(200, 400, 0.3)),
    /** Deriva linear do olhar por minuto (íris normalizada). */
    val driftPerMinuteX: Float = 0f,
    val driftPerMinuteY: Float = 0f,
    /** Sacadas: salto de [saccadeAmplitude] para cima/baixo/esquerda/direita, por [saccadeHoldMillis], e volta. */
    val saccadesPerMinute: Double = 0.0,
    val saccadeAmplitude: Float = 0.15f,
    val saccadeHoldMillis: Long = 200L,
    val faceLossPerMinute: Double = 0.0,
    val faceLossMillis: Long = 500L,
    /** Roteiro em sequência a partir do início; depois dele, olhar no centro. */
    val targets: List<TargetStep> = emptyList(),
    val blendshapes: Boolean = true,
    val baseOpen: Float = 0.30f,
    /**
     * Rampa da piscada (0 = degrau, comportamento original): a pálpebra fecha em [blinkRampMillis] e reabre em
     * `2 × blinkRampMillis` (reabrir é mais lento), dentro da duração sorteada; piscada curta pode nem fechar de todo.
     * Abertura e `eyeBlink*` seguem a mesma fração.
     */
    val blinkRampMillis: Long = 0L,
    /**
     * Pálpebra caindo com o olhar para baixo: com `d = clamp((lidNeutralY − olhar y) / lidDownFullY, 0, 1)`, a abertura
     * vira `baseOpen × (1 − (1 − lidDownOpenFactor) × d)` e `eyeBlink*` vai de 0,05 até [lidDownBlink] (`NaN` = não
     * muda). Padrões (fator 1, `NaN`) = sem efeito.
     */
    val lidDownOpenFactor: Float = 1f,
    val lidDownBlink: Float = Float.NaN,
    val lidNeutralY: Float = 0f,
    val lidDownFullY: Float = 0.15f,
    /** Fechamentos com hora marcada; vazio = nenhum. Não mudam os sorteios: o resto da série é o mesmo com e sem eles. */
    val closures: List<ClosureStep> = emptyList(),
    val headZ: Float = 45f,
    val faceX: Float = 0f,
    val faceY: Float = 0f,
    val irisDiameterPx: Float = 14f,
    val faceLuma: Float = 0.6f,
) {
    init {
        require(fps in 1..120) { "fps fora de 1..120" }
        require(durationMillis > 0) { "duração deve ser > 0" }
        require(blinksPerMinute >= 0 && saccadesPerMinute >= 0 && faceLossPerMinute >= 0) { "taxa negativa" }
        require(blinksPerMinute == 0.0 || blinkHistogram.isNotEmpty()) { "histograma de piscadas vazio" }
        require(saccadeHoldMillis > 0 && faceLossMillis > 0) { "duração de evento deve ser > 0" }
        require(blinkRampMillis >= 0) { "rampa negativa" }
        require(lidDownOpenFactor in 0f..1f && lidDownFullY > 0f) { "pálpebra para baixo inválida" }
        require(lidDownBlink.isNaN() || lidDownBlink in 0f..1f) { "lidDownBlink fora de 0..1" }
    }
}

/**
 * Gerador sintético paramétrico de séries de [FaceFeatures] (ADR-008). Determinístico: mesma semente e parâmetros =
 * mesma série e mesmo `.ffs` em qualquer plataforma (só [SplitMix64] e aritmética IEEE-754 básica, sem `sin`/`ln`).
 * Mudar o algoritmo muda as séries: suba [GENERATOR_VERSION] e justifique a troca dos goldens no PR.
 *
 * **Limitações conhecidas da F0 (v1):**
 * - **Piscada sem rampa (padrão):** a abertura salta de `baseOpen` para fechado (0,02) e volta em degrau, num único
 *   quadro, e `eyeBlink*` alterna entre dois valores fixos. Piscadas reais fecham em ~70–100 ms e reabrem mais devagar;
 *   um detector afinado só nesta série pode ficar otimista quanto a limiares e histerese. Opcional:
 *   [SyntheticParams.blinkRampMillis] (rampa linear) e [SyntheticParams.lidDownOpenFactor]/[SyntheticParams.lidDownBlink]
 *   (pálpebra caindo com o olhar para baixo). Com os padrões a série é a mesma da v1 (mesmos sorteios e valores).
 * - **Sanidade, não evidência:** mesmo com rampa e pálpebra, é um modelo simples (sem tremulação, sem assimetria entre
 *   olhos, abertura sem ruído). Taxas de falso medidas aqui só mostram que nada óbvio quebrou; a taxa real vem do
 *   aparelho (TK-036/037).
 * - **Íris mantida durante a piscada:** com o olho fechado, a íris (e os blendshapes de olhar) continuam seguindo o
 *   alvo com ruído normal, como se o rastreio não piorasse. No rastreador real a íris some ou salta com o olho
 *   fechado; filtros que dependem de descartar esses quadros não são exercitados aqui. Opcional:
 *   [SyntheticParams.closures], fechamento com a íris descendo, parcial ou visto por um sinal só.
 * Mudar qualquer uma delas muda as séries (suba [GENERATOR_VERSION]).
 */
object SyntheticSeries {
    const val GENERATOR_VERSION: Int = 1

    private const val CLOSED_OPEN = 0.02
    private const val BLINK_SCORE = 0.9
    private const val OPEN_BLINK_SCORE = 0.05
    private const val BLENDSHAPE_GAIN = 2.0

    fun generate(params: SyntheticParams): Sequence<FaceFeatures> = sequence {
        val p = params
        val rng = SplitMix64(p.seed)
        val frames = (p.durationMillis * p.fps / 1000L).toInt()
        val minutesPerFrame = 1.0 / (p.fps * 60.0)
        val blinkHazard = p.blinksPerMinute * minutesPerFrame
        val saccadeHazard = p.saccadesPerMinute * minutesPerFrame
        val lossHazard = p.faceLossPerMinute * minutesPerFrame
        val totalWeight = p.blinkHistogram.sumOf { it.weight }
        val scriptEnds = p.targets.runningFold(0L) { acc, s -> acc + s.durationMillis }.drop(1)

        var blinkLeft = 0
        var blinkTotal = 0
        val closeRamp = if (p.blinkRampMillis > 0) framesFor(p.blinkRampMillis, p.fps) else 0
        val openRamp = if (p.blinkRampMillis > 0) framesFor(2 * p.blinkRampMillis, p.fps) else 0
        val lidDrop = p.lidDownOpenFactor < 1f || !p.lidDownBlink.isNaN()
        var lossLeft = 0
        var saccadeLeft = 0
        var saccadeX = 0.0
        var saccadeY = 0.0
        var blinkedLastFrame = false
        var saccadeLastFrame = false
        var lostLastFrame = false

        for (i in 0 until frames) {
            val ts = p.startNanos + i * 1_000_000_000L / p.fps
            val tMillis = i * 1000L / p.fps
            // Sorteios em ordem fixa a cada quadro (estabilidade da série ao mudar só uma taxa não é garantida).
            if (lossLeft == 0 && rng.nextDouble() < lossHazard && !lostLastFrame) {
                lossLeft = framesFor(p.faceLossMillis, p.fps)
                blinkLeft = 0
                saccadeLeft = 0
            }
            if (lossLeft > 0) {
                lossLeft--
                lostLastFrame = true
                blinkedLastFrame = false
                saccadeLastFrame = false
                yield(FaceFeatures.noFace(ts))
                continue
            }
            lostLastFrame = false
            if (blinkLeft == 0 && rng.nextDouble() < blinkHazard && !blinkedLastFrame) {
                blinkLeft = framesFor(blinkMillis(p, rng, totalWeight), p.fps)
                blinkTotal = blinkLeft
            }
            if (saccadeLeft == 0 && rng.nextDouble() < saccadeHazard && !saccadeLastFrame) {
                saccadeLeft = framesFor(p.saccadeHoldMillis, p.fps)
                val a = p.saccadeAmplitude.toDouble()
                when (rng.nextInt(4)) {
                    0 -> { saccadeX = a; saccadeY = 0.0 }
                    1 -> { saccadeX = -a; saccadeY = 0.0 }
                    2 -> { saccadeX = 0.0; saccadeY = a }
                    else -> { saccadeX = 0.0; saccadeY = -a }
                }
            }
            val blinking = blinkLeft > 0
            // Fração fechada (1 = fechado): degrau sem rampa; com rampa, fecha em closeRamp e reabre em openRamp.
            var closedFrac = 1.0
            if (blinking && closeRamp > 0) {
                val k = blinkTotal - blinkLeft
                closedFrac = minOf(1.0, (k + 1).toDouble() / closeRamp, (blinkTotal - k).toDouble() / openRamp)
            }
            if (blinking) blinkLeft--
            blinkedLastFrame = blinking
            val inSaccade = saccadeLeft > 0
            if (inSaccade) saccadeLeft--
            saccadeLastFrame = inSaccade

            val step = scriptEnds.indexOfFirst { tMillis < it }
            val minutes = tMillis / 60_000.0
            val gx = (if (step >= 0) p.targets[step].gazeX.toDouble() else 0.0) +
                p.driftPerMinuteX * minutes + (if (inSaccade) saccadeX else 0.0) + p.irisSigmaX * rng.nextGaussian()
            var gy = (if (step >= 0) p.targets[step].gazeY.toDouble() else 0.0) +
                p.driftPerMinuteY * minutes + (if (inSaccade) saccadeY else 0.0) + p.irisSigmaY * rng.nextGaussian()
            val yaw = p.headSigmaYaw * rng.nextGaussian()
            val pitch = p.headSigmaPitch * rng.nextGaussian()
            val roll = p.headSigmaRoll * rng.nextGaussian()
            val closure = p.closures.firstOrNull { tMillis >= it.startMillis && tMillis < it.startMillis + it.durationMillis }
            var closureFrac = 0.0
            if (closure != null) {
                val into = tMillis - closure.startMillis
                val ramp = p.blinkRampMillis
                closureFrac = if (ramp == 0L) 1.0 else minOf(1.0, into.toDouble() / ramp, (closure.durationMillis - into).toDouble() / (2 * ramp))
                if (!closure.gazeY.isNaN()) gy += (closure.gazeY - gy) * closureFrac
            }
            var restOpen = p.baseOpen.toDouble()
            var restBlink = OPEN_BLINK_SCORE
            if (lidDrop) {
                val d = ((p.lidNeutralY - gy) / p.lidDownFullY).coerceIn(0.0, 1.0)
                restOpen *= 1.0 - (1.0 - p.lidDownOpenFactor) * d
                if (!p.lidDownBlink.isNaN()) restBlink += (p.lidDownBlink - OPEN_BLINK_SCORE) * d
            }
            var open: Double
            var blinkScore: Double
            if (!blinking) {
                open = restOpen
                blinkScore = restBlink
            } else if (closedFrac >= 1.0) {
                open = CLOSED_OPEN
                blinkScore = BLINK_SCORE
            } else {
                open = restOpen + (CLOSED_OPEN - restOpen) * closedFrac
                blinkScore = restBlink + (BLINK_SCORE - restBlink) * closedFrac
            }
            if (closure != null) {
                if (!closure.open.isNaN()) open += (closure.open - open) * closureFrac
                if (!closure.blink.isNaN()) blinkScore += (closure.blink - blinkScore) * closureFrac
            }
            yield(frame(p, ts, gx, gy, open, blinkScore, yaw, pitch, roll))
        }
    }

    /** Escreve a série em `.ffs`, com comentário de versão do gerador, semente e duração (sem `Float` em texto). */
    fun writeFfs(params: SyntheticParams, out: Appendable) {
        val comment = "gerador sintetico v$GENERATOR_VERSION seed=${params.seed} fps=${params.fps} " +
            "durationMillis=${params.durationMillis}"
        Ffs.write(generate(params), out, listOf(comment))
    }

    fun ffsString(params: SyntheticParams): String = StringBuilder().also { writeFfs(params, it) }.toString()

    /** Quadros que cobrem [millis] (arredonda para cima, mínimo 1). */
    internal fun framesFor(millis: Long, fps: Int): Int = ((millis * fps + 999L) / 1000L).toInt().coerceAtLeast(1)

    private fun blinkMillis(p: SyntheticParams, rng: SplitMix64, totalWeight: Double): Long {
        var pick = rng.nextDouble() * totalWeight
        val bin = p.blinkHistogram.firstOrNull { pick -= it.weight; pick < 0.0 } ?: p.blinkHistogram.last()
        return bin.minMillis + (rng.nextDouble() * (bin.maxMillis - bin.minMillis)).toLong()
    }

    private fun clamp01(v: Double): Float = v.coerceIn(0.0, 1.0).toFloat()

    @Suppress("LongParameterList")
    private fun frame(
        p: SyntheticParams, ts: Long, gx: Double, gy: Double, open: Double, blinkScore: Double,
        yaw: Double, pitch: Double, roll: Double,
    ): FaceFeatures {
        val bs = p.blendshapes
        fun shape(v: Double): Float = if (bs) clamp01(v * BLENDSHAPE_GAIN) else Float.NaN
        val blink = if (!bs) Float.NaN else blinkScore.toFloat()
        return FaceFeatures(
            tsNanos = ts, facePresent = true,
            irisLeftX = gx.toFloat(), irisLeftY = gy.toFloat(), irisRightX = gx.toFloat(), irisRightY = gy.toFloat(),
            openLeft = open.toFloat(), openRight = open.toFloat(),
            hasBlendshapes = bs,
            // Olhar para a direita do usuário: olho esquerdo vira para dentro, o direito para fora.
            eyeLookInLeft = shape(gx), eyeLookOutLeft = shape(-gx), eyeLookUpLeft = shape(gy), eyeLookDownLeft = shape(-gy),
            eyeLookInRight = shape(-gx), eyeLookOutRight = shape(gx), eyeLookUpRight = shape(gy), eyeLookDownRight = shape(-gy),
            eyeBlinkLeft = blink, eyeBlinkRight = blink,
            headYaw = yaw.toFloat(), headPitch = pitch.toFloat(), headRoll = roll.toFloat(), headZ = p.headZ,
            faceX = p.faceX, faceY = p.faceY,
            irisDiameterPx = p.irisDiameterPx, faceLuma = p.faceLuma,
            qualityFlags = if (bs) QualityFlags.NONE else QualityFlags.BLENDSHAPES_OFF,
        )
    }
}
