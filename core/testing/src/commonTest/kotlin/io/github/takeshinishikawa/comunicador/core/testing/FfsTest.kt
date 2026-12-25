package io.github.takeshinishikawa.comunicador.core.testing

import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.model.QualityFlags
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class FfsTest {
    private fun frame(i: Int, r: Random): FaceFeatures {
        fun v() = (r.nextFloat() - 0.5f) * 2f
        return FaceFeatures(
            tsNanos = 5_000_000_000L + i * 33_333_333L, facePresent = true,
            irisLeftX = v(), irisLeftY = v(), irisRightX = v(), irisRightY = v(),
            openLeft = r.nextFloat(), openRight = r.nextFloat(),
            hasBlendshapes = i % 2 == 0,
            eyeLookInLeft = r.nextFloat(), eyeLookOutLeft = r.nextFloat(), eyeLookUpLeft = r.nextFloat(),
            eyeLookDownLeft = r.nextFloat(), eyeLookInRight = r.nextFloat(), eyeLookOutRight = r.nextFloat(),
            eyeLookUpRight = r.nextFloat(), eyeLookDownRight = r.nextFloat(),
            eyeBlinkLeft = 1e-7f * r.nextFloat(), eyeBlinkRight = -0f,
            headYaw = v() * 90f, headPitch = v() * 45f, headRoll = v() * 30f, headZ = 20f + 80f * r.nextFloat(), faceX = v() * 0.6f, faceY = v() * 0.6f,
            irisDiameterPx = 123456.78f * r.nextFloat(), faceLuma = r.nextFloat(),
            qualityFlags = QualityFlags.LOW_LIGHT + QualityFlags.BLENDSHAPES_OFF,
        )
    }

    private val series: List<FaceFeatures> = Random(42).let { r ->
        List(200) { frame(it, r) } + FaceFeatures.noFace(9_999_999_999L, QualityFlags.IRIS_UNRELIABLE)
    }

    @Test
    fun roundTripIsIdentical() {
        val text = Ffs.writeToString(series, comments = listOf("teste"))
        val back = Ffs.read(text)
        assertEquals(series, back)
        assertEquals(text, Ffs.writeToString(back, comments = listOf("teste")))
    }

    @Test
    fun headerHasVersionAndColumns() {
        val lines = Ffs.writeToString(series.take(1)).lines()
        assertEquals("#ffs 2", lines[0])
        assertEquals("#columns " + Ffs.COLUMNS.joinToString(","), lines[1])
        assertEquals(28, Ffs.COLUMNS.size)
    }

    @Test
    fun unknownVersionIsRejected() {
        val text = Ffs.writeToString(series.take(2)).replaceFirst("#ffs 2", "#ffs 1")
        val e = assertFailsWith<FfsFormatException> { Ffs.read(text) }
        assertTrue("versão" in e.message.orEmpty())
        assertFailsWith<FfsFormatException> { Ffs.read("ffs 1\n") }
        assertFailsWith<FfsFormatException> { Ffs.read("#ffs 2\n") } // sem #columns
    }

    @Test
    fun columnsMayBeReorderedButNotMissingOrUnknown() {
        val text = Ffs.writeToString(series.take(3))
        val lines = text.lines()
        val names = Ffs.COLUMNS
        val perm = names.indices.reversed()
        val reordered = buildString {
            append(lines[0]).append('\n')
            append("#columns ").append(perm.joinToString(",") { names[it] }).append('\n')
            lines.drop(2).filter { it.isNotEmpty() }.forEach { l ->
                val f = l.split(','); append(perm.joinToString(",") { f[it] }).append('\n')
            }
        }
        assertEquals(series.take(3), Ffs.read(reordered))
        assertFailsWith<FfsFormatException> { Ffs.read(text.replaceFirst(",qualityFlags", "")) }
        assertFailsWith<FfsFormatException> { Ffs.read(text.replaceFirst("tsNanos", "timestamp")) }
    }

    @Test
    fun malformedRowsAreRejected() {
        val header = Ffs.writeToString(emptyList())
        assertFailsWith<FfsFormatException> { Ffs.read(header + "1,2,3\n") }
        val row = Ffs.writeToString(series.take(1)).lines()[2]
        assertFailsWith<FfsFormatException> { Ffs.read(header + row.replaceFirst(",1,", ",x,") + "\n") }
    }

    @Test
    fun floatTextRoundTripsExactly() {
        val r = Random(7)
        repeat(100_000) {
            val v = Float.fromBits(r.nextInt())
            val back = FfsNumber.parse(FfsNumber.format(v))
            if (v.isNaN()) assertTrue(back.isNaN()) else assertEquals(v.toRawBits(), back.toRawBits(), "valor $v")
        }
        assertEquals("0.1", FfsNumber.format(0.1f))
        assertEquals("45", FfsNumber.format(45f))
        assertEquals("-12.5", FfsNumber.format(-12.5f))
        assertEquals("1e-7", FfsNumber.format(1e-7f))
        assertEquals("-0", FfsNumber.format(-0f))
        assertEquals("123456790", FfsNumber.format(123456789f))
        assertEquals("1.234568e9", FfsNumber.format(1234567890f))
        assertEquals("0.33333334", FfsNumber.format(1f / 3f))
    }

    @Test
    fun floatParseIsStrict() {
        for (bad in listOf("1f", "1.5f", "1d", "0x1p3", " 1", "1 ", "+1", "1E5", ".5", "5.", "01", "-", "", "1e", "1e+5",
            "nan", "inf", "1e39")) {
            assertFailsWith<NumberFormatException>("aceitou '$bad'") { FfsNumber.parse(bad) }
        }
        assertEquals(0.5f, FfsNumber.parse("0.5"))
        assertEquals(-1.5e-7f, FfsNumber.parse("-1.5e-7"))
        assertEquals((-0f).toRawBits(), FfsNumber.parse("-0").toRawBits())
    }
}
