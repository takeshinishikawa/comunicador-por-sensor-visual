package io.github.takeshinishikawa.comunicador.vision.device

import io.github.takeshinishikawa.comunicador.core.model.DeviceTier
import kotlin.test.Test
import kotlin.test.assertEquals

class DeviceSpecsTest {
    private val gib = 1L shl 30

    @Test
    fun tiersByRam() {
        assertEquals(DeviceTier.E0, DeviceSpecs.provisionalTierOf(3 * gib, false, 8))
        assertEquals(DeviceTier.E1, DeviceSpecs.provisionalTierOf(37 * gib / 10, false, 8)) // "4 GB"
        assertEquals(DeviceTier.M, DeviceSpecs.provisionalTierOf(55 * gib / 10, false, 8)) // "6 GB"
        assertEquals(DeviceTier.M, DeviceSpecs.provisionalTierOf(73 * gib / 10, false, 8)) // "8 GB" informado baixo
        assertEquals(DeviceTier.T, DeviceSpecs.provisionalTierOf(11 * gib, false, 8)) // "12 GB"
    }

    @Test
    fun lowRamDeviceIsAlwaysE0() {
        assertEquals(DeviceTier.E0, DeviceSpecs.provisionalTierOf(8 * gib, true, 8))
    }

    @Test
    fun fewCoresStepDownButNotBelowE0() {
        assertEquals(DeviceTier.E1, DeviceSpecs.provisionalTierOf(6 * gib, false, 4))
        assertEquals(DeviceTier.E0, DeviceSpecs.provisionalTierOf(4 * gib, false, 4))
    }

    @Test
    fun tierPropertyUsesFields() {
        val s = DeviceSpecs("x", "y", 35, 11 * gib, false, 8, 3_000_000, null, null)
        assertEquals(DeviceTier.T, s.provisionalTier)
    }
}
