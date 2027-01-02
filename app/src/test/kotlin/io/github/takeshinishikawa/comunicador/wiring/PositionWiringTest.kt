package io.github.takeshinishikawa.comunicador.wiring

import io.github.takeshinishikawa.comunicador.core.model.AccessMode
import io.github.takeshinishikawa.comunicador.core.model.BellPhase
import io.github.takeshinishikawa.comunicador.core.model.BellState
import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.GazeAvailability
import io.github.takeshinishikawa.comunicador.core.model.GazeUnavailableReason
import io.github.takeshinishikawa.comunicador.core.ui.AppScreen
import io.github.takeshinishikawa.comunicador.core.ui.UiAction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A trava de posição com as peças de verdade: câmera → `PositionGuard` → estimador → `TalkSession` → voz e campainha (TK-234). */
class PositionWiringTest {
    private val out = GazeAvailability.Unavailable(GazeUnavailableReason.OUT_OF_PLACE)
    private val sides = listOf(Direction.UP, Direction.DOWN, Direction.LEFT, Direction.RIGHT)
    private val moves = mapOf(
        "direita" to Place(side = -12f), "esquerda" to Place(side = 12f), "cima" to Place(height = -11f), "baixo" to Place(height = 11f),
        "perto" to Place(distance = -0.23f), "longe" to Place(distance = 0.23f),
    )
    private val far = Place(side = 32f, reads = Direction.UP)
    private val moved = "O celular saiu do lugar."
    private val call = "$moved Ponha na frente do rosto."

    private fun AppRig.ready(screen: UiAction? = null) {
        open()
        calibrate()
        screen?.let(app::act)
        look(Direction.CENTER, 2_000)
        assertEquals(GazeAvailability.Available, state.gaze)
    }

    /** O celular sai do lugar e a trava avisa. */
    private fun AppRig.lock(place: Place = far) {
        look(Direction.CENTER, 300)
        camera.place = place
        pass(1_600)
        assertEquals(out, state.gaze)
        assertNotNull(app.position.value)
    }

    private fun AppRig.count(text: String) = voice.texts.count { it == text }

    private fun AppRig.calm() = assertTrue(uncaught.isEmpty() && events.isEmpty(), "$events $uncaught")

    /** O defeito do run164: suporte movido, olhar no meio, e o app falou "Sim" e tocou a campainha. */
    @Test
    fun aMovedPhoneNeverSpeaksNorRingsWhateverTheMiddleIsReadAs() {
        val before = mapOf<String, AppRig.() -> Unit>(
            "descansando" to {},
            "escolha pela metade" to { look(if (state.screen == AppScreen.PAUSE) Direction.RIGHT else Direction.LEFT, 600) },
            "campainha pela metade" to { look(Direction.UP, if (state.screen == AppScreen.PAUSE) 1_600 else 2_400) },
        )
        for (screen in listOf(UiAction.OpenQuickPanel, UiAction.Back, UiAction.OpenKeyboard, UiAction.Pause)) appTest {
            ready()
            for ((move, place) in moves) for (reads in sides) for ((doing, start) in before) {
                val case = "$screen, celular para $move lido $reads, $doing"
                app.act(UiAction.Back)
                app.act(screen)
                look(Direction.CENTER, 2_000)
                assertEquals(GazeAvailability.Available, state.gaze, case)
                start()
                if (doing != "descansando") assertTrue(state.bellHold != null || state.progress.fraction > 0.2f || state.screen == AppScreen.QUICK_PANEL, case)
                val phrases = voice.phrases.size
                val shown = state.screen to state.draft
                camera.place = place.copy(reads = reads)
                look(Direction.CENTER, 200)
                val stopped = state
                pass(12_000)
                assertEquals(phrases, voice.phrases.size, "$case: ${voice.phrases}")
                assertEquals(0, bell.rings, case)
                assertEquals(out, stopped.gaze, case)
                assertTrue(stopped.progress.fraction == 0f && stopped.bellHold == null, case)
                assertEquals(shown, state.screen to state.draft, case)
                camera.place = Place()
                pass(1_000)
            }
            calm()
        }
    }

    /** Sem ninguém tocar em nada: um olhar no meio, um em cima, e o "Sim" e o "Não" de propósito valem no lugar novo. */
    @Test
    fun aLookAtTheMiddleAndOneUpBringTheGazeBackAndYesAndNoWork() {
        for ((move, place) in moves) for (reads in sides) appTest {
            val case = "$move lido $reads"
            ready(UiAction.OpenQuickPanel)
            val saved = disk.stored.toMap()
            follow()
            camera.place = place.copy(reads = reads)
            pass(200)
            val took = passUntil(15_000) { state.gaze == GazeAvailability.Available }
            assertTrue(took in 4_000..9_000, "$case: $took ms")
            pass(100)
            assertEquals(listOf(moved, "Olhe para o meio.", "Agora para cima.", "Pronto."), voice.texts.takeLast(4), case)
            assertEquals(0, voice.attentions, case)
            assertEquals(listOf(Beep.TARGET_DONE, Beep.TARGET_DONE, Beep.FINISHED), voice.beeps.takeLast(3), case)
            assertNull(app.position.value)
            pass(10_000)
            assertTrue(voice.phrases.isEmpty(), case)
            for ((side, answer) in listOf(Direction.UP to "Sim", Direction.DOWN to "Não")) {
                look(Direction.CENTER, 2_000)
                look(side, 1_600)
                assertEquals(answer, voice.phrases.last(), case)
            }
            assertEquals(2, voice.phrases.size, case)
            assertEquals(0, bell.rings)
            assertEquals(saved, disk.stored.toMap(), "o centro refeito fica só em RAM")
            // O interruptor de teste refaz a leitura, não a posição: o centro refeito continua valendo.
            app.setRestCorrection(true)
            look(Direction.CENTER, 5_000)
            assertEquals(GazeAvailability.Available, state.gaze, case)
            assertEquals(2, voice.phrases.size, case)
            for ((side, answer) in listOf(Direction.UP to "Sim", Direction.DOWN to "Não")) {
                look(side, 1_600)
                assertEquals(answer, voice.phrases.last(), "$case, com o interruptor")
                look(Direction.CENTER, 2_000)
            }
            assertEquals(4, voice.phrases.size, case)
            calm()
        }
    }

    @Test
    fun comingBackAloneUnlocksWithoutTheRitual() = appTest {
        ready(UiAction.OpenQuickPanel)
        // Um instante: nada é dito.
        val said = voice.said.size
        camera.place = far
        pass(600)
        assertEquals(out, state.gaze)
        assertNull(app.position.value)
        camera.place = Place()
        assertTrue(passUntil(2_000) { state.gaze == GazeAvailability.Available } <= 1_020)
        pass(5_000)
        assertEquals(said, voice.said.size)

        lock()
        val beeps = voice.beeps.size
        camera.place = Place()
        assertTrue(passUntil(2_000) { state.gaze == GazeAvailability.Available } <= 1_020)
        assertEquals(Beep.FINISHED, voice.beeps.drop(beeps).last())
        assertNull(app.position.value)
        pass(10_000)
        assertTrue("Olhe para o meio." !in voice.texts.drop(said))
        look(Direction.UP, 1_600)
        assertEquals("Sim", voice.phrases.last())
    }

    private val checking = GazeAvailability.Unavailable(GazeUnavailableReason.CENTER_CHECK)
    private val middle = "Olhe para o meio."
    private val opposite = mapOf(Direction.UP to Direction.DOWN, Direction.DOWN to Direction.UP, Direction.LEFT to Direction.RIGHT, Direction.RIGHT to Direction.LEFT)

    /** "Sim", "Não" e a campainha, de propósito, a partir do meio. */
    private fun AppRig.answersOnPurpose(case: String) {
        val rings = bell.rings
        for ((side, answer) in listOf(Direction.UP to "Sim", Direction.DOWN to "Não")) {
            look(Direction.CENTER, 2_000)
            look(side, 1_600)
            assertEquals(answer, voice.phrases.last(), case)
        }
        look(Direction.CENTER, 2_000)
        assertEquals(rings, bell.rings, case)
        look(Direction.UP, 4_200)
        assertEquals(rings + 1, bell.rings, case)
    }

    /**
     * O defeito do run185: a cabeça acompanhou o celular, a posição voltou para dentro de `BACK`, mas o meio passou a ser lido como um lado.
     * Uma olhada curta para o outro lado armava a escolha, e olhar o meio falava "Sim" e tocava a campainha.
     */
    @Test
    fun aCrookedMiddleInTheRightPlaceNeverSpeaksNorRingsAndIsMeasuredAgain() {
        for (reads in sides) for (by in listOf(0.6f, 0.8f, 0.95f, 1.2f, 1.5f)) for (away in listOf(600L, 2_500L)) for (glance in listOf(0L, 400L, 700L)) appTest {
            val case = "meio lido $by para $reads, fora por $away ms, olhada de $glance ms"
            ready(UiAction.OpenQuickPanel)
            camera.look = { Direction.CENTER }
            camera.place = Place(side = 6.3f, reads = reads, by = by)
            pass(away)
            camera.place = Place(side = 2.5f, reads = reads, by = by)
            repeat(5) {
                pass(4_000)
                if (glance > 0) look(opposite.getValue(reads), glance)
                look(Direction.CENTER, 1_000)
            }
            assertTrue(voice.phrases.isEmpty() && bell.rings == 0, "$case: ${voice.texts}")
            assertEquals(0, voice.attentions, case)
            follow() // agora atende
            passUntil(150_000) { state.gaze == GazeAvailability.Available && voice.texts.last() == "Pronto." }
            assertEquals("Pronto.", voice.texts.last(), case)
            pass(5_000)
            assertTrue(voice.phrases.isEmpty() && bell.rings == 0, case)
            answersOnPurpose(case)
            assertEquals(0, voice.attentions, case)
            calm()
        }
    }

    @Test
    fun whoFollowsTheVoiceHasTheCrookedMiddleFixedInSeconds() {
        for (reads in sides) for ((away, limit) in listOf(600L to 11_500L, 2_500L to 8_500L)) appTest {
            ready(UiAction.OpenQuickPanel)
            follow()
            camera.place = Place(side = 6.3f, reads = reads, by = 0.95f)
            pass(away)
            camera.place = Place(side = 2.5f, reads = reads, by = 0.95f)
            pass(100)
            val took = passUntil(30_000) { state.gaze == GazeAvailability.Available }
            assertTrue(took <= limit, "$reads, fora por $away ms: $took ms ${voice.texts}")
            pass(100)
            assertEquals(listOf(middle, "Agora para cima.", "Pronto."), voice.texts.takeLast(3))
            answersOnPurpose("$reads $away")
        }
    }

    /** Outra calibração guardada, outra posição ou outro dia: o meio é conferido antes de o olhar valer. */
    @Test
    fun openingTurningBackAndComingFromTheBackgroundCheckTheMiddleFirst() {
        val disk = FakeDisk()
        appTest(disk) { open(); calibrate(); pass(100) }
        val crooked = Place(side = 2.5f, reads = Direction.UP, by = 0.95f)
        val ways = mapOf<String, AppRig.() -> Unit>(
            "abrir" to { open() },
            "girar e voltar" to { open(); pass(1_000); app.onRotation(90); pass(1_000); app.onRotation(0) },
            "segundo plano no meio da dúvida" to { open(); app.onVisible(false); pass(60_000); app.onVisible(true) },
        )
        for ((way, enter) in ways) appTest(disk) {
            camera.place = crooked
            app.act(UiAction.OpenQuickPanel)
            enter()
            pass(1_500)
            assertEquals(checking, state.gaze, way)
            look(Direction.DOWN, 700)
            look(Direction.CENTER, 10_000)
            assertTrue(voice.phrases.isEmpty() && bell.rings == 0, "$way: ${voice.texts}")
            follow()
            assertTrue(passUntil(40_000) { state.gaze == GazeAvailability.Available } < 40_000, way)
            answersOnPurpose(way)
        }
    }

    /** O olhar valia e ninguém viu a posição por um tempo: o centro de antes não volta sem conferência, nem numa olhada curta. */
    @Test
    fun whateverHidTheFaceTheOldMiddleIsCheckedBeforeTheGazeCounts() {
        val ways = mapOf<String, AppRig.(Place) -> Unit>(
            "segundo plano" to { app.onVisible(false); pass(60_000); camera.place = it; app.onVisible(true); pass(1_500) },
            "segundo plano por 1 s" to { app.onVisible(false); pass(1_000); camera.place = it; app.onVisible(true); pass(1_500) },
            "sem rosto" to { camera.face = false; pass(3_200); camera.place = it; camera.face = true },
            "câmera parada" to { camera.muted = true; pass(10_000); camera.place = it; camera.muted = false },
            "calibração cancelada" to {
                app.act(UiAction.StartCalibration)
                pass(2_000)
                camera.place = it
                app.act(UiAction.CancelCalibration)
                app.act(UiAction.OpenQuickPanel)
            },
        )
        for ((way, hide) in ways) {
            for (reads in sides) for (glance in listOf(0L, 400L, 700L)) appTest {
                val case = "$way, meio lido para $reads, olhada de $glance ms"
                ready(UiAction.OpenQuickPanel)
                assertEquals(GazeAvailability.Available, state.gaze)
                hide(Place(side = 2.5f, reads = reads, by = 0.95f))
                pass(100)
                assertEquals(checking, state.gaze, case)
                if (glance > 0) look(opposite.getValue(reads), glance)
                look(Direction.CENTER, 10_000)
                assertTrue(voice.phrases.isEmpty() && bell.rings == 0, "$case: ${voice.texts}")
                follow()
                assertTrue(passUntil(40_000) { state.gaze == GazeAvailability.Available } < 40_000, "$case: ${voice.texts}")
                answersOnPurpose(case)
                assertEquals(0, voice.attentions, case)
            }
            // Centro certo: volta sozinho, calado, e tudo vale de propósito.
            appTest {
                ready(UiAction.OpenQuickPanel)
                hide(Place())
                assertTrue(passUntil(3_000) { state.gaze == GazeAvailability.Available } <= 1_020, way)
                assertEquals(0, count(middle), "$way: ${voice.texts}")
                answersOnPurpose(way)
            }
        }
        // Rosto que some por menos que isso não para nada.
        appTest {
            ready(UiAction.OpenQuickPanel)
            camera.face = false
            pass(2_500)
            camera.face = true
            pass(100)
            assertEquals(GazeAvailability.Available, state.gaze)
        }
    }

    /** O centro refeito não se perde no segundo plano: na volta é ele que se confere, e não o da calibração. */
    @Test
    fun theBackgroundKeepsTheMeasuredAgainMiddle() = appTest {
        ready(UiAction.OpenQuickPanel)
        follow()
        camera.place = Place(side = 6.3f, reads = Direction.UP, by = 0.95f)
        pass(2_500)
        camera.place = Place(side = 2.5f, reads = Direction.UP, by = 0.95f)
        passUntil(30_000) { voice.texts.last() == "Pronto." }
        pass(5_000)
        val said = voice.said.size
        repeat(2) {
            app.onVisible(false)
            pass(20_000)
            app.onVisible(true)
            pass(700)
        }
        assertTrue(passUntil(5_000) { state.gaze == GazeAvailability.Available } <= 1_020)
        assertEquals(said, voice.said.size, "${voice.texts}")
        answersOnPurpose("centro refeito")
    }

    /** Quem dorme ou descansa os olhos não ouve pedido; ao abrir os olhos, o pedido vem no ritmo de sempre. */
    @Test
    fun shutEyesHearNoRequestUntilTheyOpen() {
        val shut = 0.05f to 0.8f
        val away = Place(side = 6.3f, reads = Direction.UP, by = 0.95f)
        val here = Place(side = 2.5f, reads = Direction.UP, by = 0.95f)
        val ways = mapOf<String, AppRig.() -> Unit>(
            "saída curta" to { camera.place = away; pass(600); camera.place = here },
            "trava e volta" to { camera.place = away; pass(2_500); camera.place = here },
            "mexe a cada 2 min" to { repeat(15) { camera.place = away; pass(300); camera.place = here; pass(119_700) } },
        )
        for ((way, move) in ways) for (screen in listOf(UiAction.OpenQuickPanel, UiAction.Pause)) appTest {
            val case = "$way, $screen"
            ready(screen)
            camera.shut = shut
            pass(60_000)
            val said = voice.said.size
            move()
            pass(1_800_000)
            val heard = voice.texts.drop(said)
            assertEquals(0, heard.count { it == middle && way != "trava e volta" }, "$case: $heard")
            assertTrue(heard.size <= if (way == "trava e volta") 2 else 0, "$case: $heard")
            assertEquals(0, voice.attentions, case)
            assertEquals(checking, state.gaze, case)
            val before = count(middle)
            camera.shut = null
            val took = passUntil(30_000) { count(middle) > before }
            assertTrue(took in 1_000..4_300, "$case: $took ms")
            assertTrue(voice.phrases.isEmpty() && bell.rings == 0, case)
        }
        // Adormece já em dúvida: os pedidos param.
        appTest {
            ready(UiAction.OpenQuickPanel)
            look(Direction.LEFT, 10_000)
            assertEquals(checking, state.gaze)
            camera.shut = shut
            pass(1_000)
            val said = voice.said.size
            pass(1_800_000)
            assertEquals(said, voice.said.size, "${voice.texts}")
        }
        val disk = FakeDisk()
        appTest(disk) { open(); calibrate(); pass(100) }
        appTest(disk) {
            camera.shut = shut
            camera.place = here
            open()
            pass(1_800_000)
            assertTrue(voice.said.isEmpty(), "${voice.texts}")
            camera.shut = null
            assertTrue(passUntil(30_000) { count(middle) > 0 } in 3_500..4_300)
        }
    }

    /** Quem vê TV: nunca "saiu do lugar" nem o chamado ao cuidador, e pedir ajuda depois é olhar o meio e segurar CIMA. */
    @Test
    fun tenMinutesLookingAsideCallNobodyAndTheBellIsOneLookAway() {
        val moments = mapOf<String, AppRig.() -> Unit>(
            "sem pedido" to { passUntil(130_000) { voice.texts.last() == "Agora para cima." }; pass(6_000) },
            "no pedido do meio" to { val n = count(middle); passUntil(130_000) { count(middle) > n } },
            "no pedido de CIMA" to { val n = count("Agora para cima."); passUntil(130_000) { count("Agora para cima.") > n } },
        )
        for (side in sides) for ((moment, wait) in moments) for (screen in listOf(UiAction.Back, UiAction.OpenQuickPanel)) appTest {
            val case = "$side, $moment, $screen"
            ready(screen)
            val said = voice.said.size
            look(side, 600_000)
            // Na 1ª vez, olhando para o lado depois do meio, o lado é escolhido de verdade; a conversa continua dali.
            val phrases = voice.phrases.size
            val rings = bell.rings
            assertTrue(phrases <= 1 && rings <= 1, "$case ${voice.phrases}")
            assertTrue(voice.texts.drop(said).none { "saiu" in it }, case)
            if (state.bell.isActive) return@appTest // olhar CIMA por 10 min chamou, como sempre
            if (state.progress.armed) return@appTest // lado sem função nesta tela: o olhar segue valendo, e ninguém pede nada
            assertTrue(voice.texts.size - said in 2..16, "$case: ${voice.texts.size - said} falas")
            assertEquals(checking, state.gaze, case)
            if (state.screen != AppScreen.PAUSE) assertTrue(assertNotNull(app.position.value).offersCalibration, case)
            wait()
            // Não espera nada: 1 s no meio e CIMA; se em 2,5 s a barra da campainha não aparece, tenta de novo.
            val from = clock.nowNanos()
            while (bell.rings == rings && clock.nowNanos() - from < 30_000_000_000L) {
                look(Direction.CENTER, 1_000)
                camera.look = { Direction.UP }
                pass(2_500)
                if (state.bellHold != null) passUntil(3_000) { bell.rings > rings }
            }
            val took = (clock.nowNanos() - from) / 1_000_000
            // Um ponto embaixo do meio, medido como meio: o meio passa por CIMA até o pedido vencer, e a 1ª tentativa se perde.
            val lost = side == Direction.DOWN && moment == "no pedido de CIMA"
            assertTrue(took <= if (lost) 12_500 else 5_300, "$case: $took ms ${voice.texts.takeLast(3)}")
        }
    }

    /** Quem vê TV e olha a tela de relance: cada olhada confirma o centro, mas não faz a voz voltar ao ritmo de 20 s. */
    @Test
    fun shortGlancesDoNotRestartTheRhythmOfTheRequests() {
        for (glance in listOf(500L, 1_000L)) appTest {
            ready(UiAction.OpenQuickPanel)
            val said = count(middle)
            repeat(240) {
                look(Direction.LEFT, 15_000 - glance)
                look(Direction.CENTER, glance)
            }
            assertTrue(count(middle) - said in 25..36, "olhada de $glance ms: ${count(middle) - said} pedidos em 1 h")
            // Ficar no meio prova o centro, e o ritmo recomeça.
            look(Direction.CENTER, 4_000)
            val before = count(middle)
            look(Direction.LEFT, 50_000)
            assertTrue(count(middle) - before in 2..3, "olhada de $glance ms")
        }
    }

    /** Em dúvida, nada prende nem fala por cima: cada caso termina com o centro refeito e o "Sim" valendo. */
    @Test
    fun whateverHappensDuringTheDoubtItNeitherSticksNorSpeaks() {
        val here = Place(side = 2.5f, reads = Direction.UP, by = 0.95f)
        val cases = mapOf<String, AppRig.() -> Unit>(
            "voz que não acaba" to { voice.hangs = true; pass(12_000) },
            "voz que não acaba nem cancelada" to { voice.hangs = true; voice.swallowsCancel = true; pass(12_000) },
            "voz que não sai" to { voice.heard = false },
            "voz que lança" to { voice.failure = { IllegalStateException() } },
            "campainha tocando" to {
                app.act(UiAction.RingBell)
                val n = voice.said.size
                pass(30_000)
                assertEquals(n, voice.said.size, "ninguém ouviria: ${voice.texts}")
                assertEquals(checking, state.gaze)
                app.act(UiAction.SilenceBell)
            },
            "fala da pessoa" to {
                app.act(UiAction.SelectItem("dor-cabeca"))
                pass(3_500)
                val phrase = voice.said.last { it.rate == 1f }
                assertTrue(assertNotNull(phrase.toMillis) - phrase.fromMillis > 1_500, "cortada")
                voice.said.removeAll { it.rate == 1f }
            },
            "Pausa" to { app.act(UiAction.Pause); pass(3_000); app.act(UiAction.OpenQuickPanel) },
            "Ajustes" to {
                app.act(UiAction.OpenPace)
                val n = voice.said.size
                pass(60_000)
                assertEquals(n, voice.said.size, "${voice.texts}")
                assertNull(app.position.value, "o ponto cobriria os ajustes")
                app.act(UiAction.OpenQuickPanel)
            },
            "sem rosto" to { camera.face = false; pass(30_000); assertEquals(GazeAvailability.Unavailable(GazeUnavailableReason.NO_FACE), state.gaze); camera.face = true },
            "câmera parada" to {
                camera.muted = true
                pass(5_000)
                assertEquals(GazeAvailability.Unavailable(GazeUnavailableReason.NO_FRAMES), state.gaze)
                assertNull(app.position.value)
                camera.muted = false
            },
            "calibração cancelada" to { app.act(UiAction.StartCalibration); pass(2_000); assertNull(app.position.value); app.act(UiAction.CancelCalibration); app.act(UiAction.OpenQuickPanel) },
            "sai do lugar e volta" to { camera.place = far; pass(7_000); assertEquals(out, state.gaze); assertEquals(call, voice.texts.last()); voice.attentions = 0; camera.place = here },
        )
        for ((case, happen) in cases) for (away in listOf(600L, 2_500L)) appTest {
            ready(UiAction.OpenQuickPanel)
            camera.place = here.copy(side = 6.3f)
            pass(away)
            camera.place = here
            pass(if (away < 1_000) 4_800 else 2_800) // no meio do pedido
            assertEquals(checking, state.gaze, case)
            happen()
            assertEquals(0, voice.attentions, case)
            follow()
            assertTrue(passUntil(90_000) { state.gaze == GazeAvailability.Available } < 90_000, "$case, $away ms: ${voice.texts}")
            assertTrue(voice.phrases.isEmpty() && bell.rings == if (case == "campainha tocando") 1 else 0, "$case ${voice.texts}")
            voice.hangs = false
            voice.failure = null
            pass(12_000)
            look(Direction.CENTER, 1_000)
            look(Direction.UP, 1_600)
            if (case != "voz que lança") assertEquals("Sim", voice.phrases.last(), case)
            assertTrue(uncaught.isEmpty(), case)
        }
    }

    /** Só toque: olhar para o lado não gera pedido, e a volta ao lugar com o meio certo devolve a campainha pelo olhar, calada. */
    @Test
    fun touchOnlyHearsNoNewRequest() = appTest {
        ready()
        app.act(UiAction.UpdateSettings(state.settings.copy(accessMode = AccessMode.TOUCH_ONLY)))
        val said = voice.said.size
        look(Direction.LEFT, 120_000)
        camera.place = far
        pass(600)
        camera.place = Place()
        pass(120_000)
        assertEquals(said, voice.said.size, "${voice.texts}")
        look(Direction.CENTER, 1_000)
        look(Direction.UP, 3_200)
        assertEquals(1, bell.rings)
        assertTrue(voice.phrases.isEmpty())
    }

    @Test
    fun farAwayItCallsTheCaregiverShowsTheGuideAndSpacesTheCalls() = appTest {
        ready(UiAction.OpenQuickPanel)
        lock()
        assertEquals(1, voice.attentions)
        val shown = assertNotNull(app.position.value)
        assertEquals(call, shown.message)
        assertNull(shown.look)
        assertNotNull(shown.mold)
        assertNotNull(shown.outline)
        assertEquals(Direction.RIGHT, shown.arrow) // o celular foi para a esquerda: volta para a direita
        pass(600_000)
        assertTrue(count(call) in 7..10, "${count(call)} chamados em 10 min")
        app.act(UiAction.Pause)
        val before = count(call)
        pass(900_000)
        assertTrue(count(call) - before in 2..4, "${count(call) - before} em 15 min de pausa")
        assertTrue(voice.phrases.isEmpty() && bell.rings == 0)
        calm()
    }

    @Test
    fun aBellAlreadyRingingGoesOnTheLockWaitsAndTouchSilencesIt() = appTest {
        ready()
        app.act(UiAction.RingBell)
        pass(300)
        val said = voice.said.size
        camera.place = Place(side = 12f, reads = Direction.UP)
        follow()
        pass(9_000)
        assertEquals(out, state.gaze)
        assertEquals(said, voice.said.size, "${voice.texts}") // ninguém ouviria
        assertEquals(BellPhase.RINGING, bell.state.value.phase)
        bell.state.value = BellState(BellPhase.SILENT_WAIT, 1_000L) // entre repetições cabe um acerto
        assertTrue(passUntil(12_000) { state.gaze == GazeAvailability.Available } < 9_000)
        assertTrue(state.bell.isActive)

        camera.place = Place(side = -20f)
        pass(3_000)
        assertEquals(out, state.gaze)
        app.act(UiAction.RingBell)
        assertEquals(BellPhase.RINGING, bell.state.value.phase)
        app.act(UiAction.SilenceBell)
        assertFalse(bell.state.value.isActive)
        assertEquals(1, bell.rings)
    }

    @Test
    fun touchWorksAndThePersonsPhraseAlwaysWins() {
        val voices = mapOf<String, FakeVoice.() -> Unit>("fala" to {}, "não sai" to { heard = false }, "lança" to { failure = { IllegalStateException() } })
        for ((name, set) in voices) appTest {
            ready()
            lock(Place(side = 12f, reads = Direction.LEFT))
            pass(100)
            voice.set()
            app.act(UiAction.SelectItem("agua")) // no meio da fala da trava
            assertEquals("Quero água", state.speaking)
            if (name == "fala") {
                pass(500)
                assertEquals("Quero água", voice.said.last().text)
                assertTrue(assertNotNull(voice.said[voice.said.size - 2].toMillis) <= voice.said.last().fromMillis)
            }
            pass(5) // antes do próximo quadro: a que lança já acabou
            voice.failure = null
            // Cortada, a trava não espera o fim da fala dela: acerta em seguida.
            follow()
            assertTrue(passUntil(20_000) { state.gaze == GazeAvailability.Available } < 12_000, name)
            assertNull(state.speaking)
            assertEquals(0, bell.rings)
        }
    }

    @Test
    fun aPhraseInCourseEndsWholeWhenThePhoneMoves() = appTest {
        ready()
        app.act(UiAction.SelectItem("dor-cabeca"))
        pass(100)
        camera.place = far
        pass(5_000)
        val (phrase, warning) = voice.said.takeLast(2)
        assertEquals("Estou com dor de cabeça", phrase.text)
        assertTrue(assertNotNull(phrase.toMillis) - phrase.fromMillis > 1_500)
        assertEquals(call, warning.text)
        assertTrue(warning.fromMillis >= assertNotNull(phrase.toMillis))
    }

    @Test
    fun openingWithYesterdaysCalibrationInAnotherPlaceSpeaksNothingAndAdjusts() {
        val disk = FakeDisk()
        appTest(disk) { open(); calibrate(); pass(100) }
        for (reads in sides) appTest(disk) {
            camera.place = Place(height = 11f, reads = reads)
            follow()
            app.act(UiAction.OpenQuickPanel)
            open()
            assertTrue(passUntil(15_000) { state.gaze == GazeAvailability.Available } < 12_000, "$reads ${voice.texts}")
            pass(5_000)
            assertTrue(voice.phrases.isEmpty() && bell.rings == 0)
            look(Direction.UP, 1_600)
            assertEquals("Sim", voice.phrases.last())
        }
    }

    /** O aviso de BAIXO fraco sai a cada abertura; a trava, que não espera, corta-o, e ele volta inteiro quando o olhar vale. */
    @Test
    fun theWeakDownWarningCutByTheLockIsHeardWholeAfterIt() {
        val disk = FakeDisk()
        appTest(disk) { open(); calibrate(); pass(100) }
        disk.stored.replaceAll { _, c -> c.copy(values = c.values.toMutableList().also { it[6] = it[4] }) }
        fun AppRig.weak() = voice.said.filter { "olhar para baixo está fraco" in it.text }
        fun FakeVoice.Said.millis() = assertNotNull(toMillis) - fromMillis
        var whole = 0L
        appTest(disk) {
            open()
            pass(20_000)
            whole = weak().single().millis()
        }
        val ways = mapOf<String, AppRig.(Place) -> Unit>("acerto" to { follow() }, "volta" to { pass(8_000); camera.place = Place() })
        for (place in listOf(Place(side = 6f), Place(side = 12f), Place(distance = 0.23f), Place(side = 32f))) for ((way, solve) in ways) {
            if (place.side == 32f && way == "acerto") continue // longe demais: só voltando
            appTest(disk) {
                val case = "$place $way"
                camera.place = place
                open()
                assertTrue(passUntil(2_000) { voice.texts.any { moved in it } } <= 1_500, "$case: a trava não espera ${voice.texts}")
                assertTrue(weak().single().millis() < whole, case)
                solve(place)
                assertTrue(passUntil(20_000) { state.gaze == GazeAvailability.Available } < 20_000, case)
                pass(60_000)
                assertEquals(1, weak().count { it.millis() == whole }, "$case ${voice.texts}")
                assertEquals(2, weak().size, case)
                calm()
            }
        }
        // Só em dúvida, o pedido do meio espera o aviso acabar.
        appTest(disk) {
            camera.place = Place(side = 2.5f, reads = Direction.UP)
            open()
            pass(30_000)
            assertEquals(whole, weak().single().millis(), "${voice.texts}")
            assertTrue(count(middle) > 0)
        }
        // Calibrou de novo antes disso: o aviso já não é verdade.
        appTest(disk) {
            camera.place = Place(side = 32f)
            open()
            pass(3_000)
            calibrate()
            pass(20_000)
            assertEquals(1, weak().size, "${voice.texts}")
        }
    }

    @Test
    fun aStoredCalibrationWithoutThePositionIsRefused() {
        val disk = FakeDisk()
        appTest(disk) { open(); calibrate(); pass(100) }
        disk.stored.replaceAll { _, c -> c.copy(values = c.values.dropLast(5) + List(5) { Float.NaN }) }
        appTest(disk) {
            open()
            pass(5_000)
            assertEquals(GazeAvailability.Unavailable(GazeUnavailableReason.NOT_CALIBRATED), state.gaze)
            look(Direction.LEFT, 5_000)
            assertTrue(voice.said.isEmpty())
        }
    }

    @Test
    fun whoDoesNotFollowIsOfferedToCalibrateAndCalibratingWorks() = appTest {
        ready()
        val here = Place(side = 12f, reads = Direction.DOWN)
        lock(here)
        assertFalse(assertNotNull(app.position.value).offersCalibration)
        pass(25_000) // só olha o meio
        assertTrue(assertNotNull(app.position.value).offersCalibration)
        assertEquals(out, state.gaze)

        app.act(UiAction.StartCalibration)
        pass(1_000)
        assertNull(app.position.value)
        app.act(UiAction.CancelCalibration) // desistiu: continua travado
        pass(300)
        assertEquals(out, state.gaze)
        assertNotNull(app.position.value)

        val said = voice.said.size
        assertTrue(calibrate() <= 20_000)
        assertTrue(voice.texts.drop(said).none { moved in it }, "${voice.texts}")
        assertEquals("Vamos calibrar. Olhe para o meio.", voice.texts[said])
        look(Direction.CENTER, 3_000)
        assertEquals(GazeAvailability.Available, state.gaze)
        look(Direction.LEFT, 1_600)
        assertEquals("Quero água", voice.phrases.last())
        pass(10_000)
        assertEquals(1, voice.phrases.size)
        assertEquals(0, bell.rings)
    }

    @Test
    fun calibratingInTheMiddleOfTheWarningIsHeardFromTheStart() = appTest {
        ready()
        camera.place = Place(side = 12f, reads = Direction.LEFT)
        passUntil(3_000) { voice.texts.last() == moved }
        val said = voice.said.size
        assertTrue(calibrate() <= 20_000)
        val opening = voice.said[said]
        assertEquals("Vamos calibrar. Olhe para o meio.", opening.text)
        assertTrue(assertNotNull(opening.toMillis) - opening.fromMillis > 1_300, "cortada")
    }

    @Test
    fun turningWhileLockedForgetsTheLockAndTurningBackChecksAgain() = appTest {
        ready()
        lock(far)
        app.onRotation(90)
        pass(700)
        assertEquals(GazeAvailability.Unavailable(GazeUnavailableReason.NOT_CALIBRATED), state.gaze)
        assertNull(app.position.value)
        val said = voice.said.size
        pass(60_000)
        assertEquals(said, voice.said.size, "${voice.texts}")
        app.onRotation(0)
        pass(3_000)
        assertEquals(out, state.gaze)
        assertEquals(call, voice.texts.last())
        assertTrue(voice.phrases.isEmpty())
    }

    @Test
    fun theBackgroundIsSilentAndComingBackInPlaceIsToo() = appTest {
        ready()
        lock(far)
        app.act(UiAction.SelectItem("dor-cabeca")) // com fala em curso o tempo continua andando
        app.onVisible(false)
        pass(600_000)
        val attentions = voice.attentions
        assertEquals("Estou com dor de cabeça", voice.texts.last())
        assertNull(app.position.value)
        camera.place = Place()
        app.onVisible(true)
        pass(10_000)
        assertEquals("Estou com dor de cabeça", voice.texts.last())
        assertEquals(attentions, voice.attentions, "chamou por uma posição que já não é a de agora")
        assertEquals(GazeAvailability.Available, state.gaze)

        // Com um acerto valendo e outra trava em curso, a volta usa a calibração inteira, na posição dela.
        follow()
        camera.place = Place(side = 12f, reads = Direction.UP)
        assertTrue(passUntil(15_000) { "Pronto." in voice.texts.takeLast(1) } < 12_000)
        lock(far)
        app.onVisible(false)
        pass(5_000)
        camera.place = Place()
        app.onVisible(true)
        pass(3_000)
        val phrases = voice.phrases.size
        look(Direction.CENTER, 5_000)
        assertEquals(phrases, voice.phrases.size)
        look(Direction.LEFT, 1_600)
        assertEquals("Quero água", voice.phrases.last())
    }

    @Test
    fun aVoiceThatNeverEndsOrIsNeverHeardDoesNotKeepTheLock() {
        val voices = mapOf<String, FakeVoice.() -> Unit>(
            "nunca termina" to { hangs = true }, "nunca termina nem cancelada" to { hangs = true; swallowsCancel = true },
            "muda" to { heard = false }, "lança" to { failure = { IllegalStateException() } },
        )
        for ((name, set) in voices) appTest {
            ready()
            voice.set()
            follow()
            camera.place = Place(side = 12f, reads = Direction.RIGHT)
            pass(200)
            val took = passUntil(60_000) { state.gaze == GazeAvailability.Available }
            assertTrue(took < 30_000, "$name: $took ms")
            assertTrue(voice.phrases.isEmpty() && uncaught.isEmpty(), name)
        }
    }

    @Test
    fun aMissingFaceOrAStoppedCameraWhileLockedSaysWhyAndRecovers() = appTest {
        ready()
        lock(far)
        camera.face = false
        pass(40_000)
        assertEquals(out, state.gaze) // o que resolve ainda é pôr no lugar
        assertNull(assertNotNull(app.position.value).outline)
        assertTrue(count(call) >= 2)
        camera.face = true
        camera.muted = true
        pass(4_000)
        assertEquals(GazeAvailability.Unavailable(GazeUnavailableReason.NO_FRAMES), state.gaze)
        assertNull(app.position.value)
        // Sem câmera o app ainda chama por ela, mas diz a verdade: pôr no lugar não resolveria.
        val calls = count(call)
        val attentions = voice.attentions
        pass(300_000)
        assertEquals(calls, count(call))
        assertTrue(voice.attentions - attentions in 2..6, "${voice.attentions - attentions}")
        assertEquals("A câmera do celular parou. Veja a tela.", voice.texts.last())
        camera.muted = false
        passUntil(40_000) { state.gaze == out }
        assertEquals(out, state.gaze)
        camera.place = Place()
        pass(2_000)
        assertEquals(GazeAvailability.Available, state.gaze)
        camera.face = false // sem rosto no lugar certo não é trava
        val said = voice.said.size
        pass(20_000)
        assertEquals(GazeAvailability.Unavailable(GazeUnavailableReason.NO_FACE), state.gaze)
        assertEquals(said, voice.said.size)
    }

    @Test
    fun paceIsSilentAndTheWarningComesWhenLeavingIt() = appTest {
        ready(UiAction.OpenPace)
        val said = voice.said.size
        val beeps = voice.beeps.size
        camera.place = far
        pass(60_000)
        assertEquals(out, state.gaze)
        assertEquals(said to beeps, voice.said.size to voice.beeps.size, "${voice.texts}")
        app.act(UiAction.Back)
        pass(2_500)
        assertEquals(said, voice.said.size) // acabou de tocar
        pass(2_000)
        assertEquals(call, voice.texts.last())
    }

    @Test
    fun aLowPhoneIsToldOnceDuringTheCalibrationWhichGoesOn() = appTest {
        camera.pitch = 22f
        open()
        assertTrue(calibrate() <= 30_000)
        assertEquals(1, voice.texts.count { "baixo ou inclinado" in it }, "${voice.texts}")
        assertEquals(1, disk.stored.size)
        look(Direction.CENTER, 10_000)
        assertEquals(GazeAvailability.Available, state.gaze) // a posição da calibração é a referência, boa ou não
        assertEquals(1, voice.texts.count { "baixo ou inclinado" in it })
    }

    @Test
    fun theMeasurementDoesNotCountTheLockedTime() = appTest {
        ready()
        app.resetMeasurement()
        look(Direction.CENTER, 10_000)
        lock(Place(side = 12f, reads = Direction.UP))
        pass(30_000)
        app.act(UiAction.OpenPace)
        pass(1_500)
        val m = app.measurement.value
        assertTrue(m.gazeMillis in 9_800..10_700, "$m")
        assertEquals(0, m.selections + m.spoken + m.bells)
        assertTrue(assertNotNull(m.medianVertical) < 0.1f, "$m")
    }
}
