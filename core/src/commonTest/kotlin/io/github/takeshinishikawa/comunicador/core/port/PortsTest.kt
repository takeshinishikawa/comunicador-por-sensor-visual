package io.github.takeshinishikawa.comunicador.core.port

import io.github.takeshinishikawa.comunicador.core.model.EventCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PortsTest {
    private class RecordingSafeLog : SafeLog {
        val events = mutableListOf<List<Long>>()
        override fun event(code: EventCode, v1: Long, v2: Long, v3: Long) {
            events += listOf(code.code.toLong(), v1, v2, v3)
        }
    }

    @Test
    fun safeLogRecordsOnlyCodeAndNumbers() {
        val log = RecordingSafeLog()
        log.event(EventCode.CAMERA_ERROR)
        log.event(EventCode.PIPELINE_STEP_DOWN, 3, 15)
        // log.event(EventCode.SPEECH_FAILED, "texto")  // não compila: não existe parâmetro de texto
        assertEquals(listOf(listOf(12L, 0L, 0L, 0L), listOf(40L, 3L, 15L, 0L)), log.events)
    }

    @Test
    fun featureSourceExceptionCarriesNoText() {
        val e = FeatureSourceException(EventCode.CAMERA_ERROR)
        assertEquals(EventCode.CAMERA_ERROR, e.code)
        assertNull(e.message)
    }

    @Test
    fun clockIsFunInterface() {
        var t = 0L
        val clock = Clock { t++ }
        assertEquals(0L, clock.nowNanos())
        assertEquals(1L, clock.nowNanos())
    }
}
