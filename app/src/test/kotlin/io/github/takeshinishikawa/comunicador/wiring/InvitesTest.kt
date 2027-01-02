package io.github.takeshinishikawa.comunicador.wiring

import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.model.GazeAvailability
import io.github.takeshinishikawa.comunicador.core.model.GazeUnavailableReason
import io.github.takeshinishikawa.comunicador.core.testing.SyntheticParams
import io.github.takeshinishikawa.comunicador.core.testing.SyntheticSeries
import io.github.takeshinishikawa.comunicador.core.ui.AppScreen
import io.github.takeshinishikawa.comunicador.core.ui.AppUiState
import io.github.takeshinishikawa.comunicador.gaze.AxisCalibration
import io.github.takeshinishikawa.comunicador.gaze.DirectionCalibration
import io.github.takeshinishikawa.comunicador.gaze.VariantCalibration
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class InvitesTest {
    private fun off(reason: GazeUnavailableReason) = AppUiState(AppScreen.PHRASES, gaze = GazeAvailability.Unavailable(reason))

    @Test
    fun invitesOnlyToWhatACaregiverCanFix() {
        assertEquals(InviteKind.ALLOW_CAMERA, inviteFor(off(GazeUnavailableReason.NO_PERMISSION), cameraBlocked = false))
        assertEquals(InviteKind.UNBLOCK_CAMERA, inviteFor(off(GazeUnavailableReason.NO_PERMISSION), cameraBlocked = true))
        assertEquals(InviteKind.CALIBRATE, inviteFor(off(GazeUnavailableReason.NOT_CALIBRATED), cameraBlocked = false))
        (GazeUnavailableReason.entries - GazeUnavailableReason.NO_PERMISSION - GazeUnavailableReason.NOT_CALIBRATED).forEach {
            assertEquals(null, inviteFor(off(it), cameraBlocked = false))
        }
        listOf(GazeAvailability.Starting, GazeAvailability.Available).forEach {
            assertEquals(null, inviteFor(AppUiState(AppScreen.PHRASES, gaze = it), cameraBlocked = false))
        }
    }

    /** A fixação segura e a luz (RS-06), antes de calibrar e só ali. */
    @Test
    fun onlyTheCalibrationInviteSaysHowToHoldThePhone() {
        val said = InviteKind.CALIBRATE.details.joinToString(" ")
        listOf("suporte firme", "cordão de segurança", "35 a 50 cm", "Nunca no corpo", "travesseiro", "em cima do rosto", "luz de frente").forEach {
            assertTrue(it in said, it)
        }
        (InviteKind.entries - InviteKind.CALIBRATE).forEach { assertTrue(it.details.isEmpty(), "$it") }
    }

    private val noCamera = off(GazeUnavailableReason.NO_PERMISSION)
    private val uncalibrated = off(GazeUnavailableReason.NOT_CALIBRATED)
    private val mute = mapOf(
        VoiceState.TO_DOWNLOAD to InviteKind.DOWNLOAD_VOICE, VoiceState.TO_INSTALL to InviteKind.INSTALL_VOICE, VoiceState.NOT_ANSWERING to InviteKind.CHECK_VOICE,
    )

    /** Dispensa um por um, a partir de [state], e diz o que foi pedido. */
    private fun asked(state: AppUiState, voice: VoiceState): List<InviteKind> = buildList {
        var closed = emptySet<InviteStep>()
        while (true) {
            val invite = inviteFor(state, cameraBlocked = false, voice, closed) ?: break
            add(invite)
            closed = closedAfter(invite, state, cameraBlocked = false, voice, closed)
        }
        // Dispensados todos, nada mais cobre as frases, mude o que mudar.
        for (later in listOf(noCamera, uncalibrated)) VoiceState.entries.forEach { assertEquals(null, inviteFor(later, true, it, closed), "$later $it") }
    }

    @Test
    fun theVoiceIsAskedForAfterTheCameraAndBeforeTheCalibrationAndClosingItClosesNothingElse() {
        for ((voice, invite) in mute) {
            assertEquals(listOf(InviteKind.ALLOW_CAMERA, invite), asked(noCamera, voice))
            assertEquals(listOf(invite, InviteKind.CALIBRATE), asked(uncalibrated, voice))
            assertEquals("Agora não", invite.dismiss)
        }
        assertEquals(listOf(InviteKind.ALLOW_CAMERA), asked(noCamera, VoiceState.CHECKING))
        assertEquals(listOf(InviteKind.CALIBRATE), asked(uncalibrated, VoiceState.READY))
    }

    /** O botão da seção não afirma que falta a voz quando o motor só não respondeu. */
    @Test
    fun theShortLabelSaysTheVoiceIsMissingOnlyWhenAnEngineSaidSo() {
        val labels = VoiceState.entries.associateWith { it.problem }
        assertEquals(setOf(VoiceState.TO_DOWNLOAD, VoiceState.TO_INSTALL), labels.filterValues { it == "falta a voz" }.keys)
        assertEquals("a voz não respondeu", labels[VoiceState.NOT_ANSWERING])
        VoiceState.entries.forEach { assertEquals(it.invite == null, it.problem == null, "$it") }
    }

    /** Estes textos aparecem com o botão "Ajustes" do app na mesma tela: os do Android são "do celular". */
    @Test
    fun theBlockedCameraPointsToTheSettingsOfThePhone() {
        assertTrue("ajustes do celular" in InviteKind.UNBLOCK_CAMERA.message)
        assertEquals("Abrir os ajustes do celular", InviteKind.UNBLOCK_CAMERA.action)
    }

    @Test
    fun theCalibrationWaitsForTheVoiceToBeCheckedOrGivenUpOn() {
        assertEquals(null, inviteFor(uncalibrated, false, VoiceState.CHECKING))
        assertEquals(InviteKind.CALIBRATE, inviteFor(uncalibrated, false, VoiceState.CHECKING, setOf(InviteStep.VOICE)))
        assertEquals(InviteKind.CALIBRATE, inviteFor(uncalibrated, false, VoiceState.TO_INSTALL, setOf(InviteStep.VOICE)), "já à mostra, não troca")
        for (gaze in listOf(GazeAvailability.Starting, GazeAvailability.Available)) {
            assertEquals(null, inviteFor(AppUiState(AppScreen.PHRASES, gaze = gaze), false, VoiceState.TO_INSTALL))
        }
    }

    @Test
    fun measurementReadsAsText() {
        val lines = GazeMeasurement(
            125_900, 7, 2, 1, medianVertical = 0.31f, medianHorizontal = 0.05f, centerShare = 0.494f, fps = 28.46f,
            medianVerticalUsed = 0.08f, centerShareUsed = 0.971f,
            openness = LidLevels(0.304f, 0.18f, 0.05f), eyeBlink = LidLevels(0.05f, null, 0.9f), closedShare = 0.117f,
        ).lines()
        assertEquals("Tempo com o olhar valendo: 2 min 5 s", lines[0])
        assertEquals("Escolhas pelo olhar: 7; falas: 2; campainhas: 1", lines[1])
        assertEquals("Distância do meio (0 = meio, 1 = borda): vertical 0,31, horizontal 0,05", lines[2])
        assertEquals("Quadros perto do meio na vertical: 49%", lines[3])
        assertEquals("Depois da correção do descanso: vertical 0,08; perto do meio 97%", lines[4])
        assertEquals("Quadros por segundo: 28,5", lines[5])
        assertEquals("Abertura do olho: meio 0,30, baixo 0,18, mais fechado 0,05", lines[6])
        assertEquals("Piscar (eyeBlink): meio 0,05, baixo –, mais fechado 0,90", lines[7])
        assertEquals("Olho lido como fechado: 12% do tempo. Mais fechado = média de 1 s seguido.", lines[8])
        assertEquals("Abertura do olho: meio –, baixo –, mais fechado –", GazeMeasurement().lines()[6])
        assertEquals("Depois da correção do descanso: vertical –; perto do meio –", GazeMeasurement().lines()[4])
        assertEquals("Quadros por segundo: –", GazeMeasurement().lines()[5])
    }

    @Test
    fun meterKeepsMediansAndSharesAndIgnoresClosedEyesForPosition() {
        val meter = GazeMeter()
        var ts = 0L
        listOf(0.1f, -0.3f, 0.41f, -0.41f, 0.9f).forEach { v -> repeat(20) { meter.onFrame(ts, 0.05f, v, v / 2); ts += 40_000_000L } }
        repeat(100) { meter.onFrame(ts, Float.NaN, Float.NaN, Float.NaN); ts += 40_000_000L }
        ts += 5_000_000_000L // o olhar não valia: não conta
        meter.onFrame(ts, 5f, -5f, -5f)
        val m = meter.summary()
        assertEquals(0.41f, m.medianVertical!!, 0.011f)
        assertEquals(0.05f, m.medianHorizontal!!, 0.011f)
        assertEquals(40f / 101, m.centerShare!!, 0.001f)
        assertEquals(0.21f, m.medianVerticalUsed!!, 0.011f)
        assertEquals(80f / 101, m.centerShareUsed!!, 0.001f)
        assertEquals(199 * 40L, m.gazeMillis)
        assertEquals(25f, m.fps!!, 0.01f)
    }

    private val axis = AxisCalibration(0f, 0.1f, -0.1f)
    private val calibration = DirectionCalibration(
        null, VariantCalibration(axis, axis), neutralOpenness = 0.3f, neutralBlink = 0.05f, downOpenness = 0.18f, downBlink = 0.35f,
    )
    private val template = SyntheticSeries.generate(SyntheticParams(durationMillis = 100, blinksPerMinute = 0.0)).first()

    /** Passa [frames] quadros a 25 por segundo com a pálpebra dada, a partir de [from]; devolve o instante do próximo. */
    private fun GazeMeter.see(from: Long, frames: Int, open: Float, blink: Float, closed: Boolean = false, blendshapes: Boolean = true): Long {
        repeat(frames) {
            val f = template.copy(
                tsNanos = from + it * 40_000_000L, openLeft = open - 0.01f, openRight = open + 0.01f, eyeBlinkLeft = blink, eyeBlinkRight = blink,
                hasBlendshapes = blendshapes,
            )
            onLid(f, onFrame(f.tsNanos, 0f, 0f, 0f), closed)
        }
        return from + frames * 40_000_000L
    }

    @Test
    fun theMostClosedLidIsASustainedOneAndNotABlink() {
        val meter = GazeMeter()
        meter.onCalibration(calibration)
        var ts = meter.see(0L, 100, 0.3f, 0.05f)
        ts = meter.see(ts, 8, 0.02f, 0.9f, closed = true) // piscada de 320 ms
        ts = meter.see(ts, 92, 0.3f, 0.05f)
        val blinked = meter.summary()
        assertTrue(blinked.openness!!.mostClosed!! > 0.18f && blinked.eyeBlink!!.mostClosed!! < 0.35f, "$blinked")
        ts = meter.see(ts, 50, 0.06f, 0.8f, closed = true) // 2 s
        ts = meter.see(ts, 50, 0.3f, 0.05f)
        val m = meter.summary()
        assertEquals(LidLevels(0.3f, 0.18f, 0.06f), m.openness!!.let { it.copy(mostClosed = (it.mostClosed!! * 1_000).roundToInt() / 1_000f) })
        assertEquals(0.8f, m.eyeBlink!!.mostClosed!!, 0.001f)
        assertEquals(58f / 299, m.closedShare!!, 0.005f)
        meter.reset()
        assertEquals(GazeMeasurement(), meter.summary(), "zerar não deixa nem os números da calibração")
        meter.see(ts, 60, 0.3f, 0.05f)
        assertEquals(0.3f, meter.summary().openness!!.mostClosed!!, 0.001f, "nem o mais fechado de antes")
    }

    /** Rosto que some, câmera parada e sinal ausente não viram pálpebra fechada, nem emendam duas metades de janela. */
    @Test
    fun interruptionsAndMissingSignalsAreNotAClosedLid() {
        val meter = GazeMeter()
        var ts = meter.see(0L, 24, 0.02f, 0.9f)
        meter.onLid(FaceFeatures.noFace(ts), meter.onFrame(ts, Float.NaN, Float.NaN, Float.NaN), closed = false)
        ts = meter.see(ts + 40_000_000L, 20, 0.02f, 0.9f)
        ts = meter.see(ts + 5_000_000_000L, 20, 0.02f, 0.9f)
        assertEquals(LidLevels(null, null, null), meter.summary().openness)
        assertEquals(LidLevels(null, null, null), meter.summary().eyeBlink)
        meter.see(ts + 5_000_000_000L, 60, 0.1f, 0.9f, blendshapes = false)
        assertEquals(0.1f, meter.summary().openness!!.mostClosed!!, 0.001f)
        assertEquals(null, meter.summary().eyeBlink!!.mostClosed)
        meter.onCalibration(calibration)
        assertEquals(LidLevels(0.3f, 0.18f, null), meter.summary().openness, "outra calibração: recomeça")
    }
}
