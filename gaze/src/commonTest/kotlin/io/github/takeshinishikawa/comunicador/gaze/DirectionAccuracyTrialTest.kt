package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.Direction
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
}
