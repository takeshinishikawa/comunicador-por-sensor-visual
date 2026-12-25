package io.github.takeshinishikawa.comunicador.core.ui

import io.github.takeshinishikawa.comunicador.core.model.Direction
import kotlin.test.Test
import kotlin.test.assertFailsWith

class AppUiContractsTest {
    private fun fails(block: () -> Unit) {
        assertFailsWith<IllegalArgumentException> { block() }
    }

    @Test
    fun onlySidesAreRegions() {
        listOf(Direction.LEFT, Direction.RIGHT, Direction.UP, Direction.DOWN).forEach {
            Region(it, "", emptyList())
            UiAction.SelectRegion(it)
            SelectionProgress(it, 1f, armed = true)
            CalibrationUi(it, "", weakSides = setOf(it))
        }
        listOf(Direction.CENTER, Direction.UNKNOWN).forEach {
            fails { Region(it, "", emptyList()) }
            fails { UiAction.SelectRegion(it) }
            fails { SelectionProgress(it) }
            fails { CalibrationUi(null, "", weakSides = setOf(it)) }
        }
    }

    @Test
    fun calibrationTargetsIncludeCenterButNotUnknown() {
        CalibrationUi(Direction.CENTER, "")
        UiAction.RedoTarget(Direction.CENTER)
        AppEffect.RedoTarget(Direction.CENTER)
        fails { CalibrationUi(Direction.UNKNOWN, "") }
        fails { UiAction.RedoTarget(Direction.UNKNOWN) }
        fails { AppEffect.RedoTarget(Direction.UNKNOWN) }
    }

    @Test
    fun fractionsStayBetweenZeroAndOne() {
        listOf(-0.01f, 1.01f, Float.NaN).forEach {
            fails { SelectionProgress(fraction = it) }
            fails { BellHold(it) }
        }
        BellHold(0f)
        BellHold(1f)
    }
}
