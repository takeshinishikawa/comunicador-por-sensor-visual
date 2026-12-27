package io.github.takeshinishikawa.comunicador.tools.replay

import io.github.takeshinishikawa.comunicador.lab.recording.RecordingStore
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A pasta das gravações no celular: nada pela metade, e apagar apaga tudo. */
class RecordingStoreTest {
    private val root = Files.createTempDirectory("gravacoes").toFile()
    private val dir = File(root, "gravacoes")

    @AfterTest
    fun clean() {
        root.deleteRecursively()
    }

    @Test
    fun savesListsAndDeletes() {
        val s = RecordingStore(dir)
        assertEquals(emptyList(), s.list())
        val a = assertNotNull(s.save(s.ticket(), "g-1.zip") { out ->
            out.write(1)
            assertEquals(emptyList(), s.list()) // pela metade não aparece
        })
        val b = assertNotNull(s.save(s.ticket(), "g-2.zip") { it.write(ByteArray(200_000)) })
        assertEquals(listOf(b, a), s.list())
        assertEquals(listOf(200_000L, 1L), s.list().map { it.length() })
        assertTrue(s.delete(a) && s.delete(a))
        assertEquals(listOf(b), s.list())
        assertTrue(s.deleteAll())
        assertFalse(dir.exists())
        assertNotNull(s.save(s.ticket(), "g-3.zip") { it.write(1) }) // a pasta volta
    }

    @Test
    fun aFailureLeavesNothing() {
        val s = RecordingStore(dir)
        assertFailsWith<IOException> { s.save(s.ticket(), "g.zip") { it.write(ByteArray(100_000)); throw IOException("sem espaço") } }
        assertEquals(0, dir.listFiles()!!.size)
        root.deleteRecursively()
        root.writeText("não é pasta")
        assertFailsWith<IOException> { s.save(s.ticket(), "g.zip") { it.write(1) } }
    }

    @Test
    fun deletingWinsOverARecordingBeingWritten() {
        val s = RecordingStore(dir)
        assertNull(s.save(s.ticket(), "g.zip") { it.write(ByteArray(100_000)); assertTrue(s.deleteAll()); it.write(ByteArray(100_000)) })
        assertFalse(dir.exists())
        // Apagaram entre o fim do teste e o começo da escrita.
        val ticket = s.ticket()
        s.deleteAll()
        assertNull(s.save(ticket, "g.zip") { it.write(1) })
        assertFalse(dir.exists())
    }

    @Test
    fun whatADeadAppLeftIsCleaned() {
        dir.mkdirs()
        File(dir, "g.zip.parcial").writeText("x")
        File(dir, "g.zip").writeText("x")
        assertEquals(listOf("g.zip"), RecordingStore(dir).list().map { it.name })
        assertEquals(1, dir.listFiles()!!.size)
    }
}
