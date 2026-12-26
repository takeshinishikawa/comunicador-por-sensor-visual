package io.github.takeshinishikawa.comunicador.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.takeshinishikawa.comunicador.ui.designsystem.BarButton
import io.github.takeshinishikawa.comunicador.ui.designsystem.FitText
import io.github.takeshinishikawa.comunicador.ui.designsystem.Tone

/** Aviso obrigatório do app (especificação, seção 4): não encurtar nem reescrever. */
const val NOTICE_TEXT: String =
    "Aplicativo de comunicação. Não é um dispositivo médico nem um sistema de alarme. " +
        "Mantenha sempre um meio de comunicação de reserva."

const val TEST_VERSION_TEXT: String = "Versão de teste."

/** Tela provisória do `:app`: o aviso inteiro e a versão instalada. Sai quando a Activity usar [ComunicadorScreen]. */
@Composable
fun NoticeScreen(version: String) {
    Notice(version, Modifier.fillMaxSize().safeDrawingPadding(), onClose = null)
}

/** Aviso inteiro, sem rolar: a letra diminui até caber. @param onClose `null` = sem botão. */
@Composable
internal fun Notice(version: String, modifier: Modifier, onClose: (() -> Unit)?) {
    Column(modifier) {
        Column(
            modifier = Modifier.fillMaxWidth().weight(1f).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FitText(TEST_VERSION_TEXT, Tone.SCREEN, Modifier.fillMaxWidth().weight(1f), maxSp = 28)
            FitText(NOTICE_TEXT, Tone.SCREEN, Modifier.fillMaxWidth().weight(3f), maxSp = 24)
            FitText(version, Tone.SCREEN, Modifier.fillMaxWidth().weight(1f), maxSp = 18)
        }
        if (onClose != null) BarButton("Entendi", onClose, Modifier.fillMaxWidth().height(64.dp))
    }
}
