package io.github.takeshinishikawa.comunicador.safety

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.PowerManager
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** As leituras num Android simulado; o que cada fabricante faz com volume e Não Perturbe só o aparelho diz. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AndroidDeviceTest {
    private val app = RuntimeEnvironment.getApplication()
    private val audio = app.getSystemService(AudioManager::class.java)

    /** O aviso fixo de bateria do Android é este [battery]; os serviços de [broken] falham. */
    private fun device(battery: Intent? = battery(50, 1), vararg broken: String) = AndroidDevice(
        object : ContextWrapper(app) {
            override fun registerReceiver(receiver: BroadcastReceiver?, filter: IntentFilter?): Intent? {
                assertNull(receiver)
                assertEquals(Intent.ACTION_BATTERY_CHANGED, filter?.getAction(0))
                return battery
            }

            override fun getSystemService(name: String): Any? = if (name in broken) throw SecurityException(name) else super.getSystemService(name)
        },
    )

    private fun battery(level: Int, plugged: Int, scale: Int = 100) =
        Intent(Intent.ACTION_BATTERY_CHANGED).putExtra("level", level).putExtra("scale", scale).putExtra("plugged", plugged)

    @Test
    fun readsBatteryAndCharger() {
        val low = device(battery(level = 30, plugged = 0, scale = 200)).read()
        assertEquals(15, low.batteryPercent)
        assertEquals(false, low.plugged)
        assertEquals(true, device(battery(80, plugged = 4)).read().plugged) // sem fio
        for (nothing in listOf(null, Intent(Intent.ACTION_BATTERY_CHANGED))) {
            val unknown = device(nothing).read()
            assertNull(unknown.batteryPercent)
            assertNull(unknown.plugged)
        }
    }

    @Test
    fun readsHeatFromSevereOn() {
        val power = shadowOf(app.getSystemService(PowerManager::class.java))
        power.setCurrentThermalStatus(PowerManager.THERMAL_STATUS_MODERATE)
        assertEquals<Pair<Boolean?, Int?>>(false to 2, device().read().run { overheated to thermalStatus })
        power.setCurrentThermalStatus(PowerManager.THERMAL_STATUS_SEVERE)
        assertEquals<Pair<Boolean?, Int?>>(true to 3, device().read().run { overheated to thermalStatus })
    }

    @Test
    @Config(sdk = [28])
    fun heatIsUnknownBeforeAndroid10() = assertEquals<Pair<Boolean?, Int?>>(null to null, device().read().run { overheated to thermalStatus })

    @Test
    fun readsAMutedAlarmAndRaisesIt() {
        audio.setStreamVolume(AudioManager.STREAM_ALARM, 0, 0)
        assertEquals(true, device().read().alarmMuted)
        device().raiseMutedVolumes()
        val raised = audio.getStreamVolume(AudioManager.STREAM_ALARM)
        assertTrue(raised >= 0.7 * audio.getStreamMaxVolume(AudioManager.STREAM_ALARM), "$raised")
        assertEquals(false, device().read().alarmMuted)
    }

    @Test
    fun readsAMutedVoiceAndRaisesOnlyWhatIsSilent() {
        audio.setStreamVolume(AudioManager.STREAM_ALARM, 1, 0)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, 1, 0)
        assertEquals(false, device().read().voiceMuted, "baixa não é sem som")
        device().raiseMutedVolumes()
        assertEquals(1, audio.getStreamVolume(AudioManager.STREAM_MUSIC))
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)
        val silent = device().read()
        assertEquals(listOf<Boolean?>(true, false), listOf(silent.voiceMuted, silent.alarmMuted))
        device().raiseMutedVolumes()
        assertTrue(audio.getStreamVolume(AudioManager.STREAM_MUSIC) >= 0.7 * audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC))
        assertEquals(1, audio.getStreamVolume(AudioManager.STREAM_ALARM))
        assertEquals(false, device().read().voiceMuted)
    }

    /** Da mais baixa ao máximo em dois toques, e sem mexer na voz. */
    @Test
    fun raisesTheBellInTwoStepsAndKnowsTheMaximum() {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_ALARM)
        val voice = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        audio.setStreamVolume(AudioManager.STREAM_ALARM, 1, 0)
        device().raiseBellVolume()
        val raised = audio.getStreamVolume(AudioManager.STREAM_ALARM)
        assertTrue(raised >= 0.7 * max && raised < max, "$raised de $max")
        assertEquals(false, device().isBellAtMaximum())
        device().raiseBellVolume()
        assertEquals(true, device().isBellAtMaximum())
        audio.setStreamVolume(AudioManager.STREAM_ALARM, 0, 0)
        device().raiseBellVolume()
        assertEquals(raised, audio.getStreamVolume(AudioManager.STREAM_ALARM), "de sem som, não vai direto ao máximo")
        assertEquals(voice, audio.getStreamVolume(AudioManager.STREAM_MUSIC))
    }

    @Test
    fun readsTotalSilence() {
        val notifications = app.getSystemService(NotificationManager::class.java)
        assertEquals(false, device().read().totalSilence)
        shadowOf(notifications).setNotificationPolicyAccessGranted(true)
        notifications.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_NONE)
        assertEquals(true, device().read().totalSilence)
    }

    @Test
    fun aServiceThatFailsTakesOnlyItsOwnReading() {
        val reading = device(battery(9, 0), Context.AUDIO_SERVICE, Context.POWER_SERVICE).read()
        assertEquals(9, reading.batteryPercent)
        assertNull(reading.alarmMuted)
        assertNull(reading.voiceMuted)
        assertNull(reading.overheated)
        assertEquals(false, reading.totalSilence)
        device(null, Context.AUDIO_SERVICE).run {
            raiseMutedVolumes()
            raiseBellVolume()
            assertNull(isBellAtMaximum())
        }
    }
}
