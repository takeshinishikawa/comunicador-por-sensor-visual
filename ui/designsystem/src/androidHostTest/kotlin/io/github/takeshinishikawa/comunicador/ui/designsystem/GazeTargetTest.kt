package io.github.takeshinishikawa.comunicador.ui.designsystem

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.GazeAvailability
import io.github.takeshinishikawa.comunicador.core.model.GazeUnavailableReason
import io.github.takeshinishikawa.comunicador.core.ui.RegionItem
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class GazeTargetTest : UiHostTest() {
    private val noState = SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription)

    @Test
    fun saysItIsBeingChosenOnlyWhileItFills() = runComposeUiTest {
        var fraction by mutableFloatStateOf(0f)
        setContent {
            ComunicadorTheme { GazeTarget(fraction, Tone.REGION, {}, description = "alvo") { FitText("Dor", Tone.REGION, Modifier.fillMaxSize()) } }
        }
        val target = onNodeWithContentDescription("alvo")
        target.assert(noState)
        fraction = 0.4f
        waitForIdle()
        target.assert(hasStateDescription("escolhendo"))
        fraction = 0f
        waitForIdle() // espera também a pausa mínima antes de esvaziar
        target.assert(noState)
    }

    @Test
    fun bellShowsTheGestureAndBecomesSilenceWhileActive() = runComposeUiTest {
        var active by mutableStateOf(false)
        val calls = mutableListOf<String>()
        setContent {
            ComunicadorTheme { BellButton(active, 0.5f, { calls += "tocar" }, { calls += "silenciar" }, Modifier.size(160.dp, 72.dp)) }
        }
        onNodeWithContentDescription("Tocar a campainha").assert(hasStateDescription("continue olhando para cima")).performClick()
        active = true
        waitForIdle()
        onNodeWithText("Silenciar").assertIsDisplayed()
        onNodeWithContentDescription("Silenciar a campainha").performClick()
        assertEquals(listOf("tocar", "silenciar"), calls)
    }

    @Test
    fun regionAnswersTheItemTouchedAndTheRestOfTheCardChoosesTheGroup() = runComposeUiTest {
        val calls = mutableListOf<String>()
        val items = listOf(RegionItem("dor", "Dor"), RegionItem("frio", "Frio"))
        setContent {
            ComunicadorTheme { RegionCard(Direction.LEFT, "Corpo", items, 0f, Tone.REGION, { calls += "grupo" }, { calls += it }, Modifier.size(160.dp, 300.dp)) }
        }
        onNodeWithText("Frio").performClick()
        onNodeWithText("Corpo", useUnmergedTree = true).performClick()
        assertEquals(listOf("frio", "grupo"), calls)
    }

    @Test
    fun aGroupOfOneIsASingleTargetThatChoosesTheItem() = runComposeUiTest {
        val calls = mutableListOf<String>()
        setContent {
            ComunicadorTheme {
                RegionCard(Direction.UP, "", listOf(RegionItem("agua", "Água")), 0f, Tone.REGION, { calls += "grupo" }, { calls += it }, Modifier.size(300.dp, 100.dp))
            }
        }
        onNodeWithContentDescription("Cima: Água").performClick()
        assertEquals(listOf("agua"), calls)
    }

    @Test
    fun stripShowsEveryReasonTheGazeIsOff() = runComposeUiTest {
        var reason by mutableStateOf(GazeUnavailableReason.NO_FACE)
        setContent {
            ComunicadorTheme { StatusStrip(statusLine(GazeAvailability.Unavailable(reason), false, false), 0f, null, Modifier.size(344.dp, 52.dp)) }
        }
        GazeUnavailableReason.entries.forEach {
            reason = it
            waitForIdle()
            onNodeWithText(unavailableText(it)).assertIsDisplayed()
        }
    }
}
