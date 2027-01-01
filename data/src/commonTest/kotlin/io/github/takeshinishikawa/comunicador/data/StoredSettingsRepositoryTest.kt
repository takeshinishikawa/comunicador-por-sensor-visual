package io.github.takeshinishikawa.comunicador.data

import io.github.takeshinishikawa.comunicador.core.model.AccessMode
import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.model.DirectionMode
import io.github.takeshinishikawa.comunicador.core.model.YesNoMapping
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class StoredSettingsRepositoryTest {
    private val custom = AppSettings(
        dwellMillis = 1_800L,
        directionMode = DirectionMode.FOUR,
        accessMode = AccessMode.TOUCH_ONLY,
        yesNo = YesNoMapping.LEFT_YES,
        speechRate = 1.25f,
        speechPitch = 0.8f,
        bellHoldMillis = 2_500L,
        bellCapMinutes = 30,
    )

    private suspend fun TestScope.open(store: KeyValueStore) = StoredSettingsRepository(store, backgroundScope).also { it.awaitLoaded() }

    private fun stored(text: String) = MemoryStore(StoredSettingsRepository.KEY to text)

    @Test
    fun everyFieldSurvivesReopening() = runTest {
        val store = MemoryStore()
        open(store).update(custom)
        assertEquals(custom, open(store).settings.value)
    }

    @Test
    fun missingOrUnreadableTextGivesDefaults() = runTest {
        val good = SettingsCodec.encode(custom)
        val bad = listOf("", "#", "lixo", ";;;#", "2" + good.drop(1), good.dropLast(1), good.take(20))
        bad.forEach { assertEquals(AppSettings(), open(stored(it)).settings.value, it) }
        assertEquals(AppSettings(), open(MemoryStore()).settings.value)
        assertEquals(AppSettings(), open(stored(good).apply { failReads = true }).settings.value)
    }

    @Test
    fun onlyTheInvalidFieldGoesBackToItsDefault() = runTest {
        val good = SettingsCodec.encode(custom)
        val default = AppSettings()
        val cases = mapOf(
            ("dwellMillis=1800" to "dwellMillis=399") to custom.copy(dwellMillis = default.dwellMillis),
            ("dwellMillis=1800" to "dwellMillis=99999999999999999999") to custom.copy(dwellMillis = default.dwellMillis),
            ("directionMode=FOUR" to "directionMode=NINE") to custom.copy(directionMode = default.directionMode),
            ("accessMode=TOUCH_ONLY;" to "") to custom.copy(accessMode = default.accessMode),
            ("yesNo=LEFT_YES" to "yesNo") to custom.copy(yesNo = default.yesNo),
            ("speechRate=1.25" to "speechRate=NaN") to custom.copy(speechRate = default.speechRate),
            ("speechRate=1.25" to "speechRate=9") to custom.copy(speechRate = default.speechRate),
            ("speechRate=1.25" to "speechRate=2.5") to custom.copy(speechRate = default.speechRate), // valia antes da faixa de hoje
            ("speechPitch=0.8;" to "") to custom.copy(speechPitch = default.speechPitch), // gravado antes de o tom existir
            ("speechPitch=0.8" to "speechPitch=1.31") to custom.copy(speechPitch = default.speechPitch),
            ("speechPitch=0.8" to "speechPitch=NaN") to custom.copy(speechPitch = default.speechPitch),
            ("bellHoldMillis=2500" to "bellHoldMillis=x") to custom.copy(bellHoldMillis = default.bellHoldMillis),
            ("bellCapMinutes=30" to "bellCapMinutes=31") to custom.copy(bellCapMinutes = default.bellCapMinutes),
        )
        cases.forEach { (change, expected) ->
            assertTrue(change.first in good, change.first)
            assertEquals(expected, open(stored(good.replace(change.first, change.second))).settings.value, change.second)
        }
    }

    @Test
    fun failedWriteKeepsTheValueInMemoryAndTheNextOneIsSaved() = runTest {
        val store = MemoryStore().apply { failWrites = true }
        val repository = open(store)
        repository.update(custom)
        assertEquals(custom, repository.settings.value)

        store.failWrites = false
        val next = custom.copy(dwellMillis = 700L)
        repository.update(next)
        assertEquals(next, open(store).settings.value)
    }

    /** Quem salva uma cópia precisa saber se o que está na memória é o do disco ou só o padrão, e quem restaura, se ficou guardado. */
    @Test
    fun saysIfTheDiskWasReadAndIfItKeptTheChange() = runTest {
        assertEquals(true, StoredSettingsRepository(MemoryStore(), backgroundScope).awaitLoaded())
        val store = stored(SettingsCodec.encode(custom)).apply { failReads = true; failWrites = true }
        val repository = StoredSettingsRepository(store, backgroundScope)
        assertEquals(false, repository.awaitLoaded())
        assertEquals(false, repository.update(custom))
        assertEquals(false, repository.awaitLoaded())
        store.failWrites = false
        assertEquals(true, repository.update(custom))
        assertEquals(true, repository.awaitLoaded())
    }

    @Test
    fun changeMadeWhileLoadingIsNotOverwrittenByTheOldFile() = runTest {
        val gate = CompletableDeferred<Unit>()
        val store = stored(SettingsCodec.encode(custom)).apply { readGate = gate }
        val repository = StoredSettingsRepository(store, backgroundScope)
        runCurrent()
        // Igual ao padrão de propósito: comparar com o padrão não basta para saber que alguém mexeu.
        repository.update(AppSettings())
        gate.complete(Unit)
        repository.awaitLoaded()
        assertEquals(AppSettings(), repository.settings.value)
        assertEquals(SettingsCodec.encode(AppSettings()), store.texts[StoredSettingsRepository.KEY])
    }

    @Test
    fun diskEndsWithTheLastOfTwoUpdates() = runTest {
        val gate = CompletableDeferred<Unit>()
        val store = MemoryStore().apply { writeGate = gate }
        val repository = open(store)
        backgroundScope.launch { repository.update(custom) }
        runCurrent()
        val last = custom.copy(dwellMillis = 500L)
        backgroundScope.launch { repository.update(last) }
        runCurrent()
        assertEquals(last, repository.settings.value) // não espera a gravação lenta
        gate.complete(Unit)
        runCurrent()
        assertEquals(last, open(store).settings.value)
    }

    @Test
    fun awaitLoadedReturnsEvenIfTheScopeEndsWhileReading() = runTest {
        val job = Job()
        val stuck = MemoryStore().apply { readGate = CompletableDeferred() }
        val repository = StoredSettingsRepository(stuck, CoroutineScope(coroutineContext + job))
        runCurrent()
        job.cancelAndJoin()
        repository.awaitLoaded()
        assertEquals(AppSettings(), repository.settings.value)
    }
}
