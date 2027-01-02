package io.github.takeshinishikawa.comunicador.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.ui.PhraseCopySummary
import io.github.takeshinishikawa.comunicador.core.ui.PhraseCopyUi
import io.github.takeshinishikawa.comunicador.ui.designsystem.BarButton
import io.github.takeshinishikawa.comunicador.ui.designsystem.Tone
import io.github.takeshinishikawa.comunicador.ui.designsystem.readAloud

/** A cópia das frases em arquivo: o que mostrar e o que cada botão pede. Quem abre a tela de arquivos é `:app`. */
class PhraseFile(
    val ui: PhraseCopyUi,
    val onSave: () -> Unit,
    val onRestore: () -> Unit,
    val onConfirm: () -> Unit,
    val onCancel: () -> Unit,
)

@Composable
internal fun PhraseFileSection(file: PhraseFile, settings: AppSettings, button: Modifier) {
    val ui = file.ui
    val place = remember { BringIntoViewRequester() }
    // Com letra grande, quem tocou no botão já rolou: a resposta não pode ficar escondida mais em cima.
    LaunchedEffect(ui) {
        if (ui == PhraseCopyUi()) return@LaunchedEffect
        place.bringIntoView()
        place.bringIntoView(Rect(0f, 0f, 1f, 1f)) // maior que a tela, começa pelo começo: é lá que estão os destaques
    }
    Column(Modifier.fillMaxWidth().bringIntoViewRequester(place), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Title("Cópia das frases")
        val busy = ui.busy
        val summary = ui.summary
        ui.message?.let { Line(it, if (ui.failed) Tone.WARNING else Tone.YES) }
        when {
            busy != null -> Line(busy)
            summary != null -> Summary(summary, settings, file, button)
            else -> {
                Line("O arquivo guarda as frases e os ajustes desta pessoa, sem senha. Quem abrir o arquivo pode ler. A calibração e as palavras do teclado não vão nele.")
                SideBySide(listOf("Salvar em arquivo" to file.onSave, "Restaurar de um arquivo" to file.onRestore)) { (label, ask), half -> BarButton(label, ask, half) }
            }
        }
    }
}

@Composable
private fun Summary(summary: PhraseCopySummary, settings: AppSettings, file: PhraseFile, button: Modifier) {
    Line("Cópia de ${summary.date.split('-').reversed().joinToString("/")}. Nada mudou ainda.")
    val warning = restoreWarning(settings, summary.settings)
    listOfNotNull(warning, restoreVerticalWarning(settings, summary.settings)).forEach { Line(it, Tone.WARNING) }
    if (summary.samePhrases) {
        Line("As frases são as mesmas de hoje.")
    } else {
        Line("Frases criadas, mudadas, ocultas ou em outro lugar: ${summary.inFile} no arquivo, ${summary.today} hoje no app.")
        Line("Restaurar troca todas as frases de hoje pelas do arquivo. Não junta.")
    }
    val changes = restoreChanges(settings, summary.settings)
    if (warning == null && changes.isEmpty()) Line("Os ajustes são os mesmos de hoje.")
    if (changes.isNotEmpty()) Line("Ajustes que mudam:")
    changes.forEach { Line(it) }
    BarButton("Restaurar agora", file.onConfirm, button, Tone.REGION)
    BarButton("Não restaurar", file.onCancel, button)
}

/** Os ajustes de [file] com as direções do olhar que vão valer: um modo sem botão nos Ajustes não vem do arquivo. */
private fun inUse(now: AppSettings, file: AppSettings): AppSettings =
    if (file.directionMode in AppSettings.OFFERED_MODES) file else file.copy(directionMode = now.directionMode)

/** O que muda o que a pessoa consegue dizer: em destaque, antes de tudo. */
internal fun restoreWarning(now: AppSettings, file: AppSettings): String? {
    val then = inUse(now, file).panelYesNo
    return "Atenção: o lugar do Sim e do Não muda. Hoje é ${yesNoLabel(now.panelYesNo)} Com o arquivo fica ${yesNoLabel(then)} Mostre à pessoa."
        .takeIf { now.panelYesNo != then }
}

/** O arquivo liga o modo só vertical: o mesmo aviso de quem o liga nos Ajustes. */
internal fun restoreVerticalWarning(now: AppSettings, file: AppSettings): String? =
    "Atenção: com o arquivo, o olhar fica só com cima e baixo. $VERTICAL_WARNING $VERTICAL_NO_KEYBOARD"
        .takeIf { !now.isVertical && inUse(now, file).isVertical }

/** Os outros ajustes que mudam, um por linha: só os que têm botão vêm do arquivo. */
internal fun restoreChanges(now: AppSettings, file: AppSettings): List<String> {
    fun line(name: String, of: (AppSettings) -> Any, label: (AppSettings) -> String) =
        "$name: de ${label(now)} para ${label(file)}.".takeIf { of(now) != of(file) }
    val then = inUse(now, file)
    fun mode(settings: AppSettings) = DIRECTION_OPTIONS.firstOrNull { it.second == settings.directionMode }?.first?.lowercase() ?: "outro"
    return listOfNotNull(
        "Direções do olhar: de ${mode(now)} para ${mode(then)}.".takeIf { now.directionMode != then.directionMode },
        // À parte do aviso em destaque, que fala do que muda já.
        "Sim e não, quando voltar a três lados: de ${yesNoLabel(now.yesNo)} para ${yesNoLabel(file.yesNo)}"
            .takeIf { now.yesNo != file.yesNo && then.isVertical && now.panelYesNo == then.panelYesNo },
        line("Tempo olhando para escolher", { it.dwellMillis }) { dwellLabel(it.dwellMillis) },
        line("Velocidade da voz", { it.speechRate }) { rateLabel(it.speechRate) },
        line("Tom da voz", { it.speechPitch }) { pitchLabel(it.speechPitch) },
    )
}

@Composable
internal fun Line(text: String, tone: Tone? = null) {
    val spoken = Modifier.fillMaxWidth().readAloud(text)
    Text(
        text = text,
        color = if (tone == null) Color.Unspecified else Color(tone.content),
        style = MaterialTheme.typography.bodyLarge,
        modifier = if (tone == null) spoken else spoken.background(Color(tone.background), RoundedCornerShape(12.dp)).padding(8.dp),
    )
}
