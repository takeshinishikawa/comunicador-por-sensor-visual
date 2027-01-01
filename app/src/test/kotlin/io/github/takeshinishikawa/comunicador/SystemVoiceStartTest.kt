package io.github.takeshinishikawa.comunicador

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import io.github.takeshinishikawa.comunicador.voice.SystemTtsEngine
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowTextToSpeech

/** A voz do sistema pode responder antes de o construtor dela voltar: no Android 12 isso derrubava o app ao abrir. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], shadows = [HastyTextToSpeech::class])
class SystemVoiceStartTest {
    @Test
    fun aVoiceThatAnswersDuringItsConstructionIsUsed() {
        HastyTextToSpeech.answer = TextToSpeech.SUCCESS
        assertEquals(true, isReady())
    }

    @Test
    fun aVoiceThatFailsDuringItsConstructionIsNotUsed() {
        HastyTextToSpeech.answer = TextToSpeech.ERROR
        assertEquals(false, isReady())
    }

    /** Há sempre uma voz que serve: o que muda é a resposta. */
    private fun isReady(): Boolean {
        ShadowTextToSpeech.addVoice(Voice("pt-BR-teste", Locale.forLanguageTag("pt-BR"), Voice.QUALITY_NORMAL, Voice.LATENCY_NORMAL, false, emptySet()))
        return runBlocking { SystemTtsEngine(RuntimeEnvironment.getApplication()).awaitReady() }
    }
}

@Implements(TextToSpeech::class)
class HastyTextToSpeech : ShadowTextToSpeech() {
    @Implementation
    @Suppress("FunctionName", "UNUSED_PARAMETER")
    protected fun __constructor__(context: Context, listener: TextToSpeech.OnInitListener) = listener.onInit(answer)

    companion object {
        var answer = TextToSpeech.SUCCESS
    }
}
