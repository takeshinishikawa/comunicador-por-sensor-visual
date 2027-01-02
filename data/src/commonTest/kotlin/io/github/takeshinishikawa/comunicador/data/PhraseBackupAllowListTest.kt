package io.github.takeshinishikawa.comunicador.data

import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** A lista fechada do que entra no arquivo da cópia. O arquivo feito com o disco cheio está em `PhraseCopyWiringTest`, de `:app`. */
class PhraseBackupAllowListTest {
    private val whole = PhraseBackupCodec.encode(PhraseBackup("2027-01-01", DefaultPhrases.TREE, AppSettings())).decodeToString()

    private fun assertRefused(text: String) = assertEquals(BackupReading.Unreadable, PhraseBackupCodec.read(text.encodeToByteArray()), text.takeLast(200))

    /** Lista fechada: outro bloco, mesmo bem formado, recusa o arquivo. */
    @Test
    fun aBlockThatIsNotOnTheListIsRefused() {
        assertIs<BackupReading.Copy>(PhraseBackupCodec.read(whole.encodeToByteArray()))
        for (block in listOf("[calibracao]\n1;1;2;0.1,0.2#", "[palavras]\n1;agua=3;#", "[texto]\n1;1798000000000;Oi#")) {
            assertRefused(whole.replace("[ajustes]\n", "$block\n[ajustes]\n"))
            assertRefused(whole.replace("[frases]\n", "$block\n[frases]\n"))
            assertRefused(whole.replace("\nfim", "\n$block\nfim"))
        }
    }

    /** Campo novo em [AppSettings]? Decida se ele vai no arquivo: aqui, em `PhraseBackupCodec.FIELDS` e no resumo da tela Ajustes. */
    @Test
    fun onlyTheDecidedAdjustsGoIntoTheFile() {
        val fields = AppSettings().toString().substringAfter('(').removeSuffix(")").split(", ").map { it.substringBefore('=') }
        assertEquals(PhraseBackupCodec.FIELDS, fields.toSet())
        val line = whole.lines().let { it[it.indexOf("[ajustes]") + 1] }
        assertEquals(PhraseBackupCodec.FIELDS, line.removeSuffix("#").split(';').drop(1).map { it.substringBefore('=') }.toSet())
    }
}
