package io.github.takeshinishikawa.comunicador.communication

/**
 * Letra ou grupo de letras. As partes de um grupo ocupam ESQUERDA, CIMA e DIREITA, nesta ordem: a alfabética. Com duas partes,
 * ESQUERDA e DIREITA: CIMA é o lado mais ruidoso em repouso.
 */
internal sealed interface Letters {
    val all: String

    class Key(val letter: Char) : Letters {
        override val all: String get() = letter.toString()
    }

    class Group(vararg val parts: Letters) : Letters {
        override val all: String = parts.joinToString("") { it.all }
    }

    /** Cortes escolhidos por simulação (07_tarefas/lote_teclado_tarefa.md): média de 3,09 seleções por letra em português. */
    companion object {
        /** `a | (b c d) e (f g h) | i (j k l) m` */
        val FIRST_HALF: Group = Group(
            Key('a'),
            Group(keys("bcd"), Key('e'), keys("fgh")),
            Group(Key('i'), keys("jkl"), Key('m')),
        )

        /** `n o (p q) | r s t | u (v w) (x y z)` */
        val SECOND_HALF: Group = Group(
            Group(Key('n'), Key('o'), keys("pq")),
            keys("rst"),
            Group(Key('u'), keys("vw"), keys("xyz")),
        )

        private fun keys(letters: String) = Group(*letters.map(::Key).toTypedArray())
    }
}
