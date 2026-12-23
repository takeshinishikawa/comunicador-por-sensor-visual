package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.testing.SyntheticParams
import io.github.takeshinishikawa.comunicador.core.testing.SyntheticSeries
import io.github.takeshinishikawa.comunicador.core.testing.TargetStep
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.fail

/**
 * Goldens de [Direction] (TK-032): cenários do gerador sintético com semente fixa (calibração pela coleta guiada, também
 * sintética) passam pelo [CalibratedDirectionEstimator] nas duas variantes, sem filtro e com One Euro + maioria em
 * janela. A saída é comprimida em trechos `<letra><início em ms>` (C centro, L esquerda, R direita, U cima, D baixo,
 * ? desconhecido) e comparada a [DirectionGoldens].
 *
 * Qualquer mudança no estimador, nos filtros, na coleta de calibração ou no gerador que altere a saída quebra o teste.
 * Mudou de propósito? A mensagem de falha traz as linhas novas (`GOLDEN nome=valor`): atualize [DirectionGoldens] e
 * justifique no PR o que mudou e por quê.
 */
class DirectionGoldenTest {
    private class Scenario(val name: String, val params: SyntheticParams)

    private val left = TargetStep(-AMPLITUDE, BIAS_Y, 1_500)
    private val right = TargetStep(AMPLITUDE, BIAS_Y, 1_500)
    private val up = TargetStep(0f, BIAS_Y + AMPLITUDE, 1_500)
    private val down = TargetStep(0f, BIAS_Y - AMPLITUDE, 1_500)
    private val center = TargetStep(0f, BIAS_Y, 1_500)

    private val scenarios = listOf(
        // Direções sustentadas com piscadas naturais.
        Scenario(
            "sustained",
            SyntheticParams(seed = 101L, durationMillis = 15_000, targets = listOf(center, up, center, down, center, left, center, right, center, up)),
        ),
        // Olhar no centro com sacadas curtas (200 ms) para os quatro lados.
        Scenario(
            "saccades",
            SyntheticParams(
                seed = 202L, durationMillis = 20_000, saccadesPerMinute = 20.0, blinksPerMinute = 0.0,
                targets = listOf(TargetStep(0f, BIAS_Y, 20_000)),
            ),
        ),
        // Direções sustentadas com perdas de rosto (500 ms) frequentes.
        Scenario(
            "face_loss",
            SyntheticParams(
                seed = 303L, durationMillis = 15_000, faceLossPerMinute = 12.0, blinksPerMinute = 0.0,
                targets = listOf(right, right, center, left, left, center, up, up, center, down),
            ),
        ),
        // Olhar para baixo com piscadas: a pálpebra baixa não pode virar UNKNOWN fora das piscadas.
        Scenario(
            "down_blinks",
            SyntheticParams(
                seed = 404L, durationMillis = 12_000, blinksPerMinute = 30.0,
                targets = listOf(center, TargetStep(0f, BIAS_Y - AMPLITUDE, 9_000), center),
            ),
        ),
        // Sem blendshapes (degrau leve): só a variante íris lê direção.
        Scenario(
            "no_blendshapes",
            SyntheticParams(seed = 505L, durationMillis = 9_000, blendshapes = false, targets = listOf(center, left, right, up, down, center)),
        ),
    )

    private val configs = listOf(
        "raw" to CalibratedDirectionEstimator.Config(),
        "filtered" to CalibratedDirectionEstimator.Config(signalFilter = SignalFilter.ONE_EURO, majorityWindow = 5),
    )

    private fun encode(frames: List<FaceFeatures>, e: CalibratedDirectionEstimator): String {
        val start = frames.first().tsNanos
        val sb = StringBuilder()
        var last: Direction? = null
        for (f in frames) {
            val d = e.update(f).direction
            if (d != last) {
                if (sb.isNotEmpty()) sb.append(' ')
                sb.append(letter(d)).append((f.tsNanos - start) / 1_000_000L)
                last = d
            }
        }
        return sb.toString()
    }

    private fun letter(d: Direction): Char = when (d) {
        Direction.CENTER -> 'C'
        Direction.LEFT -> 'L'
        Direction.RIGHT -> 'R'
        Direction.UP -> 'U'
        Direction.DOWN -> 'D'
        Direction.UNKNOWN -> '?'
    }

    private fun actual(): Map<String, String> {
        val withBlend = collect(calibrationSeries(seed = 7L)).result!!
        val irisOnly = collect(calibrationSeries(seed = 7L, blendshapes = false)).result!!
        return buildMap {
            for (s in scenarios) {
                val frames = SyntheticSeries.generate(s.params).toList()
                val cal = if (s.params.blendshapes) withBlend else irisOnly
                for ((configName, config) in configs) {
                    for (v in SignalVariant.entries) {
                        put("${s.name}.$configName.${v.name}", encode(frames, CalibratedDirectionEstimator(cal, v, config)))
                    }
                }
            }
        }
    }

    @Test
    fun generatorVersionIsTheOneTheGoldensWereMadeWith() {
        assertEquals(1, SyntheticSeries.GENERATOR_VERSION, "gerador mudou: regenere os goldens e justifique no PR")
    }

    @Test
    fun directionOutputMatchesVersionedGoldens() {
        val got = actual()
        val diff = got.filter { (k, v) -> DirectionGoldens.values[k] != v }
        val missing = DirectionGoldens.values.keys - got.keys
        if (diff.isNotEmpty() || missing.isNotEmpty()) {
            fail(
                "goldens de direção mudaram (${diff.size} diferentes, ${missing.size} sobrando):\n" +
                    diff.entries.joinToString("\n") { "GOLDEN ${it.key}=${it.value}" },
            )
        }
    }

    @Test
    fun goldensAreDeterministic() {
        assertEquals(actual(), actual())
    }
}
