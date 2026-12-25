package io.github.takeshinishikawa.comunicador.lab.f0

import android.content.Context
import android.content.SharedPreferences
import io.github.takeshinishikawa.comunicador.gaze.AxisCalibration
import io.github.takeshinishikawa.comunicador.gaze.DirectionCalibration
import io.github.takeshinishikawa.comunicador.gaze.HorizontalSource
import io.github.takeshinishikawa.comunicador.gaze.NeutralPose
import io.github.takeshinishikawa.comunicador.gaze.VariantCalibration

/**
 * Calibração de direção do laboratório, **separada por rotação da tela** (0°, 90°, 180°, 270°). Guarda só agregados:
 * medianas do neutro e dos extremos, a MAD do neutro por eixo e as medianas de abertura e `eyeBlink` no centro e no
 * alvo de baixo (até 26 números por rotação); nunca séries nem quadros. `allowBackup=false` no manifesto. Versão 2:
 * calibrações da versão 1 (sem MAD nem abertura do neutro) são ignoradas — recalibre. Abertura/`eyeBlink` do BAIXO
 * (piso da piscada longa) são opcionais dentro da versão 2: calibração salva antes deles carrega com `NaN` (a piscada
 * longa usa só o neutro até recalibrar).
 *
 * Versão 3 (L04 guiado): acrescenta o eixo horizontal por blendshapes (`eyeLookIn/Out`) e qual horizontal a variante com
 * blendshapes usa. A versão 2 continua sendo lida (horizontal só pela íris).
 *
 * Versão 4 (TK-222): acrescenta a pose da cabeça no alvo do centro ([NeutralPose]: yaw, pitch, distância e posição do rosto
 * na imagem, cinco medianas). As versões 2 e 3 continuam sendo lidas, sem pose: a compensação fica inativa até recalibrar.
 */
internal class CalibrationStore(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun loadAll(): Map<Int, DirectionCalibration> =
        ROTATIONS.mapNotNull { r -> load(r)?.let { r to it } }.toMap()

    fun load(rotation: Int): DirectionCalibration? {
        val p = "r$rotation."
        val version = prefs.getInt(p + "version", 0)
        if (version !in OLDEST_READABLE..VERSION) return null
        val h = axis(p + "h") ?: return null
        val vi = axis(p + "vi") ?: return null
        val vb = axis(p + "vb")
        val hb = if (version >= 3) axis(p + "hb") else null
        val blendSource = if (hb != null && prefs.getInt(p + "hs", 0) == 1) HorizontalSource.BLENDSHAPES else HorizontalSource.IRIS
        return DirectionCalibration(
            blendshapes = vb?.let {
                VariantCalibration(if (blendSource == HorizontalSource.BLENDSHAPES) hb!! else h, it, blendSource)
            },
            irisOnly = VariantCalibration(h, vi),
            neutralOpenness = prefs.getFloat(p + "open", Float.NaN),
            neutralBlink = prefs.getFloat(p + "blink", Float.NaN),
            downOpenness = prefs.getFloat(p + "dopen", Float.NaN),
            downBlink = prefs.getFloat(p + "dblink", Float.NaN),
            horizontalBlendshapes = hb,
            neutralPose = if (version >= 4) pose(p) else null,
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
            val hb = calibration.horizontalBlendshapes
            if (hb != null) putAxis(p + "hb", hb) else listOf("n", "p", "m", "d").forEach { remove("${p}hb.$it") }
            val usesBlend = calibration.blendshapes?.horizontalSource == HorizontalSource.BLENDSHAPES && hb != null
            putInt(p + "hs", if (usesBlend) 1 else 0)
            putFloat(p + "open", calibration.neutralOpenness)
            putFloat(p + "blink", calibration.neutralBlink)
            putFloat(p + "dopen", calibration.downOpenness)
            putFloat(p + "dblink", calibration.downBlink)
            val pose = calibration.neutralPose
            if (pose != null) {
                putFloat(p + "yaw", pose.headYaw)
                putFloat(p + "pitch", pose.headPitch)
                putFloat(p + "z", pose.headZ)
                putFloat(p + "fx", pose.faceX)
                putFloat(p + "fy", pose.faceY)
            } else {
                listOf("yaw", "pitch", "z", "fx", "fy").forEach { remove(p + it) }
            }
        }.apply()
    }

    /** Apaga as calibrações de **todas** as rotações: nenhuma chave do arquivo sobra. `false` = o disco não confirmou. */
    fun clearAll(): Boolean = prefs.edit().clear().commit()

    private fun pose(p: String): NeutralPose? = NeutralPose(
        headYaw = prefs.getFloat(p + "yaw", Float.NaN),
        headPitch = prefs.getFloat(p + "pitch", Float.NaN),
        headZ = prefs.getFloat(p + "z", Float.NaN),
        faceX = prefs.getFloat(p + "fx", Float.NaN),
        faceY = prefs.getFloat(p + "fy", Float.NaN),
    ).takeIf { it.isUsable }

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
        const val VERSION = 4
        const val OLDEST_READABLE = 2
        val ROTATIONS = listOf(0, 90, 180, 270)
    }
}
