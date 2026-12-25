package io.github.takeshinishikawa.comunicador.interaction

import io.github.takeshinishikawa.comunicador.core.model.Direction.DOWN
import io.github.takeshinishikawa.comunicador.core.model.Direction.LEFT
import io.github.takeshinishikawa.comunicador.core.model.Direction.RIGHT
import io.github.takeshinishikawa.comunicador.core.model.Direction.UP
import io.github.takeshinishikawa.comunicador.core.model.YesNoMapping
import kotlin.test.Test
import kotlin.test.assertEquals

class YesNoMapperTest {
    @Test
    fun yesNoMappings() {
        fun of(m: YesNoMapping) = YesNoMapper.commands(m)
        assertEquals(mapOf(UP to PanelCommand.YES, DOWN to PanelCommand.NO, LEFT to PanelCommand.PHRASES, RIGHT to PanelCommand.PAUSE), of(YesNoMapping.UP_YES))
        assertEquals(mapOf(DOWN to PanelCommand.YES, UP to PanelCommand.NO, LEFT to PanelCommand.PHRASES, RIGHT to PanelCommand.PAUSE), of(YesNoMapping.DOWN_YES))
        assertEquals(mapOf(LEFT to PanelCommand.YES, RIGHT to PanelCommand.NO, DOWN to PanelCommand.PHRASES, UP to PanelCommand.PAUSE), of(YesNoMapping.LEFT_YES))
        assertEquals(mapOf(RIGHT to PanelCommand.YES, LEFT to PanelCommand.NO, DOWN to PanelCommand.PHRASES, UP to PanelCommand.PAUSE), of(YesNoMapping.RIGHT_YES))
    }
}
