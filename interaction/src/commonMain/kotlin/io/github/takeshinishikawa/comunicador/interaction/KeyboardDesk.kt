package io.github.takeshinishikawa.comunicador.interaction

import io.github.takeshinishikawa.comunicador.core.port.KeyCommand
import io.github.takeshinishikawa.comunicador.core.port.KeyStep
import io.github.takeshinishikawa.comunicador.core.port.Keyboard

/**
 * O teclado dentro da sessão: o rascunho, que atravessa toda troca de tela, e o que a fala dele ensina.
 *
 * **Toda fala que acaba fecha o texto**, tenha terminado, falhado ou sido parada (também por outra fala): a próxima letra ou palavra
 * começa outro, porque o destaque na tela e o bipe já o comunicaram.
 *
 * **Só ensina a fala que terminou**, uma vez por texto: repetir um texto já ensinado não conta; o que falhou ensina quando sair.
 */
internal class KeyboardDesk(initial: Keyboard) {
    var keyboard: Keyboard = initial
        private set

    /** O texto da fala em curso, se ela é a do teclado. */
    private var speech: String? = null

    /** O último texto falado já ensinou. */
    private var taught = false

    fun follow(step: KeyStep) {
        val command = step.command
        if (command is KeyCommand.Speak) {
            speech = command.text
            if (!keyboard.spoken) taught = false
        }
        keyboard = step.keyboard
    }

    /** Tela inicial do teclado, com o texto que estava. */
    fun toRoot() {
        keyboard = keyboard.root()
    }

    /** Desfaz o que foi escolhido desde que o teclado era [before]. */
    fun restore(before: Keyboard) {
        keyboard = before
    }

    /** O texto guardado de outra abertura. Ilegível, fica como está. */
    fun resume(unspoken: String) {
        keyboard = keyboard.resumed(unspoken) ?: return
    }

    fun refresh() {
        keyboard = keyboard.refreshed()
    }

    /** A fala em curso falhou, foi parada ou deu lugar a outra. */
    fun speechCut() {
        endSpeech()
    }

    /** A fala em curso terminou. @return o texto a aprender, ou `null`. */
    fun speechFinished(): String? = endSpeech()?.takeIf { !taught }?.also { taught = true }

    private fun endSpeech(): String? {
        val done = speech ?: return null
        speech = null
        // Quem cuida pode ter tocado numa letra durante a fala: aí o texto já é outro, ainda não falado.
        if (keyboard.text == done) keyboard = keyboard.markSpoken()
        return done
    }
}
