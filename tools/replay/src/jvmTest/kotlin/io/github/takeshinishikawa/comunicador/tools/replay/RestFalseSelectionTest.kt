package io.github.takeshinishikawa.comunicador.tools.replay

import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.YesNoMapping
import io.github.takeshinishikawa.comunicador.core.ui.AppScreen
import io.github.takeshinishikawa.comunicador.gaze.CalibratedDirectionEstimator
import io.github.takeshinishikawa.comunicador.gaze.SignalVariant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Repouso ruidoso do estimador como o app o liga ([APP_CONFIG]) até a `TalkSession`: o critério mais importante do app.
 * **Sanidade, não evidência:** a correlação do ruído no tempo é suposição; quem decide é o aparelho. Tabelas completas em [RestTableTest].
 */
class RestFalseSelectionTest {
    private val horizontalYesNo = AppSettings(yesNo = YesNoMapping.LEFT_YES)

    private fun hour(seed: Int, profile: RestNoise, config: CalibratedDirectionEstimator.Config = APP_CONFIG) =
        directions(seed, profile.copy(bias = if (seed % 2 == 0) profile.bias else -profile.bias), 60, config)

    /** 5 horas de cada perfil do A56: 15 sementes. */
    private val restHours by lazy { A56_PROFILES.mapIndexed { p, noise -> "ABC"[p] to List(5) { hour(100 * p + it, noise) } }.toMap() }
    private val worseHours by lazy { List(4) { hour(it, WORSE_PROFILE) } }

    private fun count(tracks: List<DirectionTrack>, screen: AppScreen, settings: AppSettings = AppSettings()) =
        tracks.map { countFalse(it, screen, settings) }.reduce(FalseCounts::plus)

    @Test
    fun seriesReproducesTheA56Numbers() {
        val centered = ArrayList<Float>()
        for (seed in 0 until 6) {
            val track = directions(seed, a56Noise(seed), 20)
            val s = track.stats
            centered += s.verticalCentered
            assertTrue(s.medianAbsVertical in 0.29f..0.43f, "semente $seed: |v| mediano ${s.medianAbsVertical}")
            assertTrue(s.verticalCentered in 0.18f..0.54f, "semente $seed: no centro ${s.verticalCentered}")
            assertTrue(s.medianAbsHorizontal < 0.1f, "horizontal quieta: ${s.medianAbsHorizontal}")
            val fps = (track.samples.size - 1) * 1e9 / (track.samples.last().tsNanos - track.samples.first().tsNanos)
            assertTrue(fps in 23.5..30.5, "fps $fps")
            val closed = track.samples.count { it.direction == Direction.UNKNOWN } / track.samples.size.toFloat()
            assertTrue(closed in 0.01f..0.10f, "piscadas: $closed dos quadros")
            // Não é ruído branco: quadros a ~0,1 s de distância ainda se parecem.
            val v = track.vertical
            val mean = v.average()
            val variance = v.sumOf { (it - mean) * (it - mean) }
            val lag3 = (3 until v.size).sumOf { (v[it] - mean) * (v[it - 3] - mean) } / variance
            assertTrue(lag3 > 0.4, "semente $seed: correlação a 3 quadros $lag3")
        }
        assertTrue(centered.min() < 0.27f && centered.max() > 0.45f, "as séries cobrem a faixa medida (23% a 49%): $centered")
    }

    /** 0 campainha, ≤ 1 fala por hora e ≤ 1 seleção a cada 10 min, em todas as telas, com o padrão do app: sim = CIMA. */
    @Test
    fun restMeetsTheGoalInEveryMeasuredProfile() {
        for ((name, tracks) in restHours) for (screen in listOf(AppScreen.PHRASES, AppScreen.QUICK_PANEL, AppScreen.PAUSE)) {
            val c = count(tracks, screen)
            println("repouso perfil $name $screen, ${tracks.size} h: $c")
            assertEquals(0, c.bells, "$name $screen: campainhas")
            assertTrue(c.speeches <= tracks.size, "$name $screen: ${c.speeches} falas em ${tracks.size} h")
            assertTrue(c.selections <= 6 * tracks.size, "$name $screen: ${c.selections} seleções em ${tracks.size} h")
        }
    }

    /** Prova que a meta acima vem do centro refeito, e não de uma série fácil. */
    @Test
    fun withoutCenteringTheWideProfileSpeaksByItself() {
        val fixed = List(2) { hour(100 + it, A56_PROFILES[1], CalibratedDirectionEstimator.Config()) }
        assertTrue(count(fixed, AppScreen.QUICK_PANEL).speeches > 20 * fixed.size)
    }

    @Test
    fun yesNoOnTheHorizontalNeverSpeaksByItself() {
        for (tracks in restHours.values + listOf(worseHours)) {
            assertEquals(0, count(tracks, AppScreen.QUICK_PANEL, horizontalYesNo.copy(dwellMillis = 600)).speeches)
        }
    }

    /**
     * **Lacuna conhecida, não meta:** com o desvio do repouso mudando aos poucos, B ainda passa de 1 fala por hora (2,8 na
     * tabela). O teto só impede que piore.
     */
    @Test
    fun wanderingRestIsAKnownGapThatMustNotGetWorse() {
        val tracks = List(4) { directions(200 + it, A56_PROFILES[1], 60, APP_CONFIG, wanderingRest(200 + it, 60, if (it % 2 == 0) 0.37 else -0.37)) }
        val panel = count(tracks, AppScreen.QUICK_PANEL)
        println("repouso com desvio que muda, ${tracks.size} h: $panel")
        assertTrue(panel.speeches <= 7 * tracks.size, "$panel")
        assertTrue(count(tracks, AppScreen.PAUSE).bells <= tracks.size)
    }

    /**
     * O outro lado da troca: depois de descansar torta, a pessoa ainda responde, e em até 3 s. Os pisos ficam pouco abaixo da
     * tabela. Sem refazer o centro, o perfil A respondia em 62% (só o descanso torto) e 31% (posição mudada).
     */
    @Test
    fun answersComeWithinThreeSecondsAfterSkewedRest() {
        fun share(profile: Int, reach: Double, stays: Boolean): Double {
            val noise = A56_PROFILES[profile]
            val runs = List(400) { i ->
                val n = if (i / 2 % 2 == 0) noise else noise.copy(bias = -noise.bias)
                answerAfterRest(300 + i, n, if (i % 2 == 0) Direction.UP else Direction.DOWN, reach, stays, APP_CONFIG)
            }
            val ok = runs.filterNotNull().sorted()
            val p95 = ok[ok.size * 95 / 100]
            if (reach == 1.0) assertTrue(p95 <= 3_000, "perfil $profile, desvio soma $stays: p95 $p95 ms")
            return ok.count { it <= 3_000 } / runs.size.toDouble()
        }
        val floors = listOf( // só o descanso torto a 100% e a 80% do extremo; posição mudada a 100% e a 80%
            listOf(0.97, 0.82, 0.97, 0.88),
            listOf(0.68, 0.45, 0.90, 0.70),
            listOf(0.92, 0.60, 0.97, 0.84),
        )
        for ((profile, floor) in floors.withIndex()) {
            val got = listOf(share(profile, 1.0, false), share(profile, 0.8, false), share(profile, 1.0, true), share(profile, 0.8, true))
            println("resposta em 3 s, perfil ${"ABC"[profile]}: $got")
            assertTrue(got.zip(floor).all { (g, f) -> g >= f }, "perfil ${"ABC"[profile]}: $got, piso $floor")
        }
    }

    @Test
    fun intentionalSelectionStaysFastUnderTheSameNoise() {
        for (side in listOf(Direction.LEFT, Direction.RIGHT, Direction.UP)) {
            val runs = List(120) { intentional(it, a56Noise(it), side, 1.0, false, AppSettings(), APP_CONFIG) }
            val fast = runs.count { (it.millis ?: Long.MAX_VALUE) <= 1_500 }
            assertTrue(fast >= 0.88 * runs.size, "$side: $fast de ${runs.size} em até 1,5 × permanência, piscadas incluídas")
            assertTrue(runs.count { it.wrong } <= 0.02 * runs.size, "$side: escolhas erradas")
        }
    }

    /**
     * TK-082 pela cadeia inteira: ida e volta de um alvo a 3 Hz (70 ms fora a cada 1/3 s), sem desvio nem piscada. Abaixo de
     * 1 s nem sempre cabe, porque o atraso do estimador (150 ms) gasta a folga: vistos 1,53 × com 800 ms e 1,68 × com 600 ms.
     */
    @Test
    fun threeHertzJitterThroughTheEstimatorStaysWithinOneAndAHalfDwell() {
        val calm = RestNoise(bias = 0.0, sigma = 0.05)
        for (dwell in listOf(1_000L, 1_500L, 2_000L)) for (seed in 0 until 40) {
            val series = RestSeries(seed.toLong(), calm, blinksPerMinute = 0) { ms ->
                when {
                    ms < 1_000 -> null
                    (ms + seed * 17) % 333 < 70 -> GazeTarget(0.0, 0.0)
                    else -> GazeTarget(1.0, 0.0)
                }
            }
            val estimator = CalibratedDirectionEstimator(restCalibration, SignalVariant.BLENDSHAPES, APP_CONFIG)
            val session = sessionAt(AppScreen.PHRASES, AppSettings(dwellMillis = dwell))
            var millis = 0L
            val start = 1_000_000_000L
            while (millis < 1_000 + 3 * dwell) {
                val sample = estimator.update(series.next())
                millis = (sample.tsNanos - start) / 1_000_000
                if (session.onGaze(sample).isNotEmpty()) break
            }
            assertTrue(millis - 1_000 <= dwell * 3 / 2, "dwell $dwell semente $seed: ${millis - 1_000} ms")
            assertTrue(session.state.breadcrumb.isNotEmpty(), "escolheu a direita")
        }
    }

    /** TK-089. Olhadas de até 2 s; quem encara por 2,7 s fez o gesto, e chama. */
    @Test
    fun standingCaregiverRarelyRingsTheBell() {
        for (screen in listOf(AppScreen.PAUSE, AppScreen.PHRASES)) {
            val hours = List(8) { s ->
                val p = A56_PROFILES[if (s % 4 < 2) 0 else 2]
                standingCaregiver(s, p.copy(bias = if (s % 2 == 0) p.bias else -p.bias), 60, maxGlanceMillis = 2_000, APP_CONFIG)
            }
            val bells = hours.sumOf { countFalse(it, screen, AppSettings()).bells }
            println("cuidador em pé $screen, ${hours.size} h com 360 olhadas cada: $bells campainhas")
            assertTrue(bells <= hours.size, "$screen: $bells campainhas em ${hours.size} h")
        }
    }

    @Test
    fun bellIsWithinThreeSecondsFromPause() {
        val calm = RestNoise(bias = 0.0, sigma = 0.08)
        val times = List(60) {
            intentional(it, calm, Direction.UP, 1.0, false, AppSettings(), APP_CONFIG, AppScreen.PAUSE, bell = true, blinksPerMinute = 0).millis
        }
        assertTrue(times.all { it != null && it <= 3_000 }, "do movimento do olho à campainha, sem piscar: $times")
        val noisy = List(120) {
            intentional(it, a56Noise(it), Direction.UP, 1.0, false, AppSettings(), APP_CONFIG, AppScreen.PAUSE, bell = true).millis
        }
        assertTrue(noisy.count { it != null } >= 0.98 * noisy.size, "com ruído e piscadas a campainha ainda vem")
        assertTrue(noisy.filterNotNull().sorted()[noisy.size / 2] <= 3_000, "mediana com ruído e piscadas")
    }
}
