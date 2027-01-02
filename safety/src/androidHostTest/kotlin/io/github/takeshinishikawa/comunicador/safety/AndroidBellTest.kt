package io.github.takeshinishikawa.comunicador.safety

import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.media.AudioAttributes
import io.github.takeshinishikawa.comunicador.core.testing.FakeBellSessionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.io.File
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** O serviço e a ligação dele com o som, sem áudio de verdade. API 35 porque a 36 simulada pede JDK 21, e a CI usa o 17. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AndroidBellTest {
    private class FakeTone : BellSound {
        var last = ""
        override fun ring() { last = "ring" }
        override fun quiet() { last = "quiet" }
        override fun stop() { last = "stop" }
    }

    private val app = RuntimeEnvironment.getApplication()
    private val tone = FakeTone()
    private var silenced = 0

    private fun sound(context: Context = app) = SoundWithService(context, tone) { silenced++ }

    @After
    fun endCall() {
        OngoingCall.silence = null
    }

    @Test
    fun serviceStartsWithTheSoundAndStopsWithIt() {
        val sound = sound()
        sound.ring()
        assertEquals("ring", tone.last)
        assertEquals(ComponentName(app, BellService::class.java), shadowOf(app).nextStartedService.component)
        sound.quiet()
        assertNull(shadowOf(app).nextStoppedService)
        sound.stop()
        assertEquals("stop", tone.last)
        assertEquals(ComponentName(app, BellService::class.java), shadowOf(app).nextStoppedService.component)
    }

    /** As peças de verdade: o teste soa sem serviço nem notificação, e a chamada que vem no meio dele os abre. */
    @Test
    fun theTestPlaysWithoutTheServiceAndARealCallStillOpensIt() {
        sound().test()
        assertEquals("ring", tone.last)
        assertNull(OngoingCall.silence)
        val scope = CoroutineScope(SupervisorJob())
        fun waitFor(what: String, condition: () -> Boolean) {
            repeat(1_000) {
                if (condition()) return
                Thread.sleep(10) // tempo real, para as corrotinas, e simulado, para o relógio da campainha
                ShadowSystemClock.advanceBy(100, TimeUnit.MILLISECONDS)
            }
            throw AssertionError("não aconteceu: $what")
        }
        try {
            val bell = androidBell(app, scope, FakeBellSessionStore()) { 10 }
            bell.test()
            waitFor("teste no ar") { bell.testing.value }
            waitFor("fim do teste") { !bell.testing.value }
            bell.test()
            waitFor("outro teste") { bell.testing.value }
            assertNull(shadowOf(app).nextStartedService)
            bell.ring()
            waitFor("chamada") { bell.state.value.isActive }
            assertFalse(bell.testing.value)
            assertEquals(ComponentName(app, BellService::class.java), shadowOf(app).nextStartedService.component)
            bell.silence()
            waitFor("silêncio") { !bell.state.value.isActive }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun soundPlaysEvenIfAndroidRefusesTheService() {
        val refusing = object : ContextWrapper(app) {
            override fun startService(service: Intent): ComponentName? = throw IllegalStateException("2º plano")
        }
        val sound = sound(refusing)
        sound.ring()
        assertEquals("ring", tone.last)
        sound.stop()
        assertEquals("stop", tone.last)
    }

    @Test
    fun notificationSilencesTheCall() {
        sound().ring()
        val service = Robolectric.buildService(BellService::class.java).create().get()
        assertEquals(android.app.Service.START_NOT_STICKY, service.onStartCommand(Intent(app, BellService::class.java), 0, 1))
        val notification = assertNotNull(shadowOf(service).lastForegroundNotification)
        val action = notification.actions.single()
        assertEquals("Silenciar", action.title.toString())
        assertEquals(0, silenced)
        service.onStartCommand(shadowOf(action.actionIntent).savedIntent, 0, 2)
        assertEquals(1, silenced)
    }

    @Test
    fun serviceThatOpensAfterTheCallEndedClosesWithoutANotification() {
        sound().apply { ring(); stop() }
        val service = Robolectric.buildService(BellService::class.java).create().get()
        service.onStartCommand(Intent(app, BellService::class.java), 0, 7)
        // Só o pedido 7: sem o número, derrubaria também a chamada nova que já pediu o serviço.
        assertEquals(7, shadowOf(service).stopSelfId)
        assertNull(shadowOf(service).lastForegroundNotification)
        service.onStartCommand(Intent(app, BellService::class.java).setAction(BellService.ACTION_SILENCE), 0, 8)
        assertEquals(0, silenced)
    }

    @Test
    fun bellUsesTheAlarmChannel() {
        assertEquals(AudioAttributes.USAGE_ALARM, AlarmTone.ATTRIBUTES.usage)
    }

    @Test
    fun theAttentionSoundUsesTheVoiceChannelUnlessAskedForTheAlarm() {
        assertEquals(AudioAttributes.USAGE_MEDIA, AttentionSound().attributes.usage)
        assertEquals(AudioAttributes.USAGE_ALARM, AttentionSound(onAlarm = true).attributes.usage)
    }

    @Test
    fun alarmToneLoopsBeyondOneRepetitionButNotForever() {
        assertTrue(AlarmTone.LOOPS * 1_000L in BellController.REPEAT_MILLIS + 1..BellController.REPEAT_MILLIS * 3)
    }

    /** Lido do manifesto deste módulo; o mesclado do app é conferido em :app e em scripts/check-permissions. */
    @Test
    fun manifestKeepsTheServicePrivateAndAsksForNothingElse() {
        val manifest = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File("src/androidMain/AndroidManifest.xml"))
        val service = manifest.getElementsByTagName("service").item(0).attributes
        fun attribute(name: String) = service.getNamedItem("android:$name").nodeValue
        assertEquals(BellService::class.java.name, attribute("name"))
        assertFalse(attribute("exported").toBoolean())
        assertEquals("mediaPlayback", attribute("foregroundServiceType"))
        val permissions = manifest.getElementsByTagName("uses-permission")
        assertEquals(
            setOf("android.permission.FOREGROUND_SERVICE", "android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK"),
            List(permissions.length) { permissions.item(it).attributes.getNamedItem("android:name").nodeValue }.toSet(),
        )
    }
}
