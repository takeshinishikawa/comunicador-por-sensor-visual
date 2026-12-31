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
        val muted = listOfNotNull(
            attempt { audio().getStreamVolume(AudioManager.STREAM_ALARM) == 0 },
            attempt { audio().isStreamMute(AudioManager.STREAM_ALARM) },
        )
        return DeviceReading(
            batteryPercent = if (level >= 0 && scale > 0) level * 100 / scale else null,
            plugged = if (source >= 0) source != 0 else null,
            overheated = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) null else attempt {
                context.getSystemService(PowerManager::class.java).currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE
            },
            alarmMuted = if (muted.isEmpty()) null else muted.any { it },
            totalSilence = attempt {
                context.getSystemService(NotificationManager::class.java).currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_NONE
            },
        )
    }

    override fun raiseAlarmVolume() {
        attempt { audio().adjustStreamVolume(AudioManager.STREAM_ALARM, AudioManager.ADJUST_UNMUTE, 0) }
        attempt {
            val target = ceil(audio().getStreamMaxVolume(AudioManager.STREAM_ALARM) * ALARM_SHARE).toInt()
            if (audio().getStreamVolume(AudioManager.STREAM_ALARM) < target) audio().setStreamVolume(AudioManager.STREAM_ALARM, target, 0)
        }
    }

    private fun audio() = context.getSystemService(AudioManager::class.java)

    private fun <T> attempt(block: () -> T): T? =
        try {
            block()
        } catch (e: RuntimeException) {
            null
        }

    private companion object {
        const val ALARM_SHARE = 0.7
    }
}
