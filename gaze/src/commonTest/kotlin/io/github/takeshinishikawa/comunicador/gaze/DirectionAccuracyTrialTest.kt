package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DirectionAccuracyTrialTest {
    private val frame = FRAME_NANOS_30FPS

    /** Toca o teste até o fim; [respond] dá (blend, íris) a partir do alvo e do tempo desde que apareceu. */
    private fun run(trial: DirectionAccuracyTrial, respond: (Direction?, Long) -> Pair<Direction, Direction>) {
        var ts = 0L
        var onset = Long.MIN_VALUE
        var lastTarget: Direction? = null
        var lastIndex = -1
        var guard = 0
        while (trial.phase != DirectionAccuracyTrial.Phase.DONE && guard++ < 100_000) {
            val target = trial.currentTarget
            if (target != null && (target != lastTarget || trial.index != lastIndex || onset == Long.MIN_VALUE)) onset = ts
            if (target == null) onset = Long.MIN_VALUE
            lastTarget = target
            lastIndex = trial.index
            val sinceMillis = if (onset == Long.MIN_VALUE) -1 else (ts - onset) / 1_000_000L
            val (b, i) = respond(target, sinceMillis)
            trial.onFrame(ts, b, i)
            ts += frame
        }
        assertEquals(DirectionAccuracyTrial.Phase.DONE, trial.phase)
    }

    @Test
    fun twentyShuffledTargetsFiveOfEach() {
        val t = DirectionAccuracyTrial(seed = 42L, scoreBlendshapes = true)
        assertEquals(20, t.targets.size)
        DirectionAccuracyTrial.DIRECTIONS.forEach { d -> assertEquals(5, t.targets.count { it == d }) }
        assertEquals(t.targets, DirectionAccuracyTrial(seed = 42L, scoreBlendshapes = false).targets)
        assertTrue(t.targets != DirectionAccuracyTrial.DIRECTIONS.flatMap { d -> List(5) { d } })
        assertNull(t.currentTarget) // começa no descanso
    }

    @Test
    fun perfectResponderHitsAllWithHoldIncludedInTime() {
        val t = DirectionAccuracyTrial(seed = 1L, scoreBlendshapes = true)
        run(t) { target, since ->
            val d = if (target != null && since >= 400) target else Direction.CENTER
            d to d
        }
        t.results().forEach { r ->
            assertEquals(20, r.hits)
            assertEquals(1.0, r.hitRate)
            // 400 ms de reação + 300 ms de confirmação, arredondados para cima em quadros de 33 ms (+1 quadro do roteiro).
            assertTrue(r.meanTimeToHitMillis in 700.0..800.0, "tempo médio ${r.meanTimeToHitMillis}")
        }
    }

    @Test
    fun missedDirectionCountsPerDirectionAndVariantsScoredOnSameFrames() {
        val t = DirectionAccuracyTrial(seed = 9L, scoreBlendshapes = true)
        run(t) { target, since ->
            if (target == null || since < 300) return@run Direction.CENTER to Direction.CENTER
            val blend = target
            // Só íris nunca acerta BAIXO (o "sempre baixo" ao contrário: não alcança o extremo de baixo).
            val iris = if (target == Direction.DOWN) Direction.CENTER else target
            blend to iris
        }
        val (blend, iris) = t.results()
        assertEquals(SignalVariant.BLENDSHAPES, blend.variant)
        assertEquals(20, blend.hits)
        assertEquals(15, iris.hits)
        assertEquals(0, iris.hitsByDirection[Direction.DOWN])
        assertEquals(5, iris.totalByDirection[Direction.DOWN])
        assertEquals(5, iris.hitsByDirection[Direction.UP])
        assertEquals(0.75, iris.hitRate)
    }

    @Test
    fun flickerShorterThanHoldIsNotAHitAndTimeoutAdvances() {
        val t = DirectionAccuracyTrial(seed = 3L, scoreBlendshapes = false)
        run(t) { target, since ->
            // Acerta só por 200 ms a cada 400 ms: nunca chega aos 300 ms de confirmação.
            val d = if (target != null && since >= 0 && (since / 200) % 2 == 1L) target else Direction.CENTER
            Direction.UNKNOWN to d
        }
        val results = t.results()
        assertEquals(listOf(SignalVariant.IRIS_ONLY), results.map { it.variant })
        assertEquals(0, results.single().hits)
        assertEquals(20, results.single().total)
        assertTrue(results.single().meanTimeToHitMillis.isNaN())
    }

    private fun opposite(d: Direction): Direction = when (d) {
        Direction.UP -> Direction.DOWN
        Direction.DOWN -> Direction.UP
        Direction.LEFT -> Direction.RIGHT
        else -> Direction.LEFT
    }

    @Test
    fun stableWrongDirectionBeforeHitCountsAsError() {
        val t = DirectionAccuracyTrial(seed = 5L, scoreBlendshapes = true)
        run(t) { target, since ->
            if (target == null || since < 0) return@run Direction.CENTER to Direction.CENTER
            // Blend: nos alvos CIMA lê BAIXO por 400 ms (erro estável) e depois acerta. Íris: errada só por 200 ms
            // (abaixo da confirmação de 300 ms) em todos os alvos — não é erro.
            val blend = if (target == Direction.UP && since < 400) Direction.DOWN else target
            val iris = if (since < 200) opposite(target) else target
            blend to iris
        }
        val (blend, iris) = t.results()
        assertEquals(20, blend.hits)
        assertEquals(5, blend.errors)
        assertEquals(5, blend.errorsByDirection[Direction.UP])
        assertEquals(0, blend.errorsByDirection[Direction.DOWN])
        assertEquals(5, blend.errorsTowards[Direction.DOWN])
        assertEquals(20, iris.hits)
        assertEquals(0, iris.errors)
    }

    @Test
    fun wrongDirectionThatNeverHitsIsBothMissAndError() {
        val t = DirectionAccuracyTrial(seed = 6L, scoreBlendshapes = false)
        run(t) { target, _ ->
            val d = if (target == null) Direction.CENTER else if (target == Direction.UP) Direction.DOWN else target
            Direction.UNKNOWN to d
        }
        val r = t.results().single()
        assertEquals(15, r.hits)
        assertEquals(5, r.errors)
        assertEquals(mapOf(Direction.UP to 0, Direction.DOWN to 5, Direction.LEFT to 0, Direction.RIGHT to 0), r.errorsTowards)
    }

    @Test
    fun targetsNeverRepeatBackToBack() {
        for (seed in 0L until 300L) {
            val targets = DirectionAccuracyTrial(seed = seed, scoreBlendshapes = true).targets
            assertTrue(targets.zipWithNext().none { (a, b) -> a == b }, "seed $seed: $targets")
            DirectionAccuracyTrial.DIRECTIONS.forEach { d -> assertEquals(5, targets.count { it == d }) }
        }
    }

    @Test
    fun targetStartsOnlyAfterStableCenterAtEndOfRest() {
        val t = DirectionAccuracyTrial(seed = 2L, scoreBlendshapes = true)
        var ts = 0L
        fun step(b: Direction, i: Direction) { t.onFrame(ts, b, i); ts += frame }
        // 2,5 s olhando para baixo (descanso de 2 s já passou): alvo não aparece; a interface pede o centro.
        while (ts < 2_500_000_000L) step(Direction.DOWN, Direction.CENTER)
        assertNull(t.currentTarget)
        assertTrue(t.awaitingCenter)
        // Centro nas duas variantes: o alvo só aparece depois de ~300 ms estáveis.
        val centerFrom = ts
        while (t.currentTarget == null) step(Direction.CENTER, Direction.CENTER)
        val waited = (ts - frame - centerFrom) / 1_000_000L
        assertTrue(waited in 300L..400L, "esperou $waited ms")
        assertEquals(t.targets[0], t.currentTarget)
        assertEquals(0, t.discarded)
    }

    @Test
    fun unstableCenterRetriesUpToThreeTimesThenDiscardsAndMovesOn() {
        val t = DirectionAccuracyTrial(seed = 8L, scoreBlendshapes = false)
        var ts = 0L
        fun step(i: Direction) { t.onFrame(ts, Direction.UNKNOWN, i); ts += frame }
        // Tentativa 1: descanso de 2 s + espera de 3 s sem centro → tentativa 2 do MESMO alvo, sem descarte.
        while (t.centerAttempt == 1) step(Direction.LEFT)
        assertTrue(ts in 5_000_000_000L..5_100_000_000L, "2ª tentativa em ${ts / 1_000_000} ms")
        assertEquals(0, t.discarded)
        assertEquals(0, t.index)
        // Tentativas 2 e 3 perdidas → alvo descartado, teste segue no próximo (nunca encerra por descartes).
        while (t.discarded == 0) step(Direction.LEFT)
        assertEquals(1, t.index)
        assertEquals(1, t.centerAttempt)
        assertEquals(1, t.discardedByDirection[t.targets[0]])
        // Centro instável para sempre: todos os alvos descartados, teste termina inteiro.
        while (t.phase != DirectionAccuracyTrial.Phase.DONE) step(Direction.UP)
        assertEquals(20, t.discarded)
        assertEquals(0, t.results().single().total)
        assertEquals(20, t.results().single().planned)
        assertEquals(0.0, t.results().single().hitRateOverPlanned)
        assertTrue(t.results().single().hitRate.isNaN())
        assertEquals(0, t.finishedTargets)
    }

    @Test
    fun centeredFlagFromPolicyReplacesCenterDirection() {
        val t = DirectionAccuracyTrial(seed = 3L, scoreBlendshapes = true)
        val policy = CenterStabilityPolicy()
        var ts = 0L
        // Direções nunca CENTRO (ruído leve dá DIREITA), mas o sinal calibrado fica em 0,2 < 0,35: conta como centro.
        while (t.currentTarget == null && ts < 3_000_000_000L) {
            t.onFrame(ts, Direction.RIGHT, Direction.RIGHT, centered = policy.isCentered(0.2f, -0.1f))
            ts += frame
        }
        assertEquals(t.targets[0], t.currentTarget)
        assertTrue(policy.isCentered(0.34f, -0.34f))
        assertTrue(!policy.isCentered(0.36f, 0f))
        assertTrue(!policy.isCentered(0f, -0.4f))
        assertTrue(!policy.isCentered(Float.NaN, 0f))
    }

    @Test
    fun noiseFloorCountsDeviationWithinThreeMadsAsCenterOnNarrowSides() {
        // Íris com lado estreito: amplitude 0,008 e MAD do neutro 0,002 (4 MAD). Desvio de 0,004 = 0,5 do lado
        // (acima do limiar 0,35) mas só 2 MAD: é ruído do neutro, conta como centro. 0,007 (3,5 MAD) não conta.
        val axis = AxisCalibration(neutral = 0f, positive = 0.008f, negative = -0.008f, neutralMad = 0.002f)
        val wide = AxisCalibration(neutral = 0f, positive = 0.06f, negative = -0.06f, neutralMad = 0.002f)
        val cal = DirectionCalibration(blendshapes = null, irisOnly = VariantCalibration(axis, wide))
        val e = CalibratedDirectionEstimator(cal, SignalVariant.IRIS_ONLY)
        val policy = CenterStabilityPolicy()
        e.update(face(0L, irisX = 0.004f, blend = false))
        assertTrue(kotlin.math.abs(e.lastNormalizedHorizontal) > policy.threshold)
        assertTrue(policy.isCentered(e))
        assertTrue(!CenterStabilityPolicy(noiseMads = 0f).isCentered(e))
        e.update(face(frame, irisX = 0.007f, blend = false))
        assertTrue(!policy.isCentered(e))
        // Lado largo: o piso (3 × 0,002 = 0,006 = 0,1 do lado) fica abaixo do limiar e não muda nada.
        e.update(face(2 * frame, irisY = 0.03f, blend = false))
        assertTrue(!policy.isCentered(e))
        // Sem rosto não é centro.
        e.update(FaceFeatures.noFace(3 * frame))
        assertTrue(!policy.isCentered(e))
        // Olho fechado com o bruto no neutro (normalizado 0, dentro do piso): não é centro.
        e.update(face(4 * frame, open = 0.01f, blend = false))
        assertTrue(e.lastEyesClosed)
        assertEquals(0f, e.lastNormalizedHorizontal)
        assertTrue(!policy.isCentered(e))
        assertTrue(!policy.horizontalCentered(e) && !policy.verticalCentered(e))
        // Abriu de novo no neutro: centro.
        e.update(face(5 * frame, blend = false))
        assertTrue(policy.isCentered(e))
    }

    @Test
    fun pausedCenterPromptHoldsUntilResumed() {
        val t = DirectionAccuracyTrial(seed = 5L, scoreBlendshapes = false, config = DirectionAccuracyTrial.Config(pauseForCenterPrompt = true))
        var ts = 0L
        fun step(i: Direction) { t.onFrame(ts, Direction.UNKNOWN, i); ts += frame }
        while (t.phase != DirectionAccuracyTrial.Phase.HOLD) step(Direction.LEFT)
        assertEquals(2, t.centerAttempt)
        // Parado: quadros (mesmo com centro) não fazem nada até retomar.
        repeat(60) { step(Direction.CENTER) }
        assertEquals(DirectionAccuracyTrial.Phase.HOLD, t.phase)
        assertNull(t.currentTarget)
        t.resumeAfterCenterPrompt()
        // Descanso de 1 s (não é o primeiro descanso? é o mesmo alvo 0: 2 s) + 300 ms de centro.
        val from = ts
        while (t.currentTarget == null) step(Direction.CENTER)
        val waited = (ts - from) / 1_000_000L
        assertTrue(waited in 2_000L..2_500L, "esperou $waited ms")
    }

    @Test
    fun cueHoldsTheTargetUntilBegunAndTimeStartsAfterIt() {
        val t = DirectionAccuracyTrial(seed = 7L, scoreBlendshapes = false, config = DirectionAccuracyTrial.Config(pauseBeforeTarget = true))
        var ts = 0L
        fun step(i: Direction) { t.onFrame(ts, Direction.UNKNOWN, i); ts += frame }
        while (t.phase != DirectionAccuracyTrial.Phase.CUE) step(Direction.CENTER)
        val target = t.targets[0]
        assertEquals(target, t.currentTarget)
        // Parado no aviso: olhar para o alvo (ou ficar muito tempo) não conta nem esgota o tempo.
        repeat(200) { step(target) }
        assertEquals(DirectionAccuracyTrial.Phase.CUE, t.phase)
        assertEquals(0, t.finishedTargets)
        t.beginTargetAfterCue()
        assertEquals(DirectionAccuracyTrial.Phase.TARGET, t.phase)
        while (t.finishedTargets == 0) step(target)
        val r = t.results().single()
        assertEquals(1, r.hits)
        // Tempo a partir do 1º quadro depois do aviso: só a confirmação de 300 ms (arredondada em quadros).
        assertTrue(r.meanTimeToHitMillis in 300.0..400.0, "tempo ${r.meanTimeToHitMillis}")
    }

    @Test
    fun lastHitReportsTheOutcomeOfTheFinishedTarget() {
        val t = DirectionAccuracyTrial(seed = 6L, scoreBlendshapes = true)
        var ts = 0L
        fun step(b: Direction, i: Direction) { t.onFrame(ts, b, i); ts += frame }
        while (t.currentTarget == null) step(Direction.CENTER, Direction.CENTER)
        val target = t.currentTarget!!
        // Blend acerta, íris não: o alvo só termina pelo tempo (3 s).
        while (t.finishedTargets == 0) step(target, Direction.CENTER)
        assertTrue(t.lastHit(SignalVariant.BLENDSHAPES))
        assertTrue(!t.lastHit(SignalVariant.IRIS_ONLY))
    }

    @Test
    fun blendshapeVariantIgnoredWhenNotScored() {
        val t = DirectionAccuracyTrial(seed = 4L, scoreBlendshapes = false)
        // Blend sempre BAIXO: não bloqueia o centro estável nem entra nos resultados.
        run(t) { target, since ->
            val d = if (target != null && since >= 400) target else Direction.CENTER
            Direction.DOWN to d
        }
        assertEquals(0, t.discarded)
        val r = t.results().single()
        assertEquals(SignalVariant.IRIS_ONLY, r.variant)
        assertEquals(20, r.hits)
        assertEquals(0, r.errors)
    }
}
