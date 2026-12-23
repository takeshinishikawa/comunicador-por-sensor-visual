package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.model.SwitchEvent
import io.github.takeshinishikawa.comunicador.core.model.SwitchSource
import io.github.takeshinishikawa.comunicador.core.testing.BlinkBin
import io.github.takeshinishikawa.comunicador.core.testing.SyntheticParams
import io.github.takeshinishikawa.comunicador.core.testing.SyntheticSeries
import io.github.takeshinishikawa.comunicador.core.testing.TargetStep
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class LongBlinkDetectorTest {
    private val calibration = collect(calibrationSeries(seed = 7L)).result!!

    private fun ts(i: Int): Long = i * 1_000_000_000L / 30

    /** Série feita à mão a 30 fps: cada trecho é (quadros, tipo) com 'o' aberto, 'c' fechado, 'n' sem rosto. */
    private fun frames(vararg parts: Pair<Int, Char>): List<FaceFeatures> {
        var i = 0
        return parts.flatMap { (n, kind) ->
            List(n) {
                val t = ts(i++)
                when (kind) {
                    'c' -> face(t, open = 0.02f, blink = 0.9f)
                    'n' -> FaceFeatures.noFace(t)
                    else -> face(t)
                }
            }
        }
    }

    private fun run(frames: List<FaceFeatures>, d: LongBlinkDetector): List<SwitchEvent> = frames.mapNotNull(d::update)

    /** Fechamentos da série (trechos com abertura de piscada) como (início, fim) em ns. */
    private fun closures(frames: List<FaceFeatures>): List<Pair<Long, Long>> {
        val out = mutableListOf<Pair<Long, Long>>()
        var start = -1L
        for (f in frames) {
            val closed = f.facePresent && f.openLeft < 0.05f
            if (closed && start < 0) start = f.tsNanos
            if (!closed && start >= 0) {
                out += start to f.tsNanos
                start = -1L
            }
        }
        return out
    }

    private fun closureRuns(frames: List<FaceFeatures>): List<Long> = closures(frames).map { (a, b) -> (b - a) / 1_000_000L }

    /*
     * As séries sintéticas de 10 min abaixo são teste de SANIDADE, não evidência: o gerador é um modelo simples (sem
     * tremulação, olhos iguais, abertura sem ruído). "0 falsos" aqui só mostra que nada óbvio quebrou; a taxa real de
     * falsos sai do aparelho (TK-036/037, ≥ 30 min efetivos).
     */
    @Test
    fun naturalBlinksNeverFireInTenMinutes() {
        // 10 min a 30 fps: 15 piscadas/min de 100–400 ms (histograma padrão), sacadas e perdas de rosto.
        val series = SyntheticSeries.generate(
            SyntheticParams(seed = 2026L, durationMillis = 600_000, saccadesPerMinute = 10.0, faceLossPerMinute = 1.0),
        ).toList()
        val d = LongBlinkDetector(calibration)
        val events = run(series, d)
        val natural = closureRuns(series)
        assertTrue(natural.size > 120, "série deveria ter ~150 piscadas (tem ${natural.size})")
        assertEquals(0, events.size, "falsos acionamentos em 10 min: $events")
        assertTrue(d.closuresEnded >= natural.size - d.cancelledByFaceLoss - 1)
    }

    @Test
    fun slowNaturalBlinksUpTo800MillisDoNotFire() {
        // Estresse: 20 piscadas/min, 20% delas lentas (400–800 ms, ex.: cansaço), 10 min.
        val series = SyntheticSeries.generate(
            SyntheticParams(
                seed = 77L, durationMillis = 600_000, blinksPerMinute = 20.0,
                blinkHistogram = listOf(BlinkBin(100, 400, 0.8), BlinkBin(400, 800, 0.2)),
            ),
        ).toList()
        val events = run(series, LongBlinkDetector(calibration))
        assertTrue(closureRuns(series).count { it >= 400 } > 20)
        assertEquals(0, events.size, "falsos com piscadas lentas: $events")
    }

    @Test
    fun intentionalLongBlinksFireOnceEach() {
        val series = SyntheticSeries.generate(
            SyntheticParams(
                seed = 31L, durationMillis = 300_000, blinksPerMinute = 6.0,
                blinkHistogram = listOf(BlinkBin(1_100, 1_600, 1.0)),
            ),
        ).toList()
        val runs = closures(series)
        // Esperado: cada fechamento, menos os que começam < 1 s depois do último evento (refratário).
        var lastEnd = Long.MIN_VALUE
        val expected = runs.count { (start, end) ->
            val ok = lastEnd == Long.MIN_VALUE || start - lastEnd >= 1_000_000_000L
            if (ok) lastEnd = end
            ok
        }
        val d = LongBlinkDetector(calibration)
        val events = run(series, d)
        assertTrue(runs.size >= 20, "série deveria ter ~30 piscadas longas (tem ${runs.size})")
        assertEquals(expected, events.size, "cada piscada longa fora do refratário dispara uma vez")
        assertEquals(runs.size - expected, d.ignoredRefractory)
        assertTrue(events.all { it.source == SwitchSource.LONG_BLINK && it.holdMillis in 1_100L..1_640L }, "$events")
        assertTrue(events.zipWithNext().all { (a, b) -> b.tsNanos > a.tsNanos })
    }

    @Test
    fun minimumDurationIsRespected() {
        // 27 quadros fechados = 900 ms; 30 = 1.000 ms.
        assertEquals(0, run(frames(10 to 'o', 27 to 'c', 10 to 'o'), LongBlinkDetector(calibration)).size)
        val e = run(frames(10 to 'o', 30 to 'c', 10 to 'o'), LongBlinkDetector(calibration))
        assertEquals(1, e.size)
        assertEquals(1_000L, e.single().holdMillis)
        assertEquals(ts(40), e.single().tsNanos, "tsNanos = início da reabertura")
        // Com mínimo configurado em 1.500 ms, 1.000 ms não basta.
        val strict = LongBlinkDetector(calibration, LongBlinkDetector.Config(minHoldMillis = 1_500))
        assertEquals(0, run(frames(10 to 'o', 30 to 'c', 10 to 'o'), strict).size)
    }

    @Test
    fun faceLossDuringClosureCancels() {
        val d = LongBlinkDetector(calibration)
        assertEquals(0, run(frames(5 to 'o', 20 to 'c', 5 to 'n', 20 to 'c', 10 to 'o'), d).size, "não soma os trechos")
        assertEquals(1, d.cancelledByFaceLoss)
    }

    @Test
    fun shortReopeningToleranceIsOptional() {
        val series = frames(5 to 'o', 18 to 'c', 1 to 'o', 18 to 'c', 10 to 'o')
        val tolerant = LongBlinkDetector(calibration, LongBlinkDetector.Config(gapToleranceMillis = 100))
        val e = run(series, tolerant)
        assertEquals(1, e.size, "com tolerância, reabertura de 1 quadro é ruído")
        assertEquals(1_233L, e.single().holdMillis)
        assertEquals(0, run(series, LongBlinkDetector(calibration)).size, "padrão: tolerância desligada")
    }

    @Test
    fun refractoryIgnoresGestureStartingTooSoon() {
        val d = LongBlinkDetector(calibration)
        // 2º gesto começa 500 ms depois do 1º evento: ignorado.
        assertEquals(1, run(frames(5 to 'o', 35 to 'c', 15 to 'o', 35 to 'c', 10 to 'o'), d).size)
        assertEquals(1, d.ignoredRefractory)
        // 1.500 ms depois: vale.
        assertEquals(2, run(frames(5 to 'o', 35 to 'c', 45 to 'o', 35 to 'c', 10 to 'o'), LongBlinkDetector(calibration)).size)
    }

    @Test
    fun veryLongClosureIsRestNotCommand() {
        val d = LongBlinkDetector(calibration)
        assertEquals(0, run(frames(5 to 'o', 180 to 'c', 10 to 'o'), d).size)
        assertEquals(1, d.ignoredTooLong)
    }

    @Test
    fun lookingDownIsNotClosedWithCalibrationButIsWithFixedThresholds() {
        // Olhar para baixo: pálpebra a ~57% do neutro e eyeBlink 0,6 por 2 s.
        val down = List(60) { face(ts(it), open = 0.17f, blink = 0.6f) } + List(10) { face(ts(60 + it)) }
        assertEquals(0, run(down, LongBlinkDetector(calibration)).size, "com neutro calibrado não é piscada")
        assertEquals(1, run(down, LongBlinkDetector(null)).size, "sem calibração o limite fixo confunde (calibre antes)")
    }

    @Test
    fun currentHoldAndCounters() {
        val d = LongBlinkDetector(calibration)
        val f = frames(5 to 'o', 15 to 'c')
        f.forEach { d.update(it) }
        assertTrue(d.isClosed)
        assertEquals(466L, d.currentHoldMillis(f.last().tsNanos))
        frames(5 to 'o', 15 to 'c', 10 to 'o').drop(20).forEach { d.update(it) }
        assertEquals(1, d.closuresEnded)
        assertEquals(500L, d.lastClosureMillis)
    }

    @Test
    fun configValidation() {
        assertFailsWith<IllegalArgumentException> { LongBlinkDetector.Config(minHoldMillis = 400) }
        assertFailsWith<IllegalArgumentException> { LongBlinkDetector.Config(minHoldMillis = 3_500) }
        assertFailsWith<IllegalArgumentException> { LongBlinkDetector.Config(maxHoldMillis = 1_000) }
        assertFailsWith<IllegalArgumentException> { LongBlinkDetector.Config(gapToleranceMillis = 300) }
    }

    /** Calibração do caso da revisão: neutro 0,30/0,05 e BAIXO com a pálpebra caída (0,17/0,60). */
    private val droopyDown = calibration.copy(neutralOpenness = 0.30f, neutralBlink = 0.05f, downOpenness = 0.17f, downBlink = 0.60f)

    @Test
    fun lookingFurtherDownThanCalibratedDoesNotFireWithDownFloor() {
        // Caso da revisão: olhar um pouco mais para baixo que no alvo calibrado — abertura 0,14 (< 0,5 × neutro) e
        // eyeBlink 0,65 (> limiar do neutro 0,62) por 1,5 s. Só pelo neutro, vira "olho fechado" e dispara.
        val down = List(45) { face(ts(it), open = 0.14f, blink = 0.65f) } + List(10) { face(ts(45 + it)) }
        val d = LongBlinkDetector(droopyDown)
        assertEquals(0, run(down, d).size, "com o piso do BAIXO calibrado não é piscada")
        assertEquals(0, d.closuresEnded, "nem conta como fechamento")
        // Controle: mesma calibração sem o BAIXO (calibração antiga) reproduz o falso.
        val noFloor = droopyDown.copy(downOpenness = Float.NaN, downBlink = Float.NaN)
        assertEquals(1, run(down, LongBlinkDetector(noFloor)).size, "controle: só o neutro confunde")
        // Piscada longa de verdade continua disparando com o piso.
        assertEquals(1, run(frames(10 to 'o', 36 to 'c', 10 to 'o'), LongBlinkDetector(droopyDown)).size)
    }

    @Test
    fun closureHasHysteresis() {
        // Limites com o BAIXO 0,17/0,60: entrada abertura < 0,102 e eyeBlink > 0,72; reabre com abertura ≥ 0,119 ou
        // eyeBlink ≤ 0,69. Um quadro "meio aberto" (0,11/0,71) no meio do fechamento não parte o gesto...
        val half = { t: Long -> face(t, open = 0.11f, blink = 0.71f) }
        val series = List(5) { face(ts(it)) } +
            List(18) { face(ts(5 + it), open = 0.02f, blink = 0.9f) } +
            listOf(half(ts(23)), half(ts(24))) +
            List(18) { face(ts(25 + it), open = 0.02f, blink = 0.9f) } +
            List(10) { face(ts(43 + it)) }
        val d = LongBlinkDetector(droopyDown)
        val e = run(series, d)
        assertEquals(1, e.size, "meio aberto dentro do fechamento é ruído da rampa")
        assertEquals(1_266L, e.single().holdMillis)
        // ...mas o mesmo quadro partindo do olho aberto não fecha.
        val fromOpen = List(5) { face(ts(it)) } + List(45) { half(ts(5 + it)) } + List(10) { face(ts(50 + it)) }
        assertEquals(0, run(fromOpen, LongBlinkDetector(droopyDown)).size)
        assertEquals(0, LongBlinkDetector(droopyDown).also { dd -> fromOpen.forEach { dd.update(it) } }.closuresEnded)
    }

    /** Parâmetros "mais realistas" do gerador: piscada com rampa e pálpebra caindo com o olhar para baixo. */
    private fun SyntheticParams.realistic() = copy(
        blinkRampMillis = 80,
        lidDownOpenFactor = 0.45f,
        lidDownBlink = 0.68f,
        lidDownFullY = 0.2f,
    )

    /** 10 min alternando alvos, com BAIXO sustentado (1,5–3 s) mais fundo que o calibrado (−0,2 x −0,15). */
    private fun lookingAroundTenMinutes(): List<TargetStep> {
        val a = 0.15f
        val cycle = listOf(
            TargetStep(0f, 0f, 3_000), TargetStep(0f, -0.2f, 2_000), TargetStep(0f, 0f, 2_000),
            TargetStep(-a, 0f, 1_500), TargetStep(0f, -0.2f, 3_000), TargetStep(0f, a, 1_500),
            TargetStep(a, 0f, 1_500), TargetStep(0f, -a, 1_500),
        )
        val cycleMillis = cycle.sumOf { it.durationMillis }
        return List((600_000 / cycleMillis).toInt() + 1) { cycle }.flatten()
    }

    @Test
    fun realisticSeriesWithRampsAndDroopyLidDoesNotFire() {
        // Sanidade (ver nota acima). Calibração e uso com a mesma pálpebra: o BAIXO calibrado (−0,15) já baixa a
        // pálpebra; olhar mais fundo (−0,2) baixa mais (abertura 0,135, eyeBlink 0,68) e passa do critério só do neutro.
        val calSteps = listOf(
            TargetStep(0f, 0f, 2_000), TargetStep(0f, 0.15f, 1_500), TargetStep(0f, -0.15f, 1_500),
            TargetStep(-0.15f, 0f, 1_500), TargetStep(0.15f, 0f, 1_500), TargetStep(0f, 0f, 1_000),
        )
        val cal = collect(
            SyntheticSeries.generate(
                SyntheticParams(seed = 8L, durationMillis = calSteps.sumOf { it.durationMillis }, targets = calSteps).realistic(),
            ).toList(),
        ).result!!
        assertTrue(cal.downOpenness < 0.2f && cal.downBlink > 0.4f, "BAIXO calibrado com pálpebra caída: $cal")
        val series = SyntheticSeries.generate(
            SyntheticParams(
                seed = 2027L, durationMillis = 600_000, blinksPerMinute = 20.0, saccadesPerMinute = 10.0,
                faceLossPerMinute = 1.0, targets = lookingAroundTenMinutes(),
                blinkHistogram = listOf(BlinkBin(100, 400, 0.8), BlinkBin(400, 800, 0.2)),
            ).realistic(),
        ).toList()
        assertEquals(0, run(series, LongBlinkDetector(cal)).size, "falsos com rampa e pálpebra caída")
        // Controle: sem o piso do BAIXO, olhar mais fundo para baixo vira piscada longa (a série exercita o caso).
        val noFloor = cal.copy(downOpenness = Float.NaN, downBlink = Float.NaN)
        assertTrue(run(series, LongBlinkDetector(noFloor)).isNotEmpty(), "controle: só o neutro deveria dar falsos aqui")
        // E piscadas longas de propósito, com rampa, continuam disparando.
        val intentional = SyntheticSeries.generate(
            SyntheticParams(
                seed = 32L, durationMillis = 120_000, blinksPerMinute = 6.0, targets = lookingAroundTenMinutes(),
                blinkHistogram = listOf(BlinkBin(1_300, 1_800, 1.0)),
            ).realistic(),
        ).toList()
        val long = closures(intentional).size
        assertTrue(run(intentional, LongBlinkDetector(cal)).size >= long - 2, "piscadas longas com rampa: $long")
    }
}
