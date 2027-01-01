package io.github.takeshinishikawa.comunicador.core.port

import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.ui.Region

/**
 * O teclado visto pela sessão (`:interaction`): imutável, puro e síncrono (poucos ms por chamada). Guardar o valor é guardar
 * o rascunho. Nada do que está escrito vai a log ou a mensagem de exceção.
 */
interface Keyboard {
    /** Tudo que está escrito, inclusive a palavra pela metade; `""` = vazio. */
    val text: String

    /**
     * [text] já foi comunicado: a fala terminou, falhou (vale o texto em destaque) ou foi parada. Falar repete, Apagar volta a
     * editar e escolher letra ou palavra começa texto novo. Aqui, como com o texto vazio, dá para voltar às frases ([KeyCommand.Leave]).
     */
    val spoken: Boolean

    /**
     * O texto ainda não [spoken], para guardar e refazer com [resumed], com a palavra pela metade; `""` = nada a guardar. O formato é
     * de quem implementa. É o que a pessoa escreveu: nunca em log nem em exceção.
     */
    val unspoken: String

    /** O que mostrar em cada direção; direção sem função agora não aparece. Os ids têm "@" ou "tecla:" e nunca são de frase. */
    val regions: List<Region>

    /** Na tela inicial do teclado, onde não há nível para voltar. */
    val isRoot: Boolean

    /** `null` = a direção não faz nada agora. */
    fun choose(direction: Direction): KeyStep?

    /** Toque num item, de qualquer nível. `null` = item desconhecido ou que não vale mais (toque repetido). */
    fun touch(itemId: String): KeyStep?

    /** Um nível acima; na tela inicial, ela mesma. Não muda o texto. */
    fun back(): Keyboard

    /** Tela inicial do teclado, com o mesmo texto. */
    fun root(): Keyboard

    /** A fala de [text] acabou, bem ou mal. Só chame se [text] ainda é o texto falado: um toque pode tê-lo mudado durante a fala. */
    fun markSpoken(): Keyboard

    /** Refaz as sugestões, depois que o dicionário carregou ou o aprendizado mudou. */
    fun refreshed(): Keyboard

    /** Tela inicial do teclado, com o texto de um [unspoken] guardado; `null` se não é um texto deste teclado. */
    fun resumed(unspoken: String): Keyboard?
}

/** Resultado de uma escolha. @property command o que a sessão deve fazer além de trocar o teclado. */
data class KeyStep(val keyboard: Keyboard, val command: KeyCommand? = null)

sealed interface KeyCommand {
    /** Falar [text], que é o [Keyboard.text] do teclado do mesmo [KeyStep]. */
    data class Speak(val text: String) : KeyCommand

    /** Voltar às frases; o texto fica como está. */
    data object Leave : KeyCommand
}
