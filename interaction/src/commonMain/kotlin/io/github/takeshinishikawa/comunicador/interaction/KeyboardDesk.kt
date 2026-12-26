package io.github.takeshinishikawa.comunicador.interaction

import io.github.takeshinishikawa.comunicador.core.port.KeyCommand
import io.github.takeshinishikawa.comunicador.core.port.KeyStep
import io.github.takeshinishikawa.comunicador.core.port.Keyboard

/**
 * O teclado dentro da sessão: o rascunho, que vive enquanto o processo viver, e o que a fala dele ensina.
 *
 * **Só ensina a fala que terminou**, uma vez por texto: parada, trocada por outra ou sem voz, não conta; repetir, também não.
 */
internal class KeyboardDesk(initial: Keyboard) {
    var keyboard: Keyboard = initial
        private set

    private class Speech(val text: String, val isNew: Boolean)

    /** A fala em curso, se ela é a do teclado. */
    private var speech: Speech? = null

    fun follow(step: KeyStep) {
        val command = step.command
        if (command is KeyCommand.Speak) speech = Speech(command.text, isNew = !keyboard.spoken)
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

    fun refresh() {
        keyboard = keyboard.refreshed()
    }

    /** A fala em curso não é, ou deixou de ser, a do teclado. */
    fun forgetSpeech() {
        speech = null
    }

    /** A fala em curso terminou. @return o texto a aprender, ou `null`. */
    fun speechFinished(): String? {
        val done = speech ?: return null
        speech = null
        // Quem cuida pode ter tocado numa letra durante a fala: aí o texto já é outro, ainda não falado.
        if (keyboard.text == done.text) keyboard = keyboard.markSpoken()
        return done.text.takeIf { done.isNew }
    }
}
