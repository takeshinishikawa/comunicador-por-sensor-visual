package io.github.takeshinishikawa.comunicador.tools.replay

import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.model.GazeAvailability
import io.github.takeshinishikawa.comunicador.core.testing.ClosureStep
import io.github.takeshinishikawa.comunicador.core.testing.SyntheticParams
import io.github.takeshinishikawa.comunicador.core.testing.SyntheticSeries
import io.github.takeshinishikawa.comunicador.core.testing.TargetStep
import io.github.takeshinishikawa.comunicador.core.ui.AppEffect
import io.github.takeshinishikawa.comunicador.core.ui.AppScreen
import io.github.takeshinishikawa.comunicador.core.ui.CueKind
import io.github.takeshinishikawa.comunicador.core.ui.UiAction
import io.github.takeshinishikawa.comunicador.gaze.AppDirectionReading
import io.github.takeshinishikawa.comunicador.gaze.CalibratedDirectionEstimator
import io.github.takeshinishikawa.comunicador.gaze.DirectionCalibration
import io.github.takeshinishikawa.comunicador.gaze.DirectionCalibrationCollector
import io.github.takeshinishikawa.comunicador.interaction.SpeechUpdate
import io.github.takeshinishikawa.comunicador.interaction.TalkSession
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Olhos fechados não escolhem, não falam e não chamam (achado do A56, 26/12/2026: fechar os olhos falou "Não"). Peças reais:
 * coleta da calibração, estimador do app e [TalkSession]. **Sanidade, não evidência**: os números da pálpebra são suposição.
 */
class ClosedEyesTest {
    /** Pálpebra de quem usa: abertura e `eyeBlink` no centro (0,05, do gerador) e olhando para BAIXO. */
    private val base = SyntheticParams(
        seed = 9L, blinksPerMinute = 0.0, irisSigmaX = 0.004f, irisSigmaY = 0.004f, blinkRampMillis = 80,
        baseOpen = 0.30f, lidDownOpenFactor = 0.6f, lidDownBlink = 0.35f, lidNeutralY = CENTER_Y, lidDownFullY = SPAN,
    )

    private val calibration: DirectionCalibration by lazy {
        val collector = DirectionCalibrationCollector()
        val steps = listOf(
            TargetStep(0f, CENTER_Y, 2_000), TargetStep(0f, CENTER_Y + SPAN, 1_500), TargetStep(0f, CENTER_Y - SPAN, 1_500),
            TargetStep(-SPAN, CENTER_Y, 1_500), TargetStep(SPAN, CENTER_Y, 2_000),
        )
        SyntheticSeries.generate(base.copy(durationMillis = 8_500, targets = steps)).forEach(collector::onFrame)
        checkNotNull(collector.result)
    }

    /** O que o olhar pediu, com o instante (ms); o pedido de olhar o meio não é escolha. */
    private fun run(
        frames: Sequence<FaceFeatures>, screen: AppScreen, dwellMillis: Long,
        estimator: CalibratedDirectionEstimator = AppDirectionReading.estimator(calibration),
    ): List<Pair<Long, List<AppEffect>>> {
        val session = TalkSession(restTree, AppSettings(dwellMillis = dwellMillis), KeyTree())
        session.onGazeAvailability(GazeAvailability.Available)
        when (screen) {
            AppScreen.QUICK_PANEL -> session.onAction(UiAction.OpenQuickPanel, 0L)
            AppScreen.PAUSE -> session.onAction(UiAction.Pause, 0L)
            AppScreen.KEYBOARD -> session.onAction(UiAction.OpenKeyboard, 0L)
            else -> Unit
        }
        val out = ArrayList<Pair<Long, List<AppEffect>>>()
        for (f in frames) {
            val effects = session.onGaze(estimator.update(f)).filter { it != AppEffect.Cue(CueKind.LOOK_AT_CENTER) }
            if (effects.isNotEmpty()) out += (f.tsNanos - base.startNanos) / 1_000_000L to effects
            session.state.speaking?.let { session.onSpeech(SpeechUpdate.Finished(it)) }
        }
        return out
    }

    private fun gaze(vararg steps: TargetStep, closures: List<ClosureStep> = emptyList()): Sequence<FaceFeatures> = SyntheticSeries.generate(
        base.copy(targets = steps.toList(), durationMillis = steps.sumOf { it.durationMillis }, closures = closures),
    )

    /** 3 s no centro, fechado por [millis], 3 s no centro, para cada forma de fechar. */
    private fun closed(millis: Long, close: ClosureStep) =
        gaze(TargetStep(0f, CENTER_Y, 6_000 + millis), closures = listOf(close.copy(startMillis = 3_000, durationMillis = millis)))

    /** O caso do dono: a pálpebra desce, a íris lida desce junto e só um dos sinais passa do limiar antigo. */
    @Test
    fun closingTheEyesOnTheQuickPanelDoesNotSayNo() {
        for ((name, close) in SHAPES) for (millis in listOf(500L, 1_000L, 3_000L, 10_000L)) for (dwell in DWELLS) {
            assertEquals(emptyList(), run(closed(millis, close), AppScreen.QUICK_PANEL, dwell), "$name, $millis ms, permanência $dwell")
        }
    }

    @Test
    fun lookingDownOnPurposeStillSaysNo() {
        for (dwell in DWELLS) {
            val out = run(gaze(TargetStep(0f, CENTER_Y, 3_000), TargetStep(0f, CENTER_Y - SPAN, dwell + 1_000)), AppScreen.QUICK_PANEL, dwell)
            val (at, effects) = out.single()
            assertTrue(effects.single().let { it is AppEffect.Speak && it.text == "Não" }, "$effects")
            assertTrue(at - 3_000 in dwell..dwell + 300, "permanência $dwell: ${at - 3_000} ms")
        }
    }

    private companion object {
        const val CENTER_Y = -0.08f
        const val SPAN = 0.15f
        const val DOWN_Y = CENTER_Y - SPAN
        val DWELLS = listOf(400L, 700L, 1_000L, 4_000L)

        /** Formas de fechar. BAIXO calibrado: abertura 0,18 e `eyeBlink` 0,35. */
        val SHAPES = listOf(
            "completo" to ClosureStep(0, 1, 0.02f, 0.9f, DOWN_Y),
            "parcial" to ClosureStep(0, 1, 0.11f, 0.6f, DOWN_Y),
            "só a abertura" to ClosureStep(0, 1, 0.08f, Float.NaN, DOWN_Y),
            "só o eyeBlink" to ClosureStep(0, 1, Float.NaN, 0.75f, DOWN_Y - 0.5f * SPAN),
        )
    }
}
