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
    val headZ: Float = 45f,
    val irisDiameterPx: Float = 14f,
    val faceLuma: Float = 0.6f,
) {
    init {
        require(fps in 1..120) { "fps fora de 1..120" }
        require(durationMillis > 0) { "duração deve ser > 0" }
        require(blinksPerMinute >= 0 && saccadesPerMinute >= 0 && faceLossPerMinute >= 0) { "taxa negativa" }
        require(blinksPerMinute == 0.0 || blinkHistogram.isNotEmpty()) { "histograma de piscadas vazio" }
        require(saccadeHoldMillis > 0 && faceLossMillis > 0) { "duração de evento deve ser > 0" }
    }
}

/**
 * Gerador sintético paramétrico de séries de [FaceFeatures] (ADR-008). Determinístico: mesma semente e parâmetros =
 * mesma série e mesmo `.ffs` em qualquer plataforma (só [SplitMix64] e aritmética IEEE-754 básica, sem `sin`/`ln`).
 * Mudar o algoritmo muda as séries: suba [GENERATOR_VERSION] e justifique a troca dos goldens no PR.
 *
 * **Limitações conhecidas da F0 (v1):**
 * - **Piscada sem rampa:** a abertura salta de `baseOpen` para fechado (0,02) e volta em degrau, num único quadro, e
 *   `eyeBlink*` alterna entre dois valores fixos. Piscadas reais fecham em ~70–100 ms e reabrem mais devagar; um
 *   detector afinado só nesta série pode ficar otimista quanto a limiares e histerese.
 * - **Íris mantida durante a piscada:** com o olho fechado, a íris (e os blendshapes de olhar) continuam seguindo o
 *   alvo com ruído normal, como se o rastreio não piorasse. No rastreador real a íris some ou salta com o olho
 *   fechado; filtros que dependem de descartar esses quadros não são exercitados aqui.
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
            if (blinking) blinkLeft--
            blinkedLastFrame = blinking
            val inSaccade = saccadeLeft > 0
            if (inSaccade) saccadeLeft--
            saccadeLastFrame = inSaccade

            val step = scriptEnds.indexOfFirst { tMillis < it }
            val minutes = tMillis / 60_000.0
            val gx = (if (step >= 0) p.targets[step].gazeX.toDouble() else 0.0) +
                p.driftPerMinuteX * minutes + (if (inSaccade) saccadeX else 0.0) + p.irisSigmaX * rng.nextGaussian()
            val gy = (if (step >= 0) p.targets[step].gazeY.toDouble() else 0.0) +
                p.driftPerMinuteY * minutes + (if (inSaccade) saccadeY else 0.0) + p.irisSigmaY * rng.nextGaussian()
            val yaw = p.headSigmaYaw * rng.nextGaussian()
            val pitch = p.headSigmaPitch * rng.nextGaussian()
            val roll = p.headSigmaRoll * rng.nextGaussian()
            val open = if (blinking) CLOSED_OPEN else p.baseOpen.toDouble()
            yield(frame(p, ts, gx, gy, open, blinking, yaw, pitch, roll))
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
        p: SyntheticParams, ts: Long, gx: Double, gy: Double, open: Double, blinking: Boolean,
        yaw: Double, pitch: Double, roll: Double,
    ): FaceFeatures {
        val bs = p.blendshapes
        fun shape(v: Double): Float = if (bs) clamp01(v * BLENDSHAPE_GAIN) else Float.NaN
        val blink = if (!bs) Float.NaN else if (blinking) BLINK_SCORE.toFloat() else OPEN_BLINK_SCORE.toFloat()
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
            irisDiameterPx = p.irisDiameterPx, faceLuma = p.faceLuma,
            qualityFlags = if (bs) QualityFlags.NONE else QualityFlags.BLENDSHAPES_OFF,
        )
    }
}
