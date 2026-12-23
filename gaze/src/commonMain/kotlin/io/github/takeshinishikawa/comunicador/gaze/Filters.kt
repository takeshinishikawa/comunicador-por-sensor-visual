package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.Direction

/**
 * Filtro One Euro (Casiez, Roussel e Vogel, CHI 2012): passa-baixa de 1ª ordem cuja frequência de corte sobe com a
 * velocidade do sinal — suaviza o tremor parado e acompanha o movimento rápido com pouco atraso.
 *
 * `corte = minCutoffHz + beta × |derivada filtrada|`; a derivada passa por um passa-baixa fixo de [Params.dCutoffHz].
 * Coeficiente `α = 1 / (1 + τ/Δt)` com `τ = 1/(2π·corte)` — só aritmética básica (sem `exp`), igual em toda plataforma.
 *
 * Tempo pelos `tsNanos` de cada amostra. Primeira amostra (ou depois de [reset]) passa sem filtro. `NaN` na entrada
 * devolve `NaN` e zera o estado (o próximo valor finito recomeça). Δt = 0 (quadro repetido) devolve a última saída sem
 * atualizar; Δt < 0 (relógio voltou, fonte reiniciada) chama [reset] e a amostra recomeça o filtro. Sem alocação por
 * amostra.
 */
class OneEuroFilter(val params: Params = Params()) {
    /**
     * Parâmetros. Os padrões valem para o sinal **normalizado** do estimador (0 no neutro, ±1 no extremo calibrado) e
     * são valores de partida para o laboratório ajustar.
     */
    data class Params(
        val minCutoffHz: Double = 1.0,
        val beta: Double = 0.5,
        val dCutoffHz: Double = 1.0,
    ) {
        init {
            require(minCutoffHz > 0.0 && dCutoffHz > 0.0) { "frequências de corte devem ser > 0" }
            require(beta >= 0.0) { "beta negativo" }
        }
    }

    private var hasLast = false
    private var lastTs = 0L
    private var lastValue = 0.0
    private var lastDeriv = 0.0

    fun reset() {
        hasLast = false
        lastDeriv = 0.0
    }

    fun filter(value: Float, tsNanos: Long): Float {
        if (value.isNaN()) {
            reset()
            return Float.NaN
        }
        val x = value.toDouble()
        if (!hasLast) {
            hasLast = true
            lastTs = tsNanos
            lastValue = x
            lastDeriv = 0.0
            return value
        }
        val dtNanos = tsNanos - lastTs
        if (dtNanos < 0L) {
            reset()
            return filter(value, tsNanos)
        }
        if (dtNanos == 0L) return lastValue.toFloat()
        val dt = dtNanos / 1e9
        val rawDeriv = (x - lastValue) / dt
        lastDeriv += alpha(params.dCutoffHz, dt) * (rawDeriv - lastDeriv)
        val cutoff = params.minCutoffHz + params.beta * abs(lastDeriv)
        lastValue += alpha(cutoff, dt) * (x - lastValue)
        lastTs = tsNanos
        return lastValue.toFloat()
    }

    private fun alpha(cutoffHz: Double, dt: Double): Double {
        val tau = 1.0 / (TWO_PI * cutoffHz)
        return 1.0 / (1.0 + tau / dt)
    }

    private fun abs(v: Double): Double = if (v < 0.0) -v else v

    private companion object {
        const val TWO_PI = 6.283185307179586
    }
}

/**
 * Média móvel exponencial **com rampa**: nas primeiras amostras (depois de criar ou de [reset]) o peso da amostra nova
 * é `max(alpha, 1/n)` — vira a média simples das `n` amostras vistas até o peso chegar a [Params.alpha]. Assim a saída
 * não começa "presa" no primeiro valor (nem em zero) e a constante de tempo cheia só vale depois de `1/alpha` amostras.
 *
 * Por amostra (não por tempo): com fps variável a constante de tempo muda; para isso use [OneEuroFilter]. `NaN` na
 * entrada devolve `NaN` e recomeça a rampa. Sem alocação por amostra.
 */
class RampedEma(val params: Params = Params()) {
    data class Params(val alpha: Double = 0.3) {
        init {
            require(alpha > 0.0 && alpha <= 1.0) { "alpha deve ficar em (0, 1]" }
        }
    }

    private var count = 0
    private var value = 0.0

    fun reset() {
        count = 0
    }

    fun filter(x: Float): Float {
        if (x.isNaN()) {
            reset()
            return Float.NaN
        }
        count = if (count == Int.MAX_VALUE) count else count + 1
        val ramp = 1.0 / count
        val a = if (ramp > params.alpha) ramp else params.alpha
        value = if (count == 1) x.toDouble() else value + a * (x - value)
        return value.toFloat()
    }
}

/**
 * Maioria em janela para [Direction]: guarda as últimas [size] direções e só troca a saída quando uma direção tem pelo
 * menos [minVotes] votos na janela; senão mantém a saída anterior. Primeira amostra (ou depois de [reset]) vira a
 * saída. Buffer circular de inteiros: sem alocação por amostra.
 *
 * [Direction.UNKNOWN] **não** é filtrado: zera a janela e sai na hora (sem rosto ou olho fechado não pode esperar a
 * janela). Quem chama decide se quer isso antes ou depois de outros estágios.
 *
 * **Latência:** conta por quadros, não por tempo. Depois de um estágio de permanência mínima (ex.: os 150 ms do
 * [CalibratedDirectionEstimator]), a maioria **soma** atraso: a direção nova só sai quando tem [minVotes] votos, ou
 * seja, até `permanência + minVotes / fps` (janela 5, 3 votos: a 30 fps ≈ 150 + 100 ms; a 15 fps ≈ 150 + 200 ms).
 * Leve isso em conta no tempo de seleção por permanência (dwell).
 */
class MajorityWindow(val size: Int, val minVotes: Int = size / 2 + 1) {
    init {
        require(size >= 1) { "janela deve ter ≥ 1 amostra" }
        require(minVotes in 1..size) { "minVotes deve ficar entre 1 e size" }
    }

    private val ring = IntArray(size)
    private val counts = IntArray(DIRS.size)
    private var filled = 0
    private var head = 0
    private var output = Direction.UNKNOWN

    fun reset() {
        filled = 0
        head = 0
        counts.fill(0)
        output = Direction.UNKNOWN
    }

    fun update(d: Direction): Direction {
        if (d == Direction.UNKNOWN) {
            reset()
            return Direction.UNKNOWN
        }
        if (filled == size) {
            counts[ring[head]]--
        } else {
            filled++
        }
        ring[head] = d.ordinal
        counts[d.ordinal]++
        head = (head + 1) % size
        if (output == Direction.UNKNOWN) {
            output = d
            return d
        }
        var best = output.ordinal
        for (i in counts.indices) if (counts[i] > counts[best]) best = i
        if (best != output.ordinal && counts[best] >= minVotes) output = DIRS[best]
        return output
    }

    private companion object {
        val DIRS = Direction.entries.toTypedArray()
    }
}
