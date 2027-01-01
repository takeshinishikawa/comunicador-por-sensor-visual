package io.github.takeshinishikawa.comunicador.core.testing

import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.port.KeyCommand
import io.github.takeshinishikawa.comunicador.core.port.KeyStep
import io.github.takeshinishikawa.comunicador.core.port.Keyboard
import io.github.takeshinishikawa.comunicador.core.ui.Region
import io.github.takeshinishikawa.comunicador.core.ui.RegionItem

/**
 * [Keyboard] mínimo, com as mesmas posições de comando do de verdade e um só nível por lado:
 * - inicial: ESQUERDA abre `a b`; CIMA abre `n o`; DIREITA escreve a palavra "[word]"; BAIXO abre os comandos;
 * - letras: ESQUERDA e CIMA escrevem e voltam ao início; BAIXO volta;
 * - comandos: ESQUERDA fala (ou sai, sem texto); CIMA sai, só com o texto já falado; DIREITA apaga o último caractere (só com texto); BAIXO volta.
 *
 * O texto é o que foi escolhido, sem espaço entre palavras nem maiúscula. @property refreshes quantas vezes [refreshed] rodou.
 */
data class FakeKeyboard(
    override val text: String = "",
    override val spoken: Boolean = false,
    val word: String = "sol",
    val level: Level = Level.HOME,
    val refreshes: Int = 0,
) : Keyboard {
    enum class Level { HOME, FIRST_LETTERS, LAST_LETTERS, COMMANDS }

    override val unspoken: String get() = if (spoken) "" else text

    override val isRoot: Boolean get() = level == Level.HOME

    override val regions: List<Region>
        get() = when (level) {
            Level.HOME -> listOf(
                Region(Direction.LEFT, "", keys("ab")),
                Region(Direction.UP, "", keys("no")),
                region(Direction.RIGHT, ITEM_WORD, word),
                Region(Direction.DOWN, "Falar e mais", commands().map { RegionItem(it.second, it.third) }),
            )
            Level.FIRST_LETTERS -> letters("ab")
            Level.LAST_LETTERS -> letters("no")
            Level.COMMANDS -> commands().map { (side, id, label) -> region(side, id, label) } + region(Direction.DOWN, ITEM_BACK, "Voltar")
        }

    override fun choose(direction: Direction): KeyStep? {
        val region = regions.firstOrNull { it.direction == direction } ?: return null
        if (level != Level.HOME || direction == Direction.RIGHT) return touch(region.items.single().id)
        return KeyStep(copy(level = Level.entries[HOME_SIDES.indexOf(direction) + 1]))
    }

    override fun touch(itemId: String): KeyStep? = when {
        itemId == ITEM_WORD -> write(word)
        itemId == ITEM_BACK -> KeyStep(back())
        itemId == ITEM_SPEAK && text.isNotEmpty() -> KeyStep(root(), KeyCommand.Speak(text))
        itemId == ITEM_LEAVE && (text.isEmpty() || spoken) -> KeyStep(root(), KeyCommand.Leave)
        itemId == ITEM_DELETE && text.isNotEmpty() -> KeyStep(copy(text = text.dropLast(1), spoken = false, level = Level.HOME))
        itemId.startsWith(KEY) && itemId.removePrefix(KEY) in listOf("a", "b", "n", "o") -> write(itemId.removePrefix(KEY))
        else -> null
    }

    override fun back(): FakeKeyboard = copy(level = Level.HOME)
    override fun root(): FakeKeyboard = copy(level = Level.HOME)
    override fun markSpoken(): FakeKeyboard = copy(spoken = text.isNotEmpty())
    override fun refreshed(): FakeKeyboard = copy(refreshes = refreshes + 1)
    override fun resumed(unspoken: String): FakeKeyboard? = copy(text = unspoken, spoken = false, level = Level.HOME).takeIf { unspoken.all { it in 'a'..'z' } }

    private fun write(more: String) = KeyStep(copy(text = if (spoken) more else text + more, spoken = false, level = Level.HOME))

    private fun commands(): List<Triple<Direction, String, String>> =
        if (text.isEmpty()) listOf(Triple(Direction.LEFT, ITEM_LEAVE, "Voltar às frases"))
        else listOfNotNull(
            Triple(Direction.LEFT, ITEM_SPEAK, "Falar"),
            Triple(Direction.UP, ITEM_LEAVE, "Voltar às frases").takeIf { spoken },
            Triple(Direction.RIGHT, ITEM_DELETE, "Apagar"),
        )

    private fun keys(letters: String) = letters.map { RegionItem("$KEY$it", "$it") }

    private fun letters(two: String) = listOf(
        region(Direction.LEFT, "$KEY${two[0]}", "${two[0]}"),
        region(Direction.UP, "$KEY${two[1]}", "${two[1]}"),
        region(Direction.DOWN, ITEM_BACK, "Voltar"),
    )

    private fun region(direction: Direction, id: String, label: String) = Region(direction, label, listOf(RegionItem(id, label)))

    companion object {
        const val KEY: String = "tecla:"
        const val ITEM_WORD: String = "@palavra"
        const val ITEM_SPEAK: String = "@falar"
        const val ITEM_LEAVE: String = "@sair"
        const val ITEM_DELETE: String = "@apagar"
        const val ITEM_BACK: String = "@acima"
        private val HOME_SIDES = listOf(Direction.LEFT, Direction.UP, Direction.DOWN)
    }
}
