package io.github.takeshinishikawa.comunicador.safety

/**
 * O som da campainha, visto pelo [BellController], que chama tudo de uma corrotina só. Quem implementa não deve lançar;
 * se lançar, a chamada segue. Depois de [stop] nada pode continuar tocando.
 */
internal interface BellSound {
    /** Toca sem parar até [quiet] ou [stop]. Chamado de novo a cada repetição: hora de refazer o que tiver falhado. */
    fun ring()

    /** O mesmo som, sem o que só uma chamada precisa. Acaba com [stop]. */
    fun test() = ring()

    /** Cala entre duas repetições, **mantendo o aparelho acordado** (se ele dormir, a próxima repetição atrasa). */
    fun quiet()

    fun stop()
}
