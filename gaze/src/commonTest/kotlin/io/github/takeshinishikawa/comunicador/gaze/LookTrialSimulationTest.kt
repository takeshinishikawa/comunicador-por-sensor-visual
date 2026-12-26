package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.Direction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * O teste do olhar de ponta a ponta com as peças reais: quadros do [EyeScene] → [GridCalibrationCollector] → [HeadMotion] →
 * [LookTrial], com o celular andado para o lado depois. **Sanidade, não evidência:** o modelo do olho é nosso.
 */
class LookTrialSimulationTest {
    private val screen = PHONE_PORTRAIT

    /** Ponto da tela nos eixos do [EyeScene], com erro de fixação sorteado por alvo ([EyeScene.lookAt] do centro). */
    private fun EyeScene.lookAt(t: GridTarget): Vec =
        Vec((screen.xCm(t.xFrac) - screen.widthCm / 2).toDouble(), (screen.heightCm / 2 - screen.yCm(t.yFrac)).toDouble(), 0.0) +
            lookAt(Direction.CENTER)

    private fun EyeScene.collect(targets: List<GridTarget>, millis: Long, neutral: GridCalibrationCollector? = null): GridCalibrationCollector {
        val c = GridCalibrationCollector(
            targets, GridCalibrationCollector.Config(pointMillis = millis, skipFailedPoints = neutral != null),
            neutral?.neutralOpenness ?: Float.NaN, neutral?.neutralBlink ?: Float.NaN,
        )
        var index = -1
        var at = lookAt(targets[0])
        while (c.state == GridCalibrationCollector.State.RUNNING) {
            if (c.pointIndex != index) {
                index = c.pointIndex
                at = lookAt(targets[index])
            }
            c.onFrame(frame(at))
        }
        return c
    }

    private fun person(seed: Long, move: Move): LookResult {
        val scene = EyeScene(seed, Layout.PORTRAIT)
        val nine = scene.collect(GridLayouts.ninePoints(), 1_500L)
        val still = scene.collect(stillTargets(seed.toInt()), 1_300L, nine)
        val motion = HeadMotion(nine.neutralOpenness, nine.neutralBlink)
        val center = scene.lookAt(GridTarget(0.5f, 0.5f))
        var i = 0
        while (motion.acceptedMillis < 8_000L) { // 4 s para os lados, 4 s para cima e para baixo
            val swing = 8.0 * ExactEye.triangle(i / 60f)
            scene.apply(if (i < 120) Move(phoneRight = swing) else Move(phoneUp = swing))
            motion.onFrame(scene.frame(center))
            i++
        }
        scene.apply(move)
        val moved = scene.collect(GRID_3X4_CENTERS, 1_300L, nine)
        return LookTrial.evaluate(screen, assertNotNull(nine.result), still.collected, moved.collected, motion)
    }

    @Test
    fun afterThePhoneSlidesTheHeadEffectReducesTheError() {
        val people = (1..PEOPLE).map { person(it * 7919L, Move(phoneRight = 8.0)) }
        fun mean(what: (LookResult) -> Float) = people.map { what(it).toDouble() }.average()
        for (m in LookModel.entries) {
            println("OLHAR $m | parado ${cm(mean { it.models.getValue(m).still.meanErrorCm })} | mexeu 8 cm ${cm(mean { it.models.getValue(m).moved.meanErrorCm })}")
        }
        println(
            "OLHAR celular andando: ${cm(mean { it.head.whileMoving!!.beforeCm })} → ${cm(mean { it.head.whileMoving!!.afterCm })}; " +
                "razão h ${people.minOf { it.head.horizontalRatio }} a ${people.maxOf { it.head.horizontalRatio }}; " +
                "recentrar sempre, parado ${cm(mean { it.alwaysRecenterStill.meanErrorCm })}; " +
                "áreas ${people.sumOf { it.models.getValue(LookModel.TODAY).areas!!.hits }} de ${12 * PEOPLE}; " +
                "vereditos ${LookChange.entries.map { c -> c to people.groupingBy { it.verdicts.getValue(c) }.eachCount() }}",
        )
        assertTrue(people.all { it.head.measured })
        assertTrue(people.all { it.head.horizontalRatio < 0f && it.head.verticalRatio < 0f }, "cabeça e olhar têm sinais opostos")
        assertTrue(people.all { it.models.getValue(LookModel.TODAY).moved.measured == 12 })
        val before = mean { it.models.getValue(LookModel.TODAY).moved.meanErrorCm }
        val after = mean { it.models.getValue(LookModel.HEAD).moved.meanErrorCm }
        assertTrue(after < 0.7 * before, "$before → $after")
        assertTrue(mean { it.models.getValue(LookModel.HEAD).still.versus!!.differenceCm } < 0.3)
        assertTrue(mean { it.head.whileMoving!!.afterCm } < 0.8 * mean { it.head.whileMoving!!.beforeCm })
        assertTrue(people.count { it.calibrationToMoved!!.isPerceived } > 0.9 * PEOPLE)
    }

    /** O coletor real entrega a pose e a pálpebra dos mesmos quadros aceitos. */
    @Test
    fun theCollectorKeepsPoseLidAndTremorPerTarget() {
        val c = GridCalibrationCollector(listOf(GridTarget(0.5f, 0.5f), GridTarget(0.1f, 0.1f)))
        var i = 0
        while (c.state == GridCalibrationCollector.State.RUNNING) {
            val wave = i % 3 - 1 // −1, 0, 1
            val f = face(i * FRAME_NANOS_30FPS, irisX = 0.02f + 0.01f * wave, irisY = 0.03f, open = 0.25f, blink = 0.1f)
                .copy(headYaw = 5f + wave, headPitch = -3f, headZ = 40f, faceX = 0.1f, faceY = -0.05f)
            // Um quadro rejeitado com outra pose, e o 2º alvo sem pose na maioria dos quadros.
            c.onFrame(if (i % 5 == 0) f.copy(facePresent = false, headYaw = 90f) else if (c.pointIndex == 1 && i % 5 != 1) f.copy(headZ = Float.NaN) else f)
            i++
        }
        val (first, second) = assertNotNull(c.result)
        assertEquals(NeutralPose(5f, -3f, 40f, 0.1f, -0.05f), first.pose)
        assertEquals(0.25f, first.openness)
        assertEquals(0.1f, first.blink)
        assertEquals(0.01f, first.irisMadH, 1e-6f)
        assertEquals(0f, first.irisMadV)
        assertEquals(null, second.pose)
        assertEquals(0.25f, second.openness)
    }

    private companion object {
        const val PEOPLE = 40
    }
}
