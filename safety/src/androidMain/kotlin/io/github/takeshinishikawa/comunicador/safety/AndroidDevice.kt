package io.github.takeshinishikawa.comunicador.safety

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import kotlin.math.ceil

/** O aparelho de verdade. Nada aqui pede permissão, e cada leitura falha sozinha, sem levar as outras. */
class AndroidDevice(private val context: Context) : DevicePort {
    override fun read(): DeviceReading {
        // Sem receptor, só devolve o último aviso de bateria que o Android guarda.
        val battery = attempt { context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) }
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val source = battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1) ?: -1
        val heat = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) null else attempt { context.getSystemService(PowerManager::class.java).currentThermalStatus }
        return DeviceReading(
            batteryPercent = if (level >= 0 && scale > 0) level * 100 / scale else null,
            plugged = if (source >= 0) source != 0 else null,
            overheated = heat?.let { it >= PowerManager.THERMAL_STATUS_SEVERE },
            alarmMuted = isMuted(AudioManager.STREAM_ALARM),
            totalSilence = attempt {
                context.getSystemService(NotificationManager::class.java).currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_NONE
            },
            voiceMuted = isMuted(AudioManager.STREAM_MUSIC),
            thermalStatus = heat,
        )
    }

    override fun raiseMutedVolumes() {
        for (stream in listOf(AudioManager.STREAM_ALARM, AudioManager.STREAM_MUSIC)) {
            if (isMuted(stream) != true) continue
            raise(stream, evenIfRaised = false)
        }
    }

    override fun raiseBellVolume() = raise(AudioManager.STREAM_ALARM, evenIfRaised = isMuted(AudioManager.STREAM_ALARM) != true)

    override fun isBellAtMaximum(): Boolean? = attempt {
        audio().getStreamVolume(AudioManager.STREAM_ALARM) >= audio().getStreamMaxVolume(AudioManager.STREAM_ALARM)
    }

    /** Sobe a [RAISED_SHARE]; se já chegou lá, e com [evenIfRaised], ao máximo. */
    private fun raise(stream: Int, evenIfRaised: Boolean) {
        attempt { audio().adjustStreamVolume(stream, AudioManager.ADJUST_UNMUTE, 0) }
        attempt {
            val max = audio().getStreamMaxVolume(stream)
            val target = ceil(max * RAISED_SHARE).toInt()
            when {
                audio().getStreamVolume(stream) < target -> audio().setStreamVolume(stream, target, 0)
                evenIfRaised -> audio().setStreamVolume(stream, max, 0)
            }
        }
    }

    /** Em zero ou mudo; `null` = não deu para saber. */
    private fun isMuted(stream: Int): Boolean? =
        listOfNotNull(attempt { audio().getStreamVolume(stream) == 0 }, attempt { audio().isStreamMute(stream) })
            .takeIf { it.isNotEmpty() }?.any { it }

    private fun audio() = context.getSystemService(AudioManager::class.java)

    private fun <T> attempt(block: () -> T): T? =
        try {
            block()
        } catch (e: RuntimeException) {
            null
        }

    private companion object {
        const val RAISED_SHARE = 0.7
    }
}
