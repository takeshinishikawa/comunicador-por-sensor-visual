package io.github.takeshinishikawa.comunicador.core.testing

import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.model.BellPhase
import io.github.takeshinishikawa.comunicador.core.model.BellState
import io.github.takeshinishikawa.comunicador.core.model.CalibrationKey
import io.github.takeshinishikawa.comunicador.core.model.StoredCalibration
import io.github.takeshinishikawa.comunicador.core.port.BellPort
import io.github.takeshinishikawa.comunicador.core.port.BellSessionStore
import io.github.takeshinishikawa.comunicador.core.port.CalibrationRepository
import io.github.takeshinishikawa.comunicador.core.port.PhraseRepository
import io.github.takeshinishikawa.comunicador.core.port.SettingsRepository
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Um teste por porta da v1.0, usando o fake só pelo tipo da porta. */
class AppPortsTest {
    @Test
    fun phraseRepositoryStartsWithAUsableTree() {
        val port: PhraseRepository = FakePhraseRepository()
        assertEquals("Quero água", port.tree.value.find("agua")?.spoken)
    }

    @Test
    fun settingsRepositoryPublishesWhatWasSaved() = runTest {
        val fake = FakeSettingsRepository()
        val port: SettingsRepository = fake
        assertEquals(AppSettings(), port.settings.value)
        val changed = AppSettings(dwellMillis = 600)
        port.update(changed)
        assertEquals(changed, port.settings.value)
        assertEquals(listOf(changed), fake.saved)
    }

    @Test
    fun calibrationRepositoryKeepsOnePerKey() = runTest {
        val fake = FakeCalibrationRepository()
        val port: CalibrationRepository = fake
        val portrait = CalibrationKey(0, 640, 480)
        val landscape = CalibrationKey(90, 640, 480)
        port.save(portrait, StoredCalibration(1, listOf(1f)))
        port.save(portrait, StoredCalibration(1, listOf(2f)))
        assertEquals(StoredCalibration(1, listOf(2f)), port.load(portrait))
        assertNull(port.load(landscape))
        fake.unreadable = true
        assertNull(port.load(portrait))
        fake.unreadable = false
        port.clearAll()
        assertNull(port.load(portrait))
    }

    @Test
    fun bellRingsOnceUntilSilenced() {
        val fake = FakeBell(nowEpochMillis = 7L)
        val port: BellPort = fake
        port.silence()
        assertEquals(BellState(), port.state.value)
        port.ring()
        fake.nowEpochMillis = 9L
        port.ring()
        assertEquals(BellState(BellPhase.RINGING, 7L), port.state.value)
        assertEquals(1, fake.rings)
        fake.state.value = BellState(BellPhase.SILENT_WAIT, 7L)
        port.ring()
        assertEquals(BellState(BellPhase.RINGING, 7L), port.state.value, "entre repetições soa já, na mesma chamada")
        assertEquals(1, fake.rings)
        port.silence()
        assertEquals(BellState(BellPhase.SILENCED, 7L), port.state.value)
        port.ring()
        assertEquals(BellState(BellPhase.RINGING, 9L), port.state.value)
    }

    @Test
    fun bellSessionStoreRemembersTheCallInProgress() = runTest {
        val port: BellSessionStore = FakeBellSessionStore()
        assertNull(port.load())
        port.save(42L)
        assertEquals(42L, port.load())
        port.save(null)
        assertNull(port.load())
    }
}
