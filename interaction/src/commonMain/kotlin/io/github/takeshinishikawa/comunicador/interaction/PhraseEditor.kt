package io.github.takeshinishikawa.comunicador.interaction

import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.PhraseNode
import io.github.takeshinishikawa.comunicador.core.model.PhraseText
import io.github.takeshinishikawa.comunicador.core.model.PhraseTree
import io.github.takeshinishikawa.comunicador.core.port.PhraseStorage
import io.github.takeshinishikawa.comunicador.core.ui.PhraseEditorItem
import io.github.takeshinishikawa.comunicador.core.ui.PhraseEditorUi
import io.github.takeshinishikawa.comunicador.core.ui.PhraseForm
import io.github.takeshinishikawa.comunicador.core.ui.UiAction

/**
 * O editor de frases de quem cuida: que lista e que formulário estão abertos, e o que cada toque faz com a árvore, que é da
 * [TalkSession]. As regras valem aqui; a tela só as mostra. Toque que não cabe mais é ignorado.
 *
 * - Na tela inicial não se acrescenta nem se muda a ordem: ela está cheia, e as urgências estão a 2 escolhas de propósito.
 * - Frase nova entra no fim. O que muda de lugar para a pessoa sai da comparação dos caminhos do [DirectionNavigator].
 *
 * @param navigatorFor o navegador das frases com os ajustes em uso.
 */
internal class PhraseEditor(private val navigatorFor: (PhraseTree) -> DirectionNavigator) {
    var storage = PhraseStorage.READING

    /** Grupos abertos, do de fora ao de dentro; vazio = tela inicial. */
    private var path = emptyList<String>()
    private var form: PhraseForm? = null
    private var saved: String? = null
    private var moved = emptyList<String>()

    /** Há um formulário aberto: sair daqui jogaria fora o que foi digitado. */
    val typing: Boolean get() = form != null

    fun reset() {
        path = emptyList()
        form = null
        forgetLast()
    }

    /** Fecha o formulário ou o grupo aberto; `false` = não havia nenhum. */
    fun back(): Boolean {
        val inside = form != null || path.isNotEmpty()
        if (form == null) path = path.dropLast(1)
        form = null
        forgetLast()
        return inside
    }

    /** A árvore nova, ou `null` se nada mudou nela. */
    fun edit(action: UiAction.PhraseEdit, tree: PhraseTree): PhraseTree? {
        if (!storage.canEdit) return null
        val list = listIn(tree)
        val open = form
        if (open != null) {
            if (action !is UiAction.SavePhrase || action.id != open.id || !PhraseText.isValid(action.label, action.spoken)) return null
            val label = PhraseText.clean(action.label)
            val spoken = PhraseText.spoken(action.label, action.spoken)
            form = null
            val new = if (open.id == null) {
                tree.adding(label, spoken)
            } else {
                tree.withList(list.children.map { if (it.id == open.id) it.copy(label = label, spoken = spoken) else it })
            }
            return changed(tree, new).also { saved = label }
        }
        return when (action) {
            is UiAction.OpenPhraseGroup -> {
                if (list.item(action.id)?.isLeaf == false) {
                    path = path + action.id
                    forgetLast()
                }
                null
            }
            UiAction.NewPhrase -> {
                if (canAdd(list)) form = PhraseForm(null, moves = moves(tree, tree.adding("nova", "nova")))
                null
            }
            is UiAction.EditPhrase -> {
                list.item(action.id)?.takeIf(::canEdit)?.let {
                    form = PhraseForm(it.id, it.label, it.spoken.orEmpty().takeIf { spoken -> spoken != it.label }.orEmpty())
                }
                null
            }
            is UiAction.HidePhrase -> {
                val item = list.item(action.id)?.takeIf { it.hidden != action.hidden && (it.hidden || canHide(list, it)) } ?: return null
                changed(tree, tree.withList(list.children.map { if (it === item) it.copy(hidden = action.hidden) else it }))
            }
            is UiAction.MovePhrase -> {
                val from = list.children.indexOfFirst { it.id == action.id }
                if (!canMove(list, from, action.up)) return null
                val to = if (action.up) from - 1 else from + 1
                changed(tree, tree.withList(list.children.toMutableList().apply { add(to, removeAt(from)) }))
            }
            is UiAction.SavePhrase -> null // o formulário já fechou
        }
    }

    fun ui(tree: PhraseTree): PhraseEditorUi {
        if (!storage.canEdit) return PhraseEditorUi(storage)
        val list = listIn(tree)
        return PhraseEditorUi(
            storage = storage,
            title = if (path.isEmpty()) "" else list.label,
            items = list.children.mapIndexed { i, it ->
                PhraseEditorItem(
                    it.id, it.label, it.spoken, it.hidden, isGroup = !it.isLeaf, canEdit = canEdit(it), canHide = !it.hidden && canHide(list, it),
                    canMoveUp = canMove(list, i, up = true), canMoveDown = canMove(list, i, up = false),
                )
            },
            canAdd = canAdd(list),
            isFull = path.isNotEmpty() && !canAdd(list),
            moved = moved,
            saved = saved,
            form = form,
        )
    }

    private fun canAdd(list: PhraseNode) = path.isNotEmpty() && list.children.size < PhraseNode.MAX_CHILDREN
    private fun canEdit(item: PhraseNode) = item.isLeaf && !item.fixed && !item.opensKeyboard
    private fun canHide(list: PhraseNode, item: PhraseNode) = !item.fixed && list.children.count { !it.hidden } > 1
    private fun canMove(list: PhraseNode, from: Int, up: Boolean) = path.isNotEmpty() && from >= 0 && if (up) from > 0 else from < list.children.lastIndex

    private fun changed(old: PhraseTree, new: PhraseTree): PhraseTree? {
        saved = null
        moved = moves(old, new)
        return new.takeIf { it != old }
    }

    private fun forgetLast() {
        saved = null
        moved = emptyList()
    }

    /** Os que estavam e continuam à vista na lista aberta, e que a pessoa passa a achar por outro caminho. */
    private fun moves(old: PhraseTree, new: PhraseTree): List<String> {
        val before = pathsIn(old)
        val after = pathsIn(new)
        return listIn(old).children.filter { it.id in before && it.id in after && before[it.id] != after[it.id] }.map { it.label }
    }

    private fun pathsIn(tree: PhraseTree): Map<String, List<Direction>> {
        val start = navigatorFor(tree)
        val inside = if (path.isEmpty()) null else start.open(listIn(tree)) as? DirectionNavigator.Outcome.Moved
        return (inside?.navigator ?: start).paths()
    }

    private fun listIn(tree: PhraseTree): PhraseNode = path.lastOrNull()?.let(tree::find) ?: tree.root

    private fun PhraseNode.item(id: String) = children.firstOrNull { it.id == id }

    /** O id nunca leva o texto, e não se repete: nada é apagado. */
    private fun PhraseTree.adding(label: String, spoken: String): PhraseTree {
        val id = generateSequence(1) { it + 1 }.map { "minha-$it" }.first { find(it) == null }
        return withList(listIn(this).children + PhraseNode(id, label, spoken))
    }

    /** A mesma árvore com [children] na lista aberta. */
    private fun PhraseTree.withList(children: List<PhraseNode>): PhraseTree {
        val target = listIn(this).id
        fun PhraseNode.changed(): PhraseNode = if (id == target) copy(children = children) else copy(children = this.children.map { it.changed() })
        return PhraseTree(root.changed())
    }
}
