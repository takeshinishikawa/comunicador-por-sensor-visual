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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.takeshinishikawa.comunicador.core.model.AccessMode
import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.model.DirectionMode
import io.github.takeshinishikawa.comunicador.core.ui.PhraseCopySummary
import io.github.takeshinishikawa.comunicador.core.ui.PhraseCopyUi
import io.github.takeshinishikawa.comunicador.ui.designsystem.BarButton
import io.github.takeshinishikawa.comunicador.ui.designsystem.Tone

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
    // Na volta da tela de arquivos, o Ritmo pode estar no começo: a resposta não pode ficar escondida mais embaixo.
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
                BarButton("Salvar em arquivo", file.onSave, button)
                BarButton("Restaurar de um arquivo", file.onRestore, button)
            }
        }
    }
}

@Composable
private fun Summary(summary: PhraseCopySummary, settings: AppSettings, file: PhraseFile, button: Modifier) {
    Line("Cópia de ${summary.date.split('-').reversed().joinToString("/")}. Nada mudou ainda.")
    restoreWarnings(settings, summary.settings).forEach { Line(it, Tone.WARNING) }
    if (summary.samePhrases) {
        Line("As frases são as mesmas de hoje.")
    } else {
        Line("Frases criadas, mudadas ou ocultas: ${summary.inFile} no arquivo, ${summary.today} hoje no app.")
        Line("Restaurar troca todas as frases de hoje pelas do arquivo. Não junta.")
    }
    val changes = restoreChanges(settings, summary.settings)
    if (settings == summary.settings) Line("Os ajustes são os mesmos de hoje.")
    if (changes.isNotEmpty()) Line("Ajustes que mudam:")
    changes.forEach { Line(it) }
    BarButton("Restaurar agora", file.onConfirm, button, Tone.REGION)
    BarButton("Não restaurar", file.onCancel, button)
}

/** O que muda o que a pessoa consegue dizer: em destaque, antes de tudo. */
internal fun restoreWarnings(now: AppSettings, file: AppSettings): List<String> = listOfNotNull(
    "Atenção: o lugar do Sim e do Não muda. Hoje é ${yesNoLabel(now.yesNo)} Com o arquivo fica ${yesNoLabel(file.yesNo)} Mostre à pessoa."
        .takeIf { now.yesNo != file.yesNo },
    (if (file.accessMode == AccessMode.TOUCH_ONLY) "Atenção: o olhar deixa de escolher. Fica só o toque." else "O olhar volta a escolher.")
        .takeIf { now.accessMode != file.accessMode },
)

/** Os outros ajustes que mudam, um por linha. */
internal fun restoreChanges(now: AppSettings, file: AppSettings): List<String> {
    fun line(name: String, of: (AppSettings) -> Any, label: (AppSettings) -> String) =
        "$name: de ${label(now)} para ${label(file)}.".takeIf { of(now) != of(file) }
    return listOfNotNull(
        line("Tempo olhando para escolher", { it.dwellMillis }) { dwellLabel(it.dwellMillis) },
        line("Velocidade da voz", { it.speechRate }) { rateLabel(it.speechRate) },
        line("Tom da voz", { it.speechPitch }) { pitchLabel(it.speechPitch) },
        line("Direções do olhar", { it.directionMode }) { directionsLabel(it.directionMode) },
        line("Tempo olhando para cima até a campainha", { it.bellHoldMillis }) { secondsLabel(it.bellHoldMillis) },
        line("Campainha toca por até", { it.bellCapMinutes }) { "${it.bellCapMinutes} min" },
    )
}

private fun directionsLabel(mode: DirectionMode) = when (mode) {
    DirectionMode.TWO_VERTICAL -> "cima e baixo"
    DirectionMode.TWO_HORIZONTAL -> "esquerda e direita"
    DirectionMode.THREE -> "três"
    DirectionMode.FOUR -> "quatro"
}

@Composable
private fun Line(text: String, tone: Tone? = null) {
    val spoken = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }
    Text(
        text = text,
        color = if (tone == null) Color.Unspecified else Color(tone.content),
        style = MaterialTheme.typography.bodyLarge,
        modifier = if (tone == null) spoken else spoken.background(Color(tone.background), RoundedCornerShape(12.dp)).padding(8.dp),
    )
}
