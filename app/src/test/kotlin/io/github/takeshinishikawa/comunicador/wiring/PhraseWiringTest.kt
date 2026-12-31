package io.github.takeshinishikawa.comunicador.wiring

import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.DirectionMode
import io.github.takeshinishikawa.comunicador.core.model.PhraseTree
import io.github.takeshinishikawa.comunicador.core.port.PhraseRepository
import io.github.takeshinishikawa.comunicador.core.port.PhraseStorage
import io.github.takeshinishikawa.comunicador.core.testing.FakePhraseRepository
import io.github.takeshinishikawa.comunicador.core.ui.AppScreen
import io.github.takeshinishikawa.comunicador.core.ui.UiAction
import io.github.takeshinishikawa.comunicador.data.DefaultPhrases
import io.github.takeshinishikawa.comunicador.data.KeyValueStore
import io.github.takeshinishikawa.comunicador.data.StoredPhraseRepository
import io.github.takeshinishikawa.comunicador.interaction.DirectionNavigator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** O editor de frases com as peças de verdade: frases padrão, repositório, sessão, estimador e trava; só o disco é de memória. */
class PhraseWiringTest {
    private class Store : KeyValueStore {
        val texts = mutableMapOf<String, String>()
        var failReads = false
        var failWrites = false
        var writeMillis = 0L

        override suspend fun read(key: String): String? = if (failReads) error("disco") else texts[key]

        override suspend fun write(key: String, value: String?) {
            delay(writeMillis)
            if (failWrites) error("disco")
            if (value == null) texts.remove(key) else texts[key] = value
        }

        override suspend fun removeByPrefix(prefix: String) = Unit
    }

    /** O app aberto uma vez sobre [store]; chamar de novo é reabrir. */
    private fun opened(store: Store, body: suspend AppRig.() -> Unit) = runTest {
        val rig = AppRig(this, phrases = StoredPhraseRepository(store, scopeOf(this)))
        try {
            rig.body()
            assertTrue(rig.uncaught.isEmpty() && rig.events.isEmpty(), "${rig.events} ${rig.uncaught}")
        } finally {
            rig.scope.cancel()
        }
    }

    private fun scopeOf(test: TestScope): CoroutineScope = CoroutineScope(test.backgroundScope.coroutineContext + StandardTestDispatcher(test.testScheduler))

    private fun AppRig.edit(vararg actions: UiAction) {
        app.act(UiAction.OpenPace)
        app.act(UiAction.OpenPhraseEditor)
        actions.forEach { app.act(it) }
        pass(100)
    }

    private fun AppRig.touch(id: String): String? {
        app.act(UiAction.Back)
        while (state.screen != AppScreen.PHRASES) app.act(UiAction.Back)
        app.act(UiAction.SelectItem("banheiro"))
        app.act(UiAction.SelectItem(id))
        return state.speaking.also { pass(5_000) }
    }

    @Test
    fun aPhraseCreatedByTheCaregiverIsSpokenByTouchAndByGazeAlsoAfterReopening() {
        val store = Store()
        opened(store) {
            open()
            calibrate()
            edit(UiAction.OpenPhraseGroup("banheiro"), UiAction.NewPhrase, UiAction.SavePhrase(null, "Banho", "Quero tomar banho."))
            app.act(UiAction.EditPhrase("banheiro-troca"))
            app.act(UiAction.SavePhrase("banheiro-troca", "Trocar", "Preciso me trocar."))
            app.act(UiAction.HidePhrase("banheiro-ir", true))
            assertEquals("Quero tomar banho.", touch("minha-1"))
            assertEquals("Preciso me trocar.", touch("banheiro-troca"))
        }
        assertFalse(store.texts.keys.any { "anho" in it })
        opened(store) {
            open()
            calibrate()
            pass(300)
            assertTrue(state.regions.flatMap { it.items }.any { it.id == "banheiro" })
            // O caminho sai do que está na tela, como quem usa: até "Banheiro" e, dentro dele, até "Banho".
            fun chooseTheOneWith(id: String) {
                val side = state.regions.single { r -> r.items.any { it.id == id } }.direction
                look(Direction.CENTER, 1_000)
                look(side, 1_600)
                camera.look = { Direction.CENTER }
            }
            while (state.breadcrumb.isEmpty()) chooseTheOneWith("banheiro")
            assertEquals(listOf("Trocar", "Banho"), state.regions.flatMap { it.items }.map { it.label }.filter { it != "Voltar" })
            chooseTheOneWith("minha-1")
            assertEquals("Quero tomar banho.", voice.phrases.last())
            assertEquals(0, bell.rings)
            pass(5_000)
            assertEquals("Preciso me trocar.", touch("banheiro-troca"))
        }
    }

    @Test
    fun editingNeitherSpeaksNorChoosesAndTheBellAnswersToTouchAndGaze() = opened(Store()) {
        open()
        calibrate()
        pass(300)
        edit(UiAction.OpenPhraseGroup("banheiro"), UiAction.NewPhrase)
        val said = voice.said.size
        val editor = state.editor
        for (side in listOf(Direction.LEFT, Direction.RIGHT, Direction.DOWN)) {
            look(Direction.CENTER, 1_000)
            look(side, 3_000)
        }
        camera.place = Place(side = 12f) // a trava não fala por cima de quem edita
        look(Direction.CENTER, 30_000)
        camera.place = Place()
        assertEquals(said, voice.said.size, "${voice.texts}")
        assertEquals(null, app.position.value?.look, "o ponto cobriria o formulário")
        app.act(UiAction.RingBell)
        pass(10)
        assertTrue(state.bell.isActive)
        app.act(UiAction.SilenceBell)
        assertEquals(editor, state.editor)
        calibrate() // só para o olhar voltar a valer depois da trava
        pass(300)
        edit(UiAction.OpenPhraseGroup("banheiro"), UiAction.NewPhrase)
        val rings = bell.rings
        look(Direction.CENTER, 1_000)
        look(Direction.UP, 6_000)
        assertEquals(rings + 1, bell.rings)
        assertEquals(AppScreen.PHRASE_EDITOR to editor, state.screen to state.editor)
    }

    @Test
    fun aDiskThatFailsToReadKeepsTheDefaultPhrasesAndNothingIsOverwritten() {
        val store = Store()
        opened(store) {
            open()
            edit(UiAction.HidePhrase("sentimentos", true))
        }
        val before = store.texts.toMap()
        assertEquals(1, before.size)
        store.failReads = true
        opened(store) {
            open()
            edit(UiAction.HidePhrase("espera", true))
            assertEquals(PhraseStorage.READING, state.editor?.storage)
            assertEquals("Preciso de troca.", touch("banheiro-troca"))
            edit()
            pass(90_000)
            assertEquals(PhraseStorage.UNREADABLE, state.editor?.storage)
            app.act(UiAction.HidePhrase("espera", true))
            pass(1_000)
        }
        assertEquals(before, store.texts)
        opened(store) {
            open()
            edit()
            store.failReads = false
            pass(20_000) // chega com o editor aberto
            assertEquals(true, state.editor?.items?.single { it.id == "sentimentos" }?.hidden)
        }
    }

    @Test
    fun aDiskThatFailsToWriteKeepsTheChangeUntilClosingAndSaysSo() {
        val store = Store().apply { failWrites = true }
        opened(store) {
            open()
            edit(UiAction.OpenPhraseGroup("banheiro"), UiAction.NewPhrase, UiAction.SavePhrase(null, "Banho", ""))
            assertEquals(PhraseStorage.UNSAVED, state.editor?.storage)
            assertEquals("Banho", touch("minha-1"))
            store.failWrites = false
            edit(UiAction.HidePhrase("espera", true))
            assertEquals(PhraseStorage.READY, state.editor?.storage)
        }
        opened(store) {
            open()
            assertEquals("Banho", touch("minha-1"))
        }
    }

    /** Gravação lenta: o que o disco publica depois não desfaz o toque mais novo. */
    @Test
    fun quickEditsAreNotUndoneByASlowDisk() {
        val store = Store().apply { writeMillis = 2_000 }
        opened(store) {
            open()
            edit(UiAction.HidePhrase("espera", true))
            app.act(UiAction.HidePhrase("sentimentos", true))
            app.act(UiAction.HidePhrase("espera", false))
            repeat(60) {
                pass(100)
                assertEquals(listOf("sentimentos"), state.editor?.items?.filter { it.hidden }?.map { it.id })
            }
        }
        opened(store) {
            open()
            edit()
            assertEquals(listOf("sentimentos"), state.editor?.items?.filter { it.hidden }?.map { it.id })
        }
    }

    /** Repositório que publica com atraso a árvore de um toque já superado: nem desfaz o mais novo, nem fecha o formulário. */
    @Test
    fun aLatePublicationNeitherUndoesTheNewestEditNorClosesTheForm() {
        val inner = FakePhraseRepository(DefaultPhrases.TREE)
        val late = object : PhraseRepository by inner {
            override suspend fun save(tree: PhraseTree) {
                delay(1_000)
                inner.save(tree)
            }
        }
        appTest(phrases = late) {
            open()
            edit(UiAction.HidePhrase("espera", true))
            pass(500)
            app.act(UiAction.HidePhrase("sentimentos", true))
            app.act(UiAction.EditPhrase("posicao"))
            val now = state.editor
            pass(600)
            assertEquals(setOf("espera"), inner.tree.value.root.children.filter { it.hidden }.map { it.id }.toSet(), "publicou a primeira")
            assertEquals(now, state.editor)
        }
    }

    /** A árvore padrão, sem ocultas, em todo nível, título e escolha: valores tirados do navegador de antes de existirem ocultas (`92a7c80`). */
    @Test
    fun theDefaultPhrasesStayExactlyWhereTheyWereInEveryMode() {
        fun walk(nav: DirectionNavigator): String = nav.regions.joinToString(" ", "[", "]") { region ->
            val next = if (region.items.first().id == DirectionNavigator.ITEM_BACK) null else assertNotNull(nav.choose(region.direction))
            "${region.direction}:${region.title}:${region.items.joinToString(",") { it.id }}" + when (next) {
                is DirectionNavigator.Outcome.Moved -> walk(next.navigator)
                is DirectionNavigator.Outcome.Chosen -> "=${next.phrase.id}"
                null -> ""
            }
        }
        val before = mapOf(
            DirectionMode.TWO_VERTICAL to (-554213161 to 1712221041), DirectionMode.TWO_HORIZONTAL to (1667644981 to -1656339229),
            DirectionMode.THREE to (-1942720943 to -776793122), DirectionMode.FOUR to (-168106656 to -1920720092),
        )
        for ((mode, hashes) in before) {
            val now = listOf(true, false).map { keyboard -> walk(DirectionNavigator(DefaultPhrases.TREE, mode, keyboard)).hashCode() }
            assertEquals(hashes, now[0] to now[1], "$mode")
        }
    }
}
