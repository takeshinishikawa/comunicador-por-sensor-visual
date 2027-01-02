package io.github.takeshinishikawa.comunicador.interaction

import io.github.takeshinishikawa.comunicador.core.model.AccessMode
import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.model.BellPhase
import io.github.takeshinishikawa.comunicador.core.model.BellState
import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.DirectionMode
import io.github.takeshinishikawa.comunicador.core.model.GazeAvailability
import io.github.takeshinishikawa.comunicador.core.model.GazeSample
import io.github.takeshinishikawa.comunicador.core.model.GazeUnavailableReason
import io.github.takeshinishikawa.comunicador.core.model.PhraseNode
import io.github.takeshinishikawa.comunicador.core.model.PhraseTree
import io.github.takeshinishikawa.comunicador.core.port.KeyCommand
import io.github.takeshinishikawa.comunicador.core.port.KeyStep
import io.github.takeshinishikawa.comunicador.core.port.Keyboard
import io.github.takeshinishikawa.comunicador.core.port.PhraseStorage
import io.github.takeshinishikawa.comunicador.core.ui.AppEffect
import io.github.takeshinishikawa.comunicador.core.ui.AppScreen
import io.github.takeshinishikawa.comunicador.core.ui.AppUiState
import io.github.takeshinishikawa.comunicador.core.ui.BellHold
import io.github.takeshinishikawa.comunicador.core.ui.CalibrationUi
import io.github.takeshinishikawa.comunicador.core.ui.CueKind
import io.github.takeshinishikawa.comunicador.core.ui.Draft
import io.github.takeshinishikawa.comunicador.core.ui.Region
import io.github.takeshinishikawa.comunicador.core.ui.RegionItem
import io.github.takeshinishikawa.comunicador.core.ui.SelectionProgress
import io.github.takeshinishikawa.comunicador.core.ui.UiAction

/** Notícia da fala pedida por [AppEffect.Speak]; [text] é o texto pedido, para ignorar notícia de fala já trocada. */
sealed interface SpeechUpdate {
    val text: String

    /** Ficou audível. */
    data class Started(override val text: String) : SpeechUpdate

    data class Finished(override val text: String) : SpeechUpdate

    /** Nenhuma voz falou: a tela mostra o texto grande. */
    data class Failed(override val text: String) : SpeechUpdate
}

/**
 * A máquina do app inteiro: olhar, toque, tempo e notícias dos outros módulos entram; [state] e a lista de [AppEffect]
 * devolvida por cada entrada saem. Determinística, sem corrotina e sem relógio próprio; **uma thread por vez**.
 *
 * **Duas bases de tempo, nunca subtraídas uma da outra.** O olhar anda só pelo `tsNanos` dos quadros (sem quadro, a
 * permanência não avança); `nowNanos` de [onAction] e [onTick] é o `Clock` monotônico e serve só para o limite da
 * fala e para esvaziar a tela quando os quadros param. Chame [onTick] a cada ~100–250 ms, também sem câmera.
 *
 * **O que o olhar faz:** ver [SelectionArbiter] (prioridade, piscada), [DwellMachine] (armar no centro, permanência) e
 * [GlobalCommandLayer] (cima sustentado). Só vale com [GazeAvailability.Available] e fora da calibração.
 * A `confidence` de cada lado precisa ser a fração do extremo calibrado, como a do estimador de `:gaze` ([MIN_STRENGTH]).
 * - **Só toque:** sobra ao olhar apenas a campainha, enquanto quem chama continuar mandando quadros.
 * - **Durante a fala** o olhar não escolhe nada, só chama a campainha (que também abre o Painel rápido no caminho). A
 *   fala que nunca dá notícia é abandonada em [speechLimitMillis] e conta como falha.
 * - **Pausa:** só Retomar e a campainha; o gesto não abre o Painel rápido, para o descanso não sair da pausa sozinho.
 *
 * **Centro que não vem:** sem armar por [CENTER_WAIT_MILLIS], e sem campainha a caminho, sai [CueKind.LOOK_AT_CENTER], no máximo 1 a cada
 * [CUE_INTERVAL_MILLIS]. Depois de [MAX_CUES] seguidos ([MAX_CUES_IN_PAUSE] na pausa) espaça para [SLOW_CUE_INTERVAL_MILLIS]
 * ([PAUSE_CUE_INTERVAL_MILLIS] na pausa): quem olha para o lado por minutos, numa conversa, não ouve a mesma ordem sem parar,
 * e quem precisa dela nunca fica sem. Volta ao ritmo normal quando o olhar arma ou a tela muda. Quem para o olhar por causa dele
 * ([onGazeAvailability]) cuida do intervalo dali em diante: a conta aqui recomeça, para o centro suspeito não esperar 20 s.
 *
 * **Teclado:** o rascunho fica guardado aqui, em RAM, em toda ida e volta; entrar mostra sempre a tela inicial dele. Retomar
 * da pausa e terminar a calibração voltam para onde a pessoa conversava, frases ou teclado; o Painel rápido volta às frases.
 *
 * **Só vertical** ([DirectionMode.TWO_VERTICAL]): o painel fecha sozinho, a Pausa é um item das frases, e retomar são duas olhadas; ver [VerticalAccess].
 *
 * **Editor de frases** ([PhraseEditor]): o olhar não escolhe nada. CIMA abre o Painel rápido, como nos Ajustes, para a pessoa não ficar
 * só com a campainha se quem cuida sair; menos com o formulário aberto, porque jogaria fora o que está digitado. A árvore editada
 * vale na hora, e sai em [AppEffect.SavePhrases].
 *
 * @param keyboard `null` = sem teclado. O item que o abre também some nos modos de duas direções, que não o alcançam inteiro.
 */
class TalkSession(tree: PhraseTree, settings: AppSettings = AppSettings(), keyboard: Keyboard? = null) {
    private val arbiter = SelectionArbiter()
    private var tree = tree
    private var settings = settings
    private val desk = keyboard?.let(::KeyboardDesk)
    private var navigator = navigatorFor(tree)
    private val editor = PhraseEditor(::navigatorFor)
    private val vertical = VerticalAccess()

    /** O texto do teclado que ainda não foi falado ([Keyboard.unspoken]), em qualquer tela. */
    val unspoken: String get() = desk?.keyboard?.unspoken.orEmpty()

    private class Place(val navigator: DirectionNavigator, val keyboard: Keyboard?, val talking: AppScreen)

    /** Onde a pessoa estava antes da escolha feita por CIMA que ainda pode virar gesto do Painel rápido. */
    private var beforeUp: Place? = null

    private var screen = AppScreen.PHRASES

    /** Onde a pessoa conversava por último: frases ou teclado. */
    private var talking = AppScreen.PHRASES
    private var gaze: GazeAvailability = GazeAvailability.Starting
    private var bell = BellState()
    private var calibration: CalibrationUi? = null
    private var highlight: String? = null
    private var speaking: String? = null

    // Base do Clock. Nulo = começa a contar no próximo tick (a fala pedida pelo olhar só conhece a base dos quadros).
    private var speakingSince: Long? = null
    private var lastFrameTick: Long? = null
    private var sawFrame = false

    // Base dos quadros.
    private var lastCueNanos: Long? = null
    private var cuesSinceArmed = 0

    private var regions: List<Region> = emptyList()

    /** O teclado de que [regions] saiu: mudou, [input] as refaz. */
    private var shownKeyboard: Keyboard? = null

    /** Idem para a Pausa do modo só vertical: a primeira olhada valeu ou venceu. */
    private var shownSecondLook = false

    private var dwellBySide: Map<Direction, Long> = emptyMap()
    private var gestureTimes = GestureTimes(null, 0L, null)
    private var effects = ArrayList<AppEffect>()

    /** Tudo que a tela mostra, atualizado ao fim de cada entrada. */
    var state: AppUiState = AppUiState(AppScreen.PHRASES)
        private set

    init {
        contextChanged()
        state = snapshot()
    }

    // region Entradas

    /** Um quadro do estimador de direção. */
    fun onGaze(sample: GazeSample): List<AppEffect> = input {
        sawFrame = true
        if (gazeCounts()) {
            val command = arbiter.onGaze(sample, speaking != null, gestureTimes, ::dwellFor)
            if (command != null) onGazeCommand(command, sample.tsNanos)
            if (!arbiter.gestureActive) beforeUp = null
            if (verticalOnly && !touchOnly) followVertical(sample)
            remindCenter(sample)
        }
    }

    /** Toque: vale na hora e cancela o que o olhar estava fazendo. [nowNanos] = `Clock`. */
    fun onAction(action: UiAction, nowNanos: Long): List<AppEffect> = input {
        cancelGaze()
        beforeUp = null
        if (action != UiAction.SilenceBell) highlight = null
        when (action) {
            is UiAction.SelectItem -> selectItem(action.id)
            is UiAction.SelectRegion -> selectRegion(action.direction)
            UiAction.Back -> back()
            UiAction.Yes -> speak(YES)
            UiAction.No -> speak(NO)
            UiAction.OpenQuickPanel -> goTo(AppScreen.QUICK_PANEL)
            UiAction.Pause -> pause()
            UiAction.Resume -> resume()
            UiAction.RingBell -> effects += AppEffect.RingBell
            UiAction.SilenceBell -> effects += AppEffect.SilenceBell
            UiAction.StopSpeech -> {
                effects += AppEffect.StopSpeech
                speaking = null
                desk?.speechCut()
            }
            UiAction.OpenPace -> goTo(AppScreen.PACE)
            is UiAction.UpdateSettings -> {
                applySettings(action.settings)
                effects += AppEffect.SaveSettings(action.settings)
            }
            UiAction.StartCalibration -> effects += AppEffect.StartCalibration
            UiAction.CancelCalibration -> if (screen == AppScreen.CALIBRATION) goTo(whereTalking()) else effects += AppEffect.CancelCalibration
            is UiAction.RedoTarget -> effects += AppEffect.RedoTarget(action.direction)
            UiAction.OpenKeyboard -> openKeyboard()
            UiAction.LeaveSafeMode -> Unit // a câmera é de quem liga; a notícia volta em onGazeAvailability
            UiAction.ForgetWords -> effects += AppEffect.ForgetWords
            UiAction.OpenPhraseEditor -> if (screen == AppScreen.PACE) goTo(AppScreen.PHRASE_EDITOR)
            is UiAction.PhraseEdit -> if (screen == AppScreen.PHRASE_EDITOR) {
                editor.edit(action, tree)?.let {
                    usePhrases(it)
                    effects += AppEffect.SavePhrases(it)
                }
                contextChanged() // o formulário abriu ou fechou
            }
        }
        if (speaking != null && speakingSince == null) speakingSince = nowNanos
    }

    /** O tempo andou, com ou sem quadros. [nowNanos] = `Clock`. */
    fun onTick(nowNanos: Long): List<AppEffect> = input {
        val lastFrame = lastFrameTick
        if (sawFrame || lastFrame == null) {
            lastFrameTick = nowNanos
        } else if (nowNanos - lastFrame > SelectionArbiter.FREEZE_MILLIS * NANOS_PER_MILLI) {
            cancelGaze()
        }
        sawFrame = false

        val text = speaking
        val since = speakingSince
        if (text != null && since == null) {
            speakingSince = nowNanos
        } else if (text != null && since != null && nowNanos - since > speechLimitMillis(text, settings.speechRate) * NANOS_PER_MILLI) {
            effects += AppEffect.StopSpeech
            speechFailed(text)
        }

        val inDoubt = verticalOnly && !touchOnly && screen == AppScreen.QUICK_PANEL && gaze == CENTER_CHECK
        if (vertical.panelIsOverInDoubt(nowNanos, inDoubt, speaking != null)) closePanel()
    }

    /** Mudou se o olhar está comandando. Até [GazeAvailability.Available] chegar, os quadros são ignorados. */
    fun onGazeAvailability(availability: GazeAvailability): List<AppEffect> = input {
        if (availability != gaze) {
            gaze = availability
            cuesSinceArmed = 0
            lastCueNanos = null
            cancelGaze()
        }
    }

    fun onBell(bell: BellState): List<AppEffect> = input {
        this@TalkSession.bell = bell
        contextChanged()
    }

    fun onSpeech(update: SpeechUpdate): List<AppEffect> = input {
        if (update.text != speaking) return@input
        when (update) {
            is SpeechUpdate.Started -> speakingSince = null
            is SpeechUpdate.Finished -> {
                speaking = null
                desk?.speechFinished()?.let { effects += AppEffect.LearnPhrase(it) }
            }
            is SpeechUpdate.Failed -> speechFailed(update.text)
        }
    }

    /** Calibração em curso (ou falhada, à espera de decisão); `null` = acabou e o app volta para onde a pessoa conversava. */
    fun onCalibration(calibration: CalibrationUi?): List<AppEffect> = input {
        this@TalkSession.calibration = calibration
        val target = if (calibration != null) AppScreen.CALIBRATION else whereTalking()
        if (screen != target && (calibration != null || screen == AppScreen.CALIBRATION)) {
            arbiter.cancel()
            show(target)
        }
    }

    /** Ajustes lidos do disco ou de uma cópia em arquivo. Não devolver aqui os que saíram em [AppEffect.SaveSettings]: a sessão já os aplicou. */
    fun onSettings(settings: AppSettings): List<AppEffect> = input {
        if (settings != this@TalkSession.settings) {
            arbiter.cancel()
            applySettings(settings)
        }
    }

    /** Outra árvore de frases, lida do disco ou de uma cópia em arquivo: volta à raiz. Não devolver aqui as que saíram em [AppEffect.SavePhrases]. */
    fun onPhrases(tree: PhraseTree): List<AppEffect> = input {
        if (tree != this@TalkSession.tree) {
            editor.reset()
            beforeUp = null
            arbiter.cancel()
            usePhrases(tree)
        }
    }

    /** Em que pé está o disco das frases; antes de poder editar, a árvore gravada já chegou por [onPhrases]. */
    fun onPhraseStorage(storage: PhraseStorage): List<AppEffect> = input { editor.storage = storage }

    private fun usePhrases(new: PhraseTree) {
        tree = new
        navigator = navigatorFor(new)
        contextChanged()
    }

    /** O dicionário carregou ou o aprendizado mudou: refaz as sugestões. O gesto da campainha não se perde. */
    fun onWordsChanged(): List<AppEffect> = input {
        val desk = desk ?: return@input
        desk.refresh()
        beforeUp = beforeUp?.let { Place(it.navigator, it.keyboard?.refreshed(), it.talking) }
    }

    /** O [unspoken] de outra abertura. Só chame se ninguém escreveu nada nesta. */
    fun onUnspoken(saved: String): List<AppEffect> = input {
        val desk = desk ?: return@input
        desk.resume(saved)
        // O gesto de CIMA em curso, ao desfazer a escolha dele, não pode levar junto o texto que acabou de voltar.
        beforeUp = beforeUp?.let { Place(it.navigator, desk.keyboard, it.talking) }
    }

    // endregion

    /**
     * Toda entrada passa por aqui, e é aqui que a tela acompanha o teclado, mude ele por onde mudar (escolha, fim da fala,
     * palavras novas): o que está escrito em cada lado é sempre o que o olhar e o toque escolhem. Se mudou justamente o lado
     * que está enchendo, ele recomeça: a pessoa olhava para outra palavra.
     */
    private inline fun input(block: () -> Unit): List<AppEffect> {
        if (effects.isNotEmpty()) effects = ArrayList()
        val before = regions
        block()
        if (desk?.keyboard !== shownKeyboard || vertical.waitsSecondLook != shownSecondLook) contextChanged()
        if (regions !== before) {
            val side = arbiter.direction
            if (side != null && before.at(side) != regions.at(side)) arbiter.restartDwell()
        }
        state = snapshot()
        return effects.ifEmpty { emptyList() } // nunca a lista viva: a próxima entrada escreve nela
    }

    private fun gazeCounts(): Boolean {
        if (screen == AppScreen.CALIBRATION) return false
        return gaze == GazeAvailability.Available ||
            (touchOnly && gaze == GazeAvailability.Unavailable(GazeUnavailableReason.TOUCH_ONLY))
    }

    /** O que o olhar estava fazendo não vale mais, e ele volta a exigir o centro. */
    private fun cancelGaze() {
        arbiter.cancel()
        vertical.gazeCancelled()
    }

    /** O que anda com os quadros no modo só vertical: o prazo do Painel rápido e o da segunda olhada da Pausa. */
    private fun followVertical(sample: GazeSample) {
        when (screen) {
            AppScreen.QUICK_PANEL ->
                if (vertical.panelIsOver(sample, speaking != null, arbiter.ringPending, arbiter.direction != null, settings.dwellMillis)) closePanel()
            AppScreen.PAUSE -> vertical.onPauseFrame(sample.tsNanos, arbiter.direction != null)
            else -> Unit
        }
    }

    private fun closePanel() {
        cancelGaze()
        beforeUp = null
        goTo(whereTalking())
    }

    private val verticalOnly: Boolean get() = settings.directionMode == DirectionMode.TWO_VERTICAL

    private val touchOnly: Boolean get() = settings.accessMode == AccessMode.TOUCH_ONLY

    private fun dwellFor(side: Direction): Long = dwellBySide[side] ?: 0L

    private fun onGazeCommand(command: GazeCommand, atNanos: Long) {
        when (command) {
            GazeCommand.RingBell -> effects += AppEffect.RingBell
            GazeCommand.OpenQuickPanel -> {
                // A escolha que CIMA fez no caminho era parte do gesto: frases e teclado voltam ao que eram antes dela.
                beforeUp?.let {
                    navigator = it.navigator
                    it.keyboard?.let { keyboard -> desk?.restore(keyboard) }
                    talking = it.talking
                }
                beforeUp = null
                effects += AppEffect.Cue(CueKind.SELECTED)
                goTo(AppScreen.QUICK_PANEL)
            }
            is GazeCommand.Select -> {
                val before = Place(navigator, desk?.keyboard, talking)
                if (screen == AppScreen.PAUSE) lookedInPause(command.direction, atNanos) else selectRegion(command.direction)
                val spoke = effects.any { it is AppEffect.Speak }
                if (spoke) arbiter.spoke()
                beforeUp = before.takeIf { command.direction == Direction.UP && !spoke }
                if (!spoke) effects += AppEffect.Cue(CueKind.SELECTED) // a fala já confirma sozinha
            }
        }
    }

    private fun remindCenter(sample: GazeSample) {
        if (arbiter.armed) cuesSinceArmed = 0
        val last = lastCueNanos
        val paused = screen == AppScreen.PAUSE
        val interval = when {
            cuesSinceArmed < (if (paused) MAX_CUES_IN_PAUSE else MAX_CUES) -> CUE_INTERVAL_MILLIS
            paused -> PAUSE_CUE_INTERVAL_MILLIS
            else -> SLOW_CUE_INTERVAL_MILLIS
        }
        if (touchOnly || speaking != null || arbiter.ringPending ||
            arbiter.waitingCenterNanos < CENTER_WAIT_MILLIS * NANOS_PER_MILLI ||
            (last != null && sample.tsNanos - last in 0 until interval * NANOS_PER_MILLI)
        ) return
        lastCueNanos = sample.tsNanos
        cuesSinceArmed++
        effects += AppEffect.Cue(CueKind.LOOK_AT_CENTER)
    }

    private fun selectRegion(direction: Direction) {
        when (screen) {
            AppScreen.PHRASES -> navigator.choose(direction)?.let(::follow)
            AppScreen.QUICK_PANEL -> when (panelCommands()[direction]) {
                PanelCommand.YES -> speak(YES)
                PanelCommand.NO -> speak(NO)
                PanelCommand.PHRASES -> goTo(AppScreen.PHRASES)
                PanelCommand.PAUSE -> pause()
                null -> Unit
            }
            AppScreen.PAUSE -> if (direction == resumeSide) resume()
            AppScreen.KEYBOARD -> desk?.keyboard?.choose(direction)?.let(::follow)
            AppScreen.CALIBRATION, AppScreen.PACE, AppScreen.PHRASE_EDITOR -> Unit
        }
    }

    private fun lookedInPause(direction: Direction, atNanos: Long) {
        if (direction == resumeSide && (!verticalOnly || vertical.looked(atNanos))) resume()
    }

    private fun panelCommands(): Map<Direction, PanelCommand> =
        if (verticalOnly) vertical.panelCommands(settings.panelYesNo) else YesNoMapper.commands(settings.panelYesNo)

    private val resumeSide: Direction get() = if (verticalOnly) VerticalAccess.RESUME_SIDE else Direction.RIGHT

    /** Toque num item: vale o que a pessoa viu, mesmo que o olhar tenha mudado o nível no meio do toque. */
    private fun selectItem(id: String) {
        if (screen == AppScreen.KEYBOARD) {
            val step = desk?.keyboard?.touch(id)
            if (step != null) return follow(step)
            if (id == DirectionNavigator.ITEM_BACK) return // toque atrasado: o nível que ele fechava já fechou
        }
        when (id) {
            DirectionNavigator.ITEM_BACK -> back()
            ITEM_YES -> speak(YES)
            ITEM_NO -> speak(NO)
            ITEM_PHRASES -> goTo(AppScreen.PHRASES)
            ITEM_RESUME -> resume()
            ITEM_PAUSE -> pause()
            else -> tree.find(id)?.takeIf { !it.hidden }?.let { follow(navigator.openTouched(it)) }
        }
    }

    private fun follow(outcome: DirectionNavigator.Outcome) {
        when (outcome) {
            is DirectionNavigator.Outcome.Moved -> navigator = outcome.navigator
            is DirectionNavigator.Outcome.Chosen -> speakPhrase(outcome.phrase)
        }
        contextChanged()
    }

    private fun follow(step: KeyStep) {
        highlight = null
        val command = step.command
        if (command is KeyCommand.Speak) speak(command.text)
        checkNotNull(desk).follow(step) // depois de speak(), que encerra a fala anterior
        if (command == KeyCommand.Leave) goTo(AppScreen.PHRASES)
    }

    private fun speakPhrase(phrase: PhraseNode) {
        navigator = navigator.root()
        if (phrase.opensKeyboard) return openKeyboard()
        if (phrase.id == ITEM_PAUSE) return pause()
        speak(checkNotNull(phrase.spoken), phrase.alertCaregiver && !phrase.ringsBell)
        if (phrase.ringsBell) effects += AppEffect.RingBell // a revisão de saúde pede a campainha em "Chamar ajuda"
    }

    private fun speak(text: String, alertCaregiver: Boolean = false) {
        effects += AppEffect.Speak(text, alertCaregiver)
        desk?.speechCut()
        vertical.answered()
        speaking = text
        speakingSince = null
        highlight = null
    }

    private fun speechFailed(text: String) {
        speaking = null
        desk?.speechCut()
        highlight = text
    }

    private fun back() {
        when (screen) {
            AppScreen.PHRASES -> {
                navigator = navigator.back()
                contextChanged()
            }
            AppScreen.PHRASE_EDITOR -> if (editor.back()) contextChanged() else goTo(AppScreen.PACE)
            else -> goTo(AppScreen.PHRASES)
        }
    }

    private fun goTo(target: AppScreen) {
        if (screen == AppScreen.CALIBRATION && target != AppScreen.CALIBRATION) {
            effects += AppEffect.CancelCalibration
            calibration = null
        }
        show(target)
    }

    private fun show(target: AppScreen) {
        if (screen != target) {
            cuesSinceArmed = 0
            editor.reset()
        }
        vertical.reset()
        if (target == AppScreen.PHRASES || target == AppScreen.KEYBOARD) talking = target
        if (target == AppScreen.KEYBOARD && screen != target) {
            desk?.toRoot()
            highlight = null // o de uma fala antiga não cobre o que se vai escrever
        }
        screen = target
        contextChanged()
    }

    /** Toda entrada na Pausa passa por aqui, e toda saída para voltar a conversar, por [resume]: toque, olhar ou outro gesto que venha a existir. */
    private fun pause() = goTo(AppScreen.PAUSE)

    private fun resume() = goTo(if (screen == AppScreen.PAUSE) whereTalking() else AppScreen.PHRASES)

    private fun openKeyboard() {
        if (offersKeyboard) goTo(AppScreen.KEYBOARD)
    }

    private fun whereTalking(): AppScreen = if (offersKeyboard) talking else AppScreen.PHRASES

    private val offersKeyboard: Boolean
        get() = desk != null && (settings.directionMode == DirectionMode.THREE || settings.directionMode == DirectionMode.FOUR)

    private fun navigatorFor(tree: PhraseTree) =
        DirectionNavigator(tree, settings.directionMode, offersKeyboard, last = if (verticalOnly) listOf(VerticalAccess.PAUSE_ITEM) else emptyList())

    private fun List<Region>.at(side: Direction): Region? = firstOrNull { it.direction == side }

    private fun applySettings(new: AppSettings) {
        val changed = new.directionMode != settings.directionMode
        settings = new
        if (changed) {
            navigator = navigatorFor(tree)
            vertical.reset()
        }
        if (screen == AppScreen.KEYBOARD && !offersKeyboard) screen = AppScreen.PHRASES
        contextChanged()
    }

    /** Refaz o que depende de tela, nível, ajustes e campainha, para não recalcular a cada quadro. Mudança do teclado, [input] vê sozinha. */
    private fun contextChanged() {
        shownKeyboard = desk?.keyboard
        shownSecondLook = vertical.waitsSecondLook
        regions = when (screen) {
            AppScreen.PHRASES -> navigator.regions
            AppScreen.QUICK_PANEL -> panelCommands().map { (direction, command) ->
                when (command) {
                    PanelCommand.YES -> region(direction, ITEM_YES, YES)
                    PanelCommand.NO -> region(direction, ITEM_NO, NO)
                    PanelCommand.PHRASES -> region(direction, ITEM_PHRASES, "Voltar às frases")
                    PanelCommand.PAUSE -> region(direction, ITEM_PAUSE, "Pausa")
                }
            }
            AppScreen.PAUSE -> listOf(region(resumeSide, ITEM_RESUME, if (verticalOnly) vertical.resumeLabel else "Retomar"))
            AppScreen.KEYBOARD -> desk?.keyboard?.regions.orEmpty()
            AppScreen.CALIBRATION, AppScreen.PACE, AppScreen.PHRASE_EDITOR -> emptyList()
        }
        val dwell = settings.dwellMillis
        dwellBySide = when {
            touchOnly -> emptyMap()
            screen == AppScreen.PAUSE -> mapOf(resumeSide to maxOf(MIN_RESUME_MILLIS, dwell * 3 / 2))
            else -> regions.associate { it.direction to dwell }
        }
        val opensPanel = !touchOnly && (screen == AppScreen.PHRASES || screen == AppScreen.KEYBOARD || screen == AppScreen.PACE ||
            (screen == AppScreen.PHRASE_EDITOR && !editor.typing))
        val sounding = bell.phase == BellPhase.RINGING // entre repetições quem pede de novo tem de ouvir na hora
        val showFrom = if (screen == AppScreen.PAUSE) dwell else dwell + GESTURE_EXTRA_MILLIS
        val ring = dwell + settings.bellHoldMillis + if (screen == AppScreen.PAUSE) PAUSE_GESTURE_EXTRA_MILLIS else GESTURE_EXTRA_MILLIS
        gestureTimes = GestureTimes((dwell + GESTURE_EXTRA_MILLIS).takeIf { opensPanel }, showFrom, ring.takeIf { !sounding })
    }

    private fun region(direction: Direction, id: String, label: String) = Region(direction, label, listOf(RegionItem(id, label)))

    private fun snapshot(): AppUiState = AppUiState(
        screen = screen,
        regions = regions,
        progress = progress(),
        bell = bell,
        bellHold = arbiter.ringFraction?.let(::BellHold),
        gaze = if (touchOnly && gaze != SAFE_MODE) GazeAvailability.Unavailable(GazeUnavailableReason.TOUCH_ONLY) else gaze,
        speaking = speaking,
        highlightText = highlight,
        breadcrumb = if (screen == AppScreen.PHRASES) navigator.breadcrumb else emptyList(),
        settings = settings,
        calibration = calibration,
        draft = desk?.keyboard?.takeIf { screen == AppScreen.KEYBOARD }?.let { Draft(it.text, it.spoken) },
        editor = if (screen == AppScreen.PHRASE_EDITOR) editor.ui(tree) else null,
    )

    private fun progress(): SelectionProgress {
        if (touchOnly) return SelectionProgress()
        val progress = SelectionProgress(arbiter.direction, arbiter.fraction, arbiter.armed)
        return if (verticalOnly && screen == AppScreen.PAUSE) vertical.resumeProgress(progress) else progress
    }

    companion object {
        /** Ids dos itens fixos (Painel rápido e Pausa), para [UiAction.SelectItem]. */
        const val ITEM_YES: String = "@sim"
        const val ITEM_NO: String = "@nao"
        const val ITEM_PHRASES: String = "@frases"
        const val ITEM_PAUSE: String = "@pausa"
        const val ITEM_RESUME: String = "@retomar"

        /** Sem armar por este tempo de olhar visível, pede o centro. */
        const val CENTER_WAIT_MILLIS: Long = 4_000L
        const val CUE_INTERVAL_MILLIS: Long = 20_000L
        const val MAX_CUES: Int = 3
        const val MAX_CUES_IN_PAUSE: Int = 1
        const val SLOW_CUE_INTERVAL_MILLIS: Long = 120_000L

        /** Na pausa a pessoa descansa: lembrar pouco, mas lembrar. */
        const val PAUSE_CUE_INTERVAL_MILLIS: Long = 300_000L

        /** Retomar da pausa pede pelo menos isto, ou 1,5 × a permanência. */
        const val MIN_RESUME_MILLIS: Long = 1_500L

        /** "Cima sustentado" = permanência + isto; a campainha vem `bellHoldMillis` depois. */
        const val GESTURE_EXTRA_MILLIS: Long = 1_000L

        /** Na pausa CIMA não disputa com nenhuma escolha: o extra menor deixa a campainha a ≤ 3 s, já com o atraso do estimador. */
        const val PAUSE_GESTURE_EXTRA_MILLIS: Long = 700L

        private val CENTER_CHECK = GazeAvailability.Unavailable(GazeUnavailableReason.CENTER_CHECK)
        private val SAFE_MODE = GazeAvailability.Unavailable(GazeUnavailableReason.SAFE_MODE)

        private const val YES = "Sim"
        private const val NO = "Não"

        /**
         * Limite de uma fala sem notícia. Folgado de propósito: a voz tem os próprios limites (`SpeechOrchestrator`) e pode
         * tentar outro motor; este só impede que a notícia perdida deixe o olhar parado para sempre.
         */
        fun speechLimitMillis(text: String, speechRate: Float): Long = 15_000L + (400L * text.length / speechRate).toLong()
    }
}
