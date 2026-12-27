package io.github.takeshinishikawa.comunicador.lab.f0

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.takeshinishikawa.comunicador.lab.recording.Incomplete
import io.github.takeshinishikawa.comunicador.lab.recording.LookRecording
import io.github.takeshinishikawa.comunicador.lab.recording.LookRecordingFormat
import io.github.takeshinishikawa.comunicador.lab.recording.RecordingStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

/** Como está o arquivo de uma execução gravada. */
internal sealed interface LookSaveState {
    data object Writing : LookSaveState
    data class Saved(val file: File) : LookSaveState
    data class Failed(val why: String) : LookSaveState
    data object Deleted : LookSaveState
}

internal class LookSave(val incomplete: Incomplete?) {
    var state by mutableStateOf<LookSaveState>(LookSaveState.Writing)
}

/**
 * Gravações do Teste do olhar em `files/gravacoes/` (TK-230): área privada, fora do backup; só saem quando a pessoa toca em
 * Compartilhar. Um por processo, para apagar valer também sobre o que ainda está sendo escrito ([RecordingStore]).
 */
internal object LookRecordings {
    private var store: RecordingStore? = null

    // Fora do escopo da tela: sair dela logo depois do fim não perde o arquivo.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Muda quando a lista muda. */
    var revision by mutableIntStateOf(0)
        private set

    @Synchronized
    private fun store(context: Context): RecordingStore =
        store ?: RecordingStore(File(context.applicationContext.filesDir, "gravacoes")).also { store = it }

    fun list(context: Context): List<File> = store(context).list()

    /** Escreve [recording] fora da thread principal. */
    fun save(context: Context, recording: LookRecording): LookSave {
        val s = store(context)
        val ticket = s.ticket()
        val name = "${LookRecordingFormat.FILE_PREFIX}${fileStamp()}.zip"
        val save = LookSave(recording.incomplete)
        scope.launch {
            save.state = runCatching { s.save(ticket, name) { LookRecordingFormat.write(recording, it) } }.fold(
                onSuccess = { if (it == null) LookSaveState.Deleted else LookSaveState.Saved(it) },
                onFailure = { LookSaveState.Failed(it.message ?: it.javaClass.simpleName) },
            )
            revision++
        }
        return save
    }

    /** `false` = o arquivo continua no celular. */
    fun delete(context: Context, file: File): Boolean = store(context).delete(file).also { revision++ }

    /** `false` = sobrou algo. */
    fun deleteAll(context: Context): Boolean = store(context).deleteAll().also { revision++ }
}

private fun size(file: File) = "${fmt(file.length() / 1_000_000f, 1)} MB"

private fun share(context: Context, file: File) = shareFile(context, file, file.name, "application/zip", "Compartilhar gravação")

private val WARNING = Color(0xFFFFD54F)
private val ERROR = Color(0xFFFF8A80)

/** O que gravar quer dizer, antes de escolher. */
@Composable
internal fun LookRecordingNotice() {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Label("Gravar é escolha sua", bold = true, color = WARNING)
        Label("Grava números, sem foto: 44 pontos dos olhos, íris e narinas, e a posição da cabeça.")
        Label("Só para o responsável pelo projeto testar em si mesmo. Não grave outra pessoa.", color = WARNING)
        Label("Fica só neste celular até você tocar em Compartilhar. Apagar remove do Lab, mas não o que já foi compartilhado. Desinstalar também apaga.")
    }
}

/** Gravações guardadas, com Compartilhar em cada uma e apagar todas. */
@Composable
internal fun LookRecordingList() {
    val context = LocalContext.current
    val revision = LookRecordings.revision
    val files = remember(revision) { LookRecordings.list(context) }
    var confirming by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    problem?.let { Label(it, color = ERROR) }
    Label(if (files.isEmpty()) "Nenhuma gravação guardada." else "Gravações guardadas", bold = files.isNotEmpty())
    for (f in files) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { Label("${f.name} (${size(f)})", size = 13) }
            OutlinedButton(onClick = { share(context, f) }) { Text("Compartilhar") }
        }
    }
    // Sempre à mão, mesmo sem nada na lista: uma gravação pode estar sendo escrita.
    if (!confirming) {
        OutlinedButton(onClick = { confirming = true }) { Text("Apagar gravações") }
    } else {
        Label("Apagar todas as gravações deste celular?")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                confirming = false
                problem = if (LookRecordings.deleteAll(context)) null else "Não consegui apagar tudo. Tente de novo."
            }) { Text("Apagar todas") }
            OutlinedButton(onClick = { confirming = false }) { Text("Não apagar") }
        }
    }
}

/** No resultado: o que foi feito da gravação desta execução; `null` = não gravou. */
@Composable
internal fun LookSaveStatus(save: LookSave?) {
    val context = LocalContext.current
    var problem by remember { mutableStateOf<String?>(null) }
    save?.incomplete?.let { Label("Gravação incompleta: ${it.text}.", size = 13, color = ERROR) }
    when (val state = save?.state) {
        null -> Mono("Nada foi gravado.")
        LookSaveState.Writing -> Label("Guardando a gravação…", size = 13)
        LookSaveState.Deleted -> Label("Gravação apagada.", size = 13)
        is LookSaveState.Failed -> Label("NÃO consegui guardar a gravação (${state.why}). Nada ficou no celular.", size = 13, color = ERROR)
        is LookSaveState.Saved -> {
            Label("Gravação guardada neste celular: ${state.file.name} (${size(state.file)})", size = 13)
            problem?.let { Label(it, size = 13, color = ERROR) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { share(context, state.file) }) { Text("Compartilhar") }
                OutlinedButton(onClick = {
                    if (LookRecordings.delete(context, state.file)) save?.state = LookSaveState.Deleted else problem = "Não consegui apagar. Tente de novo."
                }) { Text("Apagar esta gravação") }
            }
        }
    }
}
