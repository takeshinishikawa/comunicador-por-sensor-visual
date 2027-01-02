package io.github.takeshinishikawa.comunicador.wiring

import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.model.BellPhase
import io.github.takeshinishikawa.comunicador.core.model.BellState
import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.DirectionMode
import io.github.takeshinishikawa.comunicador.core.model.EventCode
import io.github.takeshinishikawa.comunicador.core.model.GazeUnavailableReason
import io.github.takeshinishikawa.comunicador.core.model.InferenceDelegate
import io.github.takeshinishikawa.comunicador.core.model.LearnedWords
import io.github.takeshinishikawa.comunicador.core.model.PerfState
import io.github.takeshinishikawa.comunicador.core.model.PhraseNode
import io.github.takeshinishikawa.comunicador.core.model.PhraseTree
import io.github.takeshinishikawa.comunicador.core.model.PipelineConfig
import io.github.takeshinishikawa.comunicador.core.port.FeatureSourceException
import io.github.takeshinishikawa.comunicador.core.testing.FakeDraftRepository
import io.github.takeshinishikawa.comunicador.core.testing.FakeLearnedWordsRepository
import io.github.takeshinishikawa.comunicador.core.testing.FakePhraseRepository
import io.github.takeshinishikawa.comunicador.core.testing.FakeSettingsRepository
import io.github.takeshinishikawa.comunicador.core.ui.AppScreen
import io.github.takeshinishikawa.comunicador.core.ui.UiAction
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.lang.reflect.Modifier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** O diagnóstico com as peças de verdade. Coletar [AppController.diagnosis] é estar com a tela dele aberta. */
class DiagnosisWiringTest {
    private val about = AboutPhone("0.1.300-abc1234", "samsung SM-A566B", "16")
    private val config = PipelineConfig(640, 480, 30, InferenceDelegate.CPU, 2, blendshapesEnabled = true)

    private val AppRig.now get() = assertNotNull(app.diagnosis.value)

    /** Abre a tela e espera a leitura seguinte. */
    private fun AppRig.show(): Job = scope.launch { app.diagnosis.collect {} }.also { pass(1_500) }

    private fun AppRig.calls() = now.run { listOf(gazeCalls, touchCalls, resumedCalls, unansweredCalls) }

    private fun AppRig.silence() {
        app.act(UiAction.SilenceBell)
        look(Direction.CENTER, 500)
    }

    @Test
    fun theReportIsWrittenInPlainWords() {
        val full = Diagnosis(
            openMillis = 7_530_000, afterFailure = true, dwellMillis = 1_200, directions = DirectionMode.TWO_VERTICAL, gazeCalls = 3, touchCalls = 1,
            resumedCalls = 1, unansweredCalls = 2, voice = VoiceState.READY, unheardPhrases = 4, gazeWorks = true, calibration = CalibrationHealth.WEAK_DOWN,
            fps = 28.46f, faceReadMillisHalf = 21.4f, faceReadMillis95 = 34.6f, seesFace = true, distanceCm = 42.3f, pitch = 12.4f, yaw = -3.2f, lux = 49.4f,
            batteryPercent = 80, plugged = true, heat = 3, cameraStops = 1, faceReadStops = 2, otherFailures = 5,
        )
        assertEquals(
            """
            Comunicador 0.1.300-abc1234
            Celular: samsung SM-A566B, Android 16
            Aberto há 2 h 5 min. Abriu depois de uma falha: sim
            Tempo para escolher: 1,2 s. Direções: só cima e baixo
            Campainha: 3 pelo olhar, 1 por toque, 1 retomada depois de uma falha
            Campainha que parou sem ninguém silenciar: 2
            Voz em português: pronta. Frases que não saíram em voz: 4
            Olhar: funcionando
            Calibração: serve, mas olhar para baixo está fraco
            Quadros por segundo agora: 28,5
            Leitura do rosto: metade em até 21 ms, 95% em até 35 ms
            Posição agora: rosto a 42 cm (estimativa), 12° para cima, 3° para a esquerda
            Luz no celular: 49 lux (escuro)
            Bateria: 80%. Na tomada: sim
            Calor do celular: muito quente
            Falhas desde que abriu: câmera 1, leitura do rosto 2, outras peças 5
            """.trimIndent(),
            full.lines(about).joinToString("\n"),
        )
        assertTrue("Luz no celular: 50 lux" in full.copy(lux = 50f).lines(about), "o limite é o da posição")
    }

    /** O que não se sabe é um traço, nunca um zero que pareça medida. */
    @Test
    fun whatIsNotKnownIsADashAndNeverAZero() {
        val lines = Diagnosis(heat = 9).lines(about)
        for (line in listOf(
            "Calibração: –", "Quadros por segundo agora: –", "Leitura do rosto: metade em até – ms, 95% em até – ms", "Luz no celular: – lux",
            "Posição agora: –", "Bateria: –. Na tomada: –", "Calor do celular: –", "Olhar: ligando a câmera",
        )) assertTrue(line in lines, "$line em $lines")
        assertTrue("Posição agora: não vê o rosto" in Diagnosis(seesFace = false).lines(about))
        val reasons = GazeUnavailableReason.entries.map { Diagnosis(gazeWorks = false, gazeOffReason = it).lines(about)[7] }
        assertEquals(reasons.size, reasons.toSet().size, "$reasons")
    }

    /** Do rosto, só distância e ângulo; nada do olhar, da pálpebra nem do que a pessoa diz. Campo novo aqui é decisão do dono. */
    @Test
    fun onlyTheAllowedFieldsExistAndNoneIsText() {
        fun fieldsOf(type: Class<*>) = type.declaredFields.filterNot { Modifier.isStatic(it.modifiers) }
        val fields = fieldsOf(Diagnosis::class.java)
        assertEquals(
            listOf(
                "afterFailure", "batteryPercent", "calibration", "cameraStops", "directions", "distanceCm", "dwellMillis", "faceReadMillis95",
                "faceReadMillisHalf", "faceReadStops", "fps", "gazeCalls", "gazeOffReason", "gazeWorks", "heat", "lux", "openMillis", "otherFailures",
                "pitch", "plugged", "resumedCalls", "seesFace", "touchCalls", "unansweredCalls", "unheardPhrases", "voice", "yaw",
            ),
            fields.map { it.name }.sorted(),
        )
        val numbers = setOf(java.lang.Integer::class.java, java.lang.Float::class.java, java.lang.Boolean::class.java)
        for (field in fields) assertTrue(field.type.isPrimitive || field.type.isEnum || field.type in numbers, "${field.name}: ${field.type}")
        assertEquals(listOf("android", "model", "version"), fieldsOf(AboutPhone::class.java).map { it.name }.sorted())
    }

    @Test
    fun nothingThePersonSaysWritesOrTeachesIsInTheReport() {
        val tree = PhraseTree(
            PhraseNode("raiz", "Raiz", children = listOf(PhraseNode("a", "Zabumba", "Quero zabumba"), PhraseNode("t", "Escrever", opensKeyboard = true))),
        )
        val words = FakeLearnedWordsRepository(LearnedWords(mapOf("xilofone" to 7), mapOf(LearnedWords.START to mapOf("xilofone" to 7))))
        appTest(phrases = FakePhraseRepository(tree), words = words, drafts = FakeDraftRepository()) {
            voice.heard = false
            open()
            calibrate()
            app.act(UiAction.SelectItem("a"))
            pass(3_000)
            assertEquals("Quero zabumba", state.highlightText)
            app.act(UiAction.OpenKeyboard)
            pass(3_000)
            app.act(UiAction.SelectItem(state.regions.flatMap { it.items }.first { it.label == "xilofone" }.id))
            val written = assertNotNull(state.draft).text
            assertEquals("xilofone", written.lowercase())
            app.act(UiAction.OpenPace)
            show()
            val report = now.lines(about).joinToString("\n").lowercase()
            for (secret in listOf("zabumba", "xilofone", "escrever")) assertTrue(secret !in report, report)
            assertEquals(1, now.unheardPhrases)
        }
    }

    @Test
    fun theBellCountsEachCallOnceAndWhoAskedForIt() = appTest {
        open()
        calibrate()
        look(Direction.CENTER, 1_000)
        look(Direction.UP, 4_500)
        assertTrue(state.bell.isActive)
        app.act(UiAction.RingBell) // a mesma chamada, pedida de novo
        bell.state.value = BellState(BellPhase.SILENT_WAIT, 1_000L)
        pass(50)
        app.act(UiAction.RingBell)
        pass(50)
        silence()
        app.act(UiAction.OpenKeyboard)
        look(Direction.CENTER, 1_000)
        look(Direction.UP, 6_000)
        assertEquals(AppScreen.QUICK_PANEL to 2, state.screen to bell.rings)
        show()
        assertEquals(listOf(2, 0, 0, 0), calls())
        silence()
        app.act(UiAction.RingBell)
        pass(1_500)
        assertEquals(listOf(2, 1, 0, 0), calls())
        bell.state.value = BellState() // o teto de tempo
        pass(1_500)
        assertEquals(listOf(2, 1, 0, 1), calls())
        app.bellCheck.press()
        pass(1_500)
        bell.testing.value = false
        pass(1_500)
        assertEquals(1, bell.tests)
        assertEquals(listOf(2, 1, 0, 1), calls(), "testar não é chamar")
    }

    /** A chamada que uma queda interrompeu volta sozinha: ninguém a pediu agora, mas se ninguém vier ela conta. */
    @Test
    fun aCallResumedAfterAFallIsNobodysRequestButCanGoUnanswered() {
        val failures = FakeFailureFile()
        appTest(failures = failures) { open() }
        appTest(failures = failures) {
            open()
            bell.state.value = BellState(BellPhase.RINGING, 500L)
            show()
            assertEquals(listOf(0, 0, 1, 0), calls())
            assertTrue(now.afterFailure)
            bell.state.value = BellState()
            pass(1_500)
            app.act(UiAction.RingBell)
            pass(1_500)
            assertEquals(listOf(0, 1, 1, 1), calls())
        }
    }

    /** Com a campainha de verdade, tocar e silenciar no mesmo instante não mostra o "tocando" a quem observa. */
    @Test
    fun aCallSilencedBeforeAnyoneSeesItStillCounts() {
        val tally = BellTally()
        tally.onState(BellState())
        tally.asked(byTouch = true)
        tally.onState(BellState(BellPhase.SILENCED, 10L))
        tally.asked(byTouch = false)
        tally.onState(BellState(BellPhase.RINGING, 20L))
        tally.asked(byTouch = true)
        tally.onState(BellState(BellPhase.RINGING, 30L)) // silenciar e tocar de novo
        assertEquals(listOf(1, 2, 0), listOf(tally.byGaze, tally.byTouch, tally.unanswered))
    }

    /** Conta a frase que não saiu, e não a que outra cortou, a que pararam, nem o que o app fala por conta própria. */
    @Test
    fun onlyAPhraseThatDidNotComeOutCounts() = appTest {
        open()
        calibrate()
        show()
        app.act(UiAction.SelectItem("agua"))
        pass(200)
        app.act(UiAction.SelectItem("agua")) // corta a primeira
        pass(200)
        app.act(UiAction.StopSpeech)
        pass(2_000)
        app.act(UiAction.SelectItem("agua")) // até o fim
        pass(4_000)
        assertNull(state.speaking)
        assertEquals(0, now.unheardPhrases)
        voice.heard = false
        app.act(UiAction.StartCalibration) // orientação sem voz
        pass(3_000)
        app.act(UiAction.CancelCalibration)
        pass(1_500)
        assertEquals(0, now.unheardPhrases)
        app.act(UiAction.SelectItem("agua"))
        pass(4_000)
        voice.failure = { IllegalStateException() }
        app.act(UiAction.SelectItem("agua"))
        pass(4_000)
        assertEquals(2, now.unheardPhrases)
    }

    /** Outro app que toma a câmera, e a câmera que se cala, não deixam evento: o que conta é ela ter parado, uma vez por parada. */
    @Test
    fun theCameraThatStopsCountsOncePerStopEvenWithoutAnEvent() = appTest {
        open()
        show()
        assertEquals(listOf(0, 0, 0), now.run { listOf(cameraStops, faceReadStops, otherFailures) })
        camera.isFailing = true
        pass(5_000)
        assertEquals(1, now.cameraStops)
        camera.isFailing = false
        pass(1_500)
        camera.muted = true
        pass(5_000)
        assertEquals(2, now.cameraStops)
        assertTrue(events.isEmpty(), "$events")
        camera.muted = false
        pass(1_500)
        camera.broken = { FeatureSourceException(EventCode.LANDMARKER_ERROR) }
        app.onVisible(false)
        pass(1_000)
        app.onVisible(true)
        pass(40_000)
        assertTrue(events.count { it == EventCode.LANDMARKER_ERROR } > 2, "$events")
        assertEquals(2 to 1, now.cameraStops to now.faceReadStops)
        camera.broken = null
        light.failure = { IllegalStateException() } // outra peça
        light.value.value = 1f
        pass(35_000)
        assertEquals(listOf<Any?>(2, 1, 1, null), now.run { listOf(cameraStops, faceReadStops, otherFailures, lux) })
        camera.muted = true // depois da falha do rosto, a da câmera volta a ser dela
        pass(5_000)
        assertEquals(3 to 1, now.cameraStops to now.faceReadStops)
    }

    /** O erro some antes de a câmera voltar, ou fica velho até ela religar: a parada é a mesma. */
    @Test
    fun aStopEndsOnlyWithANewFrame() = appTest {
        open()
        show()
        camera.muted = true
        camera.isFailing = true
        pass(800)
        camera.isFailing = false
        pass(6_000)
        assertEquals(1, now.cameraStops)
        camera.muted = false
        pass(1_500)
        camera.isFailing = true
        pass(1_500)
        app.onVisible(false)
        pass(5_000)
        app.onVisible(true)
        camera.isFailing = false
        pass(3_000)
        assertEquals(2, now.cameraStops)
    }

    @Test
    fun theLiveReadingsAreTheOnesOfNow() = appTest(settings = FakeSettingsRepository(AppSettings(dwellMillis = 1_500))) {
        open()
        show()
        assertEquals(CalibrationHealth.MISSING to GazeUnavailableReason.NOT_CALIBRATED, now.calibration to now.gazeOffReason)
        assertEquals(1_500L to null, now.dwellMillis to now.fps)
        camera.perf = PerfState(config, 0, 0f, Float.NaN, Float.NaN)
        pass(1_500)
        assertNull(now.fps, "nenhum quadro lido ainda")
        camera.perf = PerfState(config, 0, 27.5f, 20f, 31f)
        camera.pitch = 9f
        camera.place = Place(distance = 0.2f)
        light.value.value = 12f
        device.reading = device.reading.copy(batteryPercent = 33, plugged = false, thermalStatus = 2)
        pass(3_000)
        assertEquals(listOf(27.5f, 20f, 31f, 9f, 0f, 12f), now.run { listOf(fps, faceReadMillisHalf, faceReadMillis95, pitch, yaw, lux) })
        assertEquals(54f, assertNotNull(now.distanceCm), 0.01f)
        assertEquals(listOf<Any?>(33, false, 2, true), now.run { listOf(batteryPercent, plugged, heat, seesFace) })
        camera.face = false
        pass(1_500)
        assertEquals(listOf<Any?>(false, null, null, null), now.run { listOf(seesFace, distanceCm, pitch, yaw) })
        camera.muted = true
        pass(5_000)
        assertEquals(listOf<Any?>(GazeUnavailableReason.NO_FRAMES, null, null, null), now.run { listOf(gazeOffReason, fps, faceReadMillisHalf, seesFace) })
        device.failure = { IllegalStateException() }
        pass(3_000)
        assertEquals(listOf<Any?>(null, null, null), now.run { listOf(batteryPercent, plugged, heat) })
    }

    @Test
    fun theCalibrationInUseIsToldAsTheAppReadsIt() = appTest {
        open()
        calibrate()
        show()
        assertEquals(CalibrationHealth.GOOD to true, now.calibration to now.gazeWorks)
        camera.irisMisses = Direction.DOWN
        calibrate()
        app.act(UiAction.Back)
        pass(3_000)
        assertEquals(CalibrationHealth.WEAK_DOWN, now.calibration)
    }

    /** Sem a tela, nada é lido; fora de vista, ela continua coletando, e o sensor desliga do mesmo jeito. */
    @Test
    fun theLightSensorIsOnOnlyWithTheScreenInSight() = appTest {
        open()
        calibrate()
        pass(5_000)
        assertEquals<Pair<Any?, Int>>(null to 0, app.diagnosis.value to light.mostOn)
        val screen = show()
        assertEquals(1, light.on)
        app.onVisible(false)
        pass(50)
        assertEquals<Pair<Any?, Int>>(null to 0, app.diagnosis.value to light.on)
        pass(20_000)
        assertEquals(0, light.on)
        app.onVisible(true)
        pass(1_500)
        assertEquals<Pair<Any?, Int>>(300f to 1, now.lux to light.on)
        screen.cancel()
        pass(300)
        assertEquals<Pair<Any?, Int>>(null to 0, app.diagnosis.value to light.on)
        assertTrue(uncaught.isEmpty() && events.isEmpty(), "$events $uncaught")
    }
}
