package io.github.takeshinishikawa.comunicador.wiring

import io.github.takeshinishikawa.comunicador.core.port.PhraseRepository
import io.github.takeshinishikawa.comunicador.core.port.PhraseStorage
import io.github.takeshinishikawa.comunicador.core.port.SettingsRepository
import io.github.takeshinishikawa.comunicador.core.ui.PhraseCopySummary
import io.github.takeshinishikawa.comunicador.core.ui.PhraseCopyUi
import io.github.takeshinishikawa.comunicador.data.BackupReading
import io.github.takeshinishikawa.comunicador.data.PhraseBackup
import io.github.takeshinishikawa.comunicador.data.PhraseBackupCodec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.CoroutineContext

/** Os arquivos que quem cuida escolhe na tela do Android. [place] é o endereço que ela devolveu. Pode lançar e pode nunca responder. */
interface CopyFiles {
    /** No máximo [limit] bytes, contados ao ler, e não pelo tamanho que o arquivo diz ter. */
    suspend fun read(place: String, limit: Int): ByteArray

    /** Troca tudo o que houver lá. */
    suspend fun write(place: String, bytes: ByteArray)
}

/**
 * Salva as frases e os ajustes num arquivo e os traz de volta, sempre a pedido de quem cuida.
 *
 * - **Só depois de ler o disco:** antes, na memória estão as frases padrão, e a cópia seria falsa. Vale também quando o Android encerrou o app
 *   com a tela de arquivos aberta: a resposta chega a um app recém-aberto, e espera a leitura.
 * - **"Salvo" só depois de reler** o arquivo e achar os mesmos bytes.
 * - **Restaurar é em dois tempos:** ler e conferir tudo, que não muda nada, e [confirm].
 *
 * @param restore põe a cópia no app, na hora, e responde se o celular a guardou.
 * @param showPace leva à tela Ritmo, onde a resposta aparece, se não está nela.
 */
class PhraseCopy(
    private val files: CopyFiles,
    private val today: () -> String,
    private val phrases: PhraseRepository,
    private val settings: SettingsRepository,
    private val background: CoroutineContext,
    private val scope: CoroutineScope,
    private val showPace: () -> Unit,
    private val restore: (PhraseBackup) -> Deferred<Boolean>,
) {
    private val current = MutableStateFlow(PhraseCopyUi())
    val ui: StateFlow<PhraseCopyUi> = current.asStateFlow()

    /** O arquivo do resumo à mostra. */
    private var pending: PhraseBackup? = null

    val fileName: String get() = "frases-${today()}.comunicador"

    /** Antes de abrir a tela de arquivos; `false` = ainda não dá, e a tela diz por quê. */
    fun canStart(): Boolean {
        if (current.value.busy != null) return false
        when (phrases.storage.value) {
            PhraseStorage.READING -> fail("Ainda estou lendo as frases guardadas no celular. Espere um pouco e tente de novo.")
            PhraseStorage.UNREADABLE -> fail(NOT_READ)
            PhraseStorage.READY, PhraseStorage.UNSAVED -> return true
        }
        return false
    }

    /** A tela de arquivos não abriu. @param pinned o app está fixado, e pode ser por isso. */
    fun noFilesScreen(pinned: Boolean) =
        fail(if (pinned) "A tela de arquivos não abriu. Solte o app antes e tente de novo." else "Este celular não abriu a tela de arquivos. Nada mudou.")

    /** Quem cuida voltou sem escolher. Com o app [pinned], pode ser o Android que não deixou abrir. */
    fun notChosen(pinned: Boolean) =
        if (pinned) fail("Nenhum arquivo escolhido. Se a tela de arquivos não abriu, solte o app antes.") else show(PhraseCopyUi())

    fun saveTo(place: String) = work("Salvando…", NOT_SAVED) {
        if (!isDiskRead()) return@work failed("Não salvei. $NOT_READ $LEFTOVER")
        val backup = PhraseBackup(today(), phrases.tree.value, settings.settings.value)
        // O que o próprio app não conseguiria trazer de volta não serve de cópia.
        val bytes = withContext(background) { PhraseBackupCodec.encode(backup).takeIf { PhraseBackupCodec.read(it) is BackupReading.Copy } }
        val saved = bytes != null && limited {
            files.write(place, bytes)
            files.read(place, bytes.size + 1).contentEquals(bytes)
        } == true
        if (saved) PhraseCopyUi(message = "Salvo. Conferi o arquivo, e ele está inteiro.") else failed(NOT_SAVED)
    }

    fun openFrom(place: String) = work("Lendo o arquivo…", UNREADABLE) {
        val bytes = limited { files.read(place, PhraseBackupCodec.MAX_BYTES + 1) } ?: return@work failed(UNREADABLE)
        val backup = when (val reading = withContext(background) { PhraseBackupCodec.read(bytes) }) {
            is BackupReading.Copy -> reading.backup
            BackupReading.Newer -> return@work failed("Este arquivo é de uma versão mais nova do app. Atualize o app. Nada mudou.")
            BackupReading.Unreadable -> return@work failed(UNREADABLE)
        }
        if (!isDiskRead()) return@work failed(NOT_READ)
        val now = phrases.tree.value
        val same = backup.phrases == now
        if (same && backup.settings == settings.settings.value) {
            return@work PhraseCopyUi(message = "Este arquivo é igual ao que já está no app. Nada mudou.")
        }
        pending = backup
        val (inFile, today) = withContext(background) { PhraseBackupCodec.ownPhrases(backup.phrases) to PhraseBackupCodec.ownPhrases(now) }
        PhraseCopyUi(summary = PhraseCopySummary(backup.date, inFile, today, same, backup.settings))
    }

    /** Troca tudo pelo que o resumo mostrou. Um segundo toque não acha mais o que restaurar. */
    fun confirm() {
        val backup = pending ?: return
        pending = null
        val stored = restore(backup)
        work("Restaurando…", NOT_STORED) {
            if (withTimeoutOrNull(STORE_LIMIT_MILLIS) { stored.await() } == true) {
                PhraseCopyUi(message = "Pronto. As frases e os ajustes do arquivo estão no app.")
            } else {
                failed(NOT_STORED)
            }
        }
    }

    /** Esquece o resumo e a última mensagem: desistiu, ou foi cuidar de outra coisa. */
    fun dismiss() {
        if (current.value.busy == null) show(PhraseCopyUi())
    }

    /** Faz um pedido de cada vez e mostra o que [block] responder; o que escapar dele é [otherwise], nunca espera sem fim. */
    private fun work(busy: String, otherwise: String, block: suspend () -> PhraseCopyUi) {
        if (current.value.busy != null) return
        show(PhraseCopyUi(busy = busy))
        scope.launch {
            var done = failed(otherwise)
            try {
                showPace()
                done = block()
            } finally {
                if (done.summary == null) pending = null
                current.value = done
            }
        }
    }

    private suspend fun isDiskRead(): Boolean = withTimeoutOrNull(DISK_LIMIT_MILLIS) {
        phrases.storage.first { it != PhraseStorage.READING }.canEdit && settings.awaitLoaded()
    } == true

    /**
     * `null` se [block] lançou ou não respondeu a tempo. Ele roda à parte: quem serve o arquivo é outro app, que pode travar numa chamada que
     * não se cancela, e aí o que se abandona é ela, não a tela.
     */
    private suspend fun <T> limited(block: suspend () -> T): T? {
        val job = scope.async { block() }
        return try {
            withTimeoutOrNull(FILE_LIMIT_MILLIS) { job.await() }
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            null
        } finally {
            job.cancel()
        }
    }

    private fun show(ui: PhraseCopyUi) {
        pending = null
        current.value = ui
    }

    private fun fail(message: String) = show(failed(message))
    private fun failed(message: String) = PhraseCopyUi(message = message, failed = true)

    internal companion object {
        /** O disco das frases tenta de novo por até 44 s; aqui, quem cuida está esperando. */
        const val DISK_LIMIT_MILLIS = 20_000L
        const val FILE_LIMIT_MILLIS = 20_000L
        const val STORE_LIMIT_MILLIS = 15_000L

        const val NOT_READ = "Não consegui ler o que está guardado no celular. Nada mudou no app. Feche o app, abra de novo e tente outra vez."
        const val LEFTOVER = "Se o arquivo apareceu no celular, ele não serve: apague."
        const val NOT_SAVED = "Não salvei. $LEFTOVER Veja se falta espaço e tente de novo."
        const val UNREADABLE = "Não consegui ler o arquivo. Nada mudou."
        const val NOT_STORED = "As frases e os ajustes do arquivo estão no app, mas o celular não conseguiu guardar: valem só até fechar o app. Veja se falta espaço no celular."
    }
}
