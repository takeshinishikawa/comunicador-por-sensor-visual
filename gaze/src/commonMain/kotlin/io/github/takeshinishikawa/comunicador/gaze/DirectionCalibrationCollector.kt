package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures

/**
 * Coleta guiada da calibração de direção (TK-031): alvo no centro e depois em cima, embaixo, à esquerda e à direita.
 * Em cada alvo descarta os primeiros [Config.settleMillis] (o olho ainda está chegando), colhe os sinais brutos das
 * duas variantes e, ao fim do alvo, guarda a **mediana** de cada sinal. Rejeita quadros sem rosto ou com olhos
 * fechados; se faltar amostra ([Config.minSamples]) o alvo é refeito (até [Config.maxAttemptsPerTarget] vezes).
 *
 * Só números agregados saem daqui ([result]); as amostras ficam num buffer fixo em RAM, reaproveitado a cada alvo.
 * O tempo é o `tsNanos` dos quadros: quem usa só repassa cada [FaceFeatures] a [onFrame]. Uma thread por vez.
 */
class DirectionCalibrationCollector(private val config: Config = Config()) {
    data class Config(
        val centerMillis: Long = 2_000L,
        val targetMillis: Long = 1_500L,
        val settleMillis: Long = 500L,
        val minSamples: Int = 8,
        val maxAttemptsPerTarget: Int = 3,
        val closedOpenness: Float = 0.10f,
        val closedBlink: Float = 0.55f,
        /** Capacidade do buffer por alvo (amostras acima disso são ignoradas). */
        val capacity: Int = 512,
    ) {
        init {
            require(settleMillis in 0 until minOf(centerMillis, targetMillis)) { "settleMillis deve ser menor que cada alvo" }
            require(minSamples >= 1 && maxAttemptsPerTarget >= 1 && capacity >= minSamples) { "parâmetros inválidos" }
        }
    }

    enum class State { RUNNING, DONE, FAILED }

    /** Ordem dos alvos. */
    val targets: List<Direction> = listOf(Direction.CENTER, Direction.UP, Direction.DOWN, Direction.LEFT, Direction.RIGHT)

    var state: State = State.RUNNING
        private set

    /** Índice do alvo atual em [targets]. */
    var targetIndex: Int = 0
        private set

    /** Tentativa atual do alvo (1 = primeira). */
    var attempt: Int = 1
        private set

    /** Fração do alvo atual já decorrida (0…1), para a interface. */
    var progress: Float = 0f
        private set

    /** Alvo atual ([Direction.UNKNOWN] quando terminou). */
    val currentTarget: Direction get() = if (state == State.RUNNING) targets[targetIndex] else Direction.UNKNOWN

    /** Calibração colhida (só em [State.DONE]). */
    var result: DirectionCalibration? = null
        private set

    private val hs = FloatArray(config.capacity)
    private val vis = FloatArray(config.capacity)
    private val vbs = FloatArray(config.capacity)
    private var nH = 0
    private var nVi = 0
    private var nVb = 0
    private var stepStartNanos = Long.MIN_VALUE

    // Medianas por alvo (índice em targets): horizontal, vertical íris, vertical blendshapes.
    private val medH = FloatArray(5) { Float.NaN }
    private val medVi = FloatArray(5) { Float.NaN }
    private val medVb = FloatArray(5) { Float.NaN }

    fun onFrame(f: FaceFeatures) {
        if (state != State.RUNNING) return
        val ts = f.tsNanos
        if (stepStartNanos == Long.MIN_VALUE) stepStartNanos = ts
        val elapsed = (ts - stepStartNanos) / 1_000_000L
        val duration = if (targetIndex == 0) config.centerMillis else config.targetMillis
        progress = (elapsed.toFloat() / duration).coerceIn(0f, 1f)
        if (elapsed >= duration) {
            finishStep()
            return
        }
        if (elapsed < config.settleMillis) return
        if (!f.facePresent || DirectionSignals.eyesClosed(f, config.closedOpenness, config.closedBlink)) return
        val h = DirectionSignals.horizontal(f)
        val vi = DirectionSignals.verticalIris(f)
        val vb = DirectionSignals.verticalBlendshapes(f)
        if (h.isNaN() || vi.isNaN()) return // íris é obrigatória (as duas variantes usam o horizontal da íris)
        if (nH < config.capacity) hs[nH++] = h
        if (nVi < config.capacity) vis[nVi++] = vi
        if (!vb.isNaN() && nVb < config.capacity) vbs[nVb++] = vb
    }

    private fun finishStep() {
        if (nH < config.minSamples) {
            if (attempt >= config.maxAttemptsPerTarget) {
                state = State.FAILED
            } else {
                attempt++
                restartStep()
            }
            return
        }
        medH[targetIndex] = median(hs, nH)
        medVi[targetIndex] = median(vis, nVi)
        // Blendshapes só contam se cobriram a maioria das amostras do alvo.
        medVb[targetIndex] = if (nVb >= config.minSamples && nVb * 2 >= nH) median(vbs, nVb) else Float.NaN
        if (targetIndex == targets.lastIndex) {
            result = build()
            state = State.DONE
            progress = 1f
        } else {
            targetIndex++
            attempt = 1
            restartStep()
        }
    }

    private fun restartStep() {
        nH = 0
        nVi = 0
        nVb = 0
        progress = 0f
        stepStartNanos = Long.MIN_VALUE
    }

    private fun build(): DirectionCalibration {
        val c = 0
        val up = targets.indexOf(Direction.UP)
        val down = targets.indexOf(Direction.DOWN)
        val left = targets.indexOf(Direction.LEFT)
        val right = targets.indexOf(Direction.RIGHT)
        val horizontal = AxisCalibration(neutral = medH[c], positive = medH[right], negative = medH[left])
        val iris = VariantCalibration(horizontal, AxisCalibration(medVi[c], positive = medVi[up], negative = medVi[down]))
        val blendOk = listOf(c, up, down).none { medVb[it].isNaN() }
        val blend = if (blendOk) {
            VariantCalibration(horizontal, AxisCalibration(medVb[c], positive = medVb[up], negative = medVb[down]))
        } else {
            null
        }
        return DirectionCalibration(blendshapes = blend, irisOnly = iris)
    }

    private fun median(values: FloatArray, n: Int): Float {
        val sorted = values.copyOf(n)
        sorted.sort()
        return if (n % 2 == 1) sorted[n / 2] else (sorted[n / 2 - 1] + sorted[n / 2]) / 2f
    }
}
