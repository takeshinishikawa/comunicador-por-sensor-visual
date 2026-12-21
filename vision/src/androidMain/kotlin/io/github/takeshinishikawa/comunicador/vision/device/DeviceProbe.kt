package io.github.takeshinishikawa.comunicador.vision.device

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import java.io.File

/**
 * Sonda estática do aparelho (TK-038): RAM, `isLowRamDevice`, núcleos e frequência máxima, SoC (API 31+), SDK.
 * Leitura única e rápida (< 50 ms: só `ActivityManager`, `Build` e alguns arquivos de `/sys`); não precisa de permissão.
 */
object DeviceProbe {
    fun read(context: Context): DeviceSpecs {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mem = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val cores = Runtime.getRuntime().availableProcessors()
        val socManufacturer = if (Build.VERSION.SDK_INT >= 31) Build.SOC_MANUFACTURER.takeUnless { it.isBlank() } else null
        val socModel = if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL.takeUnless { it.isBlank() } else null
        return DeviceSpecs(
            manufacturer = Build.MANUFACTURER,
            model = Build.MODEL,
            sdkInt = Build.VERSION.SDK_INT,
            totalRamBytes = mem.totalMem,
            isLowRamDevice = am.isLowRamDevice,
            cpuCores = cores,
            maxCpuFreqKhz = maxCpuFreqKhz(cores),
            socManufacturer = socManufacturer,
            socModel = socModel,
        )
    }

    private fun maxCpuFreqKhz(cores: Int): Long? {
        var best: Long? = null
        for (i in 0 until cores) {
            val v = runCatching {
                File("/sys/devices/system/cpu/cpu$i/cpufreq/cpuinfo_max_freq").readText().trim().toLong()
            }.getOrNull() ?: continue
            if (best == null || v > best) best = v
        }
        return best
    }
}
