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

    private fun gaze(vararg steps: TargetStep, closures: List<ClosureStep> = emptyList(), ramp: Long = 80) = SyntheticSeries.generate(
        base.copy(targets = steps.toList(), durationMillis = steps.sumOf { it.durationMillis }, closures = closures, blinkRampMillis = ramp),
    )

    /** 3 s no centro, fechado por [millis] com o olhar horizontal lido em [x], 3 s no centro. */
    private fun closed(millis: Long, close: ClosureStep, x: Float = 0f) = gaze(
        TargetStep(0f, CENTER_Y, 3_000), TargetStep(x, CENTER_Y, millis), TargetStep(0f, CENTER_Y, 3_000),
        closures = listOf(close.copy(startMillis = 3_000, durationMillis = millis)),
    )

    /** O caso do dono: a pálpebra desce, a íris lida desce junto e só um dos sinais passa do limiar antigo. */
    @Test
    fun closingTheEyesOnTheQuickPanelDoesNotSayNo() {
        for ((name, close) in SHAPES) for (millis in LENGTHS) for (dwell in DWELLS) {
            assertEquals(emptyList(), run(closed(millis, close), AppScreen.QUICK_PANEL, dwell), "$name, $millis ms, permanência $dwell")
        }
    }

    /**
     * Em qualquer tela. Com a íris descendo, reta ou na diagonal, vale para toda forma de fechar. Se ela fosse para cima ou para o lado
     * com o vertical no meio, só os dois sinais juntos seguram (o critério de antes): um sinal só ali calava a campainha de propósito.
     */
    @Test
    fun closingTheEyesChoosesNothingOnAnyScreenWhereverTheIrisGoes() {
        for (screen in listOf(AppScreen.PHRASES, AppScreen.QUICK_PANEL, AppScreen.PAUSE, AppScreen.KEYBOARD)) for ((name, close) in SHAPES) {
            val down = listOf(Triple("baixo", 0f, DOWN_Y), Triple("baixo e esquerda", -SPAN, DOWN_Y), Triple("baixo e direita", SPAN, DOWN_Y))
            val elsewhere = listOf(Triple("cima", 0f, CENTER_Y + SPAN), Triple("esquerda", -SPAN, CENTER_Y), Triple("direita", SPAN, CENTER_Y))
            for ((side, x, y) in if (name == "completo") down + elsewhere else down) {
                for (millis in LENGTHS) assertEquals(emptyList(), run(closed(millis, close.copy(gazeY = y), x), screen, 400), "$screen, $name, íris para $side, $millis ms")
            }
        }
    }

    /** Fechar em até 0,5 s e reabrir em até 1 s passa pela altura do BAIXO sem ficar nela o bastante. */
    @Test
    fun slowLidsChooseNothingEither() {
        for ((name, close) in SHAPES) for (ramp in listOf(200L, 500L)) for (dwell in DWELLS) {
            val frames = gaze(TargetStep(0f, CENTER_Y, 10_000), closures = listOf(close.copy(startMillis = 3_000, durationMillis = 4_000)), ramp = ramp)
            assertEquals(emptyList(), run(frames, AppScreen.QUICK_PANEL, dwell), "$name, rampa $ramp, permanência $dwell")
        }
    }

    /** 10 s com a leitura indo e voltando entre fechado e a pálpebra exata do BAIXO, quadro a quadro ou em rajadas. */
    @Test
    fun aClosureThatFlickersIntoDownAddsUpToNothing() {
        for ((name, close) in SHAPES) for (shut in 1..6) for (down in 1..9) for (dwell in listOf(400L, 700L)) {
            val steps = flicker(shut, down, close)
            val frames = gaze(TargetStep(0f, CENTER_Y, 3_000), TargetStep(0f, DOWN_Y, 10_000), TargetStep(0f, CENTER_Y, 3_000), closures = steps, ramp = 0)
            assertEquals(emptyList(), run(frames, AppScreen.QUICK_PANEL, dwell), "$name, $shut fechados e $down em BAIXO, permanência $dwell")
        }
    }

    /** Fechado do 3º ao 13º segundo, menos [down] quadros a cada [shut]. */
    private fun flicker(shut: Int, down: Int, close: ClosureStep): List<ClosureStep> {
        val frame = 1_000L / 30
        return (0 until 300 step shut + down).map { close.copy(startMillis = 3_000 + it * 1_000L / 30, durationMillis = shut * frame, gazeY = Float.NaN) }
    }

    /** Depois de fechar por mais que uma piscada, a pálpebra que sobe só até a altura do BAIXO não prova que o olho abriu; olhar o meio, sim. */
    @Test
    fun afterALongClosureDownNeedsAnOpenEyeFirst() {
        val close = ClosureStep(3_000, 1_000, gazeY = DOWN_Y)
        val stays = gaze(TargetStep(0f, CENTER_Y, 3_000), TargetStep(0f, DOWN_Y, 9_000), closures = listOf(close))
        assertEquals(emptyList(), run(stays, AppScreen.QUICK_PANEL, 400))
        val opens = gaze(TargetStep(0f, CENTER_Y, 5_000), TargetStep(0f, DOWN_Y, 1_000), closures = listOf(close))
        assertEquals(listOf(NO), run(opens, AppScreen.QUICK_PANEL, 400).map { it.second })
    }

    /** Uma piscada normal no meio de um "Não" de propósito custa o tempo dela, com as rampas, e não um recomeço. */
    @Test
    fun aBlinkInTheMiddleOfNoCostsOnlyItsOwnTime() {
        for (blink in listOf(100L, 200L, 300L, 400L)) for (dwell in listOf(700L, 1_000L, 4_000L)) {
            fun at(vararg blinks: Long) = run(
                gaze(TargetStep(0f, CENTER_Y, 3_000), TargetStep(0f, DOWN_Y, dwell + 3_000), closures = blinks.map { ClosureStep(it, blink, gazeY = DOWN_Y) }),
                AppScreen.QUICK_PANEL, dwell,
            ).also { assertEquals(listOf(NO), it.map { said -> said.second }, "piscada de $blink ms, permanência $dwell") }.single().first
            val extra = at(3_500) - at()
            assertTrue(extra <= blink + 100, "piscada de $blink ms, permanência $dwell: $extra ms a mais")
        }
    }

    /** Calibração antiga, sem a pálpebra do BAIXO, ou sem pálpebra nenhuma: fechado de verdade segue sem falar. */
    @Test
    fun anOldCalibrationStillSeesTheEyesClose() {
        val onlyCenter = calibration.copy(downOpenness = Float.NaN, downBlink = Float.NaN)
        val nothing = onlyCenter.copy(neutralOpenness = Float.NaN, neutralBlink = Float.NaN)
        for ((name, close) in SHAPES) for (dwell in DWELLS) {
            assertEquals(emptyList(), run(closed(3_000, close), AppScreen.QUICK_PANEL, dwell, AppDirectionReading.estimator(onlyCenter)), name)
        }
        assertEquals(emptyList(), run(closed(3_000, SHAPES[0].second), AppScreen.QUICK_PANEL, 400, AppDirectionReading.estimator(nothing)))
        for (old in listOf(onlyCenter, nothing)) {
            val down = gaze(TargetStep(0f, CENTER_Y, 3_000), TargetStep(0f, DOWN_Y, 2_000))
            assertEquals(listOf(NO), run(down, AppScreen.QUICK_PANEL, 1_000, AppDirectionReading.estimator(old)).map { it.second })
        }
    }

    @Test
    fun lookingDownOnPurposeStillSaysNo() {
        for (dwell in DWELLS) {
            val out = run(gaze(TargetStep(0f, CENTER_Y, 3_000), TargetStep(0f, CENTER_Y - SPAN, dwell + 1_000)), AppScreen.QUICK_PANEL, dwell)
            val (at, effects) = out.single()
            assertEquals(NO, effects)
            assertTrue(at - 3_000 in dwell..dwell + 300, "permanência $dwell: ${at - 3_000} ms")
        }
    }

    /**
     * O mesmo com tremor nos três sinais e, nas respostas, piscadas (tabelas em [ClosedEyesTableTest]): a metade da altura do BAIXO
     * nunca escolhe, num sinal só ou nos dois; o "Não" de propósito fica a até 4 pontos do de antes.
     */
    @Test
    fun withNoiseTheChosenLimitsStopClosingAndKeepNo() {
        val noise = IRIS_PROFILES[0].copy(bias = 0.0)
        for ((name, lid) in LIDS) {
            for (frac in listOf(0.5, 0.3, 0.0)) {
                val open = 0.02 + (lid.downOpen - 0.02) * frac
                val blink = 0.9 + (lid.downBlink - 0.9) * frac
                for ((o, b) in listOf(open to blink, open to lid.downBlink, lid.downOpen to blink)) {
                    assertEquals(0, each(40) { closing(700 + it, lid, noise, o, b, -1.1, 3_000, 400, FIXED_CONFIG) }.count { it }, "$name, $frac: $o, $b")
                }
            }
            fun share(reading: GazeReading) = each(1_000) { answer(90_000 + it, lid, noise, Direction.DOWN, 1_000, reading) }
                .count { it != null && it <= 2_000 } / 1_000.0
            assertTrue(share(FIXED_CONFIG) >= share(closedReading(null)) - 0.04, "$name: não")
        }
    }

    /** A campainha é o pedido de socorro: em até 5 s, igual à de antes (100%), também com a pálpebra 20% e 30% mais baixa que na calibração. */
    @Test
    fun theBellComesAsBeforeWithAnyLidEvenATiredOne() {
        val noise = IRIS_PROFILES[0].copy(bias = 0.0)
        for ((name, lid) in LIDS) for (height in listOf(1.0, 0.8, 0.7)) {
            val rang = each(1_000) { answer(90_000 + it, lid, noise, Direction.UP, 1_000, FIXED_CONFIG, bell = true, tired = height) }
                .count { it != null && it <= 5_000 }
            assertTrue(rang >= 990, "$name, altura $height: $rang de 1.000")
        }
    }

    private companion object {
        const val CENTER_Y = -0.08f
        const val SPAN = 0.15f
        const val DOWN_Y = CENTER_Y - SPAN
        val NO = listOf<AppEffect>(AppEffect.Speak("Não"))
        val LENGTHS = listOf(500L, 1_000L, 3_000L, 10_000L)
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
