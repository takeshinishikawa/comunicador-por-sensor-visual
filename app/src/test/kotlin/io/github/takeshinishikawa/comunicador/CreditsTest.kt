package io.github.takeshinishikawa.comunicador

import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A lista e os textos que vão no APK, e o que o repositório diz deles. As dependências e os `.so`, a CI compara (`scripts/check-licenses`). */
class CreditsTest {
    private val root = File("..")
    private val folder = File("src/main/assets/$CREDITS_FOLDER")
    private val lines = creditLines(folder.resolve(CREDITS_LIST).readText())

    /** A tabela "Créditos do app" do THIRD_PARTY.md: nome e licença. */
    private fun table(document: String): Set<String> = document.substringAfter("## Créditos do app").substringBefore("\n### ").lines()
        .filter { it.startsWith("| ") && !it.startsWith("| :") }.drop(1)
        .map { row -> row.split("|").let { "${it[1].trim()} | ${it[2].trim()}" } }.toSet()

    private val listed = lines.map { "${it.name} | ${it.license}" }.toSet()

    @Test
    fun everyComponentHasItsWholeTextAndNoTextIsLeftOver() {
        val credits = readCredits { folder.resolve(it).readText() }
        assertEquals(lines.size, credits.size)
        assertEquals(credits.size, credits.map { it.name }.toSet().size)
        credits.forEach { credit ->
            assertTrue(listOf(credit.name, credit.license, credit.copyright, credit.use).all { it.isNotBlank() }, credit.name)
        }
        // O texto principal é o da licença que a linha diz; no nome do arquivo, sem espaço.
        lines.forEach { line -> assertTrue(line.texts.any { it.startsWith(line.license.replace(' ', '-')) }, line.name) }
        assertEquals(folder.list().orEmpty().toSet() - CREDITS_LIST, lines.flatMap { it.texts }.toSet())
    }

    /** Os textos são os da fonte, inteiros: texto novo ou mudado só entra com a linha dele em `scripts/licenses-texts.sha256`. */
    @Test
    fun everyTextIsTheOneReadAtItsSource() {
        val expected = root.resolve("scripts/licenses-texts.sha256").readLines().filter { it.isNotBlank() && !it.startsWith("#") }
        val actual = folder.listFiles().orEmpty().filter { it.name != CREDITS_LIST }.sortedBy { it.name }.map { file ->
            MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) } + "  " + file.name
        }
        assertEquals(expected.sortedBy { it.substringAfter("  ") }, actual)
    }

    /** O que não foi provado, a tela diz: quem é provável é o mesmo no THIRD_PARTY.md, e a libyuv diz que falta o copyright. */
    @Test
    fun theScreenSaysWhatIsNotConfirmed() {
        val document = root.resolve("THIRD_PARTY.md").readText()
        val probable = document.lines().filter { it.startsWith("| ") && "**provável, não confirmada**" in it }.map { it.split("|")[1].trim() }.toSet()
        assertTrue("pthreadpool" in probable)
        assertEquals(probable, lines.filter { "Presença provável dentro do MediaPipe, não confirmada" in it.use }.map { it.name }.toSet())
        val libyuv = lines.single { it.name == "libyuv" }
        assertEquals("Ainda falta conferir o aviso de copyright na fonte", libyuv.copyright)
        assertTrue("O texto é o modelo geral da licença, sem ano nem titular." in libyuv.use)
    }

    @Test
    fun theThirdPartyFileListsTheSameComponentsAndLicenses() {
        val document = root.resolve("THIRD_PARTY.md").readText()
        assertEquals(listed, table(document))
        assertTrue(listed != table(document.replace("| Okio |", "| Outra |")))
    }

    /** A MPL-2.0 manda dizer onde está o código-fonte. */
    @Test
    fun theSourceOfEigenIsOnALineOfItsOwn() =
        assertEquals("gitlab.com/libeigen/eigen", lines.single { it.name == "Eigen" }.use.lines().last())

    @Test
    fun theLicenseOfThisAppIsTheOneInTheRepository() =
        assertEquals(root.resolve("LICENSE").readText(), folder.resolve("MIT-comunicador.txt").readText())

    @Test
    fun aListOrTextThatCannotBeReadIsAnEmptyListAndNotACrash() {
        assertTrue(readCredits { throw IOException() }.isEmpty())
        assertTrue(readCredits { "linha sem campos" }.isEmpty())
        assertTrue(readCredits { if (it == CREDITS_LIST) "a | MIT | falta.txt | c | d | projeto" else throw IOException() }.isEmpty())
    }
}
