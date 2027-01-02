package io.github.takeshinishikawa.comunicador.wiring

import io.github.takeshinishikawa.comunicador.core.model.AccessMode
import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.model.CalibrationKey
import io.github.takeshinishikawa.comunicador.core.model.DirectionMode
import io.github.takeshinishikawa.comunicador.core.model.LearnedWords
import io.github.takeshinishikawa.comunicador.core.model.StoredCalibration
import io.github.takeshinishikawa.comunicador.core.model.YesNoMapping
import io.github.takeshinishikawa.comunicador.core.ui.AppScreen
import io.github.takeshinishikawa.comunicador.core.ui.PhraseCopyUi
import io.github.takeshinishikawa.comunicador.core.ui.UiAction
import io.github.takeshinishikawa.comunicador.data.BackupReading
import io.github.takeshinishikawa.comunicador.data.KeyValueStore
import io.github.takeshinishikawa.comunicador.data.PhraseBackupCodec
import io.github.takeshinishikawa.comunicador.data.StoredBellSession
import io.github.takeshinishikawa.comunicador.data.StoredCalibrationRepository
import io.github.takeshinishikawa.comunicador.data.StoredDraftRepository
import io.github.takeshinishikawa.comunicador.data.StoredLearnedWordsRepository
import io.github.takeshinishikawa.comunicador.data.StoredPhraseRepository
import io.github.takeshinishikawa.comunicador.data.StoredSettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import java.io.FileNotFoundException
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A cópia em arquivo com repositórios, formato, sessão e voz de verdade; só o disco e o app que serve os arquivos são de mentira. */
class PhraseCopyWiringTest {
    private class Disk : KeyValueStore {
        val texts = mutableMapOf<String, String>()
        var failReads = false
        var failWrites = false
        var readMillis = 0L
        var writeMillis = 0L
        var hangs = false

        override suspend fun read(key: String): String? {
            if (hangs) awaitCancellation()
            delay(readMillis)
            return if (failReads) error("disco") else texts[key]
        }

        override suspend fun write(key: String, value: String?) {
            delay(writeMillis)
            if (failWrites) error("disco")
            if (value == null) texts.remove(key) else texts[key] = value
        }

        override suspend fun removeByPrefix(prefix: String) = Unit
    }

    private val files = FakeCopyFiles()

    /** O app aberto uma vez sobre [disk]; chamar de novo é reabrir, e com outro disco, outro celular ou o app reinstalado. */
    private fun opened(disk: Disk, settingsDisk: Disk = disk, body: suspend AppRig.() -> Unit) = runTest {
        val scope = CoroutineScope(backgroundScope.coroutineContext + StandardTestDispatcher(testScheduler))
        val rig = AppRig(
            this, phrases = StoredPhraseRepository(disk, scope), settings = StoredSettingsRepository(settingsDisk, scope),
            words = StoredLearnedWordsRepository(disk), drafts = StoredDraftRepository(disk) { 1_798_000_000_000L }, files = files,
        )
        try {
            rig.body()
            assertTrue(rig.uncaught.isEmpty() && rig.events.isEmpty(), "${rig.events} ${rig.uncaught}")
        } finally {
            rig.scope.cancel()
        }
    }

    private val AppRig.ui get() = app.copy.ui.value

    private fun AppRig.create(label: String, spoken: String) {
        app.act(UiAction.OpenPace)
        app.act(UiAction.OpenPhraseEditor)
        listOf(UiAction.OpenPhraseGroup("banheiro"), UiAction.NewPhrase, UiAction.SavePhrase(null, label, spoken), UiAction.Back, UiAction.Back).forEach(app::act)
        pass(100)
        assertEquals(AppScreen.PACE, state.screen)
    }

    private fun AppRig.adjust(change: (AppSettings) -> AppSettings) {
        app.act(UiAction.UpdateSettings(change(state.settings)))
        pass(100)
    }

    private fun AppRig.touch(id: String): String? {
        app.act(UiAction.OpenPace)
        app.act(UiAction.Back)
        app.act(UiAction.SelectItem("banheiro"))
        app.act(UiAction.SelectItem(id))
        return state.speaking.also { pass(5_000) }
    }

    private fun AppRig.save() {
        assertTrue(app.copy.canStart())
        app.copy.saveTo(FILE)
        pass(200)
    }

    private fun AppRig.openFile() {
        assertTrue(app.copy.canStart())
        app.copy.openFrom(FILE)
        pass(200)
    }

    private fun AppRig.assertFailed(what: String, vararg parts: String) {
        assertTrue(ui.failed && ui.busy == null && ui.summary == null, "$what: $ui")
        parts.forEach { assertTrue(it in ui.message.orEmpty(), "$what: ${ui.message}") }
    }

    /** Um arquivo feito pelo app, com uma frase nova e a voz e o sim e não mudados. */
    private fun savedFile(disk: Disk = Disk()) = opened(disk) {
        open()
        create("Banho", "Quero tomar banho.")
        adjust { it.copy(dwellMillis = 1_500, speechRate = 1.2f, yesNo = YesNoMapping.DOWN_YES) }
        pass(5_000)
        save()
        assertEquals(PhraseCopyUi(message = "Salvo. Conferi o arquivo, e ele está inteiro."), ui)
    }

    @Test
    fun aCopyTakesThePhrasesAndTheAdjustsToAnotherPhoneAndTheyStay() {
        savedFile()
        val other = Disk()
        opened(other) {
            open()
            create("Lua", "Quero ver a lua.")
            openFile()
            val summary = assertNotNull(ui.summary)
            assertEquals(listOf("2027-01-01", 1, 1, false, 1_500L), summary.run { listOf(date, inFile, today, samePhrases, settings.dwellMillis) })
            assertEquals(YesNoMapping.UP_YES, state.settings.yesNo) // só olhou: nada mudou
            assertFalse(other.texts.values.any { "anho" in it && "Quero tomar" in it })
            app.copy.confirm()
            app.copy.confirm() // toque repetido
            assertEquals(YesNoMapping.DOWN_YES, state.settings.yesNo)
            pass(200)
            assertEquals(PhraseCopyUi(message = "Pronto. As frases e os ajustes do arquivo estão no app."), ui)
            pass(5_000)
            assertEquals("Quero tomar banho.", touch("minha-1"))
            assertEquals(1.2f, voice.said.last().rate)
            app.act(UiAction.OpenPace)
            app.act(UiAction.OpenPhraseEditor)
            app.act(UiAction.OpenPhraseGroup("banheiro"))
            assertTrue(state.editor?.items.orEmpty().any { it.label == "Banho" })
        }
        opened(other) {
            open()
            assertEquals("Quero tomar banho.", touch("minha-1"))
            assertEquals(AppSettings(dwellMillis = 1_500, speechRate = 1.2f, yesNo = YesNoMapping.DOWN_YES), state.settings)
        }
    }

    /** O disco cheio de tudo o que o app guarda; só frases e ajustes vão para o arquivo. */
    @Test
    fun nothingElseFromTheDiskGoesIntoTheFile() {
        val disk = Disk()
        runTest {
            StoredLearnedWordsRepository(disk).save(LearnedWords(mapOf("xilofone" to 7), mapOf("xilofone" to mapOf("azul" to 2))))
            StoredCalibrationRepository(disk).save(CalibrationKey(0, 640, 480), StoredCalibration(1, listOf(0.123456f, 0.654321f)))
            StoredBellSession(disk).save(1_797_123_456_789L)
            StoredDraftRepository(disk) { 1_797_999_999_999L }.save("segredo meu")
        }
        savedFile(disk)
        assertEquals(6, disk.texts.size, "${disk.texts.keys}")
        val bytes = files.files.getValue(FILE)
        val text = bytes.decodeToString()
        for (secret in listOf("xilofone", "azul", "0.123456", "0.654321", "1797123456789", "1797999999999", "segredo", "calibra")) assertFalse(secret in text, secret)
        // E não há mais nada: o que o arquivo traz, escrito de novo, é ele mesmo.
        assertTrue(PhraseBackupCodec.encode(assertIs<BackupReading.Copy>(PhraseBackupCodec.read(bytes)).backup).contentEquals(bytes))
    }

    /** O Android encerrou o app com a tela de arquivos aberta: a resposta chega a um app novo, com o disco ainda por ler. */
    @Test
    fun anAnswerThatArrivesInANewProcessWaitsForTheDisk() {
        val disk = Disk()
        savedFile(disk)
        val good = files.files.getValue(FILE)
        files.files[FILE] = ByteArray(0)
        disk.readMillis = 3_000
        opened(disk) {
            app.copy.saveTo(FILE)
            open()
            assertEquals("Salvando…", ui.busy)
            assertEquals(AppScreen.PACE, state.screen) // é onde a resposta aparece
            assertEquals(0, files.files.getValue(FILE).size)
            pass(5_000)
            assertNull(ui.busy)
            assertTrue(good.contentEquals(files.files[FILE]), "salvou outra coisa")
        }
        opened(disk) {
            app.copy.openFrom(FILE)
            open()
            assertNull(ui.summary)
            pass(5_000)
            assertEquals("Este arquivo é igual ao que já está no app. Nada mudou.", ui.message)
        }
    }

    /** Sem ler o disco, o que está na memória são as frases padrão: nem vira cópia, nem é trocado. */
    @Test
    fun anUnreadDiskIsNeitherCopiedNorOverwritten() {
        val disk = Disk()
        savedFile(disk)
        val good = files.files.getValue(FILE)
        val kept = disk.texts.toMap()
        for (broken in listOf<Disk.() -> Unit>({ failReads = true }, { hangs = true })) {
            disk.apply(broken)
            opened(disk) {
                open()
                assertFalse(app.copy.canStart())
                assertFailed("lendo", "Ainda estou lendo")
                app.copy.saveTo(FILE)
                pass(PhraseCopy.DISK_LIMIT_MILLIS + 100)
                assertFailed("salvar", "Não salvei", "apague")
                app.copy.openFrom(FILE)
                pass(PhraseCopy.DISK_LIMIT_MILLIS + 100)
                assertFailed("restaurar", "Nada mudou")
                app.copy.confirm()
                pass(100_000)
                assertFalse(app.copy.canStart())
                assertFailed("ilegível", "Não consegui ler o que está guardado")
            }
            disk.failReads = false
            disk.hangs = false
            assertTrue(good.contentEquals(files.files[FILE]))
            assertEquals(kept, disk.texts)
        }
    }

    /** Só os ajustes não foram lidos: a cópia levaria o padrão no lugar deles. */
    @Test
    fun unreadAdjustsAloneAlsoStopTheCopy() = opened(Disk(), settingsDisk = Disk().apply { failReads = true }) {
        open()
        app.copy.saveTo(FILE)
        pass(1_000)
        assertFailed("ajustes", "Não salvei")
        assertTrue(files.files.isEmpty())
    }

    @Test
    fun savedIsOnlySaidAfterReadingTheSameBytesBack() = opened(Disk()) {
        open()
        for ((what, stored) in listOf<Pair<String, (ByteArray) -> ByteArray>>(
            "disco cheio" to { it.copyOf(it.size / 2) },
            "vazio" to { ByteArray(0) },
            "sobra do arquivo antigo" to { it + "\nfim\n".encodeToByteArray() },
        )) {
            files.stored = stored
            save()
            assertFailed(what, "Não salvei", "apague")
        }
        files.stored = { it }
        save()
        assertFalse(ui.failed)
    }

    /** Quem serve o arquivo é outro app: pode recusar, demorar ou nunca responder. */
    @Test
    fun aFileThatFailsOrNeverAnswersEndsInAPlainMessage() {
        savedFile()
        opened(Disk()) {
            open()
            for (failure in listOf<() -> Throwable>(
                { SecurityException("segredo") }, { FileNotFoundException() }, { IOException() }, { NullPointerException() }, { IllegalArgumentException() },
            )) {
                files.failure = failure
                save()
                assertFailed("$failure", "Não salvei")
                openFile()
                assertFailed("$failure", "Não consegui ler o arquivo. Nada mudou.")
            }
            files.failure = null
            files.delayMillis = 8_000
            openFile()
            assertEquals("Lendo o arquivo…", ui.busy)
            assertFalse(app.copy.canStart())
            app.copy.openFrom(FILE) // já há um pedido em curso
            pass(8_000)
            assertNotNull(ui.summary)
            app.copy.dismiss()
            files.hangs = true
            save()
            pass(PhraseCopy.FILE_LIMIT_MILLIS - 400)
            assertEquals("Salvando…", ui.busy)
            pass(400)
            assertFailed("trava", "Não salvei")
            openFile()
            pass(PhraseCopy.FILE_LIMIT_MILLIS)
            assertFailed("trava", "Nada mudou")
            app.act(UiAction.Back)
            assertEquals(AppScreen.PHRASES, state.screen) // o toque segue
        }
    }

    /** Um Error, que não é Exception, também não pode deixar a tela em "Lendo…" para sempre. */
    @Test
    fun evenAnErrorEndsTheWait() = appTest(files = files) {
        open()
        files.failure = { StackOverflowError() }
        app.copy.openFrom(FILE)
        pass(100)
        assertFailed("Error", "Não consegui ler o arquivo")
    }

    @Test
    fun aBadFileChangesNothing() {
        savedFile()
        val good = files.files.getValue(FILE)
        val disk = Disk()
        opened(disk) {
            open()
            create("Lua", "Quero ver a lua.")
            pass(5_000)
            val kept = disk.texts.toMap()
            for ((message, bytes) in listOf(
                PhraseCopy.UNREADABLE to good.copyOf(good.size - 6),
                PhraseCopy.UNREADABLE to ByteArray(0),
                PhraseCopy.UNREADABLE to good + ByteArray(PhraseBackupCodec.MAX_BYTES) { ' '.code.toByte() },
                "Este arquivo é de uma versão mais nova do app. Atualize o app. Nada mudou." to good.decodeToString().replaceFirst(";1;", ";2;").encodeToByteArray(),
            )) {
                files.files[FILE] = bytes
                openFile()
                assertFailed("${bytes.size}", message)
                app.copy.confirm()
                pass(1_000)
            }
            assertEquals(kept, disk.texts)
            assertEquals("Quero ver a lua.", touch("minha-1"))
        }
    }

    /** O disco recusou: vale até fechar, e a tela diz. */
    @Test
    fun whenThePhoneCannotKeepItTheScreenSaysSo() {
        savedFile()
        val disk = Disk()
        for (broken in listOf<Disk.() -> Unit>({ failWrites = true }, { writeMillis = 60_000 })) opened(disk.apply { failWrites = false; writeMillis = 0 }) {
            open()
            openFile()
            disk.apply(broken)
            app.copy.confirm()
            pass(PhraseCopy.STORE_LIMIT_MILLIS + 100)
            assertEquals(PhraseCopyUi(message = PhraseCopy.NOT_STORED, failed = true), ui)
            assertEquals("Quero tomar banho.", touch("minha-1"))
        }
        assertTrue(disk.texts.isEmpty())
    }

    /** Um toque nos Ajustes logo depois de confirmar, com o disco lento, é mais novo que o arquivo: ele ganha, na tela e no disco. */
    @Test
    fun aTouchRightAfterConfirmingIsNotUndoneByTheSlowDisk() {
        savedFile()
        val disk = Disk()
        opened(disk) {
            open()
            openFile()
            disk.writeMillis = 500
            app.copy.confirm()
            app.act(UiAction.UpdateSettings(state.settings.copy(dwellMillis = 700)))
            pass(3_000)
            assertEquals(700L, state.settings.dwellMillis)
        }
        opened(disk) {
            open()
            assertEquals(AppSettings(dwellMillis = 700, speechRate = 1.2f, yesNo = YesNoMapping.DOWN_YES), state.settings)
        }
    }

    /** A voz nova dá um exemplo, mas nunca por cima de quem fala nem da campainha. */
    @Test
    fun theNewVoiceIsHeardOnlyWhenNobodyIsSpeaking() {
        savedFile()
        fun samples(before: AppRig.() -> Unit): List<String> {
            lateinit var said: List<String>
            opened(Disk()) {
                open()
                openFile()
                before()
                app.copy.confirm()
                pass(4_000)
                said = voice.texts
            }
            return said
        }
        assertEquals(listOf("Esta é a voz do comunicador."), samples {})
        assertEquals(listOf("Quero mudar de posição."), samples { app.act(UiAction.SelectItem("posicao")); pass(100) })
        assertEquals(emptyList(), samples { app.act(UiAction.RingBell); pass(100) })
    }

    @Test
    fun theSummaryIsForgottenWhenTheCaregiverGoesToDoSomethingElse() {
        savedFile()
        for (leave in listOf<AppRig.() -> Unit>({ app.copy.dismiss() }, { app.act(UiAction.OpenPhraseEditor) }, { app.act(UiAction.Back); app.act(UiAction.OpenPace) })) {
            opened(Disk()) {
                open()
                openFile()
                assertNotNull(ui.summary)
                leave()
                assertEquals(PhraseCopyUi(), ui)
                app.copy.confirm()
                pass(200)
                assertEquals(AppSettings(), state.settings)
            }
        }
    }

    /** Vai ao editor com o pedido em curso e volta com "Banho" salvo; [late] = a resposta chegou com o editor ainda aberto, antes de salvar. */
    private fun AppRig.editMeanwhile(late: Boolean) {
        pass(1_000)
        assertNotNull(ui.busy)
        listOf(UiAction.OpenPhraseEditor, UiAction.OpenPhraseGroup("banheiro"), UiAction.NewPhrase).forEach(app::act)
        if (late) pass(20_000)
        assertEquals(!late, ui.busy != null)
        listOf(UiAction.SavePhrase(null, "Banho", "Quero tomar banho."), UiAction.Back, UiAction.Back).forEach(app::act)
        assertEquals(AppScreen.PACE, state.screen)
        if (!late) pass(20_000) // e, se já respondeu, nem um instante: o que está à vista já é o certo
    }

    /** O arquivo só muda os ajustes, e uma frase nasce enquanto ele é lido: o resumo tem de dizer que ela vai embora. */
    @Test
    fun aPhraseMadeWhileTheFileIsReadIsInTheSummary() {
        opened(Disk()) {
            open()
            adjust { it.copy(dwellMillis = 1_500) }
            save()
        }
        for (late in listOf(false, true)) opened(Disk()) {
            open()
            files.delayMillis = 8_000
            app.copy.openFrom(FILE)
            editMeanwhile(late)
            assertEquals(listOf(0, 1, false), ui.summary?.run { listOf(inFile, today, samePhrases) }, "late=$late")
            app.copy.dismiss()
            app.copy.confirm()
            pass(200)
            assertEquals("Quero tomar banho.", touch("minha-1"))
        }
    }

    /** "É igual" e "Salvo" também são sobre as frases, e também envelhecem. */
    @Test
    fun theOtherAnswersFollowAPhraseMadeMeanwhile() {
        for (late in listOf(false, true)) opened(Disk()) {
            open()
            files.delayMillis = 0
            save()
            files.delayMillis = 4_000
            app.copy.openFrom(FILE)
            editMeanwhile(late)
            assertEquals(listOf(0, 1, false), ui.summary?.run { listOf(inFile, today, samePhrases) }, "late=$late")
            app.copy.saveTo(FILE)
            pass(1_000)
            app.act(UiAction.OpenPhraseEditor)
            app.act(UiAction.OpenPhraseGroup("banheiro"))
            if (late) pass(20_000)
            app.act(UiAction.HidePhrase("minha-1", hidden = true))
            pass(20_000)
            assertFailed("salvar, late=$late", "foi salvo, mas sem o que você mudou", "Salve de novo")
        }
    }

    /** Ajuste mudado na tela com o pedido em curso ou com o resumo à vista. */
    @Test
    fun anAdjustMadeMeanwhileIsNeitherLostNorHidden() {
        opened(Disk()) {
            open()
            adjust { it.copy(dwellMillis = 1_500) }
            save()
            files.delayMillis = 4_000
            app.copy.saveTo(FILE)
            pass(1_000)
            adjust { it.copy(dwellMillis = 2_000) }
            pass(20_000)
            assertFailed("salvar", "foi salvo, mas sem o que você mudou")
            app.copy.openFrom(FILE)
            pass(1_000)
            adjust { it.copy(dwellMillis = 1_500) }
            pass(20_000)
            assertEquals("Este arquivo é igual ao que já está no app. Nada mudou.", ui.message)
            app.copy.openFrom(FILE)
            pass(1_000)
            adjust { it.copy(yesNo = YesNoMapping.DOWN_YES) }
            pass(20_000)
            assertEquals(AppSettings(dwellMillis = 1_500), ui.summary?.settings) // a tela o compara com os de agora
            adjust { it.copy(speechPitch = 0.8f) }
            app.copy.confirm()
            assertEquals(AppSettings(dwellMillis = 1_500), state.settings)
        }
    }

    /** Arquivo mudado à mão com ajustes que não têm botão no app: não entram, nem na sessão nem no disco. */
    @Test
    fun adjustsWithoutAButtonStayAsTheyAre() {
        savedFile()
        val good = files.files.getValue(FILE).decodeToString()
        val bad = good.replace("accessMode=GAZE", "accessMode=TOUCH_ONLY").replace("directionMode=THREE", "directionMode=TWO_HORIZONTAL").replace("bellCapMinutes=10", "bellCapMinutes=1")
        assertEquals(good.length + 14, bad.length)
        files.files[FILE] = bad.encodeToByteArray()
        val disk = Disk()
        val expected = AppSettings(dwellMillis = 1_500, speechRate = 1.2f, yesNo = YesNoMapping.DOWN_YES)
        assertEquals(DirectionMode.THREE to AccessMode.GAZE, expected.directionMode to expected.accessMode)
        opened(disk) {
            open()
            openFile()
            app.copy.confirm()
            pass(200)
            assertEquals(expected, state.settings)
            openFile()
            assertEquals("Este arquivo é igual ao que já está no app. Nada mudou.", ui.message)
        }
        opened(disk) {
            open()
            pass(200)
            assertEquals(expected, state.settings)
        }
    }

    @Test
    fun whenTheFilesScreenDoesNotOpenTheScreenSaysWhatToDo() = opened(Disk()) {
        open()
        app.copy.noFilesScreen(pinned = true)
        assertFailed("fixado", "Solte o app antes")
        app.copy.noFilesScreen(pinned = false)
        assertFailed("sem tela", "não abriu a tela de arquivos")
        app.copy.notChosen(pinned = true)
        assertFailed("fixado, sem escolher", "solte o app antes")
        app.copy.notChosen(pinned = false)
        assertEquals(PhraseCopyUi(), ui)
        assertEquals("frases-2027-01-01.comunicador", app.copy.fileName)
    }

    private companion object {
        const val FILE = "content://arquivos/1"
    }
}
