package io.github.takeshinishikawa.comunicador.interaction

import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.DirectionMode
import io.github.takeshinishikawa.comunicador.core.model.PhraseNode
import io.github.takeshinishikawa.comunicador.core.model.PhraseTree
import io.github.takeshinishikawa.comunicador.core.ui.Region
import io.github.takeshinishikawa.comunicador.core.ui.RegionItem

/**
 * Onde a pessoa está na árvore de frases e o que cada direção escolhe (TK-084). Imutável: guardar o valor é guardar o
 * nível. Uma lista maior que o número de direções é dividida em grupos, até restar 1 item por direção.
 *
 * - `THREE`: ESQUERDA, DIREITA e CIMA escolhem; BAIXO volta um nível.
 * - `FOUR`: na raiz as quatro escolhem; dentro, igual a `THREE` (voltar fica sempre a 1 escolha).
 * - `TWO_*`: as duas escolhem e não sobra direção para voltar: dentro, "Voltar" entra como item do último grupo.
 *
 * **Ocultas** entram na divisão e só depois saem: ocultar não muda ninguém de lado. O lado que ficou com 1 item o abre direto,
 * e o que ficou sem nenhum some.
 *
 * Na raiz não há para onde voltar. CIMA recebe o último grupo e sobra vazia com 2 itens: é a direção mais ruidosa em
 * repouso e a do gesto da campainha.
 */
class DirectionNavigator private constructor(
    private val mode: DirectionMode, private val keyboard: Boolean, private val levels: List<Level>,
) {
    /**
     * @param keyboard `false` = os itens que abrem o teclado não aparecem.
     * @param last itens do app, e não da árvore, no fim da tela inicial.
     */
    constructor(tree: PhraseTree, mode: DirectionMode, keyboard: Boolean = false, last: List<PhraseNode> = emptyList()) :
        this(mode, keyboard, listOf(Level("", tree.root.children.filter { keyboard || !it.opensKeyboard } + last)))

    private data class Level(val title: String, val items: List<PhraseNode>)

    /** @property all com as ocultas, que ainda contam na próxima divisão. */
    private class Group(val direction: Direction, val all: List<PhraseNode>, val back: Boolean) {
        val items = all.filter { !it.hidden }
    }

    /** Resultado de olhar ou tocar. */
    sealed interface Outcome {
        /** Mudou de nível. */
        data class Moved(val navigator: DirectionNavigator) : Outcome

        /** Chegou numa frase. */
        data class Chosen(val phrase: PhraseNode) : Outcome
    }

    val isRoot: Boolean get() = levels.size == 1

    /** Nomes dos itens abertos. Pedaço de uma lista dividida não tem nome e não aparece: aqui vazio não quer dizer raiz. */
    val breadcrumb: List<String> get() = levels.drop(1).map { it.title }.filter { it.isNotEmpty() }

    private val groups: List<Group> = split(levels.last().items).filter { it.back || it.items.isNotEmpty() }

    /** O que mostrar em cada direção; direção sem função agora não aparece. */
    val regions: List<Region> = groups.map { group ->
        val items = group.items.map { RegionItem(it.id, it.label) }
        Region(group.direction, title(group), if (group.back) items + RegionItem(ITEM_BACK, BACK_LABEL) else items)
    }

    /** Escolhe o grupo de [direction]; `null` se a direção não tem função agora. */
    fun choose(direction: Direction): Outcome? {
        val group = groups.firstOrNull { it.direction == direction } ?: return null
        return when {
            group.items.isEmpty() -> Outcome.Moved(back())
            group.items.size == 1 && !group.back -> open(group.items.single())
            else -> Outcome.Moved(DirectionNavigator(mode, keyboard, levels + Level(title(group), group.all)))
        }
    }

    /** As direções a seguir, a partir daqui, até cada item deste nível. */
    fun paths(): Map<String, List<Direction>> = buildMap {
        for (group in groups) when {
            group.items.isEmpty() -> Unit
            group.items.size == 1 && !group.back -> put(group.items.single().id, listOf(group.direction))
            else -> (choose(group.direction) as Outcome.Moved).navigator.paths().forEach { (id, rest) -> put(id, listOf(group.direction) + rest) }
        }
    }

    /** Abre [node] (grupo) ou o escolhe (frase), a partir do nível atual. */
    fun open(node: PhraseNode): Outcome =
        if (node.isLeaf) Outcome.Chosen(node) else Outcome.Moved(DirectionNavigator(mode, keyboard, levels + Level(node.label, node.children.filter { keyboard || !it.opensKeyboard })))

    /**
     * Como [open], para um item tocado na tela: abre a partir do nível mais fundo que o contém. Toque duplo, ou toque no
     * nível que o olhar acabou de trocar, não abre um grupo dentro dele mesmo nem do vizinho.
     */
    fun openTouched(node: PhraseNode): Outcome {
        val depth = levels.indexOfLast { level -> level.items.any { it.id == node.id } }.coerceAtLeast(0)
        return DirectionNavigator(mode, keyboard, levels.take(depth + 1)).open(node)
    }

    /** Um nível acima; na raiz, ela mesma. */
    fun back(): DirectionNavigator = if (isRoot) this else DirectionNavigator(mode, keyboard, levels.dropLast(1))

    fun root(): DirectionNavigator = if (isRoot) this else DirectionNavigator(mode, keyboard, levels.take(1))

    private fun split(items: List<PhraseNode>): List<Group> {
        val twoWay = mode == DirectionMode.TWO_VERTICAL || mode == DirectionMode.TWO_HORIZONTAL
        val sides = when (mode) {
            DirectionMode.TWO_VERTICAL -> listOf(Direction.UP, Direction.DOWN)
            DirectionMode.TWO_HORIZONTAL -> listOf(Direction.LEFT, Direction.RIGHT)
            DirectionMode.THREE -> THREE
            DirectionMode.FOUR -> if (isRoot) THREE + Direction.DOWN else THREE
        }
        val chunks = balanced(items, sides.size)
        if (isRoot) return chunks.mapIndexed { i, chunk -> Group(sides[i], chunk, back = false) }
        if (!twoWay) {
            return chunks.mapIndexed { i, chunk -> Group(sides[i], chunk, back = false) } + Group(Direction.DOWN, emptyList(), back = true)
        }
        return sides.mapIndexed { i, side -> Group(side, chunks.getOrElse(i) { emptyList() }, back = i == sides.lastIndex) }
    }

    /** Até [parts] pedaços na ordem da lista, com tamanhos que diferem no máximo em 1 (os maiores primeiro). */
    private fun balanced(items: List<PhraseNode>, parts: Int): List<List<PhraseNode>> {
        var start = 0
        return List(minOf(parts, items.size)) { i ->
            val size = items.size / parts + if (i < items.size % parts) 1 else 0
            items.subList(start, start + size).also { start += size }
        }
    }

    /** Só o grupo de um item tem nome; juntar os nomes dos itens repetiria o que o cartão já mostra. */
    private fun title(group: Group): String = when {
        group.items.isEmpty() -> BACK_LABEL
        group.items.size == 1 && !group.back -> group.items.single().label
        else -> ""
    }

    companion object {
        /** Id do item "Voltar" (a árvore de frases não usa ids com "@"). */
        const val ITEM_BACK: String = "@voltar"
        private const val BACK_LABEL = "Voltar"
        private val THREE = listOf(Direction.LEFT, Direction.RIGHT, Direction.UP)
    }
}
