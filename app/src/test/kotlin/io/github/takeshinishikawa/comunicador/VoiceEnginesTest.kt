package io.github.takeshinishikawa.comunicador

import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import io.github.takeshinishikawa.comunicador.core.model.EventCode
import io.github.takeshinishikawa.comunicador.core.port.Clock
import io.github.takeshinishikawa.comunicador.core.port.SafeLog
import io.github.takeshinishikawa.comunicador.core.ui.AppScreen
import io.github.takeshinishikawa.comunicador.safety.AlertKind
import io.github.takeshinishikawa.comunicador.safety.AndroidDevice
import io.github.takeshinishikawa.comunicador.voice.SystemTtsEngine
import io.github.takeshinishikawa.comunicador.voice.SystemVoiceChoice
import io.github.takeshinishikawa.comunicador.voice.SystemVoiceStatus
import io.github.takeshinishikawa.comunicador.wiring.GOOGLE_VOICE
import io.github.takeshinishikawa.comunicador.wiring.InviteKind
import io.github.takeshinishikawa.comunicador.wiring.VoiceState
import java.time.Duration
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Os motores de voz do celular, de mentira; `SystemTtsEngine`, `VoiceChain`, a faixa, os Ajustes e os pedidos ao Android, de verdade.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi", shadows = [FakeEngines::class])
class VoiceEnginesTest {
    private val application = RuntimeEnvironment.getApplication() as ComunicadorApp
    private val app get() = application.graph.app
    private val quiet = object : SafeLog {
        override fun event(code: EventCode, v1: Long, v2: Long, v3: Long) = Unit
    }

    @BeforeTest
    fun start() {
        FakeEngines.reset()
        application.guardRestored = true
        AndroidDevice(application).raiseMutedVolumes() // mudo de fábrica neste Android simulado
    }

    private fun AndroidComposeUiTest<MainActivity>.passUntil(what: String, condition: () -> Boolean) {
        repeat(300) {
            if (condition()) return
            Thread.sleep(20)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
            waitForIdle()
        }
        throw AssertionError("não aconteceu: $what; voz=${app.voiceState.value} faixa=${app.alerts.shown.value} falou=${FakeEngines.spoken}")
    }

    /** Da primeira tela dos Ajustes a uma seção, pelo botão. */
    private fun AndroidComposeUiTest<MainActivity>.openPart(title: String) {
        onNodeWithText(title, substring = true).performScrollTo().performClick()
        settle()
    }

    private fun AndroidComposeUiTest<MainActivity>.backToSettings() {
        settle()
        onNodeWithText("Voltar aos ajustes").performClick()
        settle()
    }

    /** Passa o tempo em que a parte dos Ajustes que acabou de aparecer ainda não aceita toque. */
    private fun AndroidComposeUiTest<MainActivity>.settle() {
        waitForIdle()
        mainClock.advanceTimeBy(1_000)
        waitForIdle()
    }

    private fun AndroidComposeUiTest<MainActivity>.nextScreen(): Intent? = shadowOf(assertNotNull(activity)).nextStartedActivity

    /** Sem voz nenhuma, o motor respondeu; e sabe-se de quem mais dá para tentar. */
    @Test
    fun anEngineWithoutVoicesStillAnswers() {
        FakeEngines.voices = mapOf(FakeEngines.DEFAULT to emptyList(), GOOGLE_VOICE to emptyList())
        TextToSpeech(application) {}.run {
            assertEquals(TextToSpeech.SUCCESS, setOnUtteranceProgressListener(null))
            assertEquals(emptySet(), voices)
            assertEquals(2, engines.size)
        }
        val status = runBlocking { SystemTtsEngine(application).awaitStatus() }
        val installed = listOf(FakeEngines.DEFAULT, GOOGLE_VOICE)
        assertEquals(SystemVoiceStatus(FakeEngines.DEFAULT, installed, SystemVoiceChoice.NoPortuguese, applied = false, answered = true), status)
    }

    @Test
    fun theVoiceOfAnotherInstalledEngineSpeaksWhenTheDefaultHasNone() {
        FakeEngines.voices = mapOf(FakeEngines.DEFAULT to emptyList(), GOOGLE_VOICE to listOf(FakeEngines.brazilian))
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val voice = AndroidVoice(application, Clock { System.nanoTime() }, quiet, scope)
            runBlocking {
                voice.refresh()
                withTimeout(10_000) { voice.state.first { it == VoiceState.READY } }
                assertTrue(voice.say("oi", 1f, 1f))
            }
            assertEquals(listOf(GOOGLE_VOICE to "oi"), FakeEngines.spoken.toList())
        } finally {
            scope.cancel()
        }
    }

    /** Da voz que falta à tela que a resolve; e, instalada, some o aviso e ela se apresenta, sem reabrir o app. */
    @Test
    fun theMissingVoiceLeadsToPaceAndTheOneInstalledMeanwhileIntroducesItself() {
        FakeEngines.voices = mapOf(FakeEngines.DEFAULT to emptyList())
        runAndroidComposeUiTest<MainActivity> {
            passUntil("faixa da voz") { app.alerts.shown.value?.kind == AlertKind.NO_VOICE }
            onNodeWithText(AlertKind.NO_VOICE.text).performClick()
            assertEquals(AppScreen.PACE, app.state.value.screen)
            onNodeWithText(InviteKind.INSTALL_VOICE.message).assertIsDisplayed()
            backToSettings()
            openPart("Cópia das frases e teclado")
            onNodeWithText(AlertKind.NO_VOICE.text).performClick() // de outra seção também
            onNodeWithText(InviteKind.INSTALL_VOICE.message).assertIsDisplayed()
            settle()
            onNodeWithText("Abrir a loja").assertIsDisplayed().performClick()
            val store = assertNotNull(nextScreen())
            assertEquals("market://details?id=com.google.android.tts", store.dataString)
            assertEquals(0, store.flags and Intent.FLAG_ACTIVITY_NEW_TASK)

            // Sem loja: os ajustes de voz.
            val settings = ComponentName("com.android.settings", "Voz")
            shadowOf(application.packageManager).run {
                addActivityIfNotPresent(settings)
                addIntentFilterForActivity(settings, IntentFilter("com.android.settings.TTS_SETTINGS").apply { addCategory(Intent.CATEGORY_DEFAULT) })
            }
            shadowOf(application).checkActivities(true)
            onNodeWithText("Abrir a loja").performClick()
            assertEquals("com.android.settings.TTS_SETTINGS", nextScreen()?.action)

            // O motor do Google instalado, ainda sem a voz; depois, com ela.
            FakeEngines.voices += GOOGLE_VOICE to emptyList()
            comeBack()
            passUntil("falta baixar") { app.voiceState.value == VoiceState.TO_DOWNLOAD }
            shadowOf(application).checkActivities(false)
            onNodeWithText("Baixar a voz").performClick()
            val list = assertNotNull(nextScreen())
            assertEquals(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA to GOOGLE_VOICE, list.action to list.`package`)
            FakeEngines.voices += GOOGLE_VOICE to listOf(FakeEngines.brazilian)
            comeBack()
            passUntil("o exemplo") { GOOGLE_VOICE to "Esta é a voz do comunicador." in FakeEngines.spoken }
            passUntil("faixa fora da tela") { app.alerts.shown.value == null }
            onNodeWithText("Voz em português: pronta.").assertIsDisplayed()
            backToSettings()
            onNodeWithText("Voz e campainha").assertIsDisplayed()
            assertTrue(onAllNodesWithText("Baixar a voz").fetchSemanticsNodes().isEmpty())
        }
    }

    private fun AndroidComposeUiTest<MainActivity>.comeBack() = runOnUiThread {
        val screen = assertNotNull(activity)
        application.graph.onVisible(screen, appeared = false, hasCameraPermission = false)
        application.graph.onVisible(screen, appeared = true, hasCameraPermission = false)
    }

    /** O convite da voz vem depois do da câmera; fixado na tela, leva à seção da voz, que manda soltar em vez de tentar. */
    @Test
    fun theInviteForTheVoiceFollowsTheCameraAndPinnedItOnlyExplains() {
        FakeEngines.voices = mapOf(FakeEngines.DEFAULT to emptyList())
        runAndroidComposeUiTest<MainActivity> {
            passUntil("voz conferida") { app.voiceState.value == VoiceState.TO_INSTALL }
            onNodeWithText("Entendi").performClick()
            onNodeWithText("Agora não, usar o toque").performClick()
            onNodeWithText(InviteKind.INSTALL_VOICE.message).assertIsDisplayed()
            shadowOf(assertNotNull(activity).getSystemService(ActivityManager::class.java)).setLockTaskModeState(ActivityManager.LOCK_TASK_MODE_PINNED)
            mainClock.advanceTimeBy(1_000)
            onNodeWithText("Abrir a loja").performClick()
            waitForIdle()
            assertEquals(null, nextScreen())
            assertEquals(AppScreen.PACE, app.state.value.screen)
            onNodeWithText("Solte o app antes: volte aos ajustes e abra App e celular.", substring = true).assertIsDisplayed()
            assertTrue(onAllNodesWithText("Abrir a loja").fetchSemanticsNodes().isEmpty())
            backToSettings()
            onNodeWithText("Voz e campainha: falta a voz").assertIsDisplayed()
            openPart("App e celular")
            onNodeWithText("Soltar o app").performScrollTo().performClick()
            backToSettings()
            openPart("Voz e campainha")
            onNodeWithText("Abrir a loja").performScrollTo().assertIsDisplayed()
        }
    }

    /** O motor está instalado e não inicia: ninguém sabe se a voz falta, e o botão da seção não diz que falta. */
    @Test
    fun anEngineThatDoesNotStartIsNotCalledAMissingVoice() {
        FakeEngines.starts = false
        runAndroidComposeUiTest<MainActivity> {
            passUntil("motor sem resposta") { app.voiceState.value == VoiceState.NOT_ANSWERING }
            onNodeWithText("Entendi").performClick()
            onNodeWithText("Ajustes").performClick()
            onNodeWithText("Voz e campainha: a voz não respondeu").assertIsDisplayed()
            assertTrue(onAllNodesWithText("falta a voz", substring = true).fetchSemanticsNodes().isEmpty())
            openPart("Voz e campainha")
            onNodeWithText(InviteKind.CHECK_VOICE.message).assertIsDisplayed()
        }
    }

    @Test
    fun theInviteForTheVoiceIsClosedByItself() {
        FakeEngines.voices = mapOf(FakeEngines.DEFAULT to emptyList())
        runAndroidComposeUiTest<MainActivity> {
            passUntil("voz conferida") { app.voiceState.value == VoiceState.TO_INSTALL }
            onNodeWithText("Entendi").performClick()
            onNodeWithText("Agora não, usar o toque").performClick()
            mainClock.advanceTimeBy(1_000)
            onNodeWithText("Agora não").performClick()
            onNodeWithText("Dor").assertIsDisplayed()
        }
    }
}

/** Os motores instalados e as vozes de cada um. Respondem na hora, ainda dentro do construtor. */
@Implements(TextToSpeech::class)
class FakeEngines {
    private var engine = DEFAULT
    private var chosen: Voice? = null
    private var listener: UtteranceProgressListener? = null

    /** O construtor em que os outros dois acabam. */
    @Implementation
    @Suppress("FunctionName", "UNUSED_PARAMETER")
    fun __constructor__(context: Context, listener: TextToSpeech.OnInitListener, engine: String?, packageName: String?, useFallback: Boolean) {
        this.engine = engine ?: DEFAULT
        listener.onInit(if (starts) TextToSpeech.SUCCESS else TextToSpeech.ERROR)
    }

    /** O de verdade procuraria o serviço de voz e responderia que não há. */
    @Implementation
    fun initTts(): Int = TextToSpeech.SUCCESS

    @Implementation
    fun getDefaultEngine(): String = DEFAULT

    @Implementation
    fun getEngines(): List<TextToSpeech.EngineInfo> = voices.keys.map { name -> TextToSpeech.EngineInfo().also { it.name = name } }

    @Implementation
    fun getVoices(): Set<Voice> = voices[engine].orEmpty().toSet()

    @Implementation
    fun getVoice(): Voice? = chosen

    @Implementation
    fun setVoice(voice: Voice?): Int {
        chosen = voice
        return TextToSpeech.SUCCESS
    }

    @Implementation
    fun setSpeechRate(rate: Float): Int = TextToSpeech.SUCCESS

    @Implementation
    fun setPitch(pitch: Float): Int = TextToSpeech.SUCCESS

    @Implementation
    fun setOnUtteranceProgressListener(listener: UtteranceProgressListener?): Int {
        this.listener = listener
        return TextToSpeech.SUCCESS
    }

    @Implementation
    fun speak(text: CharSequence, queueMode: Int, params: Bundle?, utteranceId: String): Int {
        spoken += engine to "$text"
        listener?.onStart(utteranceId)
        listener?.onDone(utteranceId)
        return TextToSpeech.SUCCESS
    }

    @Implementation
    fun stop(): Int = TextToSpeech.SUCCESS

    @Implementation
    fun shutdown() = Unit

    companion object {
        const val DEFAULT = "com.exemplo.padrao"
        val brazilian = Voice("pt-BR-teste", Locale.forLanguageTag("pt-BR"), Voice.QUALITY_NORMAL, Voice.LATENCY_NORMAL, false, emptySet())

        /** Por pacote. O padrão está sempre aqui. */
        @Volatile var voices: Map<String, List<Voice>> = emptyMap()

        /** `false` = nenhum motor inicia. */
        @Volatile var starts = true
        val spoken = java.util.concurrent.CopyOnWriteArrayList<Pair<String, String>>()

        fun reset() {
            voices = mapOf(DEFAULT to listOf(brazilian))
            starts = true
            spoken.clear()
        }
    }
}
