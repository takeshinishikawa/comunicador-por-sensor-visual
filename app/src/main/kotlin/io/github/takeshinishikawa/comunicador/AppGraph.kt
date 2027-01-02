package io.github.takeshinishikawa.comunicador

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.Surface
import io.github.takeshinishikawa.comunicador.core.model.EventCode
import io.github.takeshinishikawa.comunicador.core.port.Clock
import io.github.takeshinishikawa.comunicador.core.port.SafeLog
import io.github.takeshinishikawa.comunicador.data.StoredBellSession
import io.github.takeshinishikawa.comunicador.data.StoredCalibrationRepository
import io.github.takeshinishikawa.comunicador.data.StoredDraftRepository
import io.github.takeshinishikawa.comunicador.data.StoredLearnedWordsRepository
import io.github.takeshinishikawa.comunicador.data.StoredPhraseRepository
import io.github.takeshinishikawa.comunicador.data.StoredSettingsRepository
import io.github.takeshinishikawa.comunicador.data.openKeyValueStore
import io.github.takeshinishikawa.comunicador.safety.AndroidDevice
import io.github.takeshinishikawa.comunicador.safety.androidBell
import io.github.takeshinishikawa.comunicador.safety.openFailureHistory
import io.github.takeshinishikawa.comunicador.wiring.AppController
import io.github.takeshinishikawa.comunicador.wiring.CountingLog
import io.github.takeshinishikawa.comunicador.wiring.VisibleScreens
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate

/**
 * As peças de verdade, montadas à mão, **uma vez por processo** ([ComunicadorApp]). Montar só lê o
 * arquivo miúdo de [openFailureHistory], não abre câmera nem espera a voz: cada uma chega depois, e a primeira tela já responde ao toque.
 *
 * O [scope] vive com o processo: a campainha e a fala continuam com a tela fechada. `Dispatchers.Main`, sem `immediate`, é
 * o que o [AppController] pede: uma thread só, e nada roda dentro da chamada que o agendou.
 */
class AppGraph(context: Context) {
    private val log = CountingLog(LogcatLog)

    private val failures = openFailureHistory(context)

    /** A [MainActivity] está à vista, ou abrindo. Lido também na queda, de qualquer thread. */
    @Volatile private var inFront = true

    init {
        // Antes das outras peças: a falha de uma delas ao montar também reabre.
        val system = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            if (inFront) {
                // Calado, sem a janela de erro: no Android 8 ela ficaria na frente e o app não voltaria. Quem reabre é a GuardActivity.
                try {
                    log.event(EventCode.APP_CRASHED)
                } finally {
                    Process.killProcess(Process.myPid())
                }
            } else {
                system?.uncaughtException(thread, error)
            }
        }
    }

    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main + CoroutineExceptionHandler { _, _ -> log.event(EventCode.APP_ERROR) },
    )
    private val clock = Clock { SystemClock.elapsedRealtimeNanos() }
    private val displays: DisplayManager? = context.getSystemService(DisplayManager::class.java)

    private val store = openKeyValueStore(context)
    private val settings = StoredSettingsRepository(store, scope)
    private val bell = androidBell(context, scope, StoredBellSession(store)) { settings.settings.value.bellCapMinutes }
    private val screens = VisibleScreens()
    private val voice = AndroidVoice(context, clock, log, scope)
    val camera = AndroidCamera(context, clock)

    val app = AppController(
        phrases = StoredPhraseRepository(store, scope),
        settings = settings,
        calibrations = StoredCalibrationRepository(store),
        bell = bell,
        voice = voice,
        camera = camera,
        clock = clock,
        scope = scope,
        log = log,
        learnedWords = StoredLearnedWordsRepository(store),
        drafts = StoredDraftRepository(store, System::currentTimeMillis),
        background = Dispatchers.Default,
        device = AndroidDevice(context),
        failures = failures,
        copyFiles = AndroidCopyFiles(context.contentResolver),
        today = { LocalDate.now().toString() },
        light = AndroidLight(context),
    )

    init {
        log.event(EventCode.APP_STARTED)
        scope.launch {
            // O teto da campainha vem dos ajustes; disco travado não pode segurar a retomada.
            withTimeoutOrNull(SETTINGS_WAIT_MILLIS) { settings.awaitLoaded() }
            bell.resume()
        }
        // Pega também a virada direta de 90° para 270°, que não muda a configuração da Activity.
        displays?.registerDisplayListener(
            object : DisplayManager.DisplayListener {
                override fun onDisplayAdded(displayId: Int) = Unit
                override fun onDisplayRemoved(displayId: Int) = Unit
                override fun onDisplayChanged(displayId: Int) {
                    if (displayId == Display.DEFAULT_DISPLAY) app.onRotation(rotationDegrees())
                }
            },
            Handler(Looper.getMainLooper()),
        )
    }

    /** @param screen a Activity que apareceu ou sumiu. */
    fun onVisible(screen: Any, appeared: Boolean, hasCameraPermission: Boolean) {
        val isVisible = screens.update(screen, appeared)
        inFront = isVisible
        app.onRotation(rotationDegrees())
        if (isVisible) camera.onVisible(true)
        app.onCameraPermission(hasCameraPermission)
        app.onVisible(isVisible)
        if (!isVisible) camera.onVisible(false)
        if (appeared) scope.launch { voice.refresh() }
    }

    private fun rotationDegrees(): Int = when (displays?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation) {
        Surface.ROTATION_90 -> 90
        Surface.ROTATION_180 -> 180
        Surface.ROTATION_270 -> 270
        else -> 0
    }

    private companion object {
        const val SETTINGS_WAIT_MILLIS = 2_000L
    }
}

/** Só código e números (AGENTS.md §1). */
private object LogcatLog : SafeLog {
    override fun event(code: EventCode, v1: Long, v2: Long, v3: Long) {
        Log.i("Comunicador", "${code.code} $v1 $v2 $v3")
    }
}
