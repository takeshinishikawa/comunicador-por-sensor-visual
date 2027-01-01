package io.github.takeshinishikawa.comunicador.ui.screens

import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.model.DirectionMode
import io.github.takeshinishikawa.comunicador.core.model.YesNoMapping
import kotlin.math.roundToInt

/** Ritmo pronto: só o tempo de olhar para escolher; a voz é escolha à parte. */
internal data class PacePreset(val name: String, val dwellMillis: Long)

/** O Rápido é o padrão do app: se o padrão mudar pela medida no aparelho, os três acompanham. */
internal val PACE_PRESETS: List<PacePreset> = AppSettings().dwellMillis.let { fast ->
    listOf(
        PacePreset("Rápido", fast),
        PacePreset("Médio", stepDwell(fast * 3 / 2, 0)),
        PacePreset("Calmo", stepDwell(fast * 5 / 2, 0)),
    )
}

/** Onde ficam sim e não no Painel rápido. O padrão do app não se decide aqui: é o de `AppSettings.yesNo`. */
internal data class YesNoOption(val label: String, val mapping: YesNoMapping, private val sameAxis: YesNoMapping) {
    fun isChosen(current: YesNoMapping): Boolean = current == mapping || current == sameAxis
}

internal val YES_NO_OPTIONS: List<YesNoOption> = listOf(
    YesNoOption("Em cima e embaixo", YesNoMapping.UP_YES, YesNoMapping.DOWN_YES),
    YesNoOption("Nos lados", YesNoMapping.LEFT_YES, YesNoMapping.RIGHT_YES),
)

/** As direções do olhar que quem cuida escolhe, na ordem da tela. */
internal val DIRECTION_OPTIONS: List<Pair<String, DirectionMode>> = listOf("Três lados" to DirectionMode.THREE, "Só cima e baixo" to DirectionMode.TWO_VERTICAL)

/** Sempre junto do botão que liga o modo: com ele, o olhar para os lados deixa de ser visto. */
internal const val VERTICAL_WARNING = "Use só se a pessoa não move os olhos para os lados."
internal const val VERTICAL_NO_KEYBOARD = "Com só cima e baixo, Escrever não aparece."

/** "Sim: esquerda. Não: direita." */
internal fun yesNoLabel(mapping: YesNoMapping): String = when (mapping) {
    YesNoMapping.UP_YES -> "Sim: em cima. Não: embaixo."
    YesNoMapping.DOWN_YES -> "Sim: embaixo. Não: em cima."
    YesNoMapping.LEFT_YES -> "Sim: esquerda. Não: direita."
    YesNoMapping.RIGHT_YES -> "Sim: direita. Não: esquerda."
}

/** Próximo múltiplo de 100 ms para o lado de [steps], dentro da faixa. Valor fora de múltiplo primeiro se alinha. */
internal fun stepDwell(millis: Long, steps: Int): Long {
    val down = millis / DWELL_STEP
    val base = if (steps < 0 && millis % DWELL_STEP != 0L) down + 1 else down
    return ((base + steps) * DWELL_STEP).coerceIn(AppSettings.DWELL_MILLIS)
}

/** Idem para a velocidade e o tom da voz, de 0,1 em 0,1. */
internal fun stepVoice(value: Float, steps: Int, range: ClosedFloatingPointRange<Float>): Float =
    (((value * 10).roundToInt() + steps) / 10f).coerceIn(range)

/** "1,2 s", com o limite dito em texto. */
internal fun dwellLabel(millis: Long): String =
    decimal((millis / 100f).roundToInt()) + " s" + limit(millis, AppSettings.DWELL_MILLIS.first, AppSettings.DWELL_MILLIS.last)

/** "1,2 ×", ou "normal" em 1. */
internal fun rateLabel(rate: Float): String {
    val tenths = (rate * 10).roundToInt()
    val name = if (tenths == 10) "normal" else decimal(tenths) + " ×"
    return name + limit(rate, AppSettings.SPEECH_RATE.start, AppSettings.SPEECH_RATE.endInclusive)
}

/** "mais aguda +2", ou "normal" em 1. */
internal fun pitchLabel(pitch: Float): String {
    val steps = (pitch * 10).roundToInt() - 10
    val name = when {
        steps > 0 -> "mais aguda +$steps"
        steps < 0 -> "mais grave −${-steps}"
        else -> "normal"
    }
    return name + limit(pitch, AppSettings.SPEECH_PITCH.start, AppSettings.SPEECH_PITCH.endInclusive)
}

private fun decimal(tenths: Int) = "${tenths / 10},${tenths % 10}"

private fun <T : Comparable<T>> limit(value: T, min: T, max: T): String = when {
    value <= min -> " (mínimo)"
    value >= max -> " (máximo)"
    else -> ""
}

private const val DWELL_STEP = 100L
