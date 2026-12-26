package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import kotlin.math.hypot

/** Alvo do teste de 8 direções: só do Lab (`Direction` de `:core` não tem diagonais). [dx] > 0 = direita; [dy] > 0 = cima. */
enum class EightWay(val dx: Int, val dy: Int) {
    CENTER(0, 0),
    UP(0, 1), UP_RIGHT(1, 1), RIGHT(1, 0), DOWN_RIGHT(1, -1), DOWN(0, -1), DOWN_LEFT(-1, -1), LEFT(-1, 0), UP_LEFT(-1, 1);

    val isCorner: Boolean get() = dx != 0 && dy != 0

    /** Onde desenhar o alvo; a pessoa olha para **fora** da tela neste sentido. */
    fun target(margin: Float = 0.05f): GridTarget = GridTarget(0.5f + dx * (0.5f - margin), 0.5f - dy * (0.5f - margin))
}

/**
 * Acertos das 8 direções em 1 ou 2 execuções ([runs]); só agregados. [measured] = o alvo e a calibração da rodada dele foram
 * colhidos. [closed] = alvos que o app leria como olho fechado; [unseparated] = medidos com um eixo cujos dois lados caíram do
 * mesmo lado do centro. Os dois contam como erro.
 */
data class EightWayScore(val runs: Int, val planned: Int, val measured: Int, val hits: Map<EightWay, Int>, val closed: Int, val unseparated: Int) {
    val totalHits: Int get() = hits.values.sum()

    fun hitsAt(way: EightWay): Int = hits[way] ?: 0

    operator fun plus(other: EightWayScore): EightWayScore = EightWayScore(
        runs + other.runs, planned + other.planned, measured + other.measured,
        EightWay.entries.associateWith { hitsAt(it) + other.hitsAt(it) }, closed + other.closed, unseparated + other.unseparated,
    )
}

/**
 * Oito direções olhando além da borda, só com a íris (TK-227). Três rodadas de centro + 8 alvos, cada uma lida com a calibração
 * de outra (1ª pela 2ª, 2ª pela 3ª, 3ª pela 1ª): centro e 4 lados medidos; **canto = soma dos dois lados**. Vale o mais próximo
 * dos nove, em escala de cm; o centro é erro.
 */
object EightWayTrial {
    const val ROUNDS: Int = 3
    const val TARGETS: Int = ROUNDS * 8

    /** Quanto além da borda se supõe que a pessoa olha. */
    private const val BEYOND_CM = 4f

    /**
     * Separa por rodada o que o [collector] colheu para [order] (3 blocos com os 9 [EightWay], em qualquer ordem dentro do bloco).
     * Alvo pulado ou ainda não colhido fica de fora.
     */
    fun rounds(order: List<EightWay>, collector: GridCalibrationCollector): List<Map<EightWay, GridPointSample>> {
        require(order.size == collector.targets.size && order.size == ROUNDS * EightWay.entries.size) { "ordem diferente dos alvos" }
        val blocks = order.chunked(EightWay.entries.size)
        require(blocks.all { it.toSet().size == EightWay.entries.size }) { "cada rodada tem os nove alvos" }
        val samples = collector.collected.iterator()
        val skipped = collector.skipped.toSet()
        return blocks.mapIndexed { b, block ->
            val out = HashMap<EightWay, GridPointSample>()
            block.forEachIndexed { i, way -> if (b * block.size + i !in skipped && samples.hasNext()) out[way] = samples.next() }
            out
        }
    }

    fun score(screen: ScreenGeometry, rounds: List<Map<EightWay, GridPointSample>>): EightWayScore {
        require(rounds.size == ROUNDS) { "são $ROUNDS rodadas" }
        val hits = EightWay.entries.filter { it != EightWay.CENTER }.associateWithTo(LinkedHashMap()) { 0 }
        var measured = 0
        var closed = 0
        var unseparated = 0
        rounds.forEachIndexed { r, round ->
            val reader = Reader.of(rounds[(r + 1) % ROUNDS], screen) ?: return@forEachIndexed
            for (way in hits.keys) {
                val s = round[way]?.takeIf { it.hasVariant(SignalVariant.IRIS_ONLY) } ?: continue
                measured++
                when {
                    reader.readsClosed(s) -> closed++
                    !reader.separates -> unseparated++
                    reader.read(s) == way -> hits[way] = hits.getValue(way) + 1
                }
            }
        }
        return EightWayScore(1, TARGETS, measured, hits, closed, unseparated)
    }

    /** Leitura com a calibração de uma rodada. */
    private class Reader(private val center: GridPointSample, private val sides: Map<EightWay, GridPointSample>, screen: ScreenGeometry) {
        private val right = h(EightWay.RIGHT)
        private val left = h(EightWay.LEFT)
        private val up = v(EightWay.UP)
        private val down = v(EightWay.DOWN)

        /** Os dois lados de cada eixo ficam de lados opostos do centro. */
        val separates = right * left < 0f && up * down < 0f

        private val cmPerIrisH = (screen.widthCm / 2 + BEYOND_CM) * 2 / (right - left)
        private val cmPerIrisV = (screen.heightCm / 2 + BEYOND_CM) * 2 / (up - down)

        private fun h(way: EightWay) = sides.getValue(way).median(GridSignals.H_IRIS) - center.median(GridSignals.H_IRIS)
        private fun v(way: EightWay) = sides.getValue(way).median(GridSignals.V_IRIS) - center.median(GridSignals.V_IRIS)

        fun read(s: GridPointSample): EightWay {
            val x = s.median(GridSignals.H_IRIS) - center.median(GridSignals.H_IRIS)
            val y = s.median(GridSignals.V_IRIS) - center.median(GridSignals.V_IRIS)
            return EightWay.entries.minBy { way ->
                // Um lado ou a soma de dois, cada um com o que mediu nos dois eixos.
                val parts = sides.keys.filter { (it.dx != 0 && it.dx == way.dx) || (it.dy != 0 && it.dy == way.dy) }
                hypot((x - parts.sumOf { h(it).toDouble() }) * cmPerIrisH, (y - parts.sumOf { v(it).toDouble() }) * cmPerIrisV)
            }
        }

        private val calibration = DirectionCalibration(
            blendshapes = null, irisOnly = VariantCalibration(NO_AXIS, NO_AXIS), // [ClosedEyes] só lê a pálpebra
            neutralOpenness = center.openness, neutralBlink = center.blink,
            downOpenness = sides.getValue(EightWay.DOWN).openness, downBlink = sides.getValue(EightWay.DOWN).blink,
        )

        /**
         * A regra do app ([ClosedEyes], com os parâmetros de [AppDirectionReading]) sobre **um quadro com as medianas** do alvo.
         * Num leitor novo o primeiro quadro só depende dos limites, não do tempo: diz se a pálpebra, parada como ficou no alvo, seria
         * lida fechada. Não mostra piscada nem fechamento que oscila.
         */
        fun readsClosed(s: GridPointSample): Boolean {
            val app = AppDirectionReading.config()
            val eyes = ClosedEyes(calibration, checkNotNull(app.closedEyes), app.closure)
            val lid = FaceFeatures.noFace(0L).copy(
                facePresent = true, openLeft = s.openness, openRight = s.openness,
                hasBlendshapes = !s.blink.isNaN(), eyeBlinkLeft = s.blink, eyeBlinkRight = s.blink,
            )
            // O app só usa a regra rígida quando a leitura vai para baixo; aqui, nos alvos de baixo.
            val down = s.target.yFrac > 0.5f
            return eyes.update(lid, looksDown = down, mayBeDown = down)
        }

        companion object {
            private val NO_AXIS = AxisCalibration(Float.NaN, Float.NaN, Float.NaN)
            private val SIDES = listOf(EightWay.UP, EightWay.RIGHT, EightWay.DOWN, EightWay.LEFT)

            fun of(round: Map<EightWay, GridPointSample>, screen: ScreenGeometry): Reader? {
                fun usable(way: EightWay) = round[way]?.takeIf { it.hasVariant(SignalVariant.IRIS_ONLY) }
                val center = usable(EightWay.CENTER) ?: return null
                return Reader(center, SIDES.associateWith { usable(it) ?: return null }, screen)
            }
        }
    }
}
