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
 * Repouso ruidoso do estimador até a `TalkSession`, o critério mais importante do app: sem a correção do descanso, o padrão do
 * app ([FIXED_CONFIG]), e com ela ([CORRECTED_CONFIG], o interruptor de teste).
 * **Sanidade, não evidência:** a correlação do ruído no tempo é suposição; quem decide é o aparelho. Tabelas completas em [RestTableTest].
 */
class RestFalseSelectionTest {
    private val horizontalYesNo = AppSettings(yesNo = YesNoMapping.LEFT_YES)

    private fun hour(seed: Int, profile: RestNoise, config: CalibratedDirectionEstimator.Config = CORRECTED_CONFIG) =
        directions(seed, profile.copy(bias = if (seed % 2 == 0) profile.bias else -profile.bias), 60, config)

    /** 5 horas de cada perfil do A56, nas mesmas séries, com e sem a correção do descanso. */
    private fun hours(config: CalibratedDirectionEstimator.Config) =
        A56_PROFILES.mapIndexed { p, noise -> "ABC"[p] to each(5) { hour(100 * p + it, noise, config) } }.toMap()
    private val restHours by lazy { hours(CORRECTED_CONFIG) }
    private val fixedHours by lazy { hours(FIXED_CONFIG) }
    private val worseHours by lazy { each(4) { hour(it, WORSE_PROFILE) } }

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

    /**
     * O padrão do app, sem a correção. Meta (0 campainha, ≤ 1 fala por hora, ≤ 1 seleção a cada 10 min) nos perfis A e C com o
     * sim na horizontal. **Lacuna conhecida:** com CIMA = Sim, C passa um pouco dela, e B fala e chama sozinho; os tetos só
     * impedem que piore.
     */
    @Test
    fun withoutTheCorrectionTheAppDefaultDoesNotGetWorse() {
        for (name in "AC") {
            val tracks = fixedHours.getValue(name)
            for (screen in SCREENS) {
                val c = count(tracks, screen, horizontalYesNo)
                assertTrue(c.bells == 0 && c.speeches <= tracks.size && c.selections <= 6 * tracks.size, "$name $screen: $c")
            }
            assertTrue(count(tracks, AppScreen.QUICK_PANEL).speeches <= 2 * tracks.size, "$name, sim = CIMA")
        }
        val wide = fixedHours.getValue('B')
        assertTrue(count(wide, AppScreen.QUICK_PANEL).speeches <= 65 * wide.size)
        assertTrue(count(wide, AppScreen.PAUSE).bells <= 10 * wide.size)
    }

    /** Com a correção, a mesma meta também com sim = CIMA, nestas 5 h de cada perfil. */
    @Test
    fun restMeetsTheGoalInProfilesAAndC() {
        for (name in "AC") for (screen in SCREENS) {
            val tracks = restHours.getValue(name)
            val c = count(tracks, screen)
            println("repouso perfil $name $screen, ${tracks.size} h: $c")
            assertEquals(0, c.bells, "$name $screen: campainhas")
            assertTrue(c.speeches <= tracks.size, "$name $screen: ${c.speeches} falas em ${tracks.size} h")
            assertTrue(c.selections <= 6 * tracks.size, "$name $screen: ${c.selections} seleções em ${tracks.size} h")
        }
    }

    /**
     * **Lacuna conhecida, não meta:** o perfil B (descanso tão largo que chega ao olhar de propósito) fala sozinho com ou sem a
     * correção. Ela já não corta fala aqui (o corte vinha do tremor na regra, que tirava resposta de quem lê e responde); só a
     * campainha cai. Os tetos impedem que piore.
     */
    @Test
    fun theWideProfileIsAKnownGapWithOrWithoutTheCorrection() {
        for (screen in SCREENS) {
            val before = count(fixedHours.getValue('B'), screen)
            val after = count(restHours.getValue('B'), screen)
            println("repouso perfil B $screen, 5 h: $before → $after")
            assertTrue(after.speeches <= 1.1 * before.speeches, "$screen: ${before.speeches} → ${after.speeches} falas")
            assertTrue(after.bells <= 0.85 * before.bells, "$screen: ${before.bells} → ${after.bells} campainhas")
        }
    }

    @Test
    fun yesNoOnTheHorizontalNeverSpeaksByItself() {
        for (tracks in restHours.values + listOf(worseHours)) {
            assertEquals(0, count(tracks, AppScreen.QUICK_PANEL, horizontalYesNo.copy(dwellMillis = 600)).speeches)
        }
    }

    /**
     * Também com o desvio do repouso mudando aos poucos: menos falsos que com o centro da calibração em A e C. **B piora** nas falas
     * (76 contra 67 por hora em 24 h), um dos motivos de a correção vir desligada; o teto de 20% só impede que piore mais.
     */
    @Test
    fun wanderingRestIsNoWorseThanWithTheCalibratedCenterExceptInTheWideProfile() {
        for ((p, noise) in A56_PROFILES.withIndex()) {
            fun tracks(config: CalibratedDirectionEstimator.Config) = each(4) {
                val seed = 200 + 10 * p + it
                directions(seed, noise, 60, config, wanderingRest(seed, 60, if (it % 2 == 0) noise.bias else -noise.bias))
            }
            val (before, after) = tracks(FIXED_CONFIG) to tracks(CORRECTED_CONFIG)
            for (screen in listOf(AppScreen.QUICK_PANEL, AppScreen.PAUSE)) {
                val (b, a) = count(before, screen) to count(after, screen)
                println("desvio que muda, perfil ${"ABC"[p]} $screen, 4 h: $b → $a")
                assertTrue(a.speeches <= (if (p == 1) 1.2 else 1.0) * b.speeches && a.bells <= b.bells, "${"ABC"[p]} $screen: $b → $a")
            }
        }
    }

    /**
     * Ler de um lado ou mudar de posição não é escolher: situação que nunca chamava nem falava não passa a fazê-lo. Metade das
     * séries com ruído 0,08, metade com 0,16.
     */
    @Test
    fun readingAndSuddenChangesDoNotSpeakNorRing() {
        for ((label, script) in SURPRISES) {
            fun run(screen: AppScreen, config: CalibratedDirectionEstimator.Config) =
                each(200) { runScript(400 + it, RestNoise(0.0, if (it % 2 == 0) 0.08 else 0.16), script, screen, config, openAt = 56_000) }
            val before = run(AppScreen.QUICK_PANEL, FIXED_CONFIG).count { it.speeches.isNotEmpty() }
            val after = run(AppScreen.QUICK_PANEL, CORRECTED_CONFIG).count { it.speeches.isNotEmpty() }
            assertTrue(after <= before + 1, "$label: falou em $before → $after de 200")
            assertEquals(0, run(AppScreen.PAUSE, CORRECTED_CONFIG).count { it.bells.isNotEmpty() }, "$label: campainhas")
        }
    }

    /**
     * O outro lado da troca, **por lado**, para a média não esconder quem perde: depois de descansar torta, a pessoa responde e
     * chama tanto quanto com o centro da calibração (folga de 7 pontos = perda declarada em B mais o acaso de 200 respostas).
     */
    @Test
    fun noSideLosesAnswersNorTheBellAfterSkewedRest() {
        for ((p, noise) in A56_PROFILES.withIndex()) for (reach in listOf(1.0, 0.8)) for (skewed in listOf(true, false)) for (bell in listOf(false, true)) {
            fun share(config: CalibratedDirectionEstimator.Config) =
                each(200) { answerOnSide(300 + it, noise, skewed, reach, false, config, bell) }.count { it != null && it <= 3_000 } / 200.0
            val (before, after) = share(FIXED_CONFIG) to share(CORRECTED_CONFIG)
            val what = "perfil ${"ABC"[p]} a $reach, lado ${if (skewed) "do desvio" else "oposto"}, ${if (bell) "campainha" else "sim ou não"}"
            println("em 3 s, $what: $before → $after")
            assertTrue(after >= before - 0.07, "$what: $before → $after")
            if (p == 0 && reach == 1.0 && !bell) assertTrue(after >= 0.93, "$what: $after") // o ganho: antes, ~64%
        }
    }

    /** 20 "sim" seguidos, com olhada mais longa que a pausa: nenhum trecho cai em relação ao centro da calibração. */
    @Test
    fun repeatedAnswersKeepWorking() {
        val people = listOf(Triple(RestNoise(0.0, 0.08), 1.0, 0.92), Triple(RestNoise(0.0, 0.08), 0.8, 0.0), Triple(A56_PROFILES[2], 1.0, 0.0))
        for ((noise, reach, floor) in people) for ((dwell, pause) in listOf(2_500L to 1_500L, 2_500L to 2_000L, 4_000L to 1_500L, 4_000L to 3_000L)) {
            fun shares(config: CalibratedDirectionEstimator.Config): List<Double> {
                val runs = each(40) { repeatedYes(500 + it, noise, dwell, pause, config, reach = reach) }
                return (0 until 20).chunked(5).map { group -> runs.sumOf { run -> group.count { run[it] } } / 200.0 }
            }
            val (before, after) = shares(FIXED_CONFIG) to shares(CORRECTED_CONFIG)
            val what = "descanso ${noise.bias}, alcance $reach, $dwell/$pause ms"
            println("sim repetido, $what: $before → $after")
            assertTrue(before.zip(after).all { (b, a) -> a >= b - 0.05 && a >= floor }, "$what: $before → $after")
        }
    }

    /** Ler do lado da resposta e responder, em ciclo: cada terço dos 12 acerta como com o centro da calibração, em cada condição. */
    @Test
    fun readingBetweenAnswersNeverWearsTheAnswerOut() {
        for ((sigma, reading, reach) in READINGS) for (bell in listOf(false, true)) {
            fun thirds(config: CalibratedDirectionEstimator.Config): List<Double> {
                val runs = each(100) { readThenAnswer(810_000 + it, sigma, reading, reach, bell, config) }
                return (0 until 12).chunked(4).map { g -> runs.sumOf { run -> g.count { run[it] } } / 400.0 }
            }
            val (before, after) = thirds(FIXED_CONFIG) to thirds(CORRECTED_CONFIG)
            val what = "σ $sigma, lê em $reading, chega a $reach, ${if (bell) "campainha" else "sim ou não"}"
            println("lê e responde, $what: $before → $after")
            assertTrue(before.zip(after).all { (b, a) -> a >= b - 0.05 }, "$what: $before → $after")
        }
    }

    /** Rosto ausente por um minuto, volta com o descanso do outro lado: 4 s depois, os dois lados respondem como antes. */
    @Test
    fun aLongAbsenceDoesNotLeaveTheOldRestBehind() {
        for (old in listOf(true, false)) {
            val (before, after) = listOf(FIXED_CONFIG, CORRECTED_CONFIG).map { c -> each(100) { afterAbsence(600 + it, 4_000, old, c) }.count { it } }
            assertTrue(after >= before - 3, "lado ${if (old) "antigo" else "novo"}: $before → $after de 100")
        }
    }

    @Test
    fun intentionalSelectionStaysFastUnderTheSameNoise() {
        for (config in CONFIGS) for (side in listOf(Direction.LEFT, Direction.RIGHT, Direction.UP)) {
            val runs = List(120) { intentional(it, a56Noise(it), side, 1.0, false, AppSettings(), config) }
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
        for (config in CONFIGS) for (dwell in listOf(1_000L, 1_500L, 2_000L)) for (seed in 0 until 40) {
            val series = RestSeries(seed.toLong(), calm, blinksPerMinute = 0) { ms ->
                when {
                    ms < 1_000 -> null
                    (ms + seed * 17) % 333 < 70 -> GazeTarget(0.0, 0.0)
                    else -> GazeTarget(1.0, 0.0)
                }
            }
            val estimator = CalibratedDirectionEstimator(restCalibration, SignalVariant.BLENDSHAPES, config)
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
        for (config in CONFIGS) for (screen in listOf(AppScreen.PAUSE, AppScreen.PHRASES)) {
            val hours = List(8) { s ->
                val p = A56_PROFILES[if (s % 4 < 2) 0 else 2]
                standingCaregiver(s, p.copy(bias = if (s % 2 == 0) p.bias else -p.bias), 60, maxGlanceMillis = 2_000, config)
            }
            val bells = hours.sumOf { countFalse(it, screen, AppSettings()).bells }
            println("cuidador em pé $screen, ${hours.size} h com 360 olhadas cada: $bells campainhas")
            assertTrue(bells <= hours.size, "$screen: $bells campainhas em ${hours.size} h")
        }
    }

    @Test
    fun bellIsWithinThreeSecondsFromPause() = CONFIGS.forEach { config ->
        val calm = RestNoise(bias = 0.0, sigma = 0.08)
        val times = List(60) {
            intentional(it, calm, Direction.UP, 1.0, false, AppSettings(), config, AppScreen.PAUSE, bell = true, blinksPerMinute = 0).millis
        }
        assertTrue(times.all { it != null && it <= 3_000 }, "do movimento do olho à campainha, sem piscar: $times")
        val noisy = List(120) {
            intentional(it, a56Noise(it), Direction.UP, 1.0, false, AppSettings(), config, AppScreen.PAUSE, bell = true).millis
        }
        assertTrue(noisy.count { it != null } >= 0.98 * noisy.size, "com ruído e piscadas a campainha ainda vem")
        assertTrue(noisy.filterNotNull().sorted()[noisy.size / 2] <= 3_000, "mediana com ruído e piscadas")
    }

    private companion object {
        val CONFIGS = listOf(FIXED_CONFIG, CORRECTED_CONFIG)
        val SCREENS = listOf(AppScreen.PHRASES, AppScreen.QUICK_PANEL, AppScreen.PAUSE)
    }
}
