package io.github.takeshinishikawa.comunicador.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.takeshinishikawa.comunicador.core.ui.PhraseCopyUi
import io.github.takeshinishikawa.comunicador.ui.designsystem.BarButton
import io.github.takeshinishikawa.comunicador.ui.designsystem.FitText
import io.github.takeshinishikawa.comunicador.ui.designsystem.Tone

/** O que se abre a partir da primeira tela dos Ajustes, no lugar dela. [title] é o nome no botão e no alto da parte. */
internal enum class SettingsPart(val title: String) {
    VOICE("Voz e campainha"),
    DIRECTIONS("Direções, sim e não"),
    COPY("Cópia das frases e teclado"),
    PHONE("App e celular"),

    /** "do app": num app de saúde, "Diagnóstico" sozinho pareceria falar da pessoa. */
    DIAGNOSIS("Diagnóstico do app"),
    CREDITS("Créditos e licenças");

    companion object {
        /** As que têm botão na primeira tela; as outras duas se abrem por [PHONE]. */
        val SECTIONS = listOf(VOICE, DIRECTIONS, COPY, PHONE)
    }
}

/** O que está aberto por cima ou dentro da tela: o aviso inteiro e a parte dos Ajustes. Fica fora da tela para o Voltar do Android alcançar. */
class ScreenPlace internal constructor(noticeOpen: Boolean = true, part: SettingsPart? = null, private var answered: Int = 0) {
    internal var noticeOpen by mutableStateOf(noticeOpen)

    /** `null` = a primeira tela dos Ajustes. */
    internal var part by mutableStateOf(part)

    /** O Voltar do Android nos Ajustes: fecha o aviso, se ele está por cima, ou volta à primeira tela. `false` = já estava nela. */
    fun goBack(): Boolean {
        if (noticeOpen) noticeOpen = false else if (part != null) part = null else return false
        return true
    }

    /** Cada resposta da cópia abre a parte dela uma vez só: parada ali, não puxa de volta quem já foi para outra. */
    internal fun show(answer: PhraseCopyUi) {
        val code = answer.hashCode() // só precisa valer neste processo: a resposta também não passa dele
        if (code == answered) return
        answered = code
        if (answer != PhraseCopyUi()) part = SettingsPart.COPY
    }

    internal companion object {
        val Saver: Saver<ScreenPlace, Any> = listSaver<ScreenPlace, Any?>(
            save = { listOf(it.noticeOpen, it.part, it.answered) },
            restore = { ScreenPlace(it[0] as Boolean, it[1] as SettingsPart?, it[2] as Int) },
        )
    }
}

@Composable
fun rememberScreenPlace(): ScreenPlace = rememberSaveable(saver = ScreenPlace.Saver) { ScreenPlace() }

/** O alto de cada parte dos Ajustes: por onde se volta e onde se está. */
@Composable
internal fun PartHeader(title: String, onBack: () -> Unit, back: String = "Voltar aos ajustes") {
    Row(Modifier.fillMaxWidth().height(56.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        BarButton(back, onBack, Modifier.width(112.dp).fillMaxHeight())
        FitText(title, Tone.SCREEN, Modifier.weight(1f).fillMaxHeight().semantics { heading() }, maxSp = 22)
    }
}
