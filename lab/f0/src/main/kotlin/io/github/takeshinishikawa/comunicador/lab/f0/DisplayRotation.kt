package io.github.takeshinishikawa.comunicador.lab.f0

import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Display
import android.view.Surface
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView

/**
 * Rotação atual da tela em graus (0, 90, 180, 270), atualizada por `DisplayListener`. Pega também a virada direta de
 * paisagem 90° ↔ 270°, que não gera mudança de configuração (a orientação continua "paisagem").
 */
@Composable
internal fun rememberDisplayRotation(): State<Int> {
    val view = LocalView.current
    val state = remember { mutableIntStateOf(rotationDegrees(view.display?.rotation)) }
    DisposableEffect(view) {
        val manager = view.context.getSystemService(DisplayManager::class.java)
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) = Unit
            override fun onDisplayRemoved(displayId: Int) = Unit
            override fun onDisplayChanged(displayId: Int) {
                val display = view.display ?: return
                if (display.displayId == displayId) state.intValue = rotationDegrees(display.rotation)
            }
        }
        manager?.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
        state.intValue = rotationDegrees(view.display?.rotation)
        onDispose { manager?.unregisterDisplayListener(listener) }
    }
    return state
}

private fun rotationDegrees(rotation: Int?): Int = when (rotation) {
    Surface.ROTATION_90 -> 90
    Surface.ROTATION_180 -> 180
    Surface.ROTATION_270 -> 270
    else -> 0
}

/** Tela inteira, com barras e recortes, na rotação atual; `null` sem tela. */
@Suppress("DEPRECATION") // maximumWindowMetrics só existe a partir da API 30
internal fun displayMetrics(view: View): DisplayMetrics? {
    val display = view.display
        ?: view.context.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)
        ?: return null
    return DisplayMetrics().also { display.getRealMetrics(it) }
}

/** Lado maior da tela inteira, em cm (densidade física informada pelo aparelho); `NaN` sem tela. */
internal fun screenLongSideCm(view: View): Float {
    val m = displayMetrics(view) ?: return Float.NaN
    if (!(m.xdpi > 0f && m.ydpi > 0f)) return Float.NaN
    return maxOf(m.widthPixels / m.xdpi, m.heightPixels / m.ydpi) * 2.54f
}

/** Rótulo da orientação para o painel e para o resumo do teste. */
internal fun orientationLabel(rotation: Int): String = when (rotation) {
    0 -> "retrato (0°)"
    90 -> "paisagem (90°)"
    180 -> "retrato invertido (180°)"
    270 -> "paisagem (270°)"
    else -> "$rotation°"
}
