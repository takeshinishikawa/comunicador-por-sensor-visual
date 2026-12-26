package io.github.takeshinishikawa.comunicador.tools.replay

import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.Direction.DOWN
import io.github.takeshinishikawa.comunicador.core.model.Direction.LEFT
import io.github.takeshinishikawa.comunicador.core.model.Direction.RIGHT
import io.github.takeshinishikawa.comunicador.core.model.Direction.UP
import io.github.takeshinishikawa.comunicador.core.model.GazeAvailability
import io.github.takeshinishikawa.comunicador.core.port.KeyCommand
import io.github.takeshinishikawa.comunicador.core.port.KeyStep
import io.github.takeshinishikawa.comunicador.core.port.Keyboard
import io.github.takeshinishikawa.comunicador.core.ui.AppEffect
import io.github.takeshinishikawa.comunicador.core.ui.AppScreen
import io.github.takeshinishikawa.comunicador.core.ui.CueKind
import io.github.takeshinishikawa.comunicador.core.ui.Region
import io.github.takeshinishikawa.comunicador.core.ui.RegionItem
import io.github.takeshinishikawa.comunicador.core.ui.UiAction
import io.github.takeshinishikawa.comunicador.interaction.SpeechUpdate
import io.github.takeshinishikawa.comunicador.interaction.TalkSession
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Quem descansa com o teclado aberto: o que se escreve, fala e chama sozinho, com o repouso medido na íris ([IRIS_PROFILES]).
 * **Medida, não ajuste**, e sanidade, não evidência, como [RestFalseSelectionTest].
 *
 * [KeyTree] é uma cópia das posições do teclado de `:communication` (este módulo não depende dele): o que conta aqui é que lado
 * faz o quê, não quais palavras aparecem. Mudou a árvore lá, mude aqui.
 */
class KeyboardRestTest {
    private fun bothSides(noise: RestNoise): (Int) -> RestNoise = { if (it % 2 == 0) noise else noise.copy(bias = -noise.bias) }

    private fun hours(n: Int, first: Int, noise: RestNoise, wandering: Boolean = false): KeyFalses = each(n) { h ->
        val each = bothSides(noise)(h)
        countKeys(directions(first + h, each, 60, target = if (wandering) wanderingRest(first + h, 60, each.bias) else { _ -> null }))
    }.reduce(KeyFalses::plus)

    @Test
    fun restingOnTheKeyboardWritesLittleAndNeverCallsInTheMeasuredProfilesAAndC() {
        val (a, b, c) = IRIS_PROFILES.map { hours(6, 700, it) }
        println("teclado, repouso A, B, C, 6 h: $a $b $c")
        assertEquals(KeyFalses(), a)
        assertTrue(c.bells == 0 && c.speeches == 0 && c.words == 0 && c.letters <= 1, "C: $c")
        // B é a lacuna conhecida: aqui só se exige que não fale nem aceite palavra.
        assertTrue(b.speeches == 0 && b.words == 0, "B: $b")
    }

    /** A cópia da árvore alcança as 26 letras, com a média de seleções por letra que o lote pede. */
    @Test
    fun theCopyOfTheTreeHasEveryLetterOnce() {
        val letters = KeyTree.letters()
        assertEquals(('a'..'z').toList(), letters.map { it.first }.sorted())
        assertTrue(letters.all { it.second in 2..4 })
    }

    @Test
    fun printKeyboard() {
        if (System.getenv("REPOUSO_TABELA") != "1") return
        val first = System.getenv("REPOUSO_SEMENTE")?.toInt() ?: 50_000
        println("|ruído|parte|palavra aceita/h|letra/h|fala/h|campainha/h|seleção/h|")
        val models = listOf<Pair<String, (RestNoise) -> RestNoise>>(
            "base" to { it },
            "tremor rápido" to { it.copy(tremorTauSeconds = 0.1, driftShare = 0.2) },
            "lento" to { it.copy(tremorTauSeconds = 1.0, driftShare = 0.8, driftTauSeconds = 10.0) },
            "desvio que muda" to { it },
            "horizontal σ 0,29" to { it.copy(sigmaHorizontal = 0.29) },
        )
        for ((name, change) in models) for (p in 0..2) {
            val c = hours(24, first, change(IRIS_PROFILES[p]), wandering = name == "desvio que muda")
            println("|$name|${"ABC"[p]}|%.1f|%.1f|%.1f|%.1f|%.1f|".format(c.words / 24.0, c.letters / 24.0, c.speeches / 24.0, c.bells / 24.0, c.selections / 24.0))
        }
    }
}

/** @property letters letras que ficaram no texto: a que o gesto da campainha desfaz não conta. */
internal data class KeyFalses(
    val words: Int = 0, val letters: Int = 0, val speeches: Int = 0, val bells: Int = 0, val selections: Int = 0,
) {
    operator fun plus(o: KeyFalses) =
        KeyFalses(words + o.words, letters + o.letters, speeches + o.speeches, bells + o.bells, selections + o.selections)
}

/** Como [countFalse], no teclado: quem sai dele por engano é posto de volta quando larga o gesto. A fala dura 1,5 s. */
internal fun countKeys(track: DirectionTrack): KeyFalses {
    val session = TalkSession(restTree, AppSettings(), KeyTree())
    session.onGazeAvailability(GazeAvailability.Available)
    session.onAction(UiAction.OpenKeyboard, 0L)
    var falses = KeyFalses()
    var speechEnds = Long.MAX_VALUE
    var text = checkNotNull(session.state.draft).text
    for (sample in track.samples) {
        if (sample.tsNanos >= speechEnds) {
            session.onSpeech(SpeechUpdate.Finished(checkNotNull(session.state.speaking)))
            speechEnds = Long.MAX_VALUE
        }
        val effects = session.onGaze(sample)
        if (effects.isNotEmpty()) {
            val spoke = effects.any { it is AppEffect.Speak }
            falses += KeyFalses(
                speeches = if (spoke) 1 else 0,
                bells = effects.count { it == AppEffect.RingBell },
                selections = if (spoke || AppEffect.Cue(CueKind.SELECTED) in effects) 1 else 0,
            )
            if (spoke) speechEnds = sample.tsNanos + 1_500_000_000L
        }
        var undone = false
        if (session.state.screen != AppScreen.KEYBOARD && session.state.bellHold == null && sample.direction != Direction.UP) {
            undone = session.state.screen == AppScreen.QUICK_PANEL
            session.onAction(UiAction.OpenKeyboard, 0L)
        }
        val now = session.state.draft?.text ?: continue
        if (now != text) {
            falses += when {
                undone -> KeyFalses(letters = -1)
                now.length <= text.length -> KeyFalses()
                now.endsWith(' ') -> KeyFalses(words = 1)
                else -> KeyFalses(letters = 1)
            }
        }
        text = now
    }
    return falses
}

/** As posições do teclado do lote, sem dicionário: a sugestão é sempre a mesma palavra. Começa com texto, para Falar existir. */
internal data class KeyTree(
    override val text: String = "oi ", override val spoken: Boolean = false, private val levels: List<Node> = listOf(HOME),
) : Keyboard {
    internal sealed interface Node
    internal data class Key(val letter: Char) : Node
    internal data class Menu(val sides: Map<Direction, Node>) : Node
    internal enum class Command : Node { SUGGESTION, SPEAK, DELETE, CLEAR, BACK }

    override val isRoot get() = levels.size == 1
    private val menu get() = levels.last() as Menu
    override val regions get() = menu.sides.keys.map { Region(it, "", listOf(RegionItem("@$it", "$it"))) }

    override fun choose(direction: Direction): KeyStep? = when (val node = menu.sides[direction]) {
        null -> null
        is Menu -> KeyStep(copy(levels = levels + node))
        is Key -> KeyStep(write("${node.letter}"))
        Command.SUGGESTION -> KeyStep(write("sol "))
        Command.SPEAK -> KeyStep(root(), KeyCommand.Speak(text).takeIf { text.isNotEmpty() })
        Command.DELETE -> KeyStep(copy(text = text.dropLast(1), spoken = false, levels = listOf(HOME)))
        Command.CLEAR -> KeyStep(copy(text = "", spoken = false, levels = listOf(HOME)))
        Command.BACK -> KeyStep(back())
    }

    private fun write(more: String) = KeyTree(if (spoken) more else text + more)
    override fun touch(itemId: String): KeyStep? = null
    override fun back() = copy(levels = levels.dropLast(1).ifEmpty { levels })
    override fun root() = copy(levels = listOf(HOME))
    override fun markSpoken() = copy(spoken = true)
    override fun refreshed() = this

    companion object {
        private fun menu(left: Node?, up: Node?, right: Node?) = Menu(
            listOf(LEFT to left, UP to up, RIGHT to right, DOWN to Command.BACK).mapNotNull { (side, node) -> node?.let { side to it } }.toMap(),
        )

        private fun keys(letters: String): Menu = when (letters.length) {
            2 -> menu(Key(letters[0]), Key(letters[1]), null)
            else -> menu(Key(letters[0]), Key(letters[1]), Key(letters[2]))
        }

        private val FIRST = menu(Key('a'), menu(keys("bcd"), Key('e'), keys("fgh")), menu(Key('i'), keys("jkl"), Key('m')))
        private val LAST = menu(menu(Key('n'), Key('o'), keys("pq")), keys("rst"), menu(Key('u'), keys("vw"), keys("xyz")))
        private val CONFIRM = menu(Command.CLEAR, null, Command.BACK)
        private val OTHERS = menu(Command.SUGGESTION, menu(Command.SUGGESTION, CONFIRM, Command.SUGGESTION), Command.SUGGESTION)
        private val MORE = menu(Command.SPEAK, OTHERS, Command.DELETE)
        val HOME = Menu(mapOf(LEFT to FIRST, UP to LAST, RIGHT to Command.SUGGESTION, DOWN to MORE))

        /** Letra → seleções desde a tela inicial. */
        fun letters(from: Menu = HOME, depth: Int = 1): List<Pair<Char, Int>> = from.sides.values.flatMap { node ->
            when (node) {
                is Key -> listOf(node.letter to depth)
                is Menu -> letters(node, depth + 1)
                else -> emptyList()
            }
        }
    }
}
