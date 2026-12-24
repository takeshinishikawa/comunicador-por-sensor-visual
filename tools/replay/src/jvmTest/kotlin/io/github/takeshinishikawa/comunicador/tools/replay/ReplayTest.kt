package io.github.takeshinishikawa.comunicador.tools.replay

import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.testing.Ffs
import io.github.takeshinishikawa.comunicador.core.testing.SyntheticParams
import io.github.takeshinishikawa.comunicador.core.testing.SyntheticSeries
import io.github.takeshinishikawa.comunicador.core.testing.TargetStep
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReplayTest {
    private val bias = -0.08f // retrato: olhar o centro já dá "para baixo"
    private val amp = 0.15f // além da borda (modo direção)
    private val calibrationMillis = 8_000L

    /**
     * Série de exemplo **sintética** (sem dado de pessoa): roteiro da calibração de direção, depois direita, cima e
     * esquerda (1,5 s cada, centro entre eles) e uma piscada longa de 1,3 s no centro, a partir de 12,5 s.
     */
    private fun exampleSeries(): List<FaceFeatures> {
        val steps = listOf(
            TargetStep(0f, bias, 2_000), TargetStep(0f, bias + amp, 1_500), TargetStep(0f, bias - amp, 1_500),
            TargetStep(-amp, bias, 1_500), TargetStep(amp, bias, 1_500), // fim da calibração em 8 s
            TargetStep(0f, bias, 1_000), TargetStep(amp, bias, 1_500), // direita 9,0–10,5 s
            TargetStep(0f, bias, 1_000), TargetStep(0f, bias + amp, 1_500), // cima 11,5–13,0 s
            TargetStep(0f, bias, 3_500), // centro 13,0–16,5 s, com a piscada longa 14,0–15,3 s
            TargetStep(-amp, bias, 1_500), TargetStep(0f, bias, 1_000), // esquerda 16,5–18,0 s
        )
        val frames = SyntheticSeries.generate(
            SyntheticParams(seed = 7L, durationMillis = steps.sumOf { it.durationMillis }, targets = steps, blinksPerMinute = 0.0),
        ).toList()
        val t0 = frames.first().tsNanos
        return frames.map { f ->
            val ms = (f.tsNanos - t0) / 1_000_000L
            if (ms in 14_000L until 15_300L) {
                f.copy(openLeft = 0.02f, openRight = 0.02f, eyeBlinkLeft = 0.9f, eyeBlinkRight = 0.9f)
            } else {
                f
            }
        }
    }

    private class Line(val kind: String, val t: Long, val fields: Map<String, String>)

    private fun parse(out: String): List<Line> = out.lineSequence().filter { it.isNotBlank() && !it.startsWith("#") }.map { line ->
        val parts = line.split(' ')
        val fields = parts.drop(1).associate { it.substringBefore('=') to it.substringAfter('=') }
        Line(parts[0], fields["t"]?.toLong() ?: -1L, fields)
    }.toList()

    @Test
    fun replaysCalibrationDirectionsAndLongBlink() {
        val out = StringBuilder()
        replay(Ffs.writeToString(exampleSeries()).lineSequence(), out)
        println(out)
        val lines = parse(out.toString())
        val cal = lines.single { it.kind == "CALIBRACAO" }
        assertEquals("DONE", cal.fields["estado"])
        assertEquals("BLENDSHAPES,IRIS_ONLY", cal.fields["variantes"])
        assertTrue(cal.t in calibrationMillis..calibrationMillis + 200, "calibração terminou em ${cal.t}")

        for (variant in listOf("BLENDSHAPES", "IRIS_ONLY")) {
            val dirs = lines.filter { it.kind == "DIRECAO" && it.fields["variante"] == variant }
            fun first(direction: String) = dirs.first { it.fields["direcao"] == direction }.t
            assertTrue(first("RIGHT") in 9_000L..9_500L, "$variant direita em ${first("RIGHT")}")
            assertTrue(first("UP") in 11_500L..12_000L, "$variant cima em ${first("UP")}")
            assertTrue(first("LEFT") in 16_500L..17_000L, "$variant esquerda em ${first("LEFT")}")
            // Na piscada a direção some (UNKNOWN) e volta ao centro.
            assertTrue(dirs.any { it.fields["direcao"] == "UNKNOWN" && it.t in 14_000L..14_100L })
            assertTrue(dirs.none { it.fields["direcao"] == "DOWN" }, "$variant leu BAIXO sem alvo de baixo")
        }
        val blink = lines.single { it.kind == "PISCADA_LONGA" }
        assertTrue(blink.t in 15_300L..15_400L, "piscada emitida em ${blink.t}")
        assertTrue(blink.fields.getValue("duracaoMs").toLong() in 1_250L..1_350L)
        val end = lines.last()
        assertEquals("FIM", end.kind)
        assertEquals(exampleSeries().size.toString(), end.fields["quadros"])
    }

    @Test
    fun cliReadsFileAndReportsErrors() {
        val dir = File(System.getProperty("java.io.tmpdir"), "replay-test-${System.nanoTime()}").apply { mkdirs() }
        try {
            val good = File(dir, "exemplo.ffs").apply { writeText(Ffs.writeToString(exampleSeries(), listOf("exemplo sintetico"))) }
            val out = StringBuilder()
            val err = StringBuilder()
            assertEquals(0, runCli(arrayOf(good.path), out, err))
            assertTrue(out.startsWith("# replay arquivo=exemplo.ffs"))
            assertTrue("PISCADA_LONGA" in out && "FIM quadros=" in out)
            assertEquals("", err.toString())

            val bad = File(dir, "ruim.ffs").apply { writeText("#ffs 99\n") }
            assertEquals(1, runCli(arrayOf(bad.path), StringBuilder(), err))
            assertTrue("erro no .ffs" in err)
            assertEquals(1, runCli(arrayOf(File(dir, "nao-existe.ffs").path), StringBuilder(), StringBuilder()))
            assertEquals(2, runCli(emptyArray(), StringBuilder(), StringBuilder()))

            // Arquivo que existe mas não abre: mensagem e código 1, não um stack trace. (root lê tudo: não se aplica.)
            if (good.setReadable(false) && !good.canRead()) {
                val ioErr = StringBuilder()
                assertEquals(1, runCli(arrayOf(good.path), StringBuilder(), ioErr))
                assertTrue("não consegui ler" in ioErr, ioErr.toString())
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun shortSeriesEndsWithIncompleteCalibration() {
        val out = StringBuilder()
        replay(Ffs.writeToString(exampleSeries().take(60)).lineSequence(), out)
        val lines = parse(out.toString())
        assertEquals("INCOMPLETA", lines.single { it.kind == "CALIBRACAO" }.fields["estado"])
        assertEquals("FIM", lines.last().kind)
    }
}
