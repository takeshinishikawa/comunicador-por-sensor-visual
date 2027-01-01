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
        return DeviceReading(
            batteryPercent = if (level >= 0 && scale > 0) level * 100 / scale else null,
            plugged = if (source >= 0) source != 0 else null,
            overheated = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) null else attempt {
                context.getSystemService(PowerManager::class.java).currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE
            },
            alarmMuted = isMuted(AudioManager.STREAM_ALARM),
            totalSilence = attempt {
                context.getSystemService(NotificationManager::class.java).currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_NONE
            },
            voiceMuted = isMuted(AudioManager.STREAM_MUSIC),
        )
    }

    override fun raiseMutedVolumes() {
        for (stream in listOf(AudioManager.STREAM_ALARM, AudioManager.STREAM_MUSIC)) {
            if (isMuted(stream) != true) continue
            attempt { audio().adjustStreamVolume(stream, AudioManager.ADJUST_UNMUTE, 0) }
            attempt {
                val target = ceil(audio().getStreamMaxVolume(stream) * RAISED_SHARE).toInt()
                if (audio().getStreamVolume(stream) < target) audio().setStreamVolume(stream, target, 0)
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
