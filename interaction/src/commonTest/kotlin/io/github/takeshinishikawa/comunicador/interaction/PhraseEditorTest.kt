package io.github.takeshinishikawa.comunicador.interaction

import io.github.takeshinishikawa.comunicador.core.model.AccessMode
import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.PhraseNode
import io.github.takeshinishikawa.comunicador.core.model.PhraseTree
import io.github.takeshinishikawa.comunicador.core.port.PhraseStorage
import io.github.takeshinishikawa.comunicador.core.testing.FakeKeyboard
import io.github.takeshinishikawa.comunicador.core.ui.AppEffect
import io.github.takeshinishikawa.comunicador.core.ui.AppScreen
import io.github.takeshinishikawa.comunicador.core.ui.CueKind
import io.github.takeshinishikawa.comunicador.core.ui.PhraseEditorUi
import io.github.takeshinishikawa.comunicador.core.ui.UiAction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** O editor de frases na sessão: as regras valem aqui, mesmo que a tela peça o que não cabe mais. */
class PhraseEditorTest {
    /** "g" tem $inGroup folhas; "fixo" é um grupo fixo com um grupo dentro. */
    private fun tree(inGroup: Int = 3) = PhraseTree(
        PhraseNode(
            "raiz", "Raiz",
            children = listOf(
                PhraseNode("g", "G", children = List(inGroup) { leaf("g$it") }),
                PhraseNode("fixo", "Fixo", children = listOf(PhraseNode("dentro", "Dentro", children = listOf(leaf("x"), leaf("y"))), leaf("w")), fixed = true),
                leaf("a"),
                PhraseNode("escrever", "Escrever", opensKeyboard = true, fixed = true),
                leaf("sim").copy(fixed = true),
            ),
        ),
    )

    private fun driver(tree: PhraseTree = tree(), settings: AppSettings = AppSettings(), storage: PhraseStorage = PhraseStorage.READY) =
        SessionDriver(settings, tree, keyboard = FakeKeyboard()).apply {
            session.onPhraseStorage(storage)
            touch(UiAction.OpenPace)
            touch(UiAction.OpenPhraseEditor)
            assertEquals(AppScreen.PHRASE_EDITOR, state.screen)
        }

    private val SessionDriver.editor: PhraseEditorUi get() = assertNotNull(state.editor)
    private fun SessionDriver.edited(action: UiAction): PhraseTree? = touch(action).filterIsInstance<AppEffect.SavePhrases>().singleOrNull()?.tree

    /** Nada mudou na tela nem saiu para gravar. */
    private fun SessionDriver.ignores(vararg actions: UiAction) = actions.forEach {
        val before = state
        assertEquals(emptyList(), touch(it), "${it::class}")
        assertEquals(before, state, "${it::class}")
    }

    @Test
    fun createsAtTheEndWithTheirOwnIdAndTheTwoTexts() {
        val d = driver()
        d.touch(UiAction.OpenPhraseGroup("g"))
        d.touch(UiAction.NewPhrase)
        assertNull(d.editor.form?.id)
        val saved = assertNotNull(d.edited(UiAction.SavePhrase(null, " Banho ", "Quero \n banho")))
        assertEquals(PhraseNode("minha-1", "Banho", "Quero banho"), saved.find("g")?.children?.last())
        assertEquals("Banho", d.editor.saved)
        assertNull(d.editor.form)
        d.touch(UiAction.NewPhrase)
        assertEquals("Fome", d.edited(UiAction.SavePhrase(null, "Fome", ""))?.find("minha-2")?.spoken)
        d.ignores(UiAction.SavePhrase(null, "Fome", "")) // toque duplo em Salvar
    }

    @Test
    fun editsInPlaceAndMovesNobody() {
        val d = driver()
        d.touch(UiAction.OpenPhraseGroup("g"))
        d.touch(UiAction.EditPhrase("g1"))
        assertEquals(listOf("g1", "rótulo g1", "fala g1"), d.editor.form?.let { listOf(it.id, it.label, it.spoken) })
        d.ignores(
            UiAction.SavePhrase("g0", "Outra", ""), UiAction.SavePhrase(null, "Outra", ""), UiAction.SavePhrase("g1", " ", "x"),
            UiAction.SavePhrase("g1", "a".repeat(23), ""), UiAction.SavePhrase("g1", "a", "b".repeat(121)), UiAction.SavePhrase("g1", "?", ""),
            UiAction.HidePhrase("g0", true), UiAction.MovePhrase("g0", up = false), UiAction.NewPhrase, UiAction.EditPhrase("g0"),
        )
        val saved = d.edited(UiAction.SavePhrase("g1", "Banho", ""))
        assertEquals(listOf("g0", "g1", "g2"), saved?.find("g")?.children?.map { it.id })
        assertEquals("Banho" to "Banho", saved?.find("g1")?.let { it.label to it.spoken })
        assertEquals(emptyList(), d.editor.moved)
        d.touch(UiAction.EditPhrase("g1"))
        assertEquals("", d.editor.form?.spoken) // igual ao de cima não se repete
        assertNull(d.edited(UiAction.SavePhrase("g1", "Banho", "")), "nada mudou: nada a gravar")
    }

    @Test
    fun theHomeListKeepsItsOrderAndWhatIsFixed() {
        val d = driver()
        d.ignores(
            UiAction.NewPhrase, UiAction.MovePhrase("a", up = true), UiAction.MovePhrase("a", up = false), UiAction.EditPhrase("sim"),
            UiAction.EditPhrase("escrever"), UiAction.EditPhrase("g"), UiAction.HidePhrase("sim", true), UiAction.HidePhrase("fixo", true),
            UiAction.HidePhrase("a", false), UiAction.HidePhrase("sumiu", true), UiAction.EditPhrase("g0"), UiAction.OpenPhraseGroup("a"),
            UiAction.OpenPhraseGroup("sumiu"), UiAction.OpenPhraseEditor,
        )
        val items = d.editor.items.associateBy { it.id }
        assertEquals(setOf("g", "a"), items.filterValues { it.canHide }.keys)
        assertEquals(setOf("a"), items.filterValues { it.canEdit }.keys)
        assertTrue(items.values.none { it.canMoveUp || it.canMoveDown })
        assertTrue(!d.editor.canAdd && !d.editor.isFull)
        assertEquals(true, d.edited(UiAction.HidePhrase("a", true))?.find("a")?.hidden)
        d.ignores(UiAction.HidePhrase("a", true))
        assertEquals(tree(), d.edited(UiAction.HidePhrase("a", false)))
    }

    @Test
    fun theLastOneInSightIsNeverHiddenNorAFullListGrows() {
        val d = driver(tree(12))
        d.touch(UiAction.OpenPhraseGroup("g"))
        d.touch(UiAction.OpenPhraseGroup("g")) // toque duplo não abre nada dentro dele
        assertTrue(d.editor.isFull)
        d.ignores(UiAction.NewPhrase)
        for (i in 0..10) assertNotNull(d.edited(UiAction.HidePhrase("g$i", true)))
        assertTrue(d.editor.items.none { it.canHide })
        d.ignores(UiAction.HidePhrase("g11", true), UiAction.NewPhrase)
    }

    @Test
    fun swapsNeighboursAndSaysWhoChangedPlace() {
        val d = driver()
        d.touch(UiAction.OpenPhraseGroup("g"))
        d.ignores(UiAction.MovePhrase("g0", up = true), UiAction.MovePhrase("g2", up = false), UiAction.MovePhrase("sumiu", up = false))
        assertEquals(listOf("g0", "g2", "g1"), d.edited(UiAction.MovePhrase("g2", up = true))?.find("g")?.children?.map { it.id })
        assertEquals(listOf("rótulo g1", "rótulo g2"), d.editor.moved.sorted())
        d.touch(UiAction.Back)
        assertEquals(emptyList(), d.editor.moved)
    }

    /** Com 3 itens cada um tem o seu lado; o quarto junta os dois primeiros e empurra o outro. Até 12, o aviso é sempre a diferença que a pessoa vai achar. */
    @Test
    fun saysBeforeSavingWhoWillChangePlaceAndIsRight() {
        for (size in 1..11) {
            val d = driver(tree(size))
            d.touch(UiAction.OpenPhraseGroup("g"))
            d.touch(UiAction.NewPhrase)
            val announced = assertNotNull(d.editor.form).moves
            if (size < 3) assertEquals(emptyList(), announced)
            if (size == 3) assertEquals(listOf("rótulo g0", "rótulo g1", "rótulo g2"), announced)
            val new = assertNotNull(d.edited(UiAction.SavePhrase(null, "Nova", "")))
            val real = List(size) { "g$it" }.filter { steps(tree(size), it) != steps(new, it) }.map { "rótulo $it" }
            assertEquals(real, announced, "$size itens")
            assertEquals(real, d.editor.moved)
        }
    }

    /** O caminho do olhar até [id] dentro de "g", andando como a pessoa. */
    private fun steps(tree: PhraseTree, id: String): List<Direction> {
        var nav = DirectionNavigator(tree, AppSettings().directionMode, keyboard = true).openTouched(assertNotNull(tree.find("g")))
        val path = ArrayList<Direction>()
        while (nav is DirectionNavigator.Outcome.Moved) {
            val region = nav.navigator.regions.single { r -> r.items.any { it.id == id } }
            path += region.direction
            nav = assertNotNull(nav.navigator.choose(region.direction))
        }
        return path
    }

    @Test
    fun backGoesFormListOuterListPaceAndThenThePhrasesAreAtTheRootWithTheChange() {
        val d = driver()
        d.touch(UiAction.Back)
        d.touch(UiAction.Back)
        d.touch(UiAction.SelectItem("fixo"))
        assertEquals(listOf("Fixo"), d.state.breadcrumb)
        d.touch(UiAction.OpenPace)
        d.touch(UiAction.OpenPhraseEditor)
        d.touch(UiAction.OpenPhraseGroup("fixo"))
        d.touch(UiAction.OpenPhraseGroup("dentro"))
        assertEquals("Dentro", d.editor.title)
        assertNotNull(d.edited(UiAction.HidePhrase("x", true)))
        d.touch(UiAction.EditPhrase("y"))
        val seen = List(5) {
            d.touch(UiAction.Back)
            d.state.editor?.let { it.title to (it.form != null) } ?: d.state.screen
        }
        assertEquals(listOf("Dentro" to false, "Fixo" to false, "" to false, AppScreen.PACE, AppScreen.PHRASES), seen)
        assertEquals(emptyList(), d.state.breadcrumb)
        assertEquals("fala y", d.run { touch(UiAction.SelectItem("fixo")); touch(UiAction.SelectItem("dentro")); ignores(UiAction.SelectItem("x")); touch(UiAction.SelectItem("y")); state.speaking })
    }

    @Test
    fun untilTheDiskIsReadNothingIsShownNorChanged() {
        for (storage in listOf(PhraseStorage.READING, PhraseStorage.UNREADABLE)) {
            val d = driver(storage = storage)
            assertEquals(PhraseEditorUi(storage), d.editor)
            d.ignores(UiAction.HidePhrase("a", true), UiAction.OpenPhraseGroup("g"), UiAction.EditPhrase("a"))
            d.touch(UiAction.Back)
            assertEquals(AppScreen.PACE, d.state.screen)
        }
        driver(storage = PhraseStorage.UNSAVED).run { assertNotNull(edited(UiAction.HidePhrase("a", true))) }
    }

    @Test
    fun opensOnlyFromPaceAndEditsOnlyWhileOpen() {
        val d = SessionDriver(tree = tree())
        d.session.onPhraseStorage(PhraseStorage.READY)
        d.ignores(UiAction.OpenPhraseEditor, UiAction.HidePhrase("a", true), UiAction.NewPhrase)
    }

    /** Quem cuida saiu e deixou a lista aberta: CIMA chega ao Painel rápido, também depois de um formulário salvo ou fechado. */
    @Test
    fun withTheListOpenTheGazeReachesTheQuickPanelAndRingsTheBell() {
        val inTheForm = listOf(UiAction.OpenPhraseGroup("g"), UiAction.EditPhrase("g0"))
        for (before in listOf(emptyList(), inTheForm + UiAction.Back, inTheForm + UiAction.SavePhrase("g0", "Banho", ""))) {
            val d = driver()
            before.forEach { d.touch(it) }
            d.center()
            assertEquals(emptyList(), d.look(Direction.LEFT, 3_000).filter { it != LOOK_AT_CENTER })
            d.center()
            assertNotNull(d.millisUntil(Direction.UP) { it == AppEffect.Cue(CueKind.SELECTED) }, "$before")
            assertEquals(AppScreen.QUICK_PANEL, d.state.screen)
            assertNotNull(d.millisUntil(Direction.UP) { it == AppEffect.RingBell })
        }
    }

    /** CIMA jogaria fora o que está digitado se abrisse o Painel rápido; a campainha pelo olhar continua, também em só toque. */
    @Test
    fun withTheFormOpenTheGazeOnlyRingsTheBell() {
        for (access in listOf(AppSettings().accessMode, AccessMode.TOUCH_ONLY)) {
            val d = driver(settings = AppSettings(accessMode = access))
            d.touch(UiAction.OpenPhraseGroup("g"))
            d.touch(UiAction.EditPhrase("g0"))
            val before = d.state.editor
            for (side in listOf(Direction.LEFT, Direction.RIGHT, Direction.DOWN)) {
                d.center()
                assertEquals(emptyList(), d.look(side, 3_000).filter { it != LOOK_AT_CENTER })
            }
            if (access == AccessMode.TOUCH_ONLY) d.session.onGazeAvailability(d.state.gaze)
            d.center()
            assertEquals(listOf<AppEffect>(AppEffect.RingBell), d.look(Direction.UP, 8_000).filter { it != LOOK_AT_CENTER })
            assertEquals(before, d.state.editor)
        }
    }
}
