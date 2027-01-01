package io.github.takeshinishikawa.comunicador.communication

import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.LearnedWords
import io.github.takeshinishikawa.comunicador.core.port.KeyCommand
import io.github.takeshinishikawa.comunicador.core.port.KeyStep
import io.github.takeshinishikawa.comunicador.core.port.Keyboard
import io.github.takeshinishikawa.comunicador.core.ui.Region
import io.github.takeshinishikawa.comunicador.core.ui.RegionItem

/**
 * Teclado agrupado pelo olhar (TK-164), para os modos `THREE` e `FOUR`. Na tela inicial:
 * - ESQUERDA, letras A–M; CIMA, letras N–Z ([Letters]);
 * - DIREITA, a 1ª sugestão ou, se nenhuma palavra casa, a própria palavra digitada. Nunca CIMA: é a direção mais ruidosa em
 *   repouso e a da campainha, e uma escolha falsa ali só abre um grupo;
 * - BAIXO, "Falar e mais": Falar, Outras palavras e Apagar. Dentro de qualquer nível, BAIXO volta. Com o texto já falado
 *   ([spoken]), Voltar às frases toma o lugar de Outras palavras, que volta com a próxima letra ou palavra, ou ao Apagar.
 *
 * Aceitar uma palavra já a separa da próxima: não há tecla de espaço. As letras saem sem acento; a sugestão e o Falar o põem.
 *
 * Imutável, inclusive nas sugestões: elas são as do [WordPredictor] no momento em que o texto mudou ou em [refreshed].
 */
class GroupedKeyboard private constructor(
    private val predictor: WordPredictor,
    private val model: Model,
    private val written: Written,
    private val suggestions: List<String>,
    private val level: Level,
) : Keyboard {
    /** Vazio, na tela inicial. */
    constructor(predictor: WordPredictor) : this(predictor, predictor.model, Written(), Level.Home)

    private constructor(predictor: WordPredictor, model: Model, written: Written, level: Level) :
        this(predictor, model, written, model.suggest(written.typing, written.previous, SUGGESTIONS), level)

    /**
     * @property words palavras fechadas.
     * @property typed letras da palavra em curso, como digitadas.
     * @property completed como [typed] foi falado (com acento); some na próxima edição, para Apagar tirar só uma letra.
     */
    private class Written(
        val words: List<String> = emptyList(),
        val typed: String = "",
        val completed: String? = null,
        val spoken: Boolean = false,
    ) {
        val text: String = (if (typed.isEmpty()) words else words + (completed ?: typed)).joinToString(" ").replaceFirstChar { it.uppercaseChar() }

        /** Cada palavra fechada com um espaço depois, e as letras da que está em curso. */
        val unspoken: String = if (spoken) "" else words.joinToString("") { "$it " } + typed

        // Depois de falado, letra ou palavra começa texto novo, e as sugestões já são as dele.
        val typing: String get() = if (spoken) "" else typed
        val previous: String get() = kept.lastOrNull() ?: LearnedWords.START
        private val kept: List<String> get() = if (spoken) emptyList() else words

        fun letter(letter: Char) = Written(kept, typing + letter)
        fun word(word: String) = Written(kept + word)
        fun delete() = if (typed.isEmpty()) Written(words.dropLast(1)) else Written(words, typed.dropLast(1))
    }

    private sealed interface Level {
        val above: Level

        data object Home : Level {
            override val above: Level get() = this
        }
        class Keys(val group: Letters.Group, override val above: Level) : Level
        data object Menu : Level {
            override val above: Level get() = Home
        }
        data object Words : Level {
            override val above: Level get() = Menu
        }
        data object More : Level {
            override val above: Level get() = Words
        }
        data object ConfirmClear : Level {
            override val above: Level get() = More
        }
    }

    /** @property opens nível que a região abre; `null` = ela tem um item só, e escolhê-la é escolhê-lo. */
    private class Slot(val region: Region, val opens: Level?)

    override val text: String get() = written.text
    override val spoken: Boolean get() = written.spoken
    override val unspoken: String get() = written.unspoken
    override val isRoot: Boolean get() = level == Level.Home

    /** A palavra como foi digitada, quando não é igual a nenhuma sugestão. */
    private val literal: String? = written.typing.takeIf { it.isNotEmpty() }?.let(model::literal)?.takeIf { it !in suggestions }

    private val slots: List<Slot> = when (level) {
        Level.Home -> home()
        is Level.Keys -> keys(level)
        Level.Menu -> menu()
        Level.Words -> words()
        Level.More -> more()
        Level.ConfirmClear -> listOf(
            single(Direction.LEFT, CLEAR_ALL),
            single(Direction.RIGHT, KEEP),
        )
    } + listOfNotNull(single(Direction.DOWN, BACK).takeIf { level != Level.Home })

    override val regions: List<Region> = slots.map { it.region }

    override fun choose(direction: Direction): KeyStep? {
        val slot = slots.firstOrNull { it.region.direction == direction } ?: return null
        return if (slot.opens != null) KeyStep(at(slot.opens)) else touch(slot.region.items.single().id)
    }

    override fun touch(itemId: String): KeyStep? = when {
        itemId.startsWith(KEY) -> itemId.removePrefix(KEY).singleOrNull()?.takeIf { it in 'a'..'z' }?.let { write(written.letter(it)) }
        // Só palavra que ainda está em oferta: o 2º toque de um toque duplo não a escreve de novo.
        itemId.startsWith(WORD) -> itemId.removePrefix(WORD).takeIf { it in suggestions || it == literal }?.let { write(written.word(it)) }
        itemId == BACK.id -> if (isRoot) null else KeyStep(back())
        itemId == OTHER.id -> if (hasOthers) KeyStep(at(Level.Words)) else null
        itemId == LEAVE.id -> if (leaves) KeyStep(root(), KeyCommand.Leave) else null
        itemId == CLEAR_ALL.id -> if (level == Level.ConfirmClear) write(Written()) else null
        itemId == KEEP.id -> if (level == Level.ConfirmClear) KeyStep(root()) else null
        text.isEmpty() -> null
        itemId == SPEAK.id -> speak()
        itemId == DELETE.id -> write(written.delete())
        itemId == CLEAR.id -> KeyStep(at(Level.ConfirmClear))
        else -> null
    }

    override fun back(): Keyboard = at(level.above)
    override fun root(): Keyboard = at(Level.Home)

    override fun markSpoken(): Keyboard = when {
        text.isEmpty() || spoken -> this
        else -> GroupedKeyboard(predictor, model, with(written) { Written(words, typed, completed, spoken = true) }, level)
    }

    override fun refreshed(): Keyboard = GroupedKeyboard(predictor, predictor.model, written, level)

    override fun resumed(unspoken: String): Keyboard? {
        val parts = unspoken.split(' ')
        val words = parts.dropLast(1)
        if (words.any { it.isEmpty() } || parts.last().any { it !in 'a'..'z' }) return null
        return GroupedKeyboard(predictor, predictor.model, Written(words, parts.last()), Level.Home)
    }

    private fun at(level: Level) = GroupedKeyboard(predictor, model, written, suggestions, level)

    private fun write(written: Written) = KeyStep(GroupedKeyboard(predictor, model, written, Level.Home))

    private fun speak(): KeyStep {
        val said = with(written) {
            if (typed.isEmpty() || completed != null || spoken) this else Written(words, typed, model.complete(typed, previous))
        }
        return KeyStep(GroupedKeyboard(predictor, model, said, suggestions, Level.Home), KeyCommand.Speak(said.text))
    }

    // region Níveis

    private fun home(): List<Slot> = listOfNotNull(
        letters(Direction.LEFT, Letters.FIRST_HALF),
        letters(Direction.UP, Letters.SECOND_HALF),
        (suggestions.firstOrNull() ?: literal)?.let { single(Direction.RIGHT, wordItem(it)) },
        Slot(
            Region(
                Direction.DOWN,
                "Falar e mais",
                if (spoken) listOf(SPEAK, LEAVE, DELETE) else listOfNotNull(
                    if (text.isEmpty()) LEAVE else SPEAK,
                    OTHER.takeIf { hasOthers },
                    suggestions.getOrNull(1)?.let(::wordItem),
                    suggestions.getOrNull(2)?.let(::wordItem),
                    DELETE.takeIf { text.isNotEmpty() },
                ),
            ),
            Level.Menu,
        ),
    )

    private fun keys(level: Level.Keys): List<Slot> {
        val parts = level.group.parts
        val sides = if (parts.size == 2) SIDES_OF_TWO else SIDES
        return parts.mapIndexed { i, part -> letters(sides[i], part) }
    }

    private fun menu(): List<Slot> = if (spoken) listOf(
        single(Direction.LEFT, SPEAK),
        single(Direction.UP, LEAVE),
        single(Direction.RIGHT, DELETE),
    ) else listOfNotNull(
        single(Direction.LEFT, if (text.isEmpty()) LEAVE else SPEAK),
        if (hasOthers) {
            Slot(Region(Direction.UP, OTHER.label, listOf(OTHER) + suggestions.drop(1).take(2).map(::wordItem)), Level.Words)
        } else {
            null
        },
        if (text.isNotEmpty()) single(Direction.RIGHT, DELETE) else null,
    )

    private fun words(): List<Slot> = listOfNotNull(
        suggestions.getOrNull(1)?.let { single(Direction.LEFT, wordItem(it)) },
        if (hasMore) {
            Slot(Region(Direction.UP, "Mais", more().map { it.region.items.single() }), Level.More)
        } else {
            null
        },
        suggestions.getOrNull(2)?.let { single(Direction.RIGHT, wordItem(it)) },
    )

    private fun more(): List<Slot> = listOfNotNull(
        suggestions.getOrNull(3)?.let { single(Direction.LEFT, wordItem(it)) },
        if (text.isNotEmpty()) single(Direction.UP, CLEAR) else null,
        // Sem sugestão nenhuma ela já está na tela inicial.
        literal?.takeIf { suggestions.isNotEmpty() }?.let { single(Direction.RIGHT, wordItem(it)) },
    )

    private val hasMore: Boolean get() = suggestions.size > 3 || text.isNotEmpty()
    private val hasOthers: Boolean get() = !spoken && (suggestions.size > 1 || hasMore)
    private val leaves: Boolean get() = text.isEmpty() || spoken

    private fun letters(direction: Direction, part: Letters): Slot = when (part) {
        is Letters.Key -> single(direction, letterItem(part.letter))
        is Letters.Group -> Slot(Region(direction, "", part.all.map(::letterItem)), Level.Keys(part, above = level))
    }

    private fun single(direction: Direction, item: RegionItem) = Slot(Region(direction, item.label, listOf(item)), opens = null)

    // endregion

    companion object {
        /** Começo do id de uma letra (`tecla:a`) e de uma palavra em oferta. */
        const val KEY: String = "tecla:"
        const val WORD: String = "@palavra:"

        /** Ids dos comandos. */
        val SPEAK: RegionItem = RegionItem("@falar", "Falar")
        val LEAVE: RegionItem = RegionItem("@sair-do-teclado", "Voltar às frases")
        val OTHER: RegionItem = RegionItem("@outras-palavras", "Outras palavras")
        val DELETE: RegionItem = RegionItem("@apagar", "Apagar")
        val CLEAR: RegionItem = RegionItem("@limpar", "Limpar")
        val CLEAR_ALL: RegionItem = RegionItem("@limpar-tudo", "Limpar tudo")
        val KEEP: RegionItem = RegionItem("@nao-limpar", "Não limpar")
        val BACK: RegionItem = RegionItem("@tecla-acima", "Voltar")

        private const val SUGGESTIONS = 4
        private val SIDES = listOf(Direction.LEFT, Direction.UP, Direction.RIGHT)
        private val SIDES_OF_TWO = listOf(Direction.LEFT, Direction.RIGHT)

        private fun letterItem(letter: Char) = RegionItem("$KEY$letter", letter.toString())
        private fun wordItem(word: String) = RegionItem("$WORD$word", word)
    }
}
