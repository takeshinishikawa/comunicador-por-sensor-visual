package io.github.takeshinishikawa.comunicador.interaction

import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.YesNoMapping

/** O que uma direção faz no Painel rápido. */
internal enum class PanelCommand { YES, NO, PHRASES, PAUSE }

/**
 * Direções do Painel rápido (TK-091): a direção configurada diz "Sim" e a oposta "Não"; o outro eixo fica com "voltar às
 * frases" e "pausa". Com sim/não na horizontal, BAIXO volta às frases (como nas frases) e CIMA pausa.
 */
internal object YesNoMapper {
    fun commands(mapping: YesNoMapping): Map<Direction, PanelCommand> {
        val yes = when (mapping) {
            YesNoMapping.UP_YES -> Direction.UP
            YesNoMapping.DOWN_YES -> Direction.DOWN
            YesNoMapping.LEFT_YES -> Direction.LEFT
            YesNoMapping.RIGHT_YES -> Direction.RIGHT
        }
        val vertical = yes == Direction.UP || yes == Direction.DOWN
        val axis = if (vertical) listOf(Direction.UP, Direction.DOWN) else listOf(Direction.LEFT, Direction.RIGHT)
        return mapOf(
            yes to PanelCommand.YES,
            axis.single { it != yes } to PanelCommand.NO,
            (if (vertical) Direction.LEFT else Direction.DOWN) to PanelCommand.PHRASES,
            (if (vertical) Direction.RIGHT else Direction.UP) to PanelCommand.PAUSE,
        )
    }
}
