package io.github.takeshinishikawa.comunicador.core.model

/**
 * Item da árvore de frases: com [children] é um grupo que abre o próximo nível; sem filhos é uma folha, que fala.
 *
 * @property id estável e único na árvore (conferido em [PhraseTree]); é o que a tela devolve ao selecionar.
 * @property label texto na tela.
 * @property spoken texto falado; obrigatório na folha, menos na que abre o teclado.
 * @property alertCaregiver além de falar, toca o som de chamada (ex.: "Algo errado").
 * @property ringsBell além de falar, começa a campainha, que repete até alguém silenciar ("Chamar ajuda"). Dispensa o som de
 *   [alertCaregiver].
 * @property opensKeyboard folha que não fala: abre o teclado ("Escrever").
 */
data class PhraseNode(
    val id: String,
    val label: String,
    val spoken: String? = null,
    val children: List<PhraseNode> = emptyList(),
    val alertCaregiver: Boolean = false,
    val ringsBell: Boolean = false,
    val opensKeyboard: Boolean = false,
) {
    val isLeaf: Boolean get() = children.isEmpty()

    // As mensagens de erro levam só o id: o texto da frase é da pessoa e não pode parar em log (AGENTS.md §1).
    init {
        require(id.isNotBlank()) { "id vazio" }
        require(label.isNotBlank()) { "label vazio em $id" }
        require(spoken == null || spoken.isNotBlank()) { "spoken em branco em $id" }
        require(children.isNotEmpty() || spoken != null || opensKeyboard) { "folha $id sem spoken" }
        require(!opensKeyboard || (children.isEmpty() && spoken == null)) { "$id abre o teclado: não fala nem agrupa" }
        require(children.size <= MAX_CHILDREN) { "$id tem ${children.size} filhos (máximo $MAX_CHILDREN)" }
    }

    companion object {
        const val MAX_CHILDREN: Int = 12
    }
}

/** Árvore de frases inteira. [root] não aparece na tela: os filhos dela são a tela inicial. */
data class PhraseTree(val root: PhraseNode) {
    init {
        require(!root.isLeaf) { "árvore sem frases" }
        val seen = HashSet<String>()
        visit(root) { require(seen.add(it.id)) { "id repetido: ${it.id}" } }
    }

    /** Item com este [id] em qualquer nível, ou `null`. */
    fun find(id: String): PhraseNode? {
        var found: PhraseNode? = null
        visit(root) { if (it.id == id) found = it }
        return found
    }

    private fun visit(node: PhraseNode, action: (PhraseNode) -> Unit) {
        action(node)
        node.children.forEach { visit(it, action) }
    }
}
