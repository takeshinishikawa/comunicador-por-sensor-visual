package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Compensação de pose (TK-222) no [EyeScene], cujo olho, câmera e ganhos diferem do que o compensador supõe. Imprime as
 * linhas `POSE` da tabela de `docs/f0/gaze_notas.md`. **Sanidade, não evidência:** só o aparelho diz quanto ganha.
 */
class PoseCompensationSimulationTest {
    /** Alvos dos lados reconhecidos (%) e tempo com direção falsa olhando o centro (%). */
    private class Score(var hits: Int = 0, var targets: Int = 0, var falseFrames: Int = 0, var centerFrames: Int = 0) {
        val hit: Double get() = 100.0 * hits / targets
        val falseRate: Double get() = 100.0 * falseFrames / centerFrames
        override fun toString() = "${hit.roundToInt()} / ${falseRate.roundToInt()}"
    }

    private class Result(private val scores: Map<SignalVariant, List<Score>>) {
        operator fun get(v: SignalVariant, config: Int): Score = scores.getValue(v)[config]
        fun line(): String = SignalVariant.entries.joinToString(" | ") { v -> "$v " + scores.getValue(v).joinToString(" → ") }
    }

    /**
     * Calibra parado, aplica [move] e mede 8 alvos (2 por lado, sempre partindo do centro) por pessoa, com os mesmos
     * quadros para todas as [configs]. O alvo dura 1,5 s; a leitura vale depois de 0,7 s.
     */
    private fun run(
        layout: Layout,
        move: Move,
        configs: List<CalibratedDirectionEstimator.Config>,
        noise: Double = 1.0,
        change: (FaceFeatures) -> FaceFeatures = { it },
    ): Result {
        val scores = SignalVariant.entries.associateWith { configs.map { Score() } }
        for (seed in 1..PEOPLE) {
            val scene = EyeScene(seed * 7919L, layout, noise)
            val cal = scene.calibrate(change)
            scene.apply(move)
            val readers = SignalVariant.entries.flatMap { v ->
                configs.mapIndexed { i, c -> CalibratedDirectionEstimator(cal, v, c) to scores.getValue(v)[i] }
            }
            repeat(2) {
                for (side in SIDES) for (target in listOf(Direction.CENTER, side)) {
                    val at = scene.lookAt(target)
                    val good = IntArray(readers.size)
                    for (i in 0 until TARGET_FRAMES) {
                        val f = change(scene.frame(at))
                        readers.forEachIndexed { k, (estimator, score) ->
                            val d = estimator.update(f).direction
                            if (i >= SKIP_FRAMES) {
                                if (d == target) good[k]++
                                if (target == Direction.CENTER) {
                                    score.centerFrames++
                                    if (d != Direction.CENTER) score.falseFrames++
                                }
                            }
                        }
                    }
                    if (target != Direction.CENTER) readers.forEachIndexed { k, (_, score) ->
                        score.targets++
                        if (good[k] * 2 > TARGET_FRAMES - SKIP_FRAMES) score.hits++
                    }
                }
            }
        }
        return Result(scores)
    }

    private fun on(layout: Layout, gain: Float = 1f): CalibratedDirectionEstimator.Config {
        val p = PoseCompensationParams.forScreen(15.4f, layout.rotation)
        return CalibratedDirectionEstimator.Config(
            poseCompensation = true,
            poseParams = p.copy( // multiplica a correção inteira por gain, nas duas variantes
                irisGazeGain = p.irisGazeGain * gain, irisHeadGain = p.irisHeadGain * gain,
                minExtremeDegrees = p.minExtremeDegrees / gain, maxExtremeDegrees = p.maxExtremeDegrees / gain,
                defaultExtremeDegrees = p.defaultExtremeDegrees / gain,
            ),
        )
    }

    @Test
    fun stillHeadIsNotWorseWithCompensation() {
        for (layout in Layout.entries) for (noise in listOf(1.0, 2.0)) {
            val r = run(layout, Move(), listOf(OFF, on(layout)), noise)
            println("POSE $layout | parado, ruído ×${noise.toInt()} | ${r.line()}")
            for (v in SignalVariant.entries) {
                assertTrue(r[v, 1].hit >= r[v, 0].hit - 0.5, "$layout $v: acerto ${r[v, 0]} → ${r[v, 1]}")
                assertTrue(r[v, 1].falseRate <= r[v, 0].falseRate + 0.5, "$layout $v: falsos ${r[v, 0]} → ${r[v, 1]}")
            }
        }
    }

    @Test
    fun movedHeadOrPhoneIsReadBetterWithCompensation() {
        for (layout in Layout.entries) for ((name, move) in MOVES) {
            val r = run(layout, move, listOf(OFF, on(layout)))
            println("POSE $layout | $name | ${r.line()}")
            for (v in SignalVariant.entries) {
                val off = r[v, 0]
                val on = r[v, 1]
                assertTrue(on.hit >= maxOf(off.hit - 2.0, 85.0), "$layout $name $v: acerto $off → $on")
                // Se o movimento estragava o centro, o tempo em direção falsa cai a menos da metade.
                assertTrue(on.falseRate <= maxOf(off.falseRate / 2, 5.0), "$layout $name $v: falsos $off → $on")
            }
        }
    }

    /** Pior caso da compensação: não havia o que corrigir, e o erro de escala da pose e do campo da câmera vira correção. */
    @Test
    fun phoneTiltedInPlaceIsBarelyTouched() {
        for (layout in Layout.entries) for ((name, move) in TILTS) {
            // 3ª leitura: sem saber onde o rosto está na imagem (só ângulo e distância).
            val both = run(layout, move, listOf(OFF, on(layout)))
            val angleOnly = run(layout, move, listOf(on(layout))) { it.copy(faceX = 0f, faceY = 0f) }
            println("POSE $layout | $name | ${both.line()} | só ângulo: ${angleOnly.line()}")
            for (v in SignalVariant.entries) {
                assertTrue(both[v, 1].hit >= both[v, 0].hit - 5.0, "$layout $name $v: ${both[v, 0]} → ${both[v, 1]}")
                assertTrue(both[v, 1].falseRate <= both[v, 0].falseRate + 8.0, "$layout $name $v: ${both[v, 0]} → ${both[v, 1]}")
                assertTrue(angleOnly[v, 0].falseRate > both[v, 1].falseRate, "$layout $name $v: a posição do rosto deveria importar")
            }
        }
    }

    /** Correção inteira multiplicada por 0 (desligada), 0,5, 1, 1,5, 2 e 3. Metade ajuda; o dobro já perde o ganho. */
    @Test
    fun halfTheGainStillHelps() {
        val gains = listOf(0.5f, 1f, 1.5f, 2f, 3f)
        for (layout in Layout.entries) for ((name, move) in MOVES.filter { it.first in SENSITIVITY } + TILTS.last()) {
            val r = run(layout, move, listOf(OFF) + gains.map { on(layout, it) })
            println("POSE-GANHO $layout | $name | ${r.line()}")
            if (name in SENSITIVITY) for (v in SignalVariant.entries) {
                assertTrue(r[v, 1].falseRate < r[v, 0].falseRate, "$layout $name $v com meio ganho: ${r[v, 0]} → ${r[v, 1]}")
            }
        }
    }

    /** Cabeça vira 10° em 0,2 s, 0,5 s ou 1,5 s com o olhar no centro: quanto tempo fica em direção falsa. */
    @Test
    fun transientWhileMovingIsShorterThanWithout() {
        val layout = Layout.PORTRAIT
        for (moveFrames in listOf(6, 15, 45)) for (v in SignalVariant.entries) {
            val wrong = IntArray(2)
            for (seed in 1..PEOPLE) {
                val scene = EyeScene(seed * 101L, layout)
                val cal = scene.calibrate()
                val readers = listOf(OFF, on(layout)).map { CalibratedDirectionEstimator(cal, v, it) }
                val at = scene.lookAt(Direction.CENTER)
                for (i in 0 until 90 + moveFrames) {
                    scene.apply(Move(headYawDeg = 10.0 * ((i - 30).toDouble() / moveFrames).coerceIn(0.0, 1.0)))
                    val f = scene.frame(at)
                    readers.forEachIndexed { k, e -> if (e.update(f).direction != Direction.CENTER) wrong[k]++ }
                }
            }
            val ms = wrong.map { it * 1000 / 30 / PEOPLE }
            println("POSE-TRANSITO ${moveFrames * 1000 / 30} ms $v: ${ms[0]} → ${ms[1]} ms em direção falsa")
            assertTrue(ms[1] * 2 < ms[0], "$v: $ms")
        }
    }

    private companion object {
        const val PEOPLE = 40
        const val TARGET_FRAMES = 45
        const val SKIP_FRAMES = 20
        val OFF = CalibratedDirectionEstimator.Config()
        val SIDES = listOf(Direction.UP, Direction.DOWN, Direction.LEFT, Direction.RIGHT)
        val MOVES = listOf(
            "queixo 5° abaixo" to Move(headPitchDeg = -5.0),
            "queixo 10° abaixo" to Move(headPitchDeg = -10.0),
            "cabeça 5° à direita" to Move(headYawDeg = 5.0),
            "cabeça 10° à direita" to Move(headYawDeg = 10.0),
            "celular 5 cm ao lado" to Move(phoneRight = 5.0),
            "celular 12 cm ao lado" to Move(phoneRight = 12.0),
            "celular 5 cm acima" to Move(phoneUp = 5.0),
            "celular 10 cm abaixo" to Move(phoneUp = -10.0),
            "celular 10 cm mais longe" to Move(fartherCm = 10.0),
            "celular 20 cm mais longe" to Move(fartherCm = 20.0),
            "celular 10 cm mais perto" to Move(fartherCm = -10.0),
        )
        val TILTS = listOf(
            "celular inclinado 6° no lugar" to Move(phonePitchDeg = 6.0),
            "celular virado 12° no lugar" to Move(phoneYawDeg = 12.0),
            "celular inclinado 12° no lugar" to Move(phonePitchDeg = 12.0),
        )
        val SENSITIVITY = setOf("queixo 5° abaixo", "cabeça 10° à direita", "celular 5 cm ao lado")
    }
}
