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
 * @property hidden quem cuida ocultou: não aparece, mas guarda o lugar, para as outras não mudarem de lado.
 * @property fixed quem cuida não oculta nem muda o texto ("Chamar ajuda", "Sim"…); num grupo, os itens de dentro mudam.
 */
data class PhraseNode(
    val id: String,
    val label: String,
    val spoken: String? = null,
    val children: List<PhraseNode> = emptyList(),
    val alertCaregiver: Boolean = false,
    val ringsBell: Boolean = false,
    val opensKeyboard: Boolean = false,
    val hidden: Boolean = false,
    val fixed: Boolean = false,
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
        require(children.isEmpty() || children.any { !it.hidden }) { "$id só tem itens ocultos" }
        require(!fixed || !hidden) { "$id é fixo: não pode ficar oculto" }
    }

    companion object {
        const val MAX_CHILDREN: Int = 12
    }
}

/** O texto que quem cuida pode dar a uma frase: a mesma regra na tela e na sessão. */
object PhraseText {
    /** Quatro destes no mesmo lado cabem sem rolar numa tela de 6", também deitada (`LayoutTest`): quem usa o olhar não rola. */
    const val MAX_LABEL: Int = 22
    const val MAX_SPOKEN: Int = 120

    /** Sem espaço sobrando nem quebra de linha. */
    fun clean(text: String): String = text.trim().split(Regex("\\s+")).joinToString(" ")

    /** O que a voz fala: vazio = igual ao que aparece na tela. */
    fun spoken(label: String, spoken: String): String = clean(spoken).ifEmpty { clean(label) }

    /** Os dois cabem, há o que mostrar e há o que falar (só sinais ou desenhos sairiam mudos). */
    fun isValid(label: String, spoken: String): Boolean =
        clean(label).length in 1..MAX_LABEL && clean(spoken).length <= MAX_SPOKEN && spoken(label, spoken).any { it.isLetterOrDigit() }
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
