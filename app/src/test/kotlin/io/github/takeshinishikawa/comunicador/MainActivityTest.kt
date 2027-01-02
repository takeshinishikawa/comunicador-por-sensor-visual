package io.github.takeshinishikawa.comunicador

import android.Manifest
import android.app.Activity
import android.app.ActivityManager
import android.content.ClipboardManager
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.Cursor
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.Process
import android.view.ViewGroup
import android.view.WindowManager
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.lifecycle.Lifecycle
import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.AccessMode
import io.github.takeshinishikawa.comunicador.core.model.GazeAvailability
import io.github.takeshinishikawa.comunicador.core.model.GazeUnavailableReason
import io.github.takeshinishikawa.comunicador.core.model.YesNoMapping
import io.github.takeshinishikawa.comunicador.core.port.PhraseStorage
import io.github.takeshinishikawa.comunicador.core.ui.AppScreen
import io.github.takeshinishikawa.comunicador.core.ui.PhraseCopyUi
import io.github.takeshinishikawa.comunicador.core.ui.UiAction
import io.github.takeshinishikawa.comunicador.data.StoredBellSession
import io.github.takeshinishikawa.comunicador.data.StoredDraftRepository
import io.github.takeshinishikawa.comunicador.data.StoredSettingsRepository
import io.github.takeshinishikawa.comunicador.data.openKeyValueStore
import io.github.takeshinishikawa.comunicador.safety.AndroidDevice
import io.github.takeshinishikawa.comunicador.safety.openFailureHistory
import io.github.takeshinishikawa.comunicador.wiring.InviteKind
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowActivity
import org.robolectric.shadows.ShadowProcess
import org.robolectric.util.ReflectionHelpers
import java.io.File
import java.time.Duration
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * A Activity e o [AppGraph] de verdade, com o manifesto mesclado, num Android simulado: sem voz, sem áudio e sem a biblioteca
 * nativa do MediaPipe. Ou seja, com tudo falhando, o app tem de abrir e servir por toque. O caminho do olhar está em
 * `AppControllerTest`. API 35: a 36 simulada pede JDK 21, e a CI usa o 17.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi")
class MainActivityTest {
    private val application = RuntimeEnvironment.getApplication() as ComunicadorApp
    private val state get() = application.graph.app.state.value

    /**
     * Estes testes abrem a [MainActivity] sozinha na tarefa. Começam como o processo que já refez a vigia, quando ela abre normal; a
     * reposição tem testes próprios, que soltam esta marca.
     */
    @BeforeTest
    fun guardAlreadyRestored() {
        application.guardRestored = true
    }

    /** O Android simulado começa com a mídia em zero, e a faixa de voz sem som estaria em todo teste. */
    @BeforeTest
    fun voiceHasSound() = application.getSystemService(AudioManager::class.java).setStreamVolume(AudioManager.STREAM_MUSIC, 1, 0)

    @BeforeTest
    fun enginesHaveAVoice() = FakeEngines.reset()

    /** O arquivo do DataStore é um por processo de teste: uma campainha deixada tocando voltaria no teste seguinte. */
    @AfterTest
    fun silence() {
        application.graph.app.act(UiAction.SilenceBell)
        repeat(20) {
            Thread.sleep(20)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
        }
    }

    /** Tempo simulado na thread principal e um pouco de tempo real para as outras. */
    private fun AndroidComposeUiTest<MainActivity>.passUntil(what: String, condition: () -> Boolean) {
        repeat(200) {
            if (condition()) return
            Thread.sleep(20)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
            waitForIdle()
        }
        val seen = onAllNodes(hasText("", substring = true)).fetchSemanticsNodes().map { it.config.getOrNull(SemanticsProperties.Text) }
        throw AssertionError("não aconteceu: $what; estado: gaze=${state.gaze} tela=${state.screen} campainha=${state.bell}; na tela: $seen")
    }

    /** Da primeira tela dos Ajustes a uma seção, pelo botão. */
    private fun AndroidComposeUiTest<MainActivity>.openPart(title: String) {
        onNodeWithText(title, substring = true).performScrollTo().performClick()
        settle()
    }

    private fun AndroidComposeUiTest<MainActivity>.backToSettings() {
        settle()
        onNodeWithText("Voltar aos ajustes").performClick()
        settle()
    }

    /** Passa o tempo em que a parte dos Ajustes que acabou de aparecer ainda não aceita toque. */
    private fun AndroidComposeUiTest<MainActivity>.settle() {
        waitForIdle()
        mainClock.advanceTimeBy(1_000)
        waitForIdle()
    }

    private fun AndroidComposeUiTest<MainActivity>.pressBack() {
        assertNotNull(activity).onBackPressedDispatcher.onBackPressed()
        settle()
    }

    @Test
    fun opensOnTheNoticeAndThenAsksForTheCameraInPlainWords() = runAndroidComposeUiTest<MainActivity> {
        onNodeWithText("Versão de teste.").assertIsDisplayed()
        onNodeWithText(BuildConfig.VERSION_NAME).assertIsDisplayed()
        onNodeWithText("Campainha").assertIsDisplayed()
        onNodeWithText("Entendi").performClick()
        onNodeWithText(InviteKind.ALLOW_CAMERA.message).assertIsDisplayed()
        onNodeWithText("Agora não, usar o toque").performClick()
        onNodeWithText("Dor").assertIsDisplayed()
        assertEquals(GazeAvailability.Unavailable(GazeUnavailableReason.NO_PERMISSION), state.gaze)
        val flags = assertNotNull(activity).window.attributes.flags
        assertTrue(flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0)
    }

    @Test
    fun touchGoesThroughEveryScreenWithTheBellAtHand() = runAndroidComposeUiTest<MainActivity> {
        onNodeWithText("Entendi").performClick()
        onNodeWithText("Agora não, usar o toque").performClick()
        fun readAlone() = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion), useUnmergedTree = true).fetchSemanticsNodes().size
        assertTrue(readAlone() > 0)
        fun ringAndSilence() {
            onNodeWithContentDescription("Tocar a campainha").performClick()
            passUntil("campainha tocando em ${state.screen}") { state.bell.isActive }
            passUntil("leitor de tela quieto com a campainha em ${state.screen}") { readAlone() == 0 }
            onNodeWithContentDescription("Silenciar a campainha").performClick()
            passUntil("campainha calada em ${state.screen}") { !state.bell.isActive }
        }
        ringAndSilence()
        onNodeWithText("Dor").performClick()
        assertEquals(listOf("Dor"), state.breadcrumb)
        onNodeWithText("Sim ou não").performClick()
        ringAndSilence()
        onNodeWithContentDescription("Direita: Pausa", substring = true).performClick()
        assertEquals(AppScreen.PAUSE, state.screen)
        ringAndSilence()
        onNodeWithContentDescription("Direita: Retomar", substring = true).performClick()
        onNodeWithText("Ajustes").performClick()
        ringAndSilence()
        for (part in listOf("Voz e campainha", "Direções, sim e não", "Cópia das frases e teclado", "App e celular")) {
            openPart(part)
            ringAndSilence()
            backToSettings()
        }
        openPart("App e celular")
        openPart("Diagnóstico do app")
        ringAndSilence()
        onNodeWithText("Zerar a medição").performScrollTo().assertIsDisplayed()
        onNodeWithText("Voltar às frases").performClick()
        onNodeWithText("Cabeça").assertIsDisplayed() // o nível aberto não se perdeu
        onNodeWithContentDescription("Baixo: Voltar", substring = true).performClick()
        // Sem voz neste Android simulado: o texto fica em destaque.
        onNodeWithText("Mudar posição").performClick()
        passUntil("texto em destaque") { state.highlightText == "Quero mudar de posição." }
    }

    /** Do toque à área de transferência de verdade: nada vai para lá antes, e o que vai é o que se lê na tela. */
    @Test
    fun theReportGoesToTheClipboardExactlyAsShown() = runAndroidComposeUiTest<MainActivity> {
        val clipboard = application.getSystemService(ClipboardManager::class.java)
        onNodeWithText("Entendi").performClick()
        onNodeWithText("Agora não, usar o toque").performClick()
        onNodeWithText("Mudar posição").performClick() // sem voz: a frase não sai
        passUntil("texto em destaque") { state.highlightText != null }
        onNodeWithText("Ajustes").performClick()
        openPart("App e celular")
        openPart("Diagnóstico do app")
        passUntil("relatório") { onAllNodesWithText("Copiar relatório").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(false, clipboard.hasPrimaryClip())
        onNodeWithText("Copiar relatório").performClick()
        onNodeWithText("Copiado. Cole numa mensagem para quem ajuda você.").assertIsDisplayed()
        val report = assertNotNull(clipboard.primaryClip).getItemAt(0).text.toString()
        assertTrue(report.startsWith("Comunicador ${BuildConfig.VERSION_NAME}\nCelular: "), report)
        assertTrue("Frases que não saíram em voz: 1" in report && "Olhar: sem permissão para a câmera" in report, report)
        assertTrue("posição." !in report && "Abertura do olho" !in report, report)
        report.lines().forEach { onNodeWithText(it).assertExists() }
    }

    /** A campainha de verdade até o teto de 1 min, sem ninguém silenciar. */
    @Test
    fun aCallNobodySilencedIsInTheReport() {
        val app = application.graph.app
        val settings = state.settings
        try {
            runAndroidComposeUiTest<MainActivity> {
                onNodeWithText("Entendi").performClick()
                onNodeWithText("Agora não, usar o toque").performClick()
                app.act(UiAction.UpdateSettings(settings.copy(bellCapMinutes = 1)))
                onNodeWithContentDescription("Tocar a campainha").performClick()
                passUntil("campainha tocando") { state.bell.isActive }
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(70))
                app.act(UiAction.RingBell) // ela espera em tempo real: o pedido a acorda, e o relógio simulado já passou do teto
                passUntil("campainha parada pelo teto") { !state.bell.isActive }
                onNodeWithText("Ajustes").performClick()
                openPart("App e celular")
                openPart("Diagnóstico do app")
                val line = "Campainha que parou sem ninguém silenciar: 1"
                passUntil("relatório") { onAllNodesWithText(line).fetchSemanticsNodes().isNotEmpty() }
                onNodeWithText("Campainha: 0 pelo olhar, 1 por toque").assertExists()
            }
        } finally {
            app.act(UiAction.UpdateSettings(settings)) // o disco é um por processo de teste
        }
    }

    /** A lista e os textos que vão no APK, dos Ajustes à licença inteira, com a campainha funcionando. */
    @Test
    fun theCreditsInsideTheAppOpenFromThePace() = runAndroidComposeUiTest<MainActivity> {
        onNodeWithText("Entendi").performClick()
        onNodeWithText("Agora não, usar o toque").performClick()
        onNodeWithText("Ajustes").performClick()
        openPart("App e celular")
        openPart("Créditos e licenças")
        passUntil("lista de créditos") { onAllNodesWithText("Okio").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("Protocol Buffers").performScrollTo().performClick()
        onNodeWithText("Neither the name of Google Inc.", substring = true).assertExists()
        onNodeWithContentDescription("Tocar a campainha").performClick()
        passUntil("campainha tocando") { state.bell.isActive }
        onNodeWithText("Voltar à lista").performClick()
        onNodeWithText("Eigen").performScrollTo().performClick()
        onNodeWithText("gitlab.com/libeigen/eigen", substring = true).assertIsDisplayed() // a MPL-2.0 manda dizer onde está o código
        onNodeWithText("Mozilla Public License Version 2.0", substring = true).assertExists()
        onNodeWithText("Voltar à lista").performClick()
        backToSettings()
        onNodeWithText("Editar frases").assertIsDisplayed()
    }

    /** O teclado e o dicionário de verdade, por toque. */
    @Test
    fun touchWritesAWordAndShowsItWithoutAVoice() = runAndroidComposeUiTest<MainActivity> {
        onNodeWithText("Entendi").performClick()
        onNodeWithText("Agora não, usar o toque").performClick()
        onNodeWithText("Escrever").performClick()
        assertEquals(AppScreen.KEYBOARD, state.screen)
        passUntil("dicionário") { state.regions.any { it.direction == Direction.RIGHT } }
        listOf("b", "a", "n", "h", "e").forEach { onNodeWithText(it).performClick() }
        onNodeWithContentDescription("Direita: banheiro").performClick()
        assertEquals("Banheiro", state.draft?.text)
        onNodeWithText("Falar").performClick()
        passUntil("texto em destaque") { state.highlightText == "Banheiro" }
        onNodeWithText("Frases").performClick()
        onNodeWithText("Dor").assertIsDisplayed()
    }

    /** O app que serve os arquivos da tela do Android, com um arquivo de verdade em disco. */
    class Files : ContentProvider() {
        override fun onCreate() = true
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            failure?.let { throw it }
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode))
        }

        override fun getType(uri: Uri): String? = null
        override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, order: String?): Cursor? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0

        companion object {
            val place: Uri = Uri.parse("content://arquivos.teste/copia")
            var file = File("")
            var failure: RuntimeException? = null
        }
    }

    private fun setUpFiles(content: String) {
        Robolectric.setupContentProvider(Files::class.java, "arquivos.teste")
        Files.failure = null
        Files.file = File.createTempFile("copia", null).apply { deleteOnExit(); writeText(content) }
    }

    /** Toca em [button] e devolve o pedido que o Android recebeu, com o código dele. */
    private fun AndroidComposeUiTest<MainActivity>.askFor(button: String): Pair<Intent, Int> {
        onNodeWithText(button).performScrollTo().performClick()
        val asked = assertNotNull(shadowOf(activity).nextStartedActivityForResult, "não pediu a tela de arquivos")
        return asked.intent to asked.requestCode
    }

    /** A resposta da tela de arquivos, à Activity que estiver lá agora. */
    private fun AndroidComposeUiTest<MainActivity>.answer(requestCode: Int, file: Uri? = Files.place) {
        runOnUiThread {
            val result = if (file == null) Activity.RESULT_CANCELED else Activity.RESULT_OK
            assertNotNull(activity).activityResultRegistry.dispatchResult(requestCode, result, file?.let { Intent().setData(it) })
        }
        waitForIdle()
    }

    private val copy get() = application.graph.app.copy.ui.value

    private fun AndroidComposeUiTest<MainActivity>.openPaceWithPhrases() {
        onNodeWithText("Entendi").performClick()
        onNodeWithText("Agora não, usar o toque").performClick()
        onNodeWithText("Ajustes").performClick()
        onNodeWithText("Editar frases").performClick()
        passUntil("frases lidas") { state.editor?.storage == PhraseStorage.READY }
        pressBack()
        openPart(COPY)
    }

    /** Do botão ao arquivo e de volta, com o disco, a sessão e o `ContentResolver` de verdade; a resposta chega a uma Activity refeita. */
    @Test
    fun theCopyGoesToTheChosenFileAndComesBackEvenIfTheScreenWasRemade() = runAndroidComposeUiTest<MainActivity> {
        setUpFiles("x".repeat(50_000)) // maior que a cópia: o fim antigo não pode sobrar
        openPaceWithPhrases()
        val (save, saveCode) = askFor("Salvar em arquivo")
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, save.action)
        assertTrue(save.getBooleanExtra(Intent.EXTRA_LOCAL_ONLY, false))
        assertTrue(Intent.CATEGORY_OPENABLE in save.categories)
        assertEquals("application/octet-stream", save.type)
        assertTrue(Regex("""frases-\d{4}-\d\d-\d\d\.comunicador""").matches(save.getStringExtra(Intent.EXTRA_TITLE).orEmpty()))
        assertNotNull(activity).recreate()
        answer(saveCode)
        passUntil("salvo") { copy.busy == null }
        onNodeWithText("Salvo. Conferi o arquivo, e ele está inteiro.").assertIsDisplayed()
        val saved = Files.file.readText()
        assertTrue(saved.startsWith("comunicador-frases;1;") && saved.endsWith("\nfim\n"), saved.take(40))

        Files.file.writeText(saved.replace("Preciso de troca.", "Preciso me trocar.").replace("yesNo=UP_YES", "yesNo=DOWN_YES"))
        val (open, openCode) = askFor("Restaurar de um arquivo")
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, open.action)
        assertEquals("*/*", open.type)
        assertTrue(Intent.CATEGORY_OPENABLE in open.categories)
        pressBack() // a resposta acha os Ajustes na primeira tela, e abre a seção dela sozinha
        onNodeWithText("Editar frases").assertIsDisplayed()
        assertNotNull(activity).recreate()
        answer(openCode)
        passUntil("resumo") { copy.summary != null }
        settle()
        assertEquals(YesNoMapping.UP_YES, state.settings.yesNo)
        onNodeWithText("Atenção: o lugar do Sim e do Não muda.", substring = true).performScrollTo().assertIsDisplayed()
        onNodeWithText("Restaurar agora").performScrollTo().performClick()
        passUntil("restaurado") { copy.busy == null }
        onNodeWithText("Pronto.", substring = true).assertIsDisplayed()
        assertEquals(YesNoMapping.DOWN_YES, state.settings.yesNo)
        // Já vista: refeita a tela, ela não puxa de volta quem foi para outra parte.
        pressBack()
        openPart("App e celular")
        assertNotNull(activity).recreate()
        waitForIdle()
        onNodeWithText("Fixar o app na tela").assertIsDisplayed()
        assertTrue(copy.message != null)
        onNodeWithText("Voltar às frases").performClick()
        onNodeWithText("Banheiro").performClick()
        onNodeWithText("Troca").performClick()
        passUntil("texto em destaque") { state.highlightText == "Preciso me trocar." }

        // O disco é um só por processo de teste: devolve o que havia.
        Files.file.writeText(saved)
        onNodeWithText("Ajustes").performClick()
        openPart(COPY)
        answer(askFor("Restaurar de um arquivo").second)
        passUntil("resumo") { copy.summary != null }
        onNodeWithText("Restaurar agora").performScrollTo().performClick()
        passUntil("restaurado") { copy.busy == null }
    }

    /** O outro app recusa, quem cuida desiste, e o aparelho não tem tela de arquivos: mensagem, nunca queda. */
    @Test
    fun aRefusedFileAndAMissingFilesScreenEndInAMessage() = runAndroidComposeUiTest<MainActivity> {
        setUpFiles("nada")
        openPaceWithPhrases()
        Files.failure = SecurityException()
        answer(askFor("Salvar em arquivo").second)
        passUntil("recusado") { copy.message != null }
        onNodeWithText("Não salvei.", substring = true).assertIsDisplayed()
        answer(askFor("Restaurar de um arquivo").second)
        passUntil("recusado") { copy.message == "Não consegui ler o arquivo. Nada mudou." }
        answer(askFor("Restaurar de um arquivo").second, file = null)
        assertEquals(PhraseCopyUi(), copy)
        shadowOf(application).checkActivities(true) // daqui em diante, ninguém atende
        onNodeWithText("Salvar em arquivo").performScrollTo().performClick()
        onNodeWithText("Este celular não abriu a tela de arquivos.", substring = true).assertIsDisplayed()
        assertEquals("nada", Files.file.readText())
    }

    /** O editor, o disco e o botão Voltar do Android de verdade: criar, sair sem fechar o app e tocar na frase nova. */
    @Test
    fun theCaregiverCreatesAPhraseAndTheAndroidBackLeavesStepByStep() = runAndroidComposeUiTest<MainActivity> {
        onNodeWithText("Entendi").performClick()
        onNodeWithText("Agora não, usar o toque").performClick()
        onNodeWithText("Ajustes").performClick()
        onNodeWithText("Editar frases").performClick()
        passUntil("frases lidas") { state.editor?.storage == PhraseStorage.READY }
        onNodeWithContentDescription("Abrir Banheiro").performScrollTo().performClick()
        onNodeWithText("Nova frase").performClick()
        onNodeWithContentDescription("O que aparece na tela").performTextInput("Banho")
        onNodeWithContentDescription("O que a voz fala").performScrollTo().performTextInput("Quero tomar banho.")
        onNodeWithText("Salvar").performScrollTo().performClick()
        assertEquals("Banho", state.editor?.saved)
        onNodeWithText("Nova frase").performClick()
        val seen = List(3) {
            pressBack()
            state.editor?.title ?: state.screen.name
        }
        assertEquals(listOf("Banheiro", "", "PACE"), seen)
        assertEquals(false, assertNotNull(activity).isFinishing)
        onNodeWithText("Voltar às frases").performClick()
        onNodeWithText("Banheiro").performClick()
        onNodeWithText("Banho").performClick()
        passUntil("texto em destaque") { state.highlightText == "Quero tomar banho." }
    }

    /** Nos Ajustes, um nível por vez, e quem cuida não tira o comunicador da tela da pessoa; o aviso aberto por cima fecha antes. */
    @Test
    fun theAndroidBackClimbsOutOfTheSettingsOneLevelAtATime() = runAndroidComposeUiTest<MainActivity> {
        onNodeWithText("Entendi").performClick()
        onNodeWithText("Agora não, usar o toque").performClick()
        onNodeWithText("Ajustes").performClick()
        openPart("App e celular")
        openPart("Diagnóstico do app")
        onNodeWithText("Versão de teste").performClick()
        onNodeWithText("Versão de teste.").assertIsDisplayed()
        pressBack()
        onNodeWithText("Voltar aos ajustes").assertIsDisplayed() // o diagnóstico continua atrás do aviso
        pressBack()
        onNodeWithText("Editar frases").assertIsDisplayed()
        openPart("Direções, sim e não")
        pressBack()
        onNodeWithText("Editar frases").assertIsDisplayed()
        assertEquals(AppScreen.PACE, state.screen)
        pressBack()
        assertEquals(AppScreen.PHRASES, state.screen)
        onNodeWithText("Dor").assertIsDisplayed()
        pressBack() // daqui, como sempre, o app vai para trás
        assertEquals(AppScreen.PHRASES, state.screen)
        assertEquals(false, assertNotNull(activity).isFinishing)
    }

    /** Mudado dentro de uma seção, vale na hora e está no disco: um segundo [AppGraph] é o app reaberto. */
    @Test
    fun aSettingChangedInsideASectionIsKeptWhenTheAppReopens() {
        val app = application.graph.app
        val before = state.settings
        try {
            runAndroidComposeUiTest<MainActivity> {
                onNodeWithText("Entendi").performClick()
                onNodeWithText("Agora não, usar o toque").performClick()
                onNodeWithText("Ajustes").performClick()
                openPart("Direções, sim e não")
                onNodeWithText("Nos lados").performScrollTo().performClick()
                onNodeWithText("Nos lados (escolhido)").assertIsDisplayed()
                backToSettings()
                openPart("Voz e campainha")
                onNodeWithContentDescription("Voz mais devagar").performScrollTo().performClick()
                val changed = before.copy(yesNo = YesNoMapping.LEFT_YES, speechRate = 0.9f)
                assertEquals(changed, state.settings)
                // O app lê o disco uma vez só, ao abrir: reabrir antes de a gravação chegar traria os de antes.
                passUntil("ajustes no disco") {
                    runBlocking { StoredSettingsRepository(openKeyValueStore(application), this).run { awaitLoaded(); settings.value } } == changed
                }
                val reopened = AppGraph(application).app
                reopened.onVisible(true)
                try {
                    passUntil("ajustes lidos do disco") { reopened.state.value.settings == changed }
                } finally {
                    reopened.onVisible(false)
                }
            }
        } finally {
            app.act(UiAction.UpdateSettings(before)) // o disco é um por processo de teste
        }
    }

    /** Encerrar faria a vigia, que está embaixo, abrir outra tela: fora do editor e dos Ajustes o Voltar só manda o app para trás. */
    @Test
    fun theAndroidBackNeverClosesTheApp() = runAndroidComposeUiTest<MainActivity> {
        val screen = assertNotNull(activity)
        for (step in listOf(null, UiAction.Pause, UiAction.OpenQuickPanel)) {
            step?.let(application.graph.app::act)
            waitForIdle()
            val before = state.screen
            screen.onBackPressedDispatcher.onBackPressed()
            waitForIdle()
            assertEquals(false, screen.isFinishing)
            assertEquals(before, state.screen)
        }
    }

    /** À vista, encerra calado e quem reabre é a vigia; em segundo plano, o tratador do sistema, como antes. */
    @Test
    fun anUnhandledExceptionEndsTheProcessQuietlyOnlyInFront() {
        val before = Thread.getDefaultUncaughtExceptionHandler()
        var system = 0
        Thread.setDefaultUncaughtExceptionHandler { _, _ -> system++ }
        try {
            ShadowProcess.clearKilledProcesses()
            val screen = Robolectric.buildActivity(MainActivity::class.java).create().start()
            fun crash() = assertNotNull(Thread.getDefaultUncaughtExceptionHandler()).uncaughtException(Thread.currentThread(), RuntimeException())
            screen.stop()
            crash()
            assertEquals(1 to false, system to ShadowProcess.wasKilled(Process.myPid()))
            screen.start()
            crash()
            assertEquals(1 to true, system to ShadowProcess.wasKilled(Process.myPid()))
            screen.stop()
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(before)
            ShadowProcess.clearKilledProcesses()
        }
    }

    /**
     * O app que morreu com a campainha tocando, com o disco, a campainha, a marca e a montagem de verdade: um segundo [AppGraph] é o
     * processo novo. Ele toca de novo, com o mesmo começo, e traz o texto de volta.
     */
    @Test
    fun aNewProcessRingsAgainAndBringsTheTextBack() = runAndroidComposeUiTest<MainActivity> {
        val first = application.graph.app
        first.act(UiAction.OpenKeyboard)
        "dor".forEach { first.act(UiAction.SelectItem("tecla:$it")) }
        first.act(UiAction.RingBell)
        passUntil("campainha tocando") { state.bell.isActive }
        val disk = openKeyValueStore(application)
        passUntil("tudo no disco") {
            runBlocking { StoredBellSession(disk).load() != null && StoredDraftRepository(disk, System::currentTimeMillis).load() == "dor" }
        }
        val startedAt = state.bell.startedAtEpochMillis

        val second = AppGraph(application).app
        second.onVisible(true)
        try {
            passUntil("campainha retomada") { second.state.value.bell.isActive }
            assertEquals(startedAt, second.state.value.bell.startedAtEpochMillis)
            second.act(UiAction.OpenKeyboard)
            passUntil("texto de volta") { second.state.value.draft?.text == "Dor" }
        } finally {
            second.act(UiAction.SilenceBell)
            "dor".forEach { _ -> second.act(UiAction.SelectItem("@apagar")) }
            passUntil("calada") { !second.state.value.bell.isActive }
            second.onVisible(false)
        }
    }

    /**
     * A queda levou a vigia junto, e o Android trouxe só a principal: ela põe a vigia embaixo sem desenhar nem mexer na marca das
     * falhas, e a tela seguinte conta a queda uma vez só.
     */
    @Test
    fun aloneInTheTaskItPutsTheGuardBackBeforeAnythingElse() {
        application.guardRestored = false
        openFailureHistory(application).onScreen(false)
        repeat(2) { openFailureHistory(application) } // a próxima abertura é a 2ª falha; contada duas vezes, seria modo seguro
        val mark = File(application.noBackupFilesDir, "falhas")
        val before = mark.readText()

        val alone = Robolectric.buildActivity(MainActivity::class.java).create(Bundle())
        val intent = assertNotNull(shadowOf(alone.get()).nextStartedActivity)
        assertEquals(GuardActivity::class.java.name, intent.component?.className)
        val newTask = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        assertEquals(newTask, intent.flags and newTask)
        assertEquals(true, alone.get().isFinishing)
        assertEquals(before, mark.readText())

        val guard = Robolectric.buildActivity(GuardActivity::class.java, intent).create().start().resume()
        assertEquals(MainActivity::class.java.name, shadowOf(guard.get()).nextStartedActivity?.component?.className)
        val back = Robolectric.buildActivity(MainActivity::class.java).create().start()
        alone.destroy()
        assertEquals(false, back.get().isFinishing, "ainda sozinha: não refaz outra vez, para não virar ciclo")
        assertEquals(null, shadowOf(back.get()).nextStartedActivity)
        assertEquals(GazeAvailability.Unavailable(GazeUnavailableReason.NO_PERMISSION), state.gaze, "à frente, e fora do modo seguro")
        assertEquals(2, mark.readText().split(',').size, "as duas falhas, uma vez cada")
        back.stop()
    }

    /** Fixado, o Android recusa `CLEAR_TASK` e encerrar a única tela: a vigia entra na mesma tarefa, e só então esta se encerra. */
    @Test
    fun aloneAndPinnedItPutsTheGuardInTheSameTask() {
        application.guardRestored = false
        val alone = Robolectric.buildActivity(MainActivity::class.java)
        shadowOf(alone.get().activityManager).setLockTaskModeState(ActivityManager.LOCK_TASK_MODE_PINNED)
        alone.create(Bundle())
        val intent = assertNotNull(shadowOf(alone.get()).nextStartedActivity)
        assertEquals(GuardActivity::class.java.name, intent.component?.className)
        assertEquals(0, intent.flags and (Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        assertEquals(true, alone.get().isFinishing)
    }

    /** No Android 8 encerrar-se deixaria a tela em branco, e no 9 e no 10 não há prova: antes do 11, desenha sem vigia. */
    @Test
    fun aloneAndPinnedOnAnOldAndroidItStaysAndDraws() {
        application.guardRestored = false
        val sdk = Build.VERSION.SDK_INT
        val alone = Robolectric.buildActivity(MainActivity::class.java)
        shadowOf(alone.get().activityManager).setLockTaskModeState(ActivityManager.LOCK_TASK_MODE_PINNED)
        try {
            ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", Build.VERSION_CODES.Q)
            alone.create(Bundle())
        } finally {
            ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", sdk)
        }
        assertEquals(null, shadowOf(alone.get()).nextStartedActivity)
        assertEquals(false, alone.get().isFinishing)
        assertEquals(1, alone.get().findViewById<ViewGroup>(android.R.id.content).childCount)
    }

    /** No Android simulado cada contexto tem o seu: vale o da tela. */
    private val Activity.activityManager get() = getSystemService(ActivityManager::class.java)

    /** Só o toque fixa e solta; o que muda por fora do app (o gesto do Android) aparece sozinho. */
    @Test
    fun theCaregiverPinsTheAppAndLetsItGoFromPace() = runAndroidComposeUiTest<MainActivity> {
        onNodeWithText("Entendi").performClick()
        onNodeWithText("Agora não, usar o toque").performClick()
        onNodeWithText("Ajustes").performClick()
        openPart("App e celular")
        val system = assertNotNull(activity).activityManager
        fun isPinned() = system.lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE
        assertEquals(false, isPinned())
        onNodeWithText("Fixar o app na tela").performScrollTo().performClick()
        assertEquals(true, isPinned())
        onNodeWithText("O app está fixado.").performScrollTo().assertIsDisplayed()
        shadowOf(system).setLockTaskModeState(ActivityManager.LOCK_TASK_MODE_NONE)
        mainClock.advanceTimeBy(1_000)
        onNodeWithText("Fixar o app na tela").performScrollTo().assertIsDisplayed()
        shadowOf(system).setLockTaskModeState(ActivityManager.LOCK_TASK_MODE_PINNED)
        mainClock.advanceTimeBy(1_000)
        onNodeWithText("Soltar o app").performScrollTo().performClick()
        assertEquals(false, isPinned())
        onNodeWithText("Fixar o app na tela").performScrollTo().assertIsDisplayed()
    }

    /** O Android que recusa fixar. */
    @Implements(Activity::class)
    class RefusesToPin : ShadowActivity() {
        @Implementation
        override fun startLockTask(): Unit = throw IllegalStateException()
    }

    @Test
    @Config(shadows = [RefusesToPin::class])
    fun anAndroidThatRefusesToPinTakesNothingDown() = runAndroidComposeUiTest<MainActivity> {
        onNodeWithText("Entendi").performClick()
        onNodeWithText("Agora não, usar o toque").performClick()
        onNodeWithText("Ajustes").performClick()
        openPart("App e celular")
        onNodeWithText("Fixar o app na tela").performScrollTo().performClick()
        onNodeWithText("Fixar o app na tela").assertIsDisplayed()
        onNodeWithText("Voltar às frases").performClick()
        onNodeWithText("Dor").assertIsDisplayed()
    }

    /** O mesmo com o processo ainda vivo e a campainha tocando: as peças seguem as mesmas, e ela não para. */
    @Test
    fun puttingTheGuardBackDoesNotStopARingingBell() {
        val graph = application.graph
        val first = Robolectric.buildActivity(MainActivity::class.java).create().start()
        graph.app.act(UiAction.RingBell)
        fun settle() = repeat(20) {
            Thread.sleep(20)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
        }
        settle()
        assertEquals(true, state.bell.isActive)
        val startedAt = state.bell.startedAtEpochMillis
        first.stop()

        application.guardRestored = false
        val alone = Robolectric.buildActivity(MainActivity::class.java).create(Bundle())
        assertEquals(true, alone.get().isFinishing)
        val back = Robolectric.buildActivity(MainActivity::class.java).create().start()
        alone.destroy()
        settle()
        assertSame(graph, application.graph)
        assertEquals(true to startedAt, state.bell.isActive to state.bell.startedAtEpochMillis)
        assertEquals(GazeAvailability.Unavailable(GazeUnavailableReason.NO_PERMISSION), state.gaze)
        back.stop()
    }

    /** A chamada de horas atrás já passou do teto: abrir o app não assusta ninguém. */
    @Test
    fun aCallPastItsCapDoesNotRingAgain() {
        val session = StoredBellSession(openKeyValueStore(application))
        runBlocking { session.save(System.currentTimeMillis() - 3 * 3_600_000L) }
        runAndroidComposeUiTest<MainActivity> {
            var rang = false
            passUntil("chamada velha apagada") {
                rang = rang || state.bell.isActive
                runBlocking { session.load() } == null
            }
            assertEquals(false, rang)
        }
    }

    /** O arquivo das falhas de verdade: quem sai da tela não conta; três quedas à vista abrem sem a câmera, e a faixa a religa. */
    @Test
    @Config(shadows = [FakeEngines::class]) // com voz: a faixa de quem não a tem viria antes
    fun threeFallsInFrontOpenInSafeModeAndTheStripLeavesIt() {
        AndroidDevice(application).raiseMutedVolumes() // mudo de fábrica neste Android simulado, e o aviso disso toma a faixa
        openFailureHistory(application).onScreen(false)
        repeat(3) { openFailureHistory(application) } // três processos que morreram com a marca; a próxima abertura é a 3ª falha
        runAndroidComposeUiTest<MainActivity> {
            assertEquals(GazeAvailability.Unavailable(GazeUnavailableReason.SAFE_MODE), state.gaze)
            onNodeWithText("Entendi").performClick()
            val strip = "Olhar desligado: o app falhou várias vezes"
            passUntil("faixa do modo seguro") { onAllNodesWithText(strip, substring = true).fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText(strip, substring = true).performClick()
            assertEquals(GazeAvailability.Unavailable(GazeUnavailableReason.NO_PERMISSION), state.gaze)
            onNodeWithText("Ajustes").performClick()
            openPart("App e celular")
            openPart("Diagnóstico do app")
            passUntil("relatório") { onAllNodesWithText("Copiar relatório").fetchSemanticsNodes().isNotEmpty() } // ao chegar, ele empurra o que está embaixo
            onNodeWithText("Forçar erro").performScrollTo().assertIsDisplayed()
            onNodeWithText("Forçar queda").performScrollTo().assertIsDisplayed()
        }
        assertEquals(false, openFailureHistory(application).reopened, "fechar a tela apaga a marca")
    }

    @Test
    fun aLandmarkerThatCannotLoadBecomesAStateAndTheAppStays() {
        shadowOf(application).grantPermissions(Manifest.permission.CAMERA)
        runAndroidComposeUiTest<MainActivity> {
            onNodeWithText("Entendi").performClick()
            passUntil("câmera com erro") { state.gaze == GazeAvailability.Unavailable(GazeUnavailableReason.CAMERA_ERROR) }
            onNodeWithText("Mudar posição").performClick()
            passUntil("texto em destaque") { state.highlightText != null }
            onNodeWithContentDescription("Tocar a campainha").performClick()
            passUntil("campainha") { state.bell.isActive }
        }
    }

    /** No Android 11 ou anterior o `onStop` da antiga pode chegar depois do `onStart` da nova. */
    @Test
    fun theOldActivityStoppingLateDoesNotTurnTheAppOff() {
        val old = Robolectric.buildActivity(MainActivity::class.java).create().start()
        val new = Robolectric.buildActivity(MainActivity::class.java).create().start()
        old.stop()
        // Sem o app à frente o estado seria "começando", e não a falta de permissão.
        assertEquals(GazeAvailability.Unavailable(GazeUnavailableReason.NO_PERMISSION), state.gaze)
        new.stop()
        assertEquals<GazeAvailability>(GazeAvailability.Starting, state.gaze)
    }

    @Test
    fun recreatingTheActivityKeepsTheGraphAndWhatWasOpen() = runAndroidComposeUiTest<MainActivity> {
        onNodeWithText("Entendi").performClick()
        onNodeWithText("Agora não, usar o toque").performClick()
        onNodeWithText("Dor").performClick()
        val graph = application.graph
        assertNotNull(activity).recreate()
        waitForIdle()
        assertSame(graph, application.graph)
        assertEquals(listOf("Dor"), state.breadcrumb)
        assertTrue(assertNotNull(activity).lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }

    /** Do volume do Android simulado até a faixa, e do toque nela de volta ao volume. */
    @Test
    @Config(shadows = [FakeEngines::class]) // com voz: a faixa de quem não a tem viria antes
    fun aMutedAlarmIsShownAndATouchTurnsTheBellSoundOn() {
        val audio = application.getSystemService(AudioManager::class.java)
        audio.setStreamVolume(AudioManager.STREAM_ALARM, 0, 0)
        runAndroidComposeUiTest<MainActivity> {
            val alerts = application.graph.app.alerts
            passUntil("aviso de campainha sem som") { alerts.shown.value != null }
            onNodeWithText("Campainha sem som", substring = true).assertIsDisplayed().performClick()
            passUntil("aviso fora da tela") { alerts.shown.value == null }
            assertTrue(audio.getStreamVolume(AudioManager.STREAM_ALARM) > 0)
            assertEquals(1, audio.getStreamVolume(AudioManager.STREAM_MUSIC))
        }
    }

    /** As frases saem pelo canal de mídia: em zero, a pessoa fala e ninguém ouve. O toque não mexe no alarme, que tem som. */
    @Test
    @Config(shadows = [FakeEngines::class]) // com voz: a faixa de quem não a tem viria antes
    fun aMutedVoiceIsShownAndATouchTurnsItOnWithoutTouchingTheAlarm() {
        val audio = application.getSystemService(AudioManager::class.java)
        audio.setStreamVolume(AudioManager.STREAM_ALARM, 1, 0)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)
        runAndroidComposeUiTest<MainActivity> {
            val alerts = application.graph.app.alerts
            passUntil("aviso de voz sem som") { alerts.shown.value != null }
            onNodeWithText("Voz sem som", substring = true).assertIsDisplayed().performClick()
            passUntil("aviso fora da tela") { alerts.shown.value == null }
            assertTrue(audio.getStreamVolume(AudioManager.STREAM_MUSIC) > 0)
            assertEquals(1, audio.getStreamVolume(AudioManager.STREAM_ALARM))
        }
    }

    /** Da abertura ao som e ao volume, com a campainha de verdade: o convite na faixa, sem chamar ninguém; depois, mais alto. */
    @Test
    @Config(shadows = [FakeEngines::class]) // com voz: a faixa de quem não a tem viria antes
    fun theStripTestsTheRealBellAndThenRaisesItsVolume() {
        AndroidDevice(application).raiseMutedVolumes()
        val app = application.graph.app
        val audio = application.getSystemService(AudioManager::class.java)
        audio.setStreamVolume(AudioManager.STREAM_ALARM, 1, 0)
        app.act(UiAction.UpdateSettings(state.settings.copy(accessMode = AccessMode.TOUCH_ONLY)))
        try {
            runAndroidComposeUiTest<MainActivity> {
                fun isShown(text: String) = onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
                passUntil("convite") { isShown("Toque aqui para testar a campainha.") }
                onNodeWithText("Toque aqui para testar a campainha.", substring = true).performClick()
                passUntil("teste no ar") { isShown("Testando a campainha") }
                passUntil("fim do teste") {
                    assertEquals(false, state.bell.isActive)
                    isShown("Não ouviu?")
                }
                assertEquals(1, audio.getStreamVolume(AudioManager.STREAM_ALARM), "o primeiro teste é no volume de sempre")
                onNodeWithText("Não ouviu?", substring = true).performClick()
                passUntil("volume mais alto") { audio.getStreamVolume(AudioManager.STREAM_ALARM) > 1 }
                onNodeWithText("Ajustes").performClick()
                openPart("Voz e campainha")
                onNodeWithText("Testando a campainha…").assertIsDisplayed()
                passUntil("fim do outro teste") { !isShown("Testando") }
            }
        } finally {
            app.act(UiAction.UpdateSettings(state.settings.copy(accessMode = AccessMode.GAZE))) // o disco é um por processo de teste
        }
    }

    /** O interruptor do teste sobrevive a um giro e volta ao padrão numa abertura nova, mesmo com o processo ainda vivo. */
    @Test
    fun theRestCorrectionComesBackOnAFreshOpeningOnly() {
        val app = application.graph.app
        runAndroidComposeUiTest<MainActivity> {
            onNodeWithText("Entendi").performClick()
            onNodeWithText("Agora não, usar o toque").performClick()
            onNodeWithText("Ajustes").performClick()
            openPart("App e celular")
            openPart("Diagnóstico do app")
            passUntil("relatório") { onAllNodesWithText("Copiar relatório").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("Correção do descanso: ligada").performScrollTo().performClick()
            onNodeWithText("Correção do descanso: ligada (escolhido)").assertIsDisplayed()
            assertNotNull(activity).recreate()
            waitForIdle()
            assertEquals(true, app.restCorrection.value)
        }
        Robolectric.buildActivity(MainActivity::class.java).create()
        assertEquals(false, app.restCorrection.value)
    }
}

private const val COPY = "Cópia das frases e teclado"
