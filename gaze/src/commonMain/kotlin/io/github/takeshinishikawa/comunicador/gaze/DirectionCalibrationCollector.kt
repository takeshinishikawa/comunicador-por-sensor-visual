package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures

/**
 * Coleta guiada da calibração de direção (TK-031): alvo no centro e depois em cima, embaixo, à esquerda e à direita
 * (com [Config.verticalOnly], só centro, cima e baixo).
 * Em cada alvo descarta os primeiros [Config.settleMillis] (o olho ainda está chegando), colhe os sinais brutos das
 * duas variantes e, ao fim do alvo, guarda a **mediana** de cada sinal. Rejeita quadros sem rosto ou com olhos
 * fechados; se faltar amostra ([Config.minSamples]) o alvo é refeito (até [Config.maxAttemptsPerTarget] vezes).
 *
 * No centro também guarda a mediana da abertura e do `eyeBlink` (referência de olho fechado relativo) e a MAD de cada
 * sinal (ruído do neutro, ver [AxisCalibration.neutralMad]). Do segundo alvo em diante, "olho fechado" é relativo a
 * esse neutro: olhar para baixo abaixa a pálpebra e não pode virar rejeição (senão o alvo de baixo perde amostras ou
 * fica só com os quadros menos para baixo). No alvo de baixo guarda também as medianas de abertura e `eyeBlink`
 * ([DirectionCalibration.downOpenness]/[DirectionCalibration.downBlink]: piso do fechamento da piscada longa).
 *
 * Ainda no centro, guarda as medianas da pose da cabeça ([DirectionCalibration.neutralPose]), referência da compensação.
 *
 * O horizontal é colhido nos dois sinais (íris e `eyeLookIn/Out`); a variante com blendshapes fica com o de maior
 * amplitude calibrada ([DirectionCalibration.chooseHorizontal]).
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
        /** Critério de olho fechado (fixo no centro; relativo ao centro nos demais alvos). */
        val closure: EyeClosure = EyeClosure(),
        /** Capacidade do buffer por alvo (amostras acima disso são ignoradas). */
        val capacity: Int = 512,
        /**
         * Com `true`, cada alvo (e cada nova tentativa) só começa quando quem chama chama [beginTarget] — para falar a
         * instrução antes e só colher depois que a fala terminou. Com `false`, os alvos seguem um atrás do outro.
         */
        val pacedByCaller: Boolean = false,
        /** Amplitudes mínimas usadas para escolher o horizontal da variante com blendshapes. */
        val estimator: CalibratedDirectionEstimator.Config = CalibratedDirectionEstimator.Config(),
        /** O centro sem [DirectionCalibration.neutralPose] é refeito e, esgotadas as tentativas, a coleta falha ([lacksPose]). */
        val requirePose: Boolean = false,
        /** Só centro, cima e baixo; o horizontal sai desligado ([AxisCalibration.isOff]). */
        val verticalOnly: Boolean = false,
    ) {
        init {
            require(settleMillis in 0 until minOf(centerMillis, targetMillis)) { "settleMillis deve ser menor que cada alvo" }
            require(minSamples >= 1 && maxAttemptsPerTarget >= 1 && capacity >= minSamples) { "parâmetros inválidos" }
        }
    }

    enum class State { RUNNING, DONE, FAILED }

    /** Ordem dos alvos. */
    val targets: List<Direction> = listOf(Direction.CENTER, Direction.UP, Direction.DOWN) +
        if (config.verticalOnly) emptyList() else listOf(Direction.LEFT, Direction.RIGHT)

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

    /**
     * Com [Config.pacedByCaller]: o alvo atual (ou a nova tentativa dele, ver [attempt]) está pronto e espera
     * [beginTarget]. Enquanto isso, os quadros são ignorados.
     */
    var awaitingStart: Boolean = config.pacedByCaller
        private set

    /** `true` se o último [redo] não conseguiu amostras: a calibração anterior foi mantida. */
    var lastRedoFailed: Boolean = false
        private set

    /** O centro teve olhos, mas não a posição do rosto, na última tentativa (só com [Config.requirePose]). */
    var lacksPose: Boolean = false
        private set

    private var redoing = false

    /** Começa o alvo atual (a contagem do tempo do alvo começa no próximo quadro). */
    fun beginTarget() {
        if (state != State.RUNNING || !awaitingStart) return
        awaitingStart = false
        stepStartNanos = Long.MIN_VALUE
        progress = 0f
    }

    /** Recomeça o alvo atual do zero (pausa, interrupção); com [Config.pacedByCaller], volta a esperar [beginTarget]. */
    fun restartCurrentTarget() {
        if (state != State.RUNNING) return
        restartStep()
    }

    /**
     * Refaz só o lado [target] (um de [targets], menos o centro) de uma coleta já terminada, mantendo o resto; ao fim,
     * [result] é recalculado e o estado volta a [State.DONE]. Se faltar amostra em todas as tentativas, mantém a
     * calibração anterior ([lastRedoFailed]).
     */
    fun redo(target: Direction) {
        require(target != Direction.CENTER && target in targets) { "só os lados podem ser refeitos" }
        check(state == State.DONE) { "redo só depois de terminar" }
        redoing = true
        lastRedoFailed = false
        state = State.RUNNING
        targetIndex = targets.indexOf(target)
        attempt = 1
        restartStep()
    }

    private val hs = FloatArray(config.capacity)
    private val vis = FloatArray(config.capacity)
    private val vbs = FloatArray(config.capacity)
    private val hbs = FloatArray(config.capacity)
    private var nHb = 0
    private val opens = FloatArray(config.capacity)
    private val blinks = FloatArray(config.capacity)
    private val poses = Array(5) { FloatArray(config.capacity) } // yaw, pitch, z, faceX, faceY (só no centro)
    private var nPose = 0
    private var neutralPose: NeutralPose? = null
    private var nOpen = 0
    private var nBlink = 0
    private var nH = 0
    private var nVi = 0
    private var nVb = 0
    private var stepStartNanos = Long.MIN_VALUE

    // Medianas por alvo (índice em targets): horizontal, vertical íris, vertical blendshapes.
    private val medH = FloatArray(5) { Float.NaN }
    private val medVi = FloatArray(5) { Float.NaN }
    private val medVb = FloatArray(5) { Float.NaN }
    private val medHb = FloatArray(5) { Float.NaN }

    // Referências do centro: abertura e eyeBlink (medianas) e MAD de cada sinal.
    private var neutralOpenness = Float.NaN
    private var neutralBlink = Float.NaN
    private var downOpenness = Float.NaN
    private var downBlink = Float.NaN
    private val downIndex = targets.indexOf(Direction.DOWN)
    private var madH = Float.NaN
    private var madVi = Float.NaN
    private var madVb = Float.NaN
    private var madHb = Float.NaN

    fun onFrame(f: FaceFeatures) {
        if (state != State.RUNNING || awaitingStart) return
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
        if (!f.facePresent || DirectionSignals.eyesClosed(f, config.closure, neutralOpenness, neutralBlink)) return
        val h = DirectionSignals.horizontal(f)
        val vi = DirectionSignals.verticalIris(f)
        val vb = DirectionSignals.verticalBlendshapes(f)
        val hb = DirectionSignals.horizontalBlendshapes(f)
        if (h.isNaN() || vi.isNaN()) return // íris é obrigatória (as duas variantes usam o horizontal da íris)
        if (nH < config.capacity) hs[nH++] = h
        if (nVi < config.capacity) vis[nVi++] = vi
        if (!vb.isNaN() && nVb < config.capacity) vbs[nVb++] = vb
        if (!hb.isNaN() && nHb < config.capacity) hbs[nHb++] = hb
        if (targetIndex == 0 && nPose < config.capacity) {
            val pose = NeutralPose(f.headYaw, f.headPitch, f.headZ, f.faceX, f.faceY)
            if (pose.isUsable) {
                poses[0][nPose] = pose.headYaw
                poses[1][nPose] = pose.headPitch
                poses[2][nPose] = pose.headZ
                poses[3][nPose] = pose.faceX
                poses[4][nPose] = pose.faceY
                nPose++
            }
        }
        if (targetIndex == 0 || targetIndex == downIndex) {
            val open = DirectionSignals.mean(f.openLeft, f.openRight)
            if (!open.isNaN() && nOpen < config.capacity) opens[nOpen++] = open
            if (f.hasBlendshapes) {
                val blink = DirectionSignals.mean(f.eyeBlinkLeft, f.eyeBlinkRight)
                if (!blink.isNaN() && nBlink < config.capacity) blinks[nBlink++] = blink
            }
        }
    }

    private fun finishStep() {
        // Como nos blendshapes: a pose só vale se cobriu a maioria das amostras do alvo.
        val hasPose = nPose >= config.minSamples && nPose * 2 >= nH
        lacksPose = targetIndex == 0 && config.requirePose && nH >= config.minSamples && !hasPose
        if (nH < config.minSamples || lacksPose) {
            if (attempt >= config.maxAttemptsPerTarget) {
                if (redoing) {
                    redoing = false
                    lastRedoFailed = true
                    state = State.DONE
                    progress = 1f
                } else {
                    state = State.FAILED
                }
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
        medHb[targetIndex] = if (nHb >= config.minSamples && nHb * 2 >= nH) median(hbs, nHb) else Float.NaN
        if (targetIndex == 0) {
            madH = mad(hs, nH, medH[0])
            madVi = mad(vis, nVi, medVi[0])
            madVb = if (medVb[0].isNaN()) Float.NaN else mad(vbs, nVb, medVb[0])
            madHb = if (medHb[0].isNaN()) Float.NaN else mad(hbs, nHb, medHb[0])
            neutralOpenness = if (nOpen >= config.minSamples) median(opens, nOpen) else Float.NaN
            neutralBlink = if (nBlink >= config.minSamples) median(blinks, nBlink) else Float.NaN
            neutralPose = if (hasPose) {
                NeutralPose(median(poses[0], nPose), median(poses[1], nPose), median(poses[2], nPose), median(poses[3], nPose), median(poses[4], nPose))
            } else {
                null
            }
        }
        if (targetIndex == downIndex) {
            downOpenness = if (nOpen >= config.minSamples) median(opens, nOpen) else Float.NaN
            downBlink = if (nBlink >= config.minSamples) median(blinks, nBlink) else Float.NaN
        }
        if (targetIndex == targets.lastIndex || redoing) {
            redoing = false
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
        nHb = 0
        nPose = 0
        nOpen = 0
        nBlink = 0
        progress = 0f
        stepStartNanos = Long.MIN_VALUE
        awaitingStart = config.pacedByCaller
    }

    private fun build(): DirectionCalibration {
        val c = 0
        val up = targets.indexOf(Direction.UP)
        val down = targets.indexOf(Direction.DOWN)
        val left = targets.indexOf(Direction.LEFT)
        val right = targets.indexOf(Direction.RIGHT)
        val horizontal =
            if (config.verticalOnly) AxisCalibration.off(medH[c])
            else AxisCalibration(neutral = medH[c], positive = medH[right], negative = medH[left], neutralMad = madH)
        val iris = VariantCalibration(
            horizontal,
            AxisCalibration(medVi[c], positive = medVi[up], negative = medVi[down], neutralMad = madVi),
        )
        val blendOk = listOf(c, up, down).none { medVb[it].isNaN() }
        val hBlend = when {
            config.verticalOnly -> if (medHb[c].isNaN()) null else AxisCalibration.off(medHb[c])
            listOf(c, left, right).none { medHb[it].isNaN() } ->
                AxisCalibration(medHb[c], positive = medHb[right], negative = medHb[left], neutralMad = madHb)
            else -> null
        }
        val blend = if (blendOk) {
            val (h, source) = DirectionCalibration.chooseHorizontal(horizontal, hBlend, config.estimator)
            VariantCalibration(
                h,
                AxisCalibration(medVb[c], positive = medVb[up], negative = medVb[down], neutralMad = madVb),
                horizontalSource = source,
            )
        } else {
            null
        }
        return DirectionCalibration(
            blendshapes = blend,
            irisOnly = iris,
            neutralOpenness = neutralOpenness,
            neutralBlink = if (blend != null) neutralBlink else Float.NaN,
            downOpenness = downOpenness,
            downBlink = if (blend != null) downBlink else Float.NaN,
            horizontalBlendshapes = if (blend != null) hBlend else null,
            neutralPose = neutralPose,
        )
    }

    /** Desvio absoluto mediano em torno de [center] (usa um buffer temporário só no fim do alvo central). */
    private fun mad(values: FloatArray, n: Int, center: Float): Float {
        if (n == 0 || center.isNaN()) return Float.NaN
        val dev = FloatArray(n) { kotlin.math.abs(values[it] - center) }
        return median(dev, n)
    }

    private fun median(values: FloatArray, n: Int): Float {
        val sorted = values.copyOf(n)
        sorted.sort()
        return if (n % 2 == 1) sorted[n / 2] else (sorted[n / 2 - 1] + sorted[n / 2]) / 2f
    }
}
