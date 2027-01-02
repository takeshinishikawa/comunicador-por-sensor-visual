package io.github.takeshinishikawa.comunicador

import android.Manifest
import android.app.ActivityManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.view.MotionEvent
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import io.github.takeshinishikawa.comunicador.core.model.GazeAvailability
import io.github.takeshinishikawa.comunicador.core.model.GazeUnavailableReason
import io.github.takeshinishikawa.comunicador.core.ui.AppScreen
import io.github.takeshinishikawa.comunicador.core.ui.UiAction
import io.github.takeshinishikawa.comunicador.ui.designsystem.ComunicadorTheme
import io.github.takeshinishikawa.comunicador.ui.screens.AlertNotice
import io.github.takeshinishikawa.comunicador.ui.screens.BellTestButton
import io.github.takeshinishikawa.comunicador.ui.screens.ComunicadorScreen
import io.github.takeshinishikawa.comunicador.ui.screens.DiagnosisSetup
import io.github.takeshinishikawa.comunicador.ui.screens.Invite
import io.github.takeshinishikawa.comunicador.ui.screens.PhraseFile
import io.github.takeshinishikawa.comunicador.ui.screens.ScreenPin
import io.github.takeshinishikawa.comunicador.ui.screens.TestMeasurement
import io.github.takeshinishikawa.comunicador.ui.screens.VoiceSetup
import io.github.takeshinishikawa.comunicador.ui.screens.rememberScreenPlace
import io.github.takeshinishikawa.comunicador.wiring.AboutPhone
import io.github.takeshinishikawa.comunicador.wiring.GOOGLE_VOICE
import io.github.takeshinishikawa.comunicador.wiring.InviteKind
import io.github.takeshinishikawa.comunicador.wiring.InviteStep
import io.github.takeshinishikawa.comunicador.wiring.VoiceState
import io.github.takeshinishikawa.comunicador.wiring.closedAfter
import io.github.takeshinishikawa.comunicador.wiring.hasRoomForBellCheck
import io.github.takeshinishikawa.comunicador.wiring.invite
import io.github.takeshinishikawa.comunicador.wiring.inviteFor
import io.github.takeshinishikawa.comunicador.wiring.leadsToPace
import io.github.takeshinishikawa.comunicador.wiring.lines
import io.github.takeshinishikawa.comunicador.wiring.onButton
import io.github.takeshinishikawa.comunicador.wiring.problem
import io.github.takeshinishikawa.comunicador.wiring.textOn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** A tela do app, aberta pela [GuardActivity]: mostra o estado do [AppGraph], devolve os toques e cuida do que só uma Activity pode (permissão, ajustes). */
class MainActivity : ComponentActivity() {
    private val graph get() = (application as ComunicadorApp).graph

    /** O Android não mostra mais o pedido; só se sabe depois de pedir. */
    private var cameraBlocked by mutableStateOf(false)

    /** O app está fixado na tela. O Android não avisa quando muda: é relido com os Ajustes abertos. */
    private var pinned by mutableStateOf(false)

    /** Quantas vezes pediram para ver o que falta à voz. */
    private var voiceAsked by mutableIntStateOf(0)

    private val cameraRequest = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        cameraBlocked = !granted && !shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)
        graph.app.onCameraPermission(granted)
    }

    /** A tela de arquivos está abrindo: um segundo toque abriria outra. */
    private var choosing = false

    // A resposta pode chegar a outra Activity, num processo novo, se o Android encerrou este com a tela de arquivos aberta.
    private val copySaver = registerForActivityResult(SaveCopyFile()) { onChosen(it, graph.app.copy::saveTo) }
    private val copyOpener = registerForActivityResult(OpenCopyFile()) { onChosen(it, graph.app.copy::openFrom) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (restoreGuard(savedInstanceState)) return
        if (savedInstanceState == null) graph.app.onReopened()
        enableEdgeToEdge()
        // Quem usa o olhar não toca na tela: sem isto ela apagaria no meio de uma frase.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent { Screen() }
    }

    /**
     * Numa falha nativa, o Android 8 e o 11 às vezes encerram a vigia junto, e esta tela volta sozinha: a falha seguinte fecharia o app.
     * Encerrada no `onCreate`, ela não desenha, não chega ao `onStart` e não toca no [AppGraph]: para ele, só a próxima existe.
     *
     * O caminho com o app fixado na tela é outro: veja [GuardActivity.restore]. O Android 8 não deixa a única tela
     * fixada se encerrar nem com a vigia por cima, e sobraria uma tela em branco; no 9 e no 10 não há prova. Antes do 11, então, ela segue sem
     * vigia: uma nova falha pode fechar o app.
     *
     * @return se esta tela deu a vez à vigia.
     */
    private fun restoreGuard(savedInstanceState: Bundle?): Boolean {
        val app = application as ComunicadorApp
        if (!isTaskRoot || app.guardRestored) return false
        app.guardRestored = true
        val pinned = isPinned()
        if (pinned && Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        // Sem estado, quem a abriu foi a vigia, que já contou; com estado, foi o Android, e a queda ainda não está na conta.
        startActivity(GuardActivity.restore(this, counted = savedInstanceState == null, pinned = pinned))
        finish()
        return true
    }

    private fun isPinned() = getSystemService(ActivityManager::class.java).lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE

    /** Só pelo toque de quem cuida, nunca sozinho: o pedido de confirmação do Android cobre a tela, e o olhar não o responde. */
    private fun pin(on: Boolean) {
        try {
            if (on) startLockTask() else stopLockTask()
        } catch (e: RuntimeException) {
            // O Android recusou: fica como estava, e a tela diz como está.
        }
        pinned = isPinned()
    }

    override fun onStart() {
        super.onStart()
        graph.onVisible(this, true, hasCamera()) // relê a permissão: ela pode ter mudado nos ajustes
    }

    override fun onResume() {
        super.onResume()
        choosing = false
    }

    override fun onStop() {
        graph.onVisible(this, false, hasCamera())
        super.onStop()
    }

    /** Qualquer toque, mesmo fora dos botões, diz que há alguém por perto. */
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) graph.app.onTouched()
        return super.dispatchTouchEvent(event)
    }

    @Composable
    private fun Screen() {
        val state by graph.app.state.collectAsState()
        val position by graph.app.position.collectAsState()
        val alert by graph.app.alerts.shown.collectAsState()
        val measurement by graph.app.measurement.collectAsState()
        val restCorrection by graph.app.restCorrection.collectAsState()
        val copy by graph.app.copy.ui.collectAsState()
        val voice by graph.app.voiceState.collectAsState()
        val bellCheck = graph.app.bellCheck
        val bellTest by bellCheck.shown.collectAsState()
        val preview by graph.camera.preview.collectAsState()
        // O convite é da abertura. Depois do primeiro toque ou do olhar funcionando, a faixa de estado basta.
        var closed by rememberSaveable { mutableStateOf(emptySet<InviteStep>()) }
        val closeAll = { closed = InviteStep.entries.toSet() }
        val gazeWorks = state.gaze == GazeAvailability.Available
        LaunchedEffect(gazeWorks) { if (gazeWorks) closeAll() }
        val invite = inviteFor(state, cameraBlocked, voice, closed)
        // Convite não troca por um anterior: com o de calibrar à mostra, a voz que falhar fica para a faixa.
        LaunchedEffect(invite) { if (invite == InviteKind.CALIBRATE) closed = closed + InviteStep.VOICE }
        LaunchedEffect(voice == VoiceState.CHECKING) {
            if (voice != VoiceState.CHECKING) return@LaunchedEffect
            delay(VOICE_WAIT_MILLIS)
            closed = closed + InviteStep.VOICE
        }
        val onPace = state.screen == AppScreen.PACE
        LaunchedEffect(onPace) {
            while (onPace) {
                if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) pinned = isPinned()
                delay(PIN_READ_MILLIS)
            }
        }
        val place = rememberScreenPlace()
        val onAction = { action: UiAction ->
            if (action != UiAction.RingBell && action != UiAction.SilenceBell) closeAll()
            act(action)
        }
        BackHandler {
            // No editor e nos Ajustes, um passo; no resto, o app vai para trás. Encerrar aqui faria a vigia, que está embaixo, abrir outro.
            when {
                onPace && place.goBack() -> Unit
                onPace || state.screen == AppScreen.PHRASE_EDITOR -> onAction(UiAction.Back)
                else -> moveTaskToBack(true)
            }
        }
        Box(Modifier.fillMaxSize()) {
            // Atrás do tema, que é opaco: a imagem não aparece, mas o CameraX precisa dela na tela para mandar quadros.
            preview?.let { view ->
                AndroidView(
                    factory = {
                        (view.parent as? ViewGroup)?.removeView(view)
                        view
                    },
                    modifier = Modifier.size(96.dp, 128.dp),
                )
            }
            ComunicadorTheme {
                ComunicadorScreen(
                    state = state,
                    onAction = onAction,
                    versionLabel = BuildConfig.VERSION_NAME,
                    position = position,
                    placement = graph.app.placement,
                    alert = alert?.let {
                        val onFix: (() -> Unit)? = when {
                            it.canRaiseVolume -> graph.app.alerts::raiseVolume
                            it.leadsToPace(state.screen) -> ::showVoice
                            else -> null
                        }
                        AlertNotice(it.textOn(state.screen), it.onTop, onFix) { graph.app.alerts.dismiss(it.kind) }
                    } ?: bellTest?.takeIf { state.hasRoomForBellCheck() }?.let {
                        AlertNotice(it.text, onTop = false, onFix = if (it.step.leads) bellCheck::press else null, onDismiss = bellCheck::close)
                    },
                    invite = invite?.let { kind ->
                        Invite(
                            kind.message, kind.action, onAccept = { accept(kind) },
                            onDismiss = { closed = closedAfter(kind, state, cameraBlocked, voice, closed) }, kind.dismiss,
                            kind.details, showsPlacement = kind == InviteKind.CALIBRATE,
                        )
                    },
                    pin = remember(pinned) { ScreenPin(pinned, ::pin) },
                    copy = remember(copy) {
                        PhraseFile(
                            ui = copy,
                            onSave = { choose { copySaver.launch(graph.app.copy.fileName) } },
                            onRestore = { choose { copyOpener.launch(arrayOf("*/*")) } },
                            onConfirm = graph.app.copy::confirm,
                            onCancel = graph.app.copy::dismiss,
                        )
                    },
                    voice = remember(voice, pinned, voiceAsked, bellTest) {
                        voiceSetup(voice, voiceAsked, BellTestButton(bellTest.onButton(), bellCheck::press))
                    },
                    diagnosis = remember(measurement, restCorrection) {
                        DiagnosisSetup(
                            report, ::copyReport,
                            TestMeasurement(measurement.lines(), restCorrection, graph.app::setRestCorrection, testFailures(), graph.app::resetMeasurement),
                        )
                    },
                    credits = ::credits,
                    place = place,
                )
            }
        }
    }

    private fun voiceSetup(voice: VoiceState, asked: Int, bell: BellTestButton): VoiceSetup {
        val toFix = voice.invite
        val message = toFix?.message ?: if (voice == VoiceState.READY) "Voz em português: pronta." else "Voz em português: conferindo."
        return VoiceSetup(
            message = if (toFix != null && pinned) "$message $LET_GO_FIRST" else message,
            problem = voice.problem,
            action = toFix?.action?.takeIf { !pinned },
            asked = asked,
            bell = bell,
            onFix = { toFix?.let(::accept) },
        )
    }

    private val aboutPhone = AboutPhone(BuildConfig.VERSION_NAME, "${Build.MANUFACTURER} ${Build.MODEL}", Build.VERSION.RELEASE)

    /** Só coletado, e o sensor de luz só ligado, com a tela de diagnóstico à mostra. */
    private val report: @Composable () -> List<String> = { graph.app.diagnosis.collectAsState().value?.lines(aboutPhone).orEmpty() }

    private fun copyReport(text: String): Boolean =
        try {
            getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Relatório do Comunicador", text))
            true
        } catch (e: RuntimeException) { // o Android recusou: a tela pede uma foto
            false
        }

    private suspend fun credits() = withContext(Dispatchers.IO) {
        readCredits { name -> assets.open("$CREDITS_FOLDER/$name").bufferedReader().use { it.readText() } }
    }

    private fun act(action: UiAction) {
        val noCamera = graph.app.state.value.gaze == GazeAvailability.Unavailable(GazeUnavailableReason.NO_PERMISSION)
        if (action == UiAction.StartCalibration && noCamera) {
            accept(if (cameraBlocked) InviteKind.UNBLOCK_CAMERA else InviteKind.ALLOW_CAMERA)
        } else {
            graph.app.act(action)
        }
    }

    /** Os Ajustes, já em Voz e campainha. */
    private fun showVoice() {
        voiceAsked++
        act(UiAction.OpenPace)
    }

    private fun accept(kind: InviteKind) = when (kind) {
        InviteKind.ALLOW_CAMERA -> cameraRequest.launch(Manifest.permission.CAMERA)
        InviteKind.UNBLOCK_CAMERA -> openAppSettings()
        InviteKind.DOWNLOAD_VOICE, InviteKind.INSTALL_VOICE, InviteKind.CHECK_VOICE -> fixVoice(kind)
        InviteKind.CALIBRATE -> graph.app.act(UiAction.StartCalibration)
    }

    /**
     * A tela do Android que resolve a voz e, se o aparelho não a tem, a mais próxima. Fixado na tela, o Android pode barrá-la sem dizer nada:
     * a seção da voz, nos Ajustes, explica como soltar.
     */
    private fun fixVoice(kind: InviteKind) {
        pinned = isPinned()
        if (pinned) return showVoice()
        val best = when (kind) {
            InviteKind.DOWNLOAD_VOICE -> Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA).setPackage(GOOGLE_VOICE)
            InviteKind.INSTALL_VOICE -> Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$GOOGLE_VOICE"))
            else -> null
        }
        openFirst(listOfNotNull(best, Intent(VOICE_SETTINGS), Intent(Settings.ACTION_SETTINGS)))
    }

    private fun choose(open: () -> Unit) {
        if (choosing || !graph.app.copy.canStart()) return
        choosing = true
        try {
            open()
        } catch (e: RuntimeException) { // aparelho sem tela de arquivos, ou o Android recusou
            choosing = false
            graph.app.copy.noFilesScreen(isPinned())
        }
    }

    private fun onChosen(file: Uri?, use: (String) -> Unit) {
        choosing = false
        if (file != null) use(file.toString()) else graph.app.copy.notChosen(isPinned())
    }

    private fun openAppSettings() = openFirst(listOf(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))))

    /** A primeira tela que o aparelho tiver. Na mesma tarefa, sem `NEW_TASK`: o Voltar traz de volta ao app, e a vigia segue embaixo. */
    private fun openFirst(screens: List<Intent>) {
        for (screen in screens) {
            try {
                return startActivity(screen)
            } catch (e: ActivityNotFoundException) {
                // A próxima. Sem nenhuma, a faixa continua dizendo o que falta, e o toque segue.
            } catch (e: SecurityException) {
                // Existe, mas não abre para outros apps.
            }
        }
    }

    /** Para provar no aparelho que o app volta sozinho; só no APK de teste. */
    private fun testFailures(): List<Pair<String, () -> Unit>> = if (!BuildConfig.DEBUG) emptyList() else listOf(
        // Pelo Handler: fora de corrotina, ninguém contém.
        "Forçar erro" to { Handler(Looper.getMainLooper()).post { throw IllegalStateException() } },
        "Forçar queda" to { Process.sendSignal(Process.myPid(), SIGSEGV) },
    )

    private fun hasCamera() = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private companion object {
        /** O sinal da falha nativa. */
        const val SIGSEGV = 11
        const val PIN_READ_MILLIS = 500L

        /** Quanto o convite de calibrar espera a conferência da voz. */
        const val VOICE_WAIT_MILLIS = 10_000L

        /** Sem constante pública no Android. */
        const val VOICE_SETTINGS = "com.android.settings.TTS_SETTINGS"
        const val LET_GO_FIRST = "Solte o app antes: volte aos ajustes e abra App e celular."
    }
}
