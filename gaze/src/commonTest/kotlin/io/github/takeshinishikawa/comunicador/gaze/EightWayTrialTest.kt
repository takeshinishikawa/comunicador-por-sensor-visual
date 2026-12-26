package io.github.takeshinishikawa.comunicador.gaze

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

class EightWayTrialTest {
    private val nan = Float.NaN

    /** Íris exata com lados assimétricos, um eixo vazando no outro e, com [sign] −1, sinal invertido. */
    private fun sample(way: EightWay, sign: Float = 1f, drift: Float = 0f, open: Float = if (way.dy < 0) 0.2f else 0.3f, blink: Float = if (way.dy < 0) 0.4f else 0.05f): GridPointSample {
        val h = way.dx * (if (way.dx > 0) 0.05f else 0.09f) + way.dy * 0.01f
        val v = way.dy * (if (way.dy > 0) 0.04f else 0.1f) + way.dx * 0.008f
        return GridPointSample(way.target(), floatArrayOf(sign * h + drift, sign * v - drift, nan, nan), 30, openness = open, blink = blink)
    }

    private fun round(sign: Float = 1f, drift: Float = 0f) = EightWay.entries.associateWith { sample(it, sign, drift) }

    @Test
    fun exactSidesReadAllEightEvenAsymmetricAndInverted() {
        for (sign in listOf(1f, -1f)) {
            val s = EightWayTrial.score(PHONE_PORTRAIT, List(3) { round(sign) })
            assertEquals(24, s.measured)
            assertEquals(24, s.totalHits, "$s")
            assertEquals(0, s.closed + s.unseparated)
        }
    }

    /** 1ª pela 2ª, 2ª pela 3ª, 3ª pela 1ª: só a rodada 3 olhou torto, então erram ela (lida pela 1) e a 2 (lida por ela). */
    @Test
    fun eachRoundIsReadWithAnotherRoundsCalibration() {
        val s = EightWayTrial.score(PHONE_PORTRAIT, listOf(round(), round(), round(sign = -1f)))
        assertEquals(24, s.measured)
        assertEquals(8, s.totalHits)
    }

    @Test
    fun lookingAtTheCenterIsAMiss() {
        val lazy = round() + (EightWay.UP_LEFT to sample(EightWay.CENTER))
        val s = EightWayTrial.score(PHONE_PORTRAIT, List(3) { lazy })
        assertEquals(0, s.hitsAt(EightWay.UP_LEFT))
        assertEquals(21, s.totalHits)
    }

    /** Canto de baixo com a pálpebra que o app chama de fechada (um sinal basta) é erro, mesmo com a íris certa. */
    @Test
    fun closedLidOnALowerCornerIsAMissCountedApart() {
        for ((open, blink) in listOf(0.1f to 0.4f, 0.2f to 0.9f, 0.1f to nan)) {
            val shut = round() + (EightWay.DOWN_LEFT to sample(EightWay.DOWN_LEFT, open = open, blink = blink))
            val s = EightWayTrial.score(PHONE_PORTRAIT, List(3) { shut })
            assertEquals(3, s.closed)
            assertEquals(0, s.hitsAt(EightWay.DOWN_LEFT))
            assertEquals(21, s.totalHits)
            assertEquals(24, s.measured)
        }
        // A referência é o BAIXO da rodada de calibração: com ele mais fechado, a mesma pálpebra vale.
        val low = EightWay.entries.associateWith { if (it.dy < 0) sample(it, open = 0.1f) else sample(it) }
        assertEquals(24, EightWayTrial.score(PHONE_PORTRAIT, List(3) { low }).totalHits)
    }

    /** Fora dos alvos de baixo vale a regra de antes: um sinal só não basta. Aqui 0,18 está abaixo do limite de BAIXO (0,7 × 0,28). */
    @Test
    fun aLowLidOnASideTargetIsNotClosed() {
        val low = EightWay.entries.associateWith { if (it.dy < 0) sample(it, open = 0.28f) else sample(it) } +
            (EightWay.LEFT to sample(EightWay.LEFT, open = 0.18f))
        val s = EightWayTrial.score(PHONE_PORTRAIT, List(3) { low })
        assertEquals(0, s.closed)
        assertEquals(3, s.hitsAt(EightWay.LEFT))
        assertEquals(24, s.totalHits)
    }

    @Test
    fun aRoundWithoutAUsableCalibrationGivesNoHits() {
        val sameSide = round() + (EightWay.DOWN to sample(EightWay.UP, open = 0.2f, blink = 0.4f))
        val s = EightWayTrial.score(PHONE_PORTRAIT, listOf(round(), sameSide, round())) // a 1ª é lida pela 2ª
        assertEquals(8, s.unseparated)
        assertEquals(24, s.measured)
        assertEquals(15, s.totalHits) // a 2ª perde o próprio BAIXO
        // E só a 1ª é lida por ela: um alvo perdido na própria 1ª não muda o total.
        val lazy = round() + (EightWay.UP_LEFT to sample(EightWay.CENTER))
        assertEquals(15, EightWayTrial.score(PHONE_PORTRAIT, listOf(lazy, sameSide, round())).totalHits)
        val missing = EightWayTrial.score(PHONE_PORTRAIT, listOf(round(), round() - EightWay.LEFT, round()))
        assertEquals(24 - 8 - 1, missing.measured)
        assertEquals(15, missing.totalHits)
    }

    /** Ordem embaralhada e um alvo pulado (sem rosto) no coletor de verdade: o resto continua no lugar certo. */
    @Test
    fun roundsComeFromTheRealCollectorEvenWithASkippedTarget() {
        val order = List(3) { EightWay.entries.shuffled(Random(it)) }.flatten()
        val lost = order.indexOf(EightWay.UP_RIGHT)
        val c = GridCalibrationCollector(
            order.map { it.target() }, GridCalibrationCollector.Config(maxAttemptsPerPoint = 1, skipFailedPoints = true), 0.3f, 0.05f,
        )
        var ts = 0L
        while (c.state == GridCalibrationCollector.State.RUNNING) {
            val way = order[c.pointIndex]
            val s = sample(way)
            val f = face(ts, s.median(GridSignals.H_IRIS), s.median(GridSignals.V_IRIS), open = s.openness, blink = s.blink)
            c.onFrame(if (c.pointIndex == lost) f.copy(facePresent = false) else f)
            ts += FRAME_NANOS_30FPS
        }
        val rounds = EightWayTrial.rounds(order, c)
        assertEquals(listOf(8, 9, 9), rounds.map { it.size })
        for (r in rounds) for ((way, s) in r) assertEquals(way.target(), s.target)
        val s = EightWayTrial.score(PHONE_PORTRAIT, rounds)
        assertEquals(23, s.measured)
        assertEquals(23, s.totalHits)
    }
}
