package io.github.takeshinishikawa.comunicador.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.takeshinishikawa.comunicador.core.ui.PositionUi
import io.github.takeshinishikawa.comunicador.ui.designsystem.FitText
import io.github.takeshinishikawa.comunicador.ui.designsystem.PlaceGuide
import io.github.takeshinishikawa.comunicador.ui.designsystem.Tone
import kotlinx.coroutines.flow.StateFlow

/**
 * Como pôr o celular, ao vivo: o oval do rosto com o molde e uma linha em letra grande. Ocupa sempre o espaço de [modifier], haja ou não o que
 * dizer. Coletar [placement] só aqui é o que deixa o sensor de luz ligado apenas com isto à mostra.
 *
 * @param beside a linha ao lado do desenho, e não embaixo.
 */
@Composable
internal fun LivePlacement(placement: StateFlow<PositionUi?>, beside: Boolean, modifier: Modifier) {
    val now by placement.collectAsState()
    val guide: @Composable (Modifier) -> Unit = { PlaceGuide(now?.mold, now?.outline, now?.arrow, it) }
    val line: @Composable (Modifier) -> Unit = {
        FitText(now?.message.orEmpty(), Tone.SCREEN, it.testTag(PLACEMENT_TAG).semantics { liveRegion = LiveRegionMode.Polite }, maxSp = 26)
    }
    if (beside) {
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            guide(Modifier.width(76.dp).fillMaxHeight())
            line(Modifier.weight(1f).fillMaxHeight())
        }
    } else {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            guide(Modifier.fillMaxWidth().weight(1f))
            line(Modifier.fillMaxWidth().height(PLACEMENT_HEIGHT))
        }
    }
}

internal const val PLACEMENT_TAG = "posicao-ao-vivo"
internal val PLACEMENT_HEIGHT = 104.dp
