package io.github.takeshinishikawa.comunicador.interaction

import io.github.takeshinishikawa.comunicador.core.model.PhraseNode
import io.github.takeshinishikawa.comunicador.core.model.PhraseTree

internal const val FRAME_NANOS = 33_000_000L

internal fun leaf(id: String, alert: Boolean = false) = PhraseNode(id, "rótulo $id", "fala $id", alertCaregiver = alert)

/** ESQUERDA = a, b · DIREITA = c (3 filhas) · CIMA = d (3 filhas). */
internal val testTree = PhraseTree(
    PhraseNode(
        "raiz", "Raiz",
        children = listOf(
            leaf("a"), leaf("b"),
            PhraseNode("c", "C", children = listOf(leaf("c1"), leaf("c2"), leaf("c3", alert = true))),
            PhraseNode("d", "D", children = listOf(leaf("d1"), leaf("d2"), leaf("d3"))),
        ),
    ),
)
