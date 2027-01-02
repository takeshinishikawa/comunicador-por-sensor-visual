package io.github.takeshinishikawa.comunicador.ui.screens

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import io.github.takeshinishikawa.comunicador.core.model.AccessMode
import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.model.BellPhase
import io.github.takeshinishikawa.comunicador.core.model.BellState
import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.DirectionMode
import io.github.takeshinishikawa.comunicador.core.model.GazeAvailability
import io.github.takeshinishikawa.comunicador.core.model.GazeUnavailableReason
import io.github.takeshinishikawa.comunicador.core.model.PhraseText
import io.github.takeshinishikawa.comunicador.core.model.YesNoMapping
import io.github.takeshinishikawa.comunicador.core.port.PhraseStorage
import io.github.takeshinishikawa.comunicador.core.ui.AppScreen
import io.github.takeshinishikawa.comunicador.core.ui.AppUiState
import io.github.takeshinishikawa.comunicador.core.ui.BellHold
import io.github.takeshinishikawa.comunicador.core.ui.CalibrationUi
import io.github.takeshinishikawa.comunicador.core.ui.Draft
import io.github.takeshinishikawa.comunicador.core.ui.FaceMark
import io.github.takeshinishikawa.comunicador.core.ui.PhraseCopySummary
import io.github.takeshinishikawa.comunicador.core.ui.PhraseCopyUi
import io.github.takeshinishikawa.comunicador.core.ui.PhraseEditorItem
import io.github.takeshinishikawa.comunicador.core.ui.PhraseEditorUi
import io.github.takeshinishikawa.comunicador.core.ui.PhraseForm
import io.github.takeshinishikawa.comunicador.core.ui.PositionUi
import io.github.takeshinishikawa.comunicador.core.ui.Region
import io.github.takeshinishikawa.comunicador.core.ui.RegionItem
import io.github.takeshinishikawa.comunicador.core.ui.SelectionProgress
import kotlinx.coroutines.flow.MutableStateFlow
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Disposição com letra de verdade: 6" em retrato e paisagem, fonte do sistema normal, 1,3× e 2×. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "w1000dp-h1000dp-xhdpi")
class LayoutTest : UiHostTest() {
    private val available = GazeAvailability.Available
    private val noFace = GazeAvailability.Unavailable(GazeUnavailableReason.NO_FACE)

    private fun regions(labels: List<String>, titles: List<String>) =
        listOf(Direction.LEFT, Direction.RIGHT, Direction.UP).mapIndexed { i, direction ->
            Region(direction, titles[i], labels.drop(i * 4).take(4).map { RegionItem(it, it) })
        }

    private val short = regions(
        listOf("Água", "Dor", "Banheiro", "Frio", "Calor", "Respirar", "Desconforto", "Espera", "Sentimentos", "Mudar posição", "Chamar ajuda", "Algo errado"),
        listOf("Corpo", "Conforto", "Pessoas"),
    )
    private val long = regions(
        listOf(
            "Fale comigo, não sobre mim", "Quero mudar de posição", "Preciso ir ao banheiro", "Ajustar a máscara",
            "Desconforto no travesseiro", "Quero ficar sem companhia", "Está muito quente aqui", "Preciso de aspiração",
            "Repita o que você disse", "Estou pensando, espere", "Chame minha família agora", "Algo errado, venha rápido",
        ),
        listOf("Corpo e respiração", "Conforto no quarto", "Conversa e pedidos de ajuda"),
    )

    /** Como a sessão manda dentro de um nível: pedaços sem nome e "Voltar" como item de BAIXO. */
    private val inside = long.map { it.copy(title = "") } + Region(Direction.DOWN, "Voltar", listOf(RegionItem("@voltar", "Voltar")))

    private suspend fun noCredits() = emptyList<Credit>()

    /** Mostra cada caso em cada tamanho e escala, com o aviso já fechado ou, com [notice], aberto; os Ajustes, em cada uma de [parts]. */
    private fun forEachCase(
        cases: Map<String, AppUiState>,
        scales: List<Float> = listOf(1f, 1.3f),
        notice: Boolean = false,
        sizes: List<DpSize> = listOf(PORTRAIT, LANDSCAPE),
        pin: ScreenPin? = null,
        copy: PhraseFile? = null,
        voice: VoiceSetup? = null,
        parts: List<SettingsPart?> = listOf<SettingsPart?>(null) + SettingsPart.SECTIONS,
        check: ComposeUiTest.() -> List<String>,
    ) = runComposeUiTest {
        var phone by mutableStateOf(PORTRAIT)
        var scale by mutableStateOf(1f)
        var state by mutableStateOf(AppUiState(AppScreen.PHRASES))
        val problems = mutableListOf<String>()
        val place = ScreenPlace()
        val diagnosis = DiagnosisSetup({ emptyList() }, { true }) // com ele e os créditos, a parte App e celular tem todos os botões
        setContent { Phone(phone, scale) { ComunicadorScreen(state, {}, "0.1.7", diagnosis = diagnosis, pin = pin, copy = copy, voice = voice, credits = ::noCredits, place = place) } }
        if (!notice) onNodeWithText("Entendi").performClick()
        for (size in sizes) for (fontScale in scales) for ((name, case) in cases) {
            phone = size
            scale = fontScale
            state = case
            waitForIdle()
            for (part in if (case.screen == AppScreen.PACE) parts else listOf(null)) {
                place.part = part
                waitForIdle()
                problems += check().map { "$name, ${part?.title}, $size, fonte $fontScale×: $it" }
            }
        }
        assertTrue(problems.isEmpty(), problems.joinToString("\n", prefix = "${problems.size} problemas\n"))
    }

    private fun ComposeUiTest.bounds(description: String): Rect =
        onNodeWithContentDescription(description, substring = true).fetchSemanticsNode().boundsInRoot

    @Test
    fun twelvePhrasesAreWholeAndTouchable() = forEachCase(
        mapOf(
            "12 curtas" to AppUiState(AppScreen.PHRASES, short, gaze = available),
            "12 longas" to AppUiState(AppScreen.PHRASES, long, gaze = available),
            "12 longas como a sessão manda" to AppUiState(AppScreen.PHRASES, inside, gaze = available, breadcrumb = listOf("Dor")),
            "destaque sem rosto" to AppUiState(
                AppScreen.PHRASES, short, gaze = GazeAvailability.Unavailable(GazeUnavailableReason.NO_FACE), highlightText = "Dor forte na barriga",
            ),
            "12 longas com caminho, fala e campainha" to AppUiState(
                AppScreen.PHRASES, long, SelectionProgress(Direction.LEFT, 0.6f, armed = true), BellState(BellPhase.RINGING, 1L),
                gaze = available, speaking = "Água", breadcrumb = listOf("Dor", "Onde dói?", "Barriga"),
            ),
            "12 curtas com texto em destaque" to AppUiState(
                AppScreen.PHRASES, short, gaze = available, speaking = "Dor forte na barriga", highlightText = "Dor forte na barriga",
            ),
        ),
    ) { readingProblems() }

    /** O maior rótulo que o editor aceita, com palavras compridas de verdade, 4 em cada lado: quem usa o olhar não rola. */
    @Test
    fun theLongestLabelsOfTheEditorFitWithoutScrolling() {
        val labels = listOf(
            "Desconfortável com luz", "Trocar de acompanhante", "Fonoaudióloga hoje não", "Faltam os medicamentos",
            "Traqueostomia incomoda", "Formigamento na cabeça", "Fisioterapeuta de novo", "Levantar o travesseiro",
            "Fechem ar-condicionado", "Eletrocardiograma hoje", "Medicamentos atrasados", "Acompanhante mulher já",
        )
        val sides = regions(labels, listOf("", "", "")) + inside.last()
        forEachCase(mapOf("no limite" to AppUiState(AppScreen.PHRASES, sides, gaze = available, breadcrumb = listOf("Desconforto")))) {
            readingProblems() + onAllNodes(hasScrollAction()).fetchSemanticsNodes().map { "rola: ${it.boundsInRoot}" }
        }
        assertEquals(setOf(PhraseText.MAX_LABEL), labels.map { it.length }.toSet())
    }

    private fun item(label: String) = RegionItem("@$label", label)
    private fun side(direction: Direction, vararg labels: String) =
        Region(direction, labels.singleOrNull().orEmpty(), labels.map(::item))

    /** Os níveis do teclado de `:communication`, com as palavras no pior caso: 20 letras. */
    private fun keyboard(text: String, vararg regions: Region) =
        AppUiState(AppScreen.KEYBOARD, regions.toList(), gaze = available, draft = Draft(text, spoken = false))

    private val longWord = "institucionalizações" // 20 letras
    private val longDraft = "Quero que a fisioterapeuta venha amanhã cedo, antes do almoço, para falar comigo e com a minha família"
    private fun letters(range: CharRange) = range.map { "$it" }.toTypedArray()
    private fun home(text: String, first: String, second: String, third: String) = keyboard(
        text, side(Direction.LEFT, *letters('a'..'m')), side(Direction.UP, *letters('n'..'z')), side(Direction.RIGHT, first),
        side(Direction.DOWN, "Falar", "Outras palavras", second, third, "Apagar").copy(title = "Falar e mais"),
    )
    private val back = side(Direction.DOWN, "Voltar")
    private val keyboardCases = mapOf(
        "teclado vazio" to keyboard(
            "", side(Direction.LEFT, *letters('a'..'m')), side(Direction.UP, *letters('n'..'z')), side(Direction.RIGHT, "eu"),
            side(Direction.DOWN, "Voltar às frases", "Outras palavras", "não", "você").copy(title = "Falar e mais"),
        ),
        "teclado" to home("Quero ir ao banh", "banheiro", "banho", "banheira"),
        "teclado com palavras de 20 letras" to home("Instituciona", longWord, longWord, longWord),
        "letras em grupos" to keyboard("Qu", side(Direction.LEFT, "a"), side(Direction.UP, *letters('b'..'h')), side(Direction.RIGHT, *letters('i'..'m')), back),
        "duas letras" to keyboard("Qu", side(Direction.LEFT, "p"), side(Direction.RIGHT, "q"), back),
        "falar e mais" to keyboard("Oi", side(Direction.LEFT, "Falar"), side(Direction.UP, "Outras palavras", longWord, "banho"), side(Direction.RIGHT, "Apagar"), back),
        "teclado depois da fala" to keyboard(
            "Quero ir ao banheiro", side(Direction.LEFT, *letters('a'..'m')), side(Direction.UP, *letters('n'..'z')), side(Direction.RIGHT, "eu"),
            side(Direction.DOWN, "Falar", "Voltar às frases", "Apagar").copy(title = "Falar e mais"),
        ),
        "falar e mais depois da fala" to
            keyboard("Oi", side(Direction.LEFT, "Falar"), side(Direction.UP, "Voltar às frases"), side(Direction.RIGHT, "Apagar"), back),
        "outras palavras" to keyboard("Oi", side(Direction.LEFT, longWord), side(Direction.UP, longWord, "Limpar", "instituciona"), side(Direction.RIGHT, longWord), back),
        "limpar" to keyboard("Oi", side(Direction.LEFT, "Limpar tudo"), side(Direction.RIGHT, "Não limpar"), back),
        "sem rosto" to home("Quero", "ir", "que", "falar").copy(gaze = GazeAvailability.Unavailable(GazeUnavailableReason.NO_FACE)),
        "pede o meio, com campainha" to home("Quero ir ao banheiro", "agora", "e", "de").copy(bellHold = BellHold(0.4f)),
        "falando" to home("Quero ir ao banheiro", "eu", "não", "você").copy(speaking = "Quero ir ao banheiro"),
        "a voz falhou" to home("Quero ir ao banheiro", "eu", "não", "você").copy(highlightText = "Quero ir ao banheiro"),
        "a voz falhou sem rosto" to home("Quero ir ao banheiro", "eu", "não", "você").copy(highlightText = "Quero ir ao banheiro", gaze = noFace),
        "a voz falhou com campainha" to home("Quero ir ao banheiro", "eu", "não", "você").copy(highlightText = "Quero ir ao banheiro", bellHold = BellHold(0.4f)),
        "uma frase falhou" to home("Quero ir ao banheiro", "eu", "não", "você").copy(highlightText = "Preciso de ajuda"),
        "uma frase falhou sem rosto" to home("Quero ir ao banheiro", "eu", "não", "você").copy(highlightText = "Preciso de ajuda", gaze = noFace),
    )

    /** A voz falhou no teclado: o texto aparece em destaque, com o estado do olhar que houver, e nunca passa pelo rascunho. */
    @Test
    fun aFailedSpeechIsHighlightedOnTheKeyboardAndNeverHidesTheDraft() {
        for ((name, case) in keyboardCases.filterKeys { "falhou" in it }) forEachCase(mapOf(name to case), scales = listOf(1f, 1.3f, 2f)) {
            val problems = mutableListOf<String>()
            fun within(tag: String) = onNode(hasText("", substring = true) and hasAnyAncestor(hasTestTag(tag)), useUnmergedTree = true)
                .assertIsDisplayed().fetchSemanticsNode().config[SemanticsProperties.Text].single().text
            if (within(HIGHLIGHT_TAG) != case.highlightText) problems += "destaque: ${within(HIGHLIGHT_TAG)}"
            val middle = within(DRAFT_TAG)
            if (!"Quero ir ao banheiro".endsWith(middle.removePrefix("…"))) problems += "no meio: $middle"
            val calm = case.gaze == available && case.bellHold == null
            val other = case.highlightText != case.draft?.text
            val written = onAllNodesWithContentDescription("Texto escrito: ", substring = true).fetchSemanticsNodes()
                .flatMap { it.config[SemanticsProperties.ContentDescription] }
            if (written.any { it != "Texto escrito: Quero ir ao banheiro" }) problems += "anunciado: $written"
            if (calm && other && written.size != 1) problems += "rascunho fora da faixa"
            problems
        }
    }

    @Test
    fun everyLevelOfTheKeyboardIsWholeAndTouchable() = forEachCase(keyboardCases, scales = listOf(1f, 1.3f, 2f)) { readingProblems() }

    /** O texto comprido: o fim dele no meio, e ele inteiro (rolando, se preciso) na faixa de cima. */
    @Test
    fun aLongDraftShowsItsEndInTheMiddleAndIsWholeOnTop() = forEachCase(
        mapOf("rascunho comprido" to home(longDraft, "agora", "e", "de")), scales = listOf(1f, 1.3f, 2f),
    ) {
        onNodeWithContentDescription("Texto escrito: $longDraft").assertIsDisplayed()
        val shown = onNode(hasAnyAncestor(hasTestTag(DRAFT_TAG)), useUnmergedTree = true).fetchSemanticsNode()
            .config[SemanticsProperties.Text].single().text
        if (longDraft.endsWith(shown.removePrefix("…")) && shown.length > 1) emptyList() else listOf("no meio: $shown")
    }

    @Test
    fun theKeyboardKeepsItsSidesInPlaceAndTheMiddleUntouchable() {
        val places = mutableMapOf<String, MutableSet<Rect>>()
        forEachCase(keyboardCases) {
            val problems = mutableListOf<String>()
            val middle = onNodeWithTag(CENTER_TAG).fetchSemanticsNode().boundsInRoot
            val left = bounds("Esquerda: ")
            val phrases = 76 * density.density // largura do meio nas frases, em pé
            if (middle.width <= phrases) problems += "meio estreito: ${middle.width}"
            if (left.right > middle.left) problems += "esquerda sobre o meio"
            onAllNodes(hasClickAction()).fetchSemanticsNodes().forEach { if (it.boundsInRoot.overlaps(middle)) problems += "toque no meio: ${it.config}" }
            places.getOrPut("${middle.width}") { mutableSetOf() } += middle
            problems
        }
        assertTrue(places.size == 2 && places.values.all { it.size == 1 }, "o meio mudou de lugar: $places")
    }

    @Test
    fun everyReasonForTheGazeBeingOffFitsOnEveryScreen() {
        val reasons = GazeUnavailableReason.entries.map { GazeAvailability.Unavailable(it) }
        val cases = listOf(AppScreen.PHRASES, AppScreen.QUICK_PANEL, AppScreen.PAUSE).flatMap { screen ->
            (reasons + GazeAvailability.Starting).map { gaze -> "$screen $gaze" to AppUiState(screen, short, gaze = gaze) }
        }
        forEachCase(cases.toMap()) { readingProblems() }
    }

    /**
     * O olhar travado: a mensagem, o guia e o ponto aparecem inteiros sem mexer em nada, e o ponto está onde a calibração o mostra. O centro
     * refeito ali vale para todas as telas; olhado mais embaixo, o meio das outras seria lido como CIMA.
     */
    @Test
    fun theLockedGazeShowsInTheMiddleMovesNothingAndLooksWhereTheCalibrationDid() = runComposeUiTest {
        val lost = GazeAvailability.Unavailable(GazeUnavailableReason.OUT_OF_PLACE)
        val face = FaceMark(0.02f, 0.05f, 0.29f, 0.41f)
        val guide = PositionUi("O celular saiu do lugar. Ponha na frente do rosto.", mold = face, outline = FaceMark(-0.4f, 0.3f, 0.35f, 0.5f), arrow = Direction.RIGHT)
        val positions = listOf(
            PositionUi("Olhe para o meio.", Direction.CENTER), PositionUi("Olhe para cima.", Direction.UP), guide,
            guide.copy(message = "Ponha o celular na frente do rosto.", offersCalibration = true), guide.copy(outline = null, arrow = null),
        )
        val screens = keyboardCases.filterKeys { it == "teclado" || it == "teclado vazio" } + mapOf(
            "frases" to AppUiState(AppScreen.PHRASES, short, gaze = available),
            "frases longas num nível" to AppUiState(AppScreen.PHRASES, inside, gaze = available, breadcrumb = listOf("Dor")),
            "painel" to AppUiState(AppScreen.QUICK_PANEL, gaze = available),
            "pausa" to AppUiState(AppScreen.PAUSE, gaze = available),
            "frases com destaque" to AppUiState(AppScreen.PHRASES, short, gaze = available, highlightText = "Dor forte na barriga"),
        )
        var phone by mutableStateOf(PORTRAIT)
        var scale by mutableStateOf(1f)
        var state by mutableStateOf(AppUiState(AppScreen.PHRASES))
        var position by mutableStateOf<PositionUi?>(null)
        val problems = mutableListOf<String>()
        setContent { Phone(phone, scale) { ComunicadorScreen(state, {}, "0.1.7", position = position) } }
        onNodeWithText("Entendi").performClick()
        fun show(next: AppUiState, place: PositionUi?) {
            state = next
            position = place
            waitForIdle()
        }
        fun point(at: Direction) = onNodeWithContentDescription(targetDescription(at)).fetchSemanticsNode().boundsInRoot
        fun touchable() = onAllNodes(hasClickAction()).fetchSemanticsNodes().map { it.boundsInRoot }
        for (size in listOf(PORTRAIT, LANDSCAPE)) for (fontScale in listOf(1f, 1.3f, 2f)) {
            phone = size
            scale = fontScale
            val calibrated = listOf(Direction.CENTER, Direction.UP).associateWith {
                show(AppUiState(AppScreen.CALIBRATION, calibration = CalibrationUi(it, "Olhe")), null)
                point(it)
            }
            for ((name, screen) in screens) {
                show(screen, null)
                val before = touchable()
                for (place in positions) {
                    show(screen.copy(gaze = lost), place)
                    val case = "$name, $size, fonte $fontScale×, ${place.message}"
                    problems += readingProblems().map { "$case: $it" }
                    if (!touchable().containsAll(before)) problems += "$case: os alvos mudaram"
                    val message = onNodeWithText(place.message).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
                    val look = place.look ?: continue
                    if (point(look) != calibrated[look]) problems += "$case: ponto em ${point(look)}, e na calibração em ${calibrated[look]}"
                    if (message.overlaps(point(look))) problems += "$case: a mensagem está no ponto"
                }
            }
        }
        assertTrue(problems.isEmpty(), problems.joinToString("\n", prefix = "${problems.size} problemas\n"))
    }

    /**
     * O convite de calibrar e a calibração que falhou, com a posição ao vivo: cada linha inteira e à vista sem rolar, o resto inteiro quando
     * rolado, e nenhum botão muda de lugar quando a linha muda ou some. Textos de `InviteKind`, `Placement` e `PhoneAdvice`.
     */
    @Test
    fun theLivePlacementIsWholeAndMovesNoButton() = runComposeUiTest {
        val mold = FaceMark(0f, 0f, 0.29f, 0.41f)
        val lines = listOf(
            PositionUi("O celular está baixo ou inclinado. Se der, ponha na altura dos olhos, reto.", mold = mold, outline = mold),
            PositionUi("Não vejo o rosto. Ponha o celular de frente para a pessoa.", mold = mold),
            PositionUi("Ponha o celular na frente do rosto.", mold = mold, outline = FaceMark(-0.4f, 0.3f, 0.35f, 0.5f), arrow = Direction.LEFT),
            PositionUi("Posição boa. Toque em Calibrar.", mold = mold, outline = FaceMark(0f, 0f, 0.27f, 0.38f)),
        )
        val invite = Invite(
            "Para quem cuida: falta calibrar o olhar.", "Calibrar", {}, {}, showsPlacement = true,
            details = listOf(
                "Prenda o celular num suporte firme, com cordão de segurança.", "Nunca no corpo, no travesseiro nem em cima do rosto.",
                "Distância do rosto: 35 a 50 cm.", "Deixe a luz de frente para a pessoa, não atrás dela.",
                "A voz diz para onde olhar e leva menos de meio minuto.",
            ),
        )
        fun failed(message: String, vararg weak: Direction) =
            AppUiState(AppScreen.CALIBRATION, calibration = CalibrationUi(null, message, failed = true, weakSides = weak.toSet()))
        val screens = mapOf(
            "convite" to AppUiState(AppScreen.PHRASES, short, gaze = GazeAvailability.Unavailable(GazeUnavailableReason.NOT_CALIBRATED)),
            "falhou" to failed("Não consegui ver bem os olhos. Confira a luz e a posição do celular."),
            "falhou pelos lados" to failed("Alguns lados ficaram fracos. Olhe bem para a borda da tela.", Direction.LEFT, Direction.RIGHT),
        )
        val placement = MutableStateFlow<PositionUi?>(null)
        var phone by mutableStateOf(PORTRAIT)
        var scale by mutableStateOf(1f)
        var state by mutableStateOf(screens.values.first())
        val problems = mutableListOf<String>()
        setContent { Phone(phone, scale) { ComunicadorScreen(state, {}, "0.1.7", invite, placement = placement) } }
        onNodeWithText("Entendi").performClick()
        fun show(line: PositionUi?) {
            placement.value = line
            mainClock.advanceTimeByFrame()
            waitForIdle()
        }
        // Sem rolar: o que está fora da rolagem não pode se mexer.
        fun buttons() = onAllNodes(hasClickAction()).fetchSemanticsNodes().map { it.boundsInRoot }
        for (size in listOf(PORTRAIT, LANDSCAPE, SMALL)) for (fontScale in listOf(1f, 1.3f, 2f)) for ((name, screen) in screens) {
            if (size == SMALL && fontScale == 2f) continue // um parágrafo do convite fica mais alto que a área que rola
            phone = size
            scale = fontScale
            state = screen
            show(null)
            val before = buttons()
            for (line in lines) {
                show(line)
                val case = "$name, $size, fonte $fontScale×, ${line.message}"
                if (buttons() != before) problems += "$case: os botões mudaram"
                onNodeWithText(line.message).assertIsDisplayed()
            }
            for (line in lines) {
                show(line)
                problems += readingProblems(scrolls = true).map { "$name, $size, fonte $fontScale×, ${line.message}: $it" }
            }
        }
        assertTrue(problems.isEmpty(), problems.joinToString("\n", prefix = "${problems.size} problemas\n"))
    }

    /** O aviso do aparelho cabe inteiro no lugar da faixa de estado, com Fechar à parte, e nenhum outro alvo se mexe. */
    @Test
    fun theDeviceAlertFitsInThePlaceOfTheStatusAndMovesNothing() = runComposeUiTest {
        val fix = {}
        // Os textos de `AlertKind` (`:safety`), que este módulo não vê: os mais compridos, com e sem conserto.
        val alerts = listOf(
            AlertNotice("Ainda sem som. Desligue o Não Perturbe ou aumente o alarme nos ajustes.", true, fix) {},
            AlertNotice("Campainha e voz sem som. Toque aqui para aumentar o volume.", true, fix) {},
            AlertNotice("Campainha sem som. Toque aqui para aumentar o volume.", true, fix) {},
            AlertNotice("Celular sem voz em português. Toque aqui para resolver.", true, fix) {},
            AlertNotice("A voz do celular não respondeu. Toque aqui para resolver.", true, fix) {},
            AlertNotice("Celular sem voz em português. O botão está nos Ajustes.", true, null) {},
            AlertNotice("Voz sem som. Toque aqui para aumentar o volume.", true, fix) {},
            AlertNotice("Celular muito quente. Ele pode desligar. Deixe em lugar fresco.", true, null) {},
            AlertNotice("Carregador desconectado. Confira o cabo e a tomada.", false, null) {},
            // E os de `BellTestStep`.
            AlertNotice("Fora da tomada. Toque aqui para testar a campainha.", false, fix) {},
            AlertNotice("Não ouviu? Toque aqui para tocar mais alto.", false, fix) {},
            AlertNotice("Está no volume máximo. Deixe o celular mais perto.", false, null) {},
            AlertNotice("Campainha sem som. Aumente o volume do alarme nos ajustes do celular.", false, null) {},
        )
        val screens = keyboardCases + mapOf(
            "frases" to AppUiState(AppScreen.PHRASES, short, gaze = available),
            "frases sem rosto" to AppUiState(AppScreen.PHRASES, short, gaze = noFace),
            "frases num nível, falando" to AppUiState(AppScreen.PHRASES, inside, gaze = available, speaking = "Água", breadcrumb = listOf("Dor", "Onde dói?")),
            "frases com botão de voltar, falando" to AppUiState(
                AppScreen.PHRASES, short.map { it.copy(items = it.items.take(2)) } + Region(Direction.DOWN, "", listOf(RegionItem("x", "Costas"))), gaze = available, speaking = "Água", breadcrumb = listOf("Dor"),
            ),
            "destaque" to AppUiState(AppScreen.PHRASES, short, gaze = available, highlightText = "Dor forte na barriga"),
            "destaque sem rosto" to AppUiState(AppScreen.PHRASES, short, gaze = noFace, highlightText = "Dor forte na barriga"),
            "painel" to AppUiState(AppScreen.QUICK_PANEL, gaze = available),
            "pausa com campainha" to AppUiState(AppScreen.PAUSE, bell = BellState(BellPhase.RINGING, 1L), gaze = available),
            "calibração" to AppUiState(AppScreen.CALIBRATION, calibration = CalibrationUi(Direction.UP, "Olhe para cima")),
            "editor de frases" to editing(PhraseEditorUi(PhraseStorage.READING)),
            "formulário do editor" to editing(PhraseEditorUi(PhraseStorage.READY, "Espera", form = PhraseForm("a", "Ajustar a máscara", "Quero ajustar."))),
        )
        var phone by mutableStateOf(PORTRAIT)
        var scale by mutableStateOf(1f)
        var state by mutableStateOf(AppUiState(AppScreen.PHRASES))
        var alert by mutableStateOf<AlertNotice?>(null)
        val problems = mutableListOf<String>()
        setContent { Phone(phone, scale) { ComunicadorScreen(state, {}, "0.1.7", alert = alert) } }
        onNodeWithText("Entendi").performClick()
        for (size in listOf(PORTRAIT, LANDSCAPE)) for (fontScale in listOf(1f, 1.3f, 2f)) for ((name, screen) in screens) {
            phone = size
            scale = fontScale
            state = screen
            alert = null
            waitForIdle()
            val scrolls = screen.editor?.form != null // o formulário rola para ser conferido: só o que está fora dele não pode se mexer
            val targets = if (scrolls) hasClickAction() and !hasAnyAncestor(hasScrollAction()) else hasClickAction()
            val before = onAllNodes(targets).fetchSemanticsNodes().map { it.boundsInRoot }
            for (shown in alerts) {
                alert = shown
                waitForIdle()
                val case = "$name, $size, fonte $fontScale×, ${shown.message}"
                val expected = shown.fits(screen)
                if (onAllNodes(hasText(shown.message)).fetchSemanticsNodes().isNotEmpty() != expected) problems += "$case: à mostra devia ser $expected"
                problems += readingProblems(scrolls).map { "$case: $it" }
                if (!onAllNodes(targets).fetchSemanticsNodes().map { it.boundsInRoot }.containsAll(before)) problems += "$case: os alvos mudaram"
            }
        }
        assertTrue(problems.isEmpty(), problems.joinToString("\n", prefix = "${problems.size} problemas\n"))
    }

    @Test
    fun theOtherScreensAreWholeToo() = forEachCase(
        YesNoMapping.entries.associate {
            "painel $it" to AppUiState(AppScreen.QUICK_PANEL, gaze = available, bellHold = BellHold(0.5f), settings = AppSettings(yesNo = it))
        } + mapOf(
            "pausa" to AppUiState(AppScreen.PAUSE, gaze = available),
            "pausa com campainha" to AppUiState(AppScreen.PAUSE, bell = BellState(BellPhase.SILENT_WAIT, 1L), gaze = available),
        ) + (Direction.entries - Direction.UNKNOWN).associate {
            "calibração $it" to AppUiState(AppScreen.CALIBRATION, calibration = CalibrationUi(it, "Olhe para o ponto até ele mudar de lugar"))
        },
        scales = listOf(1f, 1.3f, 2f),
    ) { readingProblems() }

    /** Não rola: quem não vê o fim do aviso não sabe que falta ler. */
    @Test
    fun theNoticeIsWholeWithoutScrolling() = forEachCase(
        mapOf("aviso" to AppUiState(AppScreen.PHRASES, short, gaze = available)),
        scales = listOf(1f, 1.3f, 2f),
        notice = true,
    ) {
        onNodeWithText(NOTICE_TEXT).assertIsDisplayed()
        readingProblems()
    }

    /** Ajustes e resultado da calibração podem rolar; cada texto e botão, trazido à vista, está inteiro. */
    @Test
    fun paceAndCalibrationResultAreWholeWhenScrolled() = forEachCase(
        mapOf(
            "ajustes" to AppUiState(AppScreen.PACE, gaze = available),
            "ajustes com a voz no mínimo" to AppUiState(AppScreen.PACE, gaze = available, settings = AppSettings(speechRate = 0.5f, speechPitch = 0.7f)),
            "calibração começando" to AppUiState(AppScreen.CALIBRATION),
            "calibração com lados fracos" to AppUiState(
                AppScreen.CALIBRATION,
                calibration = CalibrationUi(null, "Pronto. O olhar para cima e para baixo saiu fraco.", weakSides = setOf(Direction.UP, Direction.DOWN)),
            ),
            "calibração falhou" to AppUiState(
                AppScreen.CALIBRATION,
                calibration = CalibrationUi(
                    null, "Não consegui ver seus olhos. Ajuste a luz e a posição do celular.", failed = true,
                    weakSides = setOf(Direction.UP, Direction.DOWN, Direction.LEFT, Direction.RIGHT),
                ),
            ),
        ),
        scales = listOf(1f, 1.3f, 2f),
    ) { readingProblems(scrolls = true) }

    @Test
    fun paceIsWholeWithTheAppLooseOnTheScreen() = paceIsWhole(pinned = false)

    @Test
    fun paceIsWholeWithTheAppPinnedToTheScreen() = paceIsWhole(pinned = true)

    private fun paceIsWhole(pinned: Boolean) = forEachCase(
        mapOf("ajustes" to AppUiState(AppScreen.PACE, gaze = available)),
        scales = listOf(1f, 1.3f, 2f),
        pin = ScreenPin(pinned) {},
        parts = listOf(SettingsPart.PHONE),
    ) { readingProblems(scrolls = true) }

    /** Lado a lado só com letra normal e largura para os três; senão, um embaixo do outro, com a largura toda. */
    @Test
    fun theButtonsOfThePaceStackWhenTheLetterGrowsOrThePhoneIsNarrow() {
        fun ComposeUiTest.stacked(one: String, other: String) =
            onNodeWithText(other, substring = true).fetchSemanticsNode().positionInRoot.y > onNodeWithText(one, substring = true).fetchSemanticsNode().positionInRoot.y
        for ((size, scale, expected) in listOf(
            Triple(PORTRAIT, 1f, false to false), Triple(SMALL, 1f, false to true), Triple(PORTRAIT, 1.3f, true to true), Triple(LANDSCAPE, 2f, true to true),
        )) forEachCase(mapOf("ajustes" to AppUiState(AppScreen.PACE, gaze = available)), scales = listOf(scale), sizes = listOf(size), parts = listOf(null)) {
            val seen = stacked("Editar frases", "Calibrar o olhar de novo") to stacked("Rápido", "Calmo")
            if (seen == expected) emptyList() else listOf("dois e três botões empilhados: $seen")
        }
    }

    /** Os textos mais compridos de `InviteKind` (`:app`): com o botão, e com o app fixado, quando o botão dá lugar à explicação. */
    private val noVoice = "Este celular não tem a voz em português. Sem ela, o comunicador só apita e mostra o texto. "

    @Test
    fun paceIsWholeWithTheVoiceMissing() = paceIsWholeWith(
        VoiceSetup(
            noVoice + "Toque em Baixar a voz e, na lista, escolha português (Brasil). Precisa de internet só para baixar.",
            problem = LONGEST_PROBLEM, action = "Abrir os ajustes de voz", asked = 0, bell = BellTestButton("Campainha sem som. Aumente o volume do alarme nos ajustes do celular.") {},
        ) {},
    )

    @Test
    fun paceIsWholeWithTheVoiceMissingAndTheAppPinned() = paceIsWholeWith(
        VoiceSetup(
            noVoice + "Toque em Abrir a loja e instale o app de voz do Google. Depois volte aqui. Solte o app antes: volte aos ajustes e abra App e celular.",
            problem = LONGEST_PROBLEM, action = null, asked = 0, bell = BellTestButton("Está no volume máximo. Deixe o celular mais perto.") {},
        ) {},
    )

    private fun paceIsWholeWith(voice: VoiceSetup) = forEachCase(
        mapOf("ajustes" to AppUiState(AppScreen.PACE, gaze = available)),
        scales = listOf(1f, 1.3f, 2f),
        voice = voice,
        parts = listOf(null, SettingsPart.VOICE),
    ) { readingProblems(scrolls = true) }

    /**
     * A lista e o texto de uma licença, com a campainha à vista. Na fonte 2×, só em pé: deitado, um componente é mais alto que a área que rola. Um
     * endereço não tem espaço onde quebrar, e na 2× ele quebra.
     */
    @Test
    fun theCreditsAndALicenseAreWholeWhenScrolled() = runComposeUiTest {
        val text = "Licença de exemplo, com várias linhas de texto para rolar.\n\n".repeat(40).trim()
        val credits = listOf(
            Credit("AndroidX (Compose, CameraX, Media3 e outras)", "Apache-2.0", "Copyright 2019 The Android Open Source Project", "Telas, câmera e ligação com o Android.", text),
            Credit("libc++, libc++abi e libunwind (LLVM)", "Apache-2.0 WITH LLVM-exception", "Copyright (c) 2009-2019 by the contributors listed in CREDITS.TXT", "Peças básicas da linguagem em que o MediaPipe é escrito.", text),
            Credit("Eigen", "MPL-2.0", "Copyright (C) 2008 Gael Guennebaud", "Contas com matrizes. O código-fonte é livre:\ngitlab.com/libeigen/eigen", text),
        )
        var phone by mutableStateOf(PORTRAIT)
        var scale by mutableStateOf(1f)
        setContent { Phone(phone, scale) { ComunicadorScreen(AppUiState(AppScreen.PACE, gaze = available), {}, "0.1.7", credits = { credits }) } }
        onNodeWithText("Entendi").performClick()
        openPart(SettingsPart.CREDITS)
        val problems = mutableListOf<String>()
        for ((size, fontScale) in listOf(SMALL to 1f, PORTRAIT to 1f, PORTRAIT to 1.3f, PORTRAIT to 2f, LANDSCAPE to 1f, LANDSCAPE to 1.3f)) {
            phone = size
            scale = fontScale
            waitForIdle()
            fun check(what: String) {
                problems += readingProblems(scrolls = true).filterNot { fontScale == 2f && "palavra partida" in it && ("github.com" in it || "gitlab.com" in it) }.map { "$what, $size, $fontScale×: $it" }
                onNodeWithText("Campainha").assertIsDisplayed()
            }
            check("lista")
            onNodeWithText("Eigen").performScrollTo().performClick()
            check("licença")
            onNodeWithText("Voltar à lista").performClick()
        }
        assertTrue(problems.isEmpty(), problems.joinToString("\n", prefix = "${problems.size} problemas\n"))
    }

    /** As linhas mais compridas de `Diagnosis.lines()` e da medição (`:app`). Na fonte 2×, só em pé, e em 320 dp só o relatório; nela a versão, sem espaço onde quebrar, pode quebrar. */
    @Test
    fun theDiagnosisIsWholeWhenScrolled() = runComposeUiTest {
        val report = listOf(
            "Comunicador 0.1.12345-9537b14", "Celular: Xiaomi 2311DRK48G, Android 16", "Aberto há 123 h 59 min. Abriu depois de uma falha: não",
            "Tempo para escolher: 1,0 s. Direções: só cima e baixo", "Campainha: 123 pelo olhar, 123 por toque, 1 retomada depois de uma falha",
            "Campainha que parou sem ninguém silenciar: 123", "Voz em português: não respondeu. Frases que não saíram em voz: 123",
            "Olhar: desligado, o app falhou várias vezes", "Calibração: serve, mas olhar para baixo está fraco", "Quadros por segundo agora: 28,5",
            "Leitura do rosto: metade em até 121 ms, 95% em até 135 ms",
            "Posição agora: rosto a 42 cm (estimativa), 12° para baixo, 13° para a esquerda", "Luz no celular: 12345 lux", "Bateria: 100%. Na tomada: não",
            "Calor do celular: quente demais, pode desligar", "Falhas desde que abriu: câmera 123, leitura do rosto 123, outras peças 123",
        )
        val measured = listOf(
            "Distância do meio (0 = meio, 1 = borda): vertical 0,31, horizontal 0,05", "Abertura do olho: meio 0,30, baixo 0,18, mais fechado 0,05",
            "Conta desde o último Zerar, só nas frases, no sim ou não e na pausa. Não é gravada: some ao fechar o app.",
        )
        val measurement = TestMeasurement(measured, false, {}, listOf("Forçar queda" to {})) {}
        var phone by mutableStateOf(PORTRAIT)
        var scale by mutableStateOf(1f)
        var whole by mutableStateOf(true)
        var copies = true
        setContent {
            Phone(phone, scale) {
                ComunicadorScreen(AppUiState(AppScreen.PACE, gaze = available), {}, "0.1.7", diagnosis = DiagnosisSetup({ report }, { copies }, measurement.takeIf { whole }))
            }
        }
        onNodeWithText("Entendi").performClick()
        openPart(SettingsPart.DIAGNOSIS)
        val problems = mutableListOf<String>()
        for ((size, fontScale) in listOf(SMALL to 1f, SMALL to 1.3f, SMALL to 2f, PORTRAIT to 1f, PORTRAIT to 1.3f, PORTRAIT to 2f, LANDSCAPE to 1f, LANDSCAPE to 1.3f)) {
            phone = size
            scale = fontScale
            whole = size != SMALL || fontScale < 2f
            copies = !copies // as duas respostas
            onNodeWithText("Copiar relatório").performScrollTo().performClick()
            waitForIdle()
            problems += readingProblems(scrolls = true).filterNot { fontScale == 2f && "palavra partida" in it && "9537b14" in it }.map { "$size, $fontScale×: $it" }
            onNodeWithText("Campainha").assertIsDisplayed()
        }
        assertTrue(problems.isEmpty(), problems.joinToString("\n", prefix = "${problems.size} problemas\n"))
    }

    private fun paceIsWholeWith(copy: PhraseCopyUi) = forEachCase(
        mapOf("ajustes" to AppUiState(AppScreen.PACE, gaze = available)),
        scales = listOf(1f, 1.3f, 2f),
        copy = PhraseFile(copy, {}, {}, {}, {}),
        parts = listOf(SettingsPart.COPY),
    ) { readingProblems(scrolls = true) }

    @Test
    fun paceIsWholeWithTheCopyOfThePhrases() = paceIsWholeWith(PhraseCopyUi())

    @Test
    fun paceIsWholeWithTheLongestAnswerAboutTheCopy() = paceIsWholeWith(
        PhraseCopyUi(
            message = "As frases e os ajustes do arquivo estão no app, mas o celular não conseguiu guardar: valem só até fechar o app. Veja se falta espaço no celular.",
            failed = true,
        ),
    )

    /** O resumo com tudo mudando de uma vez. */
    @Test
    fun paceIsWholeWithTheSummaryOfTheCopy() = paceIsWholeWith(
        PhraseCopyUi(
            summary = PhraseCopySummary(
                "2027-01-01", 123, 45, samePhrases = false,
                AppSettings(4_000, DirectionMode.TWO_HORIZONTAL, AccessMode.TOUCH_ONLY, YesNoMapping.RIGHT_YES, 1.5f, 0.7f, 4_000, 30),
            ),
        ),
    )

    private fun line(label: String, spoken: String?, hidden: Boolean = false, fixed: Boolean = false, moves: Boolean = true) = PhraseEditorItem(
        label, label, spoken, hidden, isGroup = spoken == null, canEdit = spoken != null && !fixed, canHide = !hidden && !fixed, canMoveUp = moves, canMoveDown = moves,
    )

    private fun editing(ui: PhraseEditorUi) = AppUiState(AppScreen.PHRASE_EDITOR, gaze = available, editor = ui)
    private val everyone = listOf("Estou pensando", "Repete", "Não sei", "Mudar posição")

    @Test
    fun thePhraseEditorIsWholeWhenScrolled() = forEachCase(
        mapOf(
            "lista" to editing(
                PhraseEditorUi(
                    PhraseStorage.UNSAVED, "Desconforto", canAdd = true, moved = everyone, saved = "Ajustar a máscara",
                    items = listOf(
                        line("Ajustar a máscara", "Preciso ajustar a máscara agora, por favor."), line("Coceira", "Estou com coceira.", hidden = true),
                        line("Cabeça", null), line("Frio", "Frio"),
                    ),
                ),
            ),
            "lista cheia" to editing(PhraseEditorUi(PhraseStorage.READY, "Desconforto", isFull = true, items = listOf(line("Frio", "Estou com frio.")))),
            "tela inicial" to editing(
                PhraseEditorUi(PhraseStorage.READY, items = listOf(line("Sentimentos", null, moves = false), line("Sim", "Sim.", fixed = true, moves = false))),
            ),
            "lendo" to editing(PhraseEditorUi(PhraseStorage.READING)),
            "sem ler" to editing(PhraseEditorUi(PhraseStorage.UNREADABLE)),
            "nova" to editing(PhraseEditorUi(PhraseStorage.READY, "Espera", form = PhraseForm(null, moves = everyone))),
            "editando" to editing(PhraseEditorUi(PhraseStorage.READY, "Espera", form = PhraseForm("a", "Ajustar a máscara", "Preciso ajustar a máscara agora, por favor."))),
        ),
        scales = listOf(1f, 1.3f, 2f),
    ) { readingProblems(scrolls = true) }

    /** Num celular de 320 dp, sem cortar. Na fonte 2×, só o que não tem parágrafo mais alto que a área que rola. */
    @Test
    fun theCaregiverScreensAreWholeOnASmallPhone() {
        val lines = listOf(line("Ajustar a máscara", "Preciso ajustar a máscara agora."), line("Coceira", "Estou com coceira.", hidden = true), line("Cabeça", null))
        val cases = mapOf(
            "ajustes" to AppUiState(AppScreen.PACE, gaze = available),
            "editor" to editing(PhraseEditorUi(PhraseStorage.READY, "Desconforto", canAdd = true, saved = "Ajustar a máscara", items = lines)),
            "formulário" to editing(PhraseEditorUi(PhraseStorage.READY, "Espera", form = PhraseForm("a", "Ajustar a máscara", "Preciso ajustar a máscara agora."))),
            "calibração falhou" to AppUiState(
                AppScreen.CALIBRATION,
                calibration = CalibrationUi(null, "Não consegui ver seus olhos. Ajuste a luz e a posição do celular.", failed = true, weakSides = setOf(Direction.LEFT, Direction.RIGHT)),
            ),
        )
        forEachCase(cases, scales = listOf(1f, 1.3f, 2f), sizes = listOf(SMALL)) { readingProblems(scrolls = true) }
        val warned = editing(PhraseEditorUi(PhraseStorage.UNSAVED, "Desconforto", canAdd = true, moved = everyone, items = lines))
        forEachCase(
            mapOf("editor com avisos" to warned, "editor sem ler" to editing(PhraseEditorUi(PhraseStorage.UNREADABLE))), sizes = listOf(SMALL),
        ) { readingProblems(scrolls = true) }
        forEachCase(
            mapOf("ajustes com tudo" to cases.getValue("ajustes")), sizes = listOf(SMALL), pin = ScreenPin(true) {}, copy = PhraseFile(PhraseCopyUi(), {}, {}, {}, {}),
            voice = VoiceSetup(
                noVoice + "Toque em Baixar a voz e, na lista, escolha português (Brasil). Precisa de internet só para baixar.",
                problem = LONGEST_PROBLEM, action = "Abrir os ajustes de voz", asked = 0, bell = BellTestButton("Está no volume máximo. Deixe o celular mais perto.") {},
            ) {},
        ) { readingProblems(scrolls = true) }
        forEachCase(
            mapOf("ajustes com a voz em aviso" to cases.getValue("ajustes")), scales = listOf(1f, 1.3f, 2f), sizes = listOf(SMALL), parts = listOf(null),
            voice = VoiceSetup("", LONGEST_PROBLEM, null, 0) {},
        ) {
            onNodeWithText("Voz e campainha: $LONGEST_PROBLEM").assertExists()
            readingProblems(scrolls = true)
        }
    }

    /** "Editar", "Ocultar" e os outros crescem com a fonte: com ela grande, as setas descem. Na normal, tudo numa linha só. */
    @Test
    fun theWordsOfEachPhraseGrowWithTheFont() = runComposeUiTest {
        val list = PhraseEditorUi(
            PhraseStorage.READY, "Desconforto", canAdd = true,
            items = listOf(line("Frio", "Estou com frio."), line("Coceira", "Estou com coceira.", hidden = true), line("Cabeça", null)),
        )
        var phone by mutableStateOf(PORTRAIT)
        var scale by mutableStateOf(1f)
        setContent { Phone(phone, scale) { ComunicadorScreen(editing(list), {}, "0.1.7") } }
        onNodeWithText("Entendi").performClick()
        val problems = mutableListOf<String>()
        val words = listOf("Abrir", "Editar", "Mostrar", "Ocultar")
        fun letters() = words.associateWith { word ->
            onAllNodes(hasText(word), useUnmergedTree = true).fetchSemanticsNodes().minOf { it.letterDp(scale) }
        }
        fun top(button: String) = onNodeWithContentDescription(button).fetchSemanticsNode().positionInRoot.y
        for (size in listOf(PORTRAIT, SMALL)) {
            phone = size
            scale = 1f
            waitForIdle()
            val normal = letters()
            if (top("Subir Frio") != top("Editar Frio")) problems += "$size: as setas desceram na fonte normal"
            for (large in listOf(1.3f, 2f)) {
                scale = large
                waitForIdle()
                letters().forEach { (word, dp) ->
                    if (dp < 1.3f * normal.getValue(word) - 0.01f) problems += "$size, fonte $large×: $word foi de ${normal[word]} para $dp dp"
                }
                if (top("Subir Frio") <= top("Editar Frio")) problems += "$size, fonte $large×: as setas não desceram"
            }
        }
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }

    /** Quem tocou lá embaixo vê o aviso inteiro sem rolar, em letra que cresce com a fonte, e a lista não sai de baixo do dedo. */
    @Test
    fun theWarningsOfTheEditorAreAlwaysInViewAndDoNotPushTheList() = runComposeUiTest {
        val list = PhraseEditorUi(PhraseStorage.READY, "Desconforto", canAdd = true, items = List(6) { line("Frase $it", "Fala $it") })
        var phone by mutableStateOf(PORTRAIT)
        var scale by mutableStateOf(1f)
        var ui by mutableStateOf(list)
        setContent { Phone(phone, scale) { ComunicadorScreen(editing(ui), {}, "0.1.7") } }
        onNodeWithText("Entendi").performClick()
        val problems = mutableListOf<String>()
        for (size in listOf(PORTRAIT, SMALL, LANDSCAPE)) for (fontScale in listOf(1f, 1.3f, 2f)) {
            phone = size
            scale = fontScale
            ui = list
            val touched = onNodeWithText("Nova frase").performScrollTo().fetchSemanticsNode().boundsInRoot.topLeft
            ui = list.copy(storage = PhraseStorage.UNSAVED, moved = everyone)
            waitForIdle()
            val after = onNodeWithText("Nova frase").fetchSemanticsNode().boundsInRoot.topLeft
            if (after != touched) problems += "$size, fonte $fontScale×: a lista foi de $touched para $after"
            onNodeWithContentDescription("Descer Frase 5").performScrollTo().assertIsDisplayed()
            for (warning in listOf("não conseguiu guardar", "Mudaram de lugar")) {
                val fixed = hasText(warning, substring = true) and !hasScrollAction() and !hasAnyAncestor(hasScrollAction())
                val node = onAllNodes(fixed).fetchSemanticsNodes().singleOrNull()
                if (node == null || node.boundsInRoot.height < node.size.height - 1) problems += "$size, fonte $fontScale×: \"$warning\" em ${node?.boundsInRoot}"
                if (node == null) continue
                val letter = node.letterDp(fontScale)
                val least = if (fontScale == 2f) 1.3f * 16 else 16f
                if (size == PORTRAIT && letter < least) problems += "$size, fonte $fontScale×: \"$warning\" em $letter dp"
                val height = with(density) { node.parent!!.size.height.toDp() } // sem a margem de 4 dp; deitado, um quarto são 66 dp, e antes eram 64
                if (size == LANDSCAPE && height > 59.dp) problems += "$size, fonte $fontScale×: \"$warning\" com $height de altura"
            }
        }
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }

    /** Com o teclado do Android aberto sobra pouco: a campainha fica inteira à vista, e os campos e Salvar se alcançam rolando. */
    @Test
    fun withTheAndroidKeyboardOpenTheBellStaysAndTheFormIsReachable() = forEachCase(
        mapOf("nova" to editing(PhraseEditorUi(PhraseStorage.READY, "Espera", form = PhraseForm("a", "Banho", "Quero banho", everyone)))),
        scales = listOf(1f, 1.3f, 2f),
        sizes = listOf(DpSize(360.dp, 400.dp), DpSize(712.dp, 130.dp)),
    ) {
        val problems = mutableListOf<String>()
        val least = with(density) { 48.dp.toPx() } - 1
        fun check(what: String, node: SemanticsNode) {
            if (node.size.height < least || node.boundsInRoot.height < node.size.height - 1) problems += "$what: ${node.boundsInRoot} de ${node.size}"
        }
        for (name in listOf(LABEL_FIELD, SPOKEN_FIELD)) check(name, onNodeWithContentDescription(name).performScrollTo().fetchSemanticsNode())
        check("Salvar", onNodeWithText("Salvar").performScrollTo().fetchSemanticsNode())
        check("campainha", onNodeWithContentDescription("Tocar a campainha").fetchSemanticsNode())
        problems
    }

    @Test
    fun eachRegionIsOnItsSideAndTheMiddleStaysEmpty() = forEachCase(
        mapOf(
            "frases" to AppUiState(AppScreen.PHRASES, long, gaze = available, breadcrumb = listOf("Dor")),
            "painel" to AppUiState(AppScreen.QUICK_PANEL, gaze = available),
        ),
    ) {
        val problems = mutableListOf<String>()
        fun expect(ok: Boolean, what: String) { if (!ok) problems += what }
        val middle = onNodeWithTag(CENTER_TAG).fetchSemanticsNode().boundsInRoot
        val left = bounds("Esquerda: ")
        val right = bounds("Direita: ")
        val up = bounds("Cima: ")
        val down = bounds("Baixo: ")
        expect(left.right <= middle.left && right.left >= middle.right, "lados")
        expect(up.bottom <= middle.top && down.top >= middle.bottom, "cima e baixo")
        expect(up.bottom <= left.top && left.width > middle.width, "tamanhos")
        onAllNodes(hasClickAction()).fetchSemanticsNodes().forEach {
            expect(!it.boundsInRoot.overlaps(middle), "alvo de toque no meio: ${it.config}")
        }
        problems
    }

    @Test
    fun theLayoutDoesNotJumpWhenTheFaceIsLostOrTheSpeechStarts() = runComposeUiTest {
        var state by mutableStateOf(AppUiState(AppScreen.PHRASES, short, gaze = available))
        setContent { Phone(PORTRAIT, 1.3f) { ComunicadorScreen(state, {}, "0.1.7") } }
        onNodeWithText("Entendi").performClick()
        val phrases = state
        for (start in listOf(phrases, phrases.copy(highlightText = "Dor forte na barriga"))) {
            state = start
            waitForIdle()
            val before = bounds("Esquerda: ")
            listOf(
                start.copy(gaze = GazeAvailability.Unavailable(GazeUnavailableReason.NO_FACE)),
                start.copy(speaking = "Água"),
                start.copy(bellHold = BellHold(0.3f)),
                start.copy(progress = SelectionProgress(armed = true)),
            ).forEach {
                state = it
                waitForIdle()
                assertTrue(before == bounds("Esquerda: "), "pulou com $it")
            }
        }
    }

    /** O que não cabe nem na menor letra rola: nada some. */
    @Test
    fun hugeLabelsScrollInsteadOfBeingCut() {
        val huge = long.map { region -> region.copy(items = region.items.map { it.copy(label = it.label + ", por favor, o mais rápido que você puder") }) }
        forEachCase(mapOf("enormes" to AppUiState(AppScreen.PHRASES, huge, gaze = available)), scales = listOf(2f)) {
            var scrolled = 0
            huge.flatMap { it.items }.forEach {
                val inScroll = hasText(it.label) and hasAnyAncestor(hasScrollAction())
                if (onAllNodes(inScroll).fetchSemanticsNodes().isNotEmpty()) {
                    onNodeWithText(it.label).performScrollTo()
                    scrolled++
                }
                onNodeWithText(it.label).assertIsDisplayed()
            }
            if (scrolled == 0) listOf("nada rolou: o caso não testa o que diz") else emptyList()
        }
    }
}

/** O maior rótulo de `VoiceState.problem` (`:app`), no botão da seção. */
private const val LONGEST_PROBLEM = "a voz não respondeu"
