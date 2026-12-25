package io.github.takeshinishikawa.comunicador.ui.designsystem

/**
 * Preenchimento mostrado na tela a partir da fração crua, que treme quando o olhar oscila: ele só troca de sentido
 * (subir ou descer) a cada [MIN_REVERSAL_MILLIS], então nunca passa de 3 alternâncias por segundo. Entre uma troca e
 * outra fica parado, sem atrasar a seleção, que é decidida fora da tela.
 */
class SteadyFill {
    var shown: Float = 0f
        private set
    private var heading = 0
    private var lastReversalMillis: Long? = null

    /** @return o que mostrar em [nowMillis]. Chame a cada quadro enquanto for diferente de [target]. */
    fun update(target: Float, nowMillis: Long): Float {
        if (target == shown) return shown
        val wanted = if (target > shown) 1 else -1
        if (wanted != heading) {
            val last = lastReversalMillis
            if (last != null && nowMillis - last < MIN_REVERSAL_MILLIS) return shown
            heading = wanted
            lastReversalMillis = nowMillis
        }
        shown = target
        return shown
    }

    companion object {
        const val MIN_REVERSAL_MILLIS: Long = 350L
    }
}
