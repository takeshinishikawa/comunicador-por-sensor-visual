package io.github.takeshinishikawa.comunicador.gaze

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Textos do resumo sobre resultados de verdade da [LookTrial] ([ExactEye]). */
class LookSummaryTest {
    private val eye = ExactEye()
    private val nine = GridLayouts.ninePoints().map { eye.sample(it) }
    private fun aside(targets: List<GridTarget> = GRID_3X4_CENTERS) = targets.map { eye.sample(it, yaw = 3f, pitch = -4f, faceX = 0.16f, faceY = 0.03f) }

    private fun look(
        still: List<GridPointSample> = stillTargets().map { eye.sample(it) },
        moved: List<GridPointSample> = aside(),
    ) = LookTrial.evaluate(PHONE_PORTRAIT, nine, still, moved)

    private val perfect = EightWayTrial.score(
        PHONE_PORTRAIT,
        List(3) {
            EightWay.entries.associateWith { w ->
                GridPointSample(w.target(), floatArrayOf(w.dx * 0.07f, w.dy * 0.07f), 30, openness = if (w.dy < 0) 0.2f else 0.3f, blink = 0.05f)
            }
        },
    )

    private fun lines(r: LookResult, s: EightWayScore? = perfect) = LookSummary.verdicts(r, s).associateBy { it.title.substringBefore(":") }

    @Test
    fun numbersUseCommaAndAFixedNumberOfDecimals() {
        assertEquals(
            listOf("0,2", "-0,1", "3,0", "12,34", "0,0", "—", "—", "6", "-0,0070"),
            listOf(
                LookSummary.number(0.16f), LookSummary.number(-0.12f), LookSummary.number(2.96f), LookSummary.number(12.341f, 2),
                LookSummary.number(-0.01f), LookSummary.number(Float.NaN), LookSummary.number(Float.POSITIVE_INFINITY),
                LookSummary.number(6f, 0), LookSummary.number(-0.007f, 4),
            ),
        )
        assertEquals(listOf("+0,1", "-0,1", "0,0"), listOf(0.1f, -0.1f, 0.01f).map { LookSummary.signed(it) })
    }

    @Test
    fun verdictsComeInOrderWithTheNumbersThatDecide() {
        val r = look()
        val v = LookSummary.verdicts(r, perfect)
        assertEquals(
            listOf(
                "3. Recentrar com 1 olhar: PASSOU", "Homografia: NÃO PASSOU",
                "2. Oito direções: NÃO MEDIDO", "Grade 2×3: PASSOU",
            ),
            v.map { it.title },
        )
        val recentered = r.models.getValue(LookModel.RECENTER)
        val today = r.models.getValue(LookModel.TODAY)
        assertTrue(
            v[0].detail.startsWith("mexeu ${LookSummary.number(today.moved.meanErrorCm)} → ${LookSummary.number(recentered.moved.meanErrorCm)} cm (-"),
            v[0].detail,
        )
        assertTrue(" ± " in v[0].detail.substringAfter("; parado "), v[0].detail)
        assertEquals("12 de 12 (precisa de 90%)", v[3].detail)
        assertEquals("24 de 24, 1 execução; falta a 2ª execução", v[2].detail)
        assertEquals("2. Oito direções: PASSOU", LookSummary.verdicts(r, perfect + perfect)[2].title)
        assertTrue("48 de 48, soma de 2" in LookSummary.verdicts(r, perfect + perfect)[2].detail)
    }

    @Test
    fun notMeasuredSaysWhy() {
        fun recenter(r: LookResult) = lines(r).getValue("3. Recentrar com 1 olhar").also { assertEquals(Verdict.NOT_MEASURED, it.verdict) }.detail
        assertEquals("a parte depois de mexer não foi medida", recenter(look(moved = emptyList())))
        assertEquals("sinal perdido: 9 de 12 alvos depois de mexer", recenter(look(moved = aside().take(9))))
        assertEquals("sinal perdido: 10 de 24 alvos parados", recenter(look(still = stillTargets().take(10).map { eye.sample(it) })))
        assertEquals("a parte das setas não foi medida", lines(look(), null).getValue("2. Oito direções").detail)
        val half = perfect.copy(measured = 10)
        assertEquals("sinal perdido: 10 de 24 alvos com seta, 1 execução", lines(look(), half).getValue("2. Oito direções").detail)
        val small = lines(look(moved = GRID_3X4_CENTERS.map { eye.sample(it, yaw = 2f) })).getValue("3. Recentrar com 1 olhar")
        assertEquals("3. Recentrar com 1 olhar: NÃO MEDIDO (movimento pequeno)", small.title)
        assertTrue(small.detail.endsWith("Refaça afastando mais o celular para o lado"))
    }

    /** Alvos colhidos, mas sem pose ou com a homografia sem leitura: não foi o sinal dos olhos que se perdeu. */
    @Test
    fun seenTargetsAreNeverCalledLost() {
        val noPose = look(moved = GRID_3X4_CENTERS.map { eye.sample(it, yaw = 3f, pitch = -4f, faceX = 0.16f, pose = false) })
        assertEquals(12, noPose.models.getValue(LookModel.TODAY).moved.measured)
        val v = lines(noPose)
        assertEquals("faltou a posição da cabeça: valeram 0 de 12 alvos depois de mexer", v.getValue("3. Recentrar com 1 olhar").detail)
        assertEquals(Verdict.FAILED, v.getValue("Homografia").verdict) // não precisa de pose
        val stillNoPose = lines(look(still = stillTargets().map { eye.sample(it, pose = false) }))
        assertEquals("faltou a posição da cabeça: valeram 0 de 24 alvos parados", stillNoPose.getValue("3. Recentrar com 1 olhar").detail)

        val r = look()
        fun without(m: LookModel) = r.copy(models = r.models + (m to r.models.getValue(m).copy(moved = StageScore(12, 0, Float.NaN, null))))
        assertEquals(
            "a conta da homografia não fechou: valeram 0 de 12 alvos depois de mexer", lines(without(LookModel.HOMOGRAPHY)).getValue("Homografia").detail,
        )
        // Perdido de verdade continua dizendo quantos foram vistos, também para quem precisa de pose.
        assertEquals("sinal perdido: 9 de 12 alvos depois de mexer", lines(look(moved = aside().take(9))).getValue("3. Recentrar com 1 olhar").detail)
    }

    /** Fonte de 11 sp, letras de mesma largura: até 50 cabem na largura de um celular em pé. */
    @Test
    fun tablesFitThePhoneAndTheCompassIsInPlace() {
        val r = look(moved = aside().take(9))
        val table = LookSummary.modelTable(r)
        assertEquals(5, table.size)
        assertEquals("erro, cm         parado    mexeu     2×3", table[0])
        assertTrue(table[1].startsWith("hoje ") && "(9)" in table[1] && table[1].endsWith("12/12"), table[1])
        for (line in table + LookSummary.axisLines(r)[1]) assertTrue(line.length <= 50, "${line.length}: $line")
        assertEquals(4, LookSummary.axisLines(r).size)
        assertEquals(2, LookSummary.headLines(r).size)

        val s = perfect.copy(hits = perfect.hits + (EightWay.UP_LEFT to 1) + (EightWay.DOWN to 0))
        assertEquals(listOf(listOf("↖ 1/3", "↑ 3/3", "↗ 3/3"), listOf("← 3/3", "19/24", "→ 3/3"), listOf("↙ 3/3", "↓ 0/3", "↘ 3/3")), LookSummary.compass(s))
        assertEquals("↑ 6/6", LookSummary.compass(perfect + perfect)[0][1])
    }
}
