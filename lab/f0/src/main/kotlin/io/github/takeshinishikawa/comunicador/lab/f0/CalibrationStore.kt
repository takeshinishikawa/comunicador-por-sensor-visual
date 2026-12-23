package io.github.takeshinishikawa.comunicador.lab.f0

import android.content.Context
import android.content.SharedPreferences
import io.github.takeshinishikawa.comunicador.gaze.AxisCalibration
import io.github.takeshinishikawa.comunicador.gaze.DirectionCalibration
import io.github.takeshinishikawa.comunicador.gaze.VariantCalibration

/**
 * Calibração de direção do laboratório, **separada por rotação da tela** (0°, 90°, 180°, 270°). Guarda só agregados:
 * medianas do neutro e dos extremos, a MAD do neutro por eixo e as medianas de abertura e `eyeBlink` no centro e no
 * alvo de baixo (até 16 números por rotação); nunca séries nem quadros. `allowBackup=false` no manifesto. Versão 2:
 * calibrações da versão 1 (sem MAD nem abertura do neutro) são ignoradas — recalibre. Abertura/`eyeBlink` do BAIXO
 * (piso da piscada longa) são opcionais dentro da versão 2: calibração salva antes deles carrega com `NaN` (a piscada
 * longa usa só o neutro até recalibrar).
 */
internal class CalibrationStore(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun loadAll(): Map<Int, DirectionCalibration> =
        ROTATIONS.mapNotNull { r -> load(r)?.let { r to it } }.toMap()

    fun load(rotation: Int): DirectionCalibration? {
        val p = "r$rotation."
        if (prefs.getInt(p + "version", 0) != VERSION) return null
        val h = axis(p + "h") ?: return null
        val vi = axis(p + "vi") ?: return null
        val vb = axis(p + "vb")
        return DirectionCalibration(
            blendshapes = vb?.let { VariantCalibration(h, it) },
            irisOnly = VariantCalibration(h, vi),
            neutralOpenness = prefs.getFloat(p + "open", Float.NaN),
            neutralBlink = prefs.getFloat(p + "blink", Float.NaN),
            downOpenness = prefs.getFloat(p + "dopen", Float.NaN),
            downBlink = prefs.getFloat(p + "dblink", Float.NaN),
        )
    }

    fun save(rotation: Int, calibration: DirectionCalibration) {
        val p = "r$rotation."
        prefs.edit().apply {
            putInt(p + "version", VERSION)
            putAxis(p + "h", calibration.irisOnly.horizontal)
            putAxis(p + "vi", calibration.irisOnly.vertical)
            val vb = calibration.blendshapes?.vertical
            if (vb != null) putAxis(p + "vb", vb) else listOf("n", "p", "m", "d").forEach { remove("${p}vb.$it") }
            putFloat(p + "open", calibration.neutralOpenness)
            putFloat(p + "blink", calibration.neutralBlink)
            putFloat(p + "dopen", calibration.downOpenness)
            putFloat(p + "dblink", calibration.downBlink)
        }.apply()
    }

    private fun axis(key: String): AxisCalibration? {
        if (!prefs.contains("$key.n")) return null
        return AxisCalibration(
            neutral = prefs.getFloat("$key.n", Float.NaN),
            positive = prefs.getFloat("$key.p", Float.NaN),
            negative = prefs.getFloat("$key.m", Float.NaN),
            neutralMad = prefs.getFloat("$key.d", Float.NaN),
        ).takeIf { it.isFinite() }
    }

    private fun SharedPreferences.Editor.putAxis(key: String, a: AxisCalibration) {
        putFloat("$key.n", a.neutral)
        putFloat("$key.p", a.positive)
        putFloat("$key.m", a.negative)
        putFloat("$key.d", a.neutralMad)
    }

    private companion object {
        const val FILE = "direction_calibration"
        const val VERSION = 2
        val ROTATIONS = listOf(0, 90, 180, 270)
    }
}
