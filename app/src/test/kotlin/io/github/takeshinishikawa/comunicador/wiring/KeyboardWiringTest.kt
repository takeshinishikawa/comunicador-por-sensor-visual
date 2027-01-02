package io.github.takeshinishikawa.comunicador.wiring

import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.EventCode
import io.github.takeshinishikawa.comunicador.core.model.LearnedWords
import io.github.takeshinishikawa.comunicador.core.model.PhraseNode
import io.github.takeshinishikawa.comunicador.core.model.PhraseTree
import io.github.takeshinishikawa.comunicador.core.port.LearnedWordsRepository
import io.github.takeshinishikawa.comunicador.core.testing.FakeLearnedWordsRepository
import io.github.takeshinishikawa.comunicador.core.testing.FakePhraseRepository
import io.github.takeshinishikawa.comunicador.core.ui.AppScreen
import io.github.takeshinishikawa.comunicador.core.ui.UiAction
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlin.coroutines.CoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** O teclado de verdade ligado ao app: dicionário, aprendizado, disco e voz (TK-165, TK-169). */
class KeyboardWiringTest {
    private fun AppRig.suggestion() = state.regions.single { it.direction == Direction.RIGHT }.title

    private fun AppRig.type(word: String) = word.forEach { app.act(UiAction.SelectItem("tecla:$it")) }

    private fun AppRig.speak() {
        app.act(UiAction.SelectItem("@falar"))
        pass(4_000)
    }

    /** Disco que demora [wait] ms, ou não responde ou lança. */
    private class SlowWords(private val inner: FakeLearnedWordsRepository, private val wait: Long) : LearnedWordsRepository {
        var failure: (() -> Throwable)? = null

        override suspend fun load(): LearnedWords? {
            if (wait < 0) awaitCancellation()
            failure?.let { throw it() }
            return inner.load().also { delay(wait) }
        }

        override suspend fun save(words: LearnedWords) {
            failure?.let { throw it() }
            inner.save(words)
        }

        override suspend fun clear() {
            failure?.let { throw it() }
            inner.clear()
        }
    }

    /** Thread que nunca roda nada: o dicionário não chega. */
    private val stuck = object : CoroutineDispatcher() {
        override fun dispatch(context: CoroutineContext, block: Runnable) = Unit
    }

    @Test
    fun writesAWordAndSpeaksItByGazeAndLearnsIt() {
        val words = FakeLearnedWordsRepository()
        appTest(words = words) {
            open()
            calibrate()
            pass(300)
            app.act(UiAction.OpenKeyboard)
            val first = suggestion()
            look(Direction.CENTER, 1_000)
            look(Direction.RIGHT, 1_600)
            val written = state.draft?.text.orEmpty()
            assertEquals(first, written.lowercase())
            look(Direction.CENTER, 1_000)
            look(Direction.DOWN, 1_600)
            look(Direction.CENTER, 1_000)
            camera.look = { Direction.LEFT }
            passUntil(3_000) { state.speaking != null }
            assertEquals(written, voice.texts.last())
            assertTrue(words.stored.isEmpty, "só aprende quando a fala termina")
            look(Direction.CENTER, 4_000)
            assertEquals(mapOf(first to 1), words.stored.words)
            assertEquals(AppScreen.KEYBOARD, state.screen)
            assertEquals(true, state.draft?.spoken)
            speak() // repetir não conta
            assertEquals(mapOf(first to 1), words.stored.words)
            assertTrue(uncaught.isEmpty() && events.isEmpty(), "$events $uncaught")
        }
    }

    /** Só com os olhos, com o teclado, a sessão e o estimador de verdade: falar, sair, voltar, falar de novo, sair e escolher uma frase. */
    @Test
    fun afterSpeakingTheGazeAloneGoesBackToThePhrasesAndTheDraftStays() {
        val tree = PhraseTree(
            PhraseNode(
                "raiz", "Raiz",
                children = listOf(
                    PhraseNode("agua", "Água", "Quero água"), PhraseNode("escrever", "Escrever", opensKeyboard = true), PhraseNode("frio", "Frio", "Estou com frio"),
                ),
            ),
        )
        for (heard in listOf(true, false)) appTest(phrases = FakePhraseRepository(tree)) {
            fun choose(at: Direction) {
                look(Direction.CENTER, 1_000)
                look(at, 1_600)
                camera.look = { Direction.CENTER }
            }
            open()
            calibrate()
            pass(300)
            voice.heard = heard
            choose(Direction.RIGHT) // Escrever
            assertEquals(AppScreen.KEYBOARD, state.screen)
            choose(Direction.RIGHT) // a 1ª sugestão
            val written = state.draft?.text.orEmpty()
            assertTrue(written.isNotEmpty())
            repeat(2) { time ->
                choose(Direction.DOWN)
                choose(Direction.LEFT) // Falar
                look(Direction.CENTER, 6_000)
                assertEquals(List(time + 1) { written }, voice.texts.filter { it == written })
                choose(Direction.DOWN)
                choose(Direction.UP) // Voltar às frases
                assertEquals(AppScreen.PHRASES, state.screen, "voz = $heard, vez $time")
                choose(Direction.RIGHT)
                assertEquals(written to true, state.draft?.let { it.text to it.spoken })
            }
            choose(Direction.DOWN)
            choose(Direction.RIGHT) // Apagar
            assertEquals("", state.draft?.text)
            choose(Direction.DOWN)
            choose(Direction.LEFT) // vazio, sair continua à esquerda
            choose(Direction.LEFT)
            assertEquals("Quero água", voice.texts.last())
            assertEquals(0, bell.rings)
            assertTrue(uncaught.isEmpty() && events.all { !heard && it == EventCode.SPEECH_FAILED }, "$events $uncaught")
        }
    }

    @Test
    fun aWordSpokenBeforeTheDiskAnswersIsAddedToWhatWasThere() {
        val words = FakeLearnedWordsRepository(LearnedWords(mapOf("violão" to 7), mapOf(LearnedWords.START to mapOf("violão" to 7))))
        appTest(words = SlowWords(words, 8_000)) {
            open()
            app.act(UiAction.OpenKeyboard)
            type("dor")
            speak()
            assertEquals(0, words.saves, "gravar antes de ler apagaria o que já se sabia")
            pass(8_000)
            assertEquals(mapOf("violão" to 7, "dor" to 1), words.stored.words)
        }
    }

    @Test
    fun aDiskThatFailsOnceDoesNotEraseWhatWasTaught() {
        val words = FakeLearnedWordsRepository(LearnedWords(mapOf("violão" to 7), mapOf(LearnedWords.START to mapOf("violão" to 7))))
        words.failReads = true
        appTest(words = words) {
            open()
            app.act(UiAction.OpenKeyboard)
            type("dor")
            speak()
            assertEquals(0, words.saves, "não deu para ler: gravar apagaria o que já se sabia")
            words.failReads = false
            type("dor")
            speak()
            assertEquals(mapOf("violão" to 7, "dor" to 2), words.stored.words)
            type("dor")
            speak()
            assertEquals(mapOf("violão" to 7, "dor" to 3), words.stored.words, "o que se leu só soma uma vez")
        }
    }

    @Test
    fun forgettingWithADiskThatDoesNotReadLearnsAgainFromNothing() {
        val words = FakeLearnedWordsRepository(LearnedWords(mapOf("violão" to 7), mapOf(LearnedWords.START to mapOf("violão" to 7))))
        words.failReads = true
        appTest(words = words) {
            open()
            app.act(UiAction.ForgetWords)
            pass(100)
            words.failReads = false
            app.act(UiAction.OpenKeyboard)
            type("dor")
            speak()
            assertEquals(mapOf("dor" to 1), words.stored.words)
        }
    }

    @Test
    fun forgettingWinsOverADiskStillReading() {
        val words = FakeLearnedWordsRepository(LearnedWords(mapOf("violão" to 7), mapOf(LearnedWords.START to mapOf("violão" to 7))))
        appTest(words = SlowWords(words, 8_000)) {
            open()
            app.act(UiAction.ForgetWords)
            pass(10_000)
            app.act(UiAction.OpenKeyboard)
            assertNotEquals("violão", suggestion())
            assertTrue(words.stored.isEmpty)
        }
    }

    @Test
    fun forgettingClearsWhatWasLearnedAndKeepsTheDraftAndTheSettings() {
        val words = FakeLearnedWordsRepository(LearnedWords(mapOf("violão" to 7), mapOf(LearnedWords.START to mapOf("violão" to 7))))
        appTest(words = words) {
            open()
            app.act(UiAction.OpenKeyboard)
            assertEquals("violão", suggestion())
            type("vi")
            app.act(UiAction.OpenQuickPanel)
            app.act(UiAction.OpenPace)
            app.act(UiAction.ForgetWords)
            pass(100)
            assertTrue(words.stored.isEmpty)
            app.act(UiAction.OpenKeyboard)
            assertEquals("Vi", state.draft?.text)
            assertNotEquals("violão", suggestion())
        }
    }

    @Test
    fun brokenDiskAndMissingDictionaryTakeNothingAway() {
        val broken = SlowWords(FakeLearnedWordsRepository(), 0).apply { failure = { IllegalStateException() } }
        for (words in listOf(broken, SlowWords(FakeLearnedWordsRepository(), -1))) appTest(words = words, background = stuck) {
            open()
            app.act(UiAction.OpenKeyboard)
            type("dor")
            assertEquals("dor", suggestion().lowercase(), "sem dicionário, oferece o que foi digitado")
            app.act(UiAction.SelectRegion(Direction.RIGHT))
            speak()
            assertEquals("Dor", voice.texts.last())
            assertNull(state.speaking)
            app.act(UiAction.ForgetWords)
            app.act(UiAction.RingBell)
            pass(100)
            assertEquals(1, bell.rings)
            app.act(UiAction.Back)
            app.act(UiAction.SelectItem("agua"))
            pass(100)
            assertEquals("Quero água", voice.texts.last())
            assertTrue(uncaught.isEmpty() && events.all { it == EventCode.APP_ERROR }, "$events $uncaught")
        }
    }

    @Test
    fun theDraftSurvivesARotationTheBackgroundAndACalibration() = appTest {
        open()
        calibrate()
        app.act(UiAction.OpenKeyboard)
        type("dor")
        app.onRotation(90)
        pass(2_000)
        assertEquals("Dor", state.draft?.text)
        calibrate()
        pass(300)
        assertEquals("Dor", state.draft?.text, "a calibração devolve ao teclado")
        app.onVisible(false)
        pass(60_000)
        app.onVisible(true)
        pass(1_500)
        assertEquals("Dor", state.draft?.text)
    }

    /** O número dos Ajustes é o do descanso nas frases e no sim ou não, como a tela diz. */
    @Test
    fun theTestMeasurementDoesNotCountTheKeyboard() = appTest {
        open()
        calibrate()
        app.act(UiAction.OpenKeyboard)
        app.resetMeasurement()
        look(Direction.CENTER, 5_000)
        app.act(UiAction.OpenPace)
        pass(1_500)
        assertEquals(0L, app.measurement.value.gazeMillis)
        app.act(UiAction.OpenQuickPanel)
        look(Direction.CENTER, 5_000)
        app.act(UiAction.OpenPace)
        pass(1_500)
        assertTrue(app.measurement.value.gazeMillis > 0)
    }

    /** O dicionário só é lido onde mandaram: parado ali, a sugestão é a palavra digitada, sem acento. */
    @Test
    fun theDictionaryIsReadInTheBackground() {
        for ((background, offered) in listOf(stuck to "voce", null to "você")) {
            val check: suspend AppRig.() -> Unit = {
                open()
                app.act(UiAction.OpenKeyboard)
                type("voce")
                assertEquals(offered, suggestion())
            }
            if (background == null) appTest(body = check) else appTest(background = background, body = check)
        }
    }

    @Test
    fun aVoiceThatFailsTeachesNothingAndShowsTheText() {
        val words = FakeLearnedWordsRepository()
        appTest(words = words) {
            open()
            voice.heard = false
            app.act(UiAction.OpenKeyboard)
            type("dor")
            speak()
            assertEquals("Dor", state.highlightText)
            assertTrue(words.stored.isEmpty)
            type("s")
            assertEquals("S", state.draft?.text, "o destaque já comunicou: a letra começa outro texto")
        }
    }
}
