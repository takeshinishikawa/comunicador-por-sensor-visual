package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.port.Clock
import kotlin.random.Random

/** Falas do teste das piscadas rápidas (TK-243). */
enum class RapidBlinkPrompt(val text: String) {
    INTRO("Olhe para o celular. Quando eu pedir, pisque rápido, três ou quatro vezes."),
    THREE("Pisque três vezes, rápido."),
    FOUR("Pisque quatro vezes, rápido."),
    TALK("Agora converse ou leia em voz alta, até eu falar de novo."),
    TV("Agora olhe para a TV, ou para um ponto fora do celular, até eu falar de novo."),
    LONG("Pode ver TV. Vou contar em silêncio e aviso quando acabar."),
    END("Pronto. O resultado está na tela."),
    STOPPED("O teste parou. Veja o motivo na tela."),
}

/** Saída do teste: mesmo contrato de [GuidedOutput]. Ao fim de cada fala, [RapidBlinkProtocol.onSpeechDone]. */
interface RapidBlinkOutput {
    fun say(id: Int, prompt: RapidBlinkPrompt)
    fun stopSpeech()
}

/** O que se mede: os pedidos, os dois trechos sem piscar de propósito e a contagem longa. */
enum class RapidBlinkPart { CUES, TALK, TV, LONG }

/** Por que acabou. Só [COMPLETED] dá veredito no teste de 3 minutos; a contagem longa aproveita o parcial de qualquer um. */
enum class RapidBlinkEnd { COMPLETED, USER, BACKGROUND, ROTATION, NO_FRAMES, NO_FACE, NO_VOICE }

/** Um pedido: a regra pedida, a série que o encerrou (`null` = acabou o tempo) e os fechamentos vistos nele. */
data class RapidBlinkCue(val asked: BlinkRule, val seen: BlinkRule?, val closures: Int) {
    val hit: Boolean get() = seen == asked
}

/** Um trecho medido. Em [RapidBlinkPart.CUES], [falses] fica vazio: série ali é resposta. */
data class RapidBlinkPartResult(val elapsedMillis: Long, val faceMillis: Long, val frames: Int, val falses: Map<BlinkRule, Int>) {
    val faceShare: Float get() = if (elapsedMillis <= 0) 0f else (faceMillis.toFloat() / elapsedMillis).coerceAtMost(1f)
    val fps: Float get() = if (elapsedMillis <= 0) Float.NaN else frames * 1_000f / elapsedMillis
}

/** Soma das contagens longas em condições iguais (quem soma decide quais): tempo com rosto e falsos de cada regra. */
data class RapidBlinkTally(val sessions: Int = 0, val faceMillis: Long = 0L, val falses: Map<BlinkRule, Int> = emptyMap()) {
    val complete: Boolean get() = faceMillis >= TARGET_MILLIS

    operator fun plus(p: RapidBlinkPartResult) =
        RapidBlinkTally(sessions + 1, faceMillis + p.faceMillis, BlinkRule.entries.associateWith { (falses[it] ?: 0) + (p.falses[it] ?: 0) })

    companion object {
        /** Com 30 min sem falso, a meta (≤ 1 por 10 min) fica provada a 95%. */
        const val TARGET_MILLIS: Long = 1_800_000L
    }
}

/** Resultado: só agregados. Medianas em ms, `NaN` sem fechamentos; [tally] só na contagem longa. */
data class RapidBlinkResult(
    val end: RapidBlinkEnd,
    val cues: List<RapidBlinkCue>,
    val medianClosureMillis: Float,
    val medianIntervalMillis: Float,
    val parts: Map<RapidBlinkPart, RapidBlinkPartResult>,
    val tally: RapidBlinkTally?,
    val durationMillis: Long,
) {
    fun hits(rule: BlinkRule): Int = cues.count { it.asked == rule && it.hit }

    /** Trechos com menos de [MIN_FACE_SHARE] do tempo com rosto. */
    val faceless: List<RapidBlinkPart> get() = parts.filter { it.value.faceShare < MIN_FACE_SHARE }.keys.toList()

    /** Teste de 3 minutos: passa com [MIN_HITS] acertos **e** nenhum falso; interrompido ou com pouco rosto, não vale. */
    fun verdict(rule: BlinkRule): Verdict = when {
        end != RapidBlinkEnd.COMPLETED || faceless.isNotEmpty() -> Verdict.NOT_MEASURED
        hits(rule) >= MIN_HITS && parts.values.sumOf { it.falses[rule] ?: 0 } == 0 -> Verdict.PASSED
        else -> Verdict.FAILED
    }

    companion object {
        const val CUES_PER_RULE = 6
        const val MIN_HITS = 5
        const val MIN_FACE_SHARE = 0.8f
    }
}

/**
 * Teste das piscadas rápidas no Lab, guiado por voz e sem tela nem áudio próprios (TK-243). [Mode.TEST]: 12 pedidos sorteados por `seed`,
 * depois conversa e TV, em que toda série é falsa. [Mode.LONG]: só conta, em silêncio, até somar 30 min com rosto com `previous`.
 *
 * - Exige calibração. Um objeto por execução.
 * - Num pedido vale a série que **começou** depois do começo da fala dele; ele acaba na primeira série ou por tempo.
 * - Nos trechos só se conta depois do fim da fala. Uma série aberta no fim do tempo ganha até [Config.graceMillis] para se decidir.
 * - Toda espera tem limite: fala que não termina é cortada e o teste segue; fala que ninguém ouviu, câmera parada ou falta de rosto
 *   encerram. Não há pausa: refazer leva 3 minutos.
 *
 * Roteiro pelo [Clock]; piscadas e tempo com rosto pelos `tsNanos`. Só contadores em RAM. Uma thread por vez.
 */
class RapidBlinkProtocol(
    calibration: DirectionCalibration,
    private val clock: Clock,
    private val output: RapidBlinkOutput,
    private val mode: Mode,
    seed: Long,
    private val previous: RapidBlinkTally = RapidBlinkTally(),
    private val config: Config = Config(),
) {
    enum class Mode { TEST, LONG }

    data class Config(
        /** Depois do fim da fala; série já começada ganha [graceMillis]. */
        val responseMillis: Long = 4_000L,
        val partMillis: Long = 50_000L,
        /** Cobre a série mais longa aceita: janela de 2 s, último fechamento de 0,4 s, 1 s sem piscar e a folga de um quadro. */
        val graceMillis: Long = 3_600L,
        val cueSpeechLimitMillis: Long = 5_000L,
        val speechLimitMillis: Long = 15_000L,
        val noFramesMillis: Long = 3_000L,
        /** 20% de um trecho: daí em diante ele já não valeria. */
        val noFaceMillis: Long = 10_000L,
        /** Na contagem longa a pessoa pode sair e voltar. */
        val longNoFaceMillis: Long = 300_000L,
    )

    private val counter = RapidBlinkCounter(calibration)
    private val order = draw(seed)
    private val cues = mutableListOf<RapidBlinkCue>()
    private val parts = mutableMapOf<RapidBlinkPart, RapidBlinkPartResult>()
    private val durations = mutableListOf<Float>()
    private val intervals = mutableListOf<Float>()

    private var startedAt = NONE
    private var lastFrameAt = 0L
    private var lastFaceAt = 0L

    private var part: RapidBlinkPart? = null
    private var partAt = 0L
    private var partFaceNanos = 0L
    private var partFrames = 0
    private val partFalses = IntArray(BlinkRule.entries.size)

    /** Último quadro, na base dos `tsNanos`. */
    private var lastTs = NONE
    private var lastHadFace = false

    /** O último quadro que já tinha chegado quando o pedido ou o trecho atual começou. */
    private var mark = NONE
    private var cueClosures = 0
    private var previousClosure = NONE

    private var speechId = 0
    private var speaking = false
    private var speechAt = 0L
    private var speechLimit = 0L

    /** Fim da última fala. */
    private var silentAt = 0L
    private var afterSpeech: (() -> Unit)? = null

    var result: RapidBlinkResult? = null
        private set
    val running: Boolean get() = startedAt != NONE && result == null

    fun start() {
        if (startedAt != NONE) return
        val now = clock.nowNanos()
        startedAt = now
        lastFrameAt = now
        lastFaceAt = now
        if (mode == Mode.LONG) {
            say(RapidBlinkPrompt.LONG) { startPart(RapidBlinkPart.LONG) }
        } else {
            say(RapidBlinkPrompt.INTRO) {
                startPart(RapidBlinkPart.CUES)
                ask()
            }
        }
    }

    /** Um quadro da câmera. Repetido ou atrasado não conta, nem como sinal de câmera viva. */
    fun onFrame(f: FaceFeatures) {
        if (!running || (lastTs != NONE && f.tsNanos <= lastTs)) return
        val now = clock.nowNanos()
        lastFrameAt = now
        if (f.facePresent) lastFaceAt = now
        if (part != null) {
            partFrames++
            val step = f.tsNanos - lastTs
            if (f.facePresent && lastHadFace && step <= counter.config.maxFrameGapMillis * MILLI) partFaceNanos += step
        }
        lastTs = f.tsNanos
        lastHadFace = f.facePresent
        val closuresBefore = counter.closures
        val series = counter.update(f)
        if (part == RapidBlinkPart.CUES && counter.closures != closuresBefore && counter.lastClosureStartNanos > mark) onCueClosure()
        if (series != null && part != null && series.startNanos > mark) {
            if (part == RapidBlinkPart.CUES) endCue(series.rule) else partFalses[series.rule.ordinal]++
        }
        onTick()
    }

    /** Chame com frequência (~50 ms), também sem quadros e depois do fim: é o que limita as falas. */
    fun onTick() {
        val now = clock.nowNanos()
        if (speaking && now - speechAt >= speechLimit * MILLI) {
            output.stopSpeech()
            speechEnded()
        }
        if (!running) return
        val noFace = if (mode == Mode.LONG) config.longNoFaceMillis else config.noFaceMillis
        when {
            now - lastFrameAt >= config.noFramesMillis * MILLI -> end(RapidBlinkEnd.NO_FRAMES)
            now - lastFaceAt >= noFace * MILLI -> end(RapidBlinkEnd.NO_FACE)
            part == RapidBlinkPart.CUES -> if (!speaking && due((now - silentAt) / MILLI, config.responseMillis)) endCue(null)
            part == RapidBlinkPart.LONG ->
                if (due(previous.faceMillis + partFaceNanos / MILLI, RapidBlinkTally.TARGET_MILLIS)) end(RapidBlinkEnd.COMPLETED)
            part != null -> if (due((now - partAt) / MILLI, config.partMillis)) nextPart()
        }
    }

    /** A fala [id] acabou; [audible] = alguma voz falou. Falas antigas são ignoradas. */
    fun onSpeechDone(id: Int, audible: Boolean) {
        if (id != speechId || !speaking) return
        if (!audible && running) {
            speaking = false
            end(RapidBlinkEnd.NO_VOICE)
        } else {
            speechEnded()
        }
    }

    /** Para na hora e guarda o parcial. Em segundo plano, cala também a fala do fim. */
    fun stop(reason: RapidBlinkEnd) {
        if (running) end(reason) else if (reason == RapidBlinkEnd.BACKGROUND) cutSpeech()
    }

    private fun due(elapsedMillis: Long, limitMillis: Long) =
        elapsedMillis >= limitMillis && (!counter.inSeries || elapsedMillis >= limitMillis + config.graceMillis)

    private fun startPart(p: RapidBlinkPart) {
        part = p
        partAt = clock.nowNanos()
        partFaceNanos = 0L
        partFrames = 0
        partFalses.fill(0)
        mark = lastTs
    }

    private fun closePart() {
        val p = part ?: return
        parts[p] = RapidBlinkPartResult(
            elapsedMillis = (clock.nowNanos() - partAt) / MILLI,
            faceMillis = partFaceNanos / MILLI,
            frames = partFrames,
            falses = if (p == RapidBlinkPart.CUES) emptyMap() else BlinkRule.entries.associateWith { partFalses[it.ordinal] },
        )
        part = null
    }

    private fun ask() {
        mark = lastTs
        cueClosures = 0
        previousClosure = NONE
        say(if (order[cues.size] == BlinkRule.THREE) RapidBlinkPrompt.THREE else RapidBlinkPrompt.FOUR, config.cueSpeechLimitMillis) {}
    }

    private fun onCueClosure() {
        cueClosures++
        durations += counter.lastClosureMillis.toFloat()
        if (previousClosure != NONE) {
            val interval = (counter.lastClosureStartNanos - previousClosure) / MILLI
            // Mais que isso já não é a mesma série: é o intervalo entre piscadas naturais.
            if (interval <= counter.config.quietMillis) intervals += interval.toFloat()
        }
        previousClosure = counter.lastClosureStartNanos
    }

    private fun endCue(seen: BlinkRule?) {
        cues += RapidBlinkCue(order[cues.size], seen, cueClosures)
        if (cues.size < order.size) ask() else nextPart()
    }

    private fun nextPart() {
        val done = part
        closePart()
        when (done) {
            RapidBlinkPart.CUES -> say(RapidBlinkPrompt.TALK) { startPart(RapidBlinkPart.TALK) }
            RapidBlinkPart.TALK -> say(RapidBlinkPrompt.TV) { startPart(RapidBlinkPart.TV) }
            else -> end(RapidBlinkEnd.COMPLETED)
        }
    }

    private fun end(reason: RapidBlinkEnd) {
        closePart()
        cutSpeech()
        val counted = parts[RapidBlinkPart.LONG]
        result = RapidBlinkResult(
            end = reason,
            cues = cues.toList(),
            medianClosureMillis = median(durations),
            medianIntervalMillis = median(intervals),
            parts = parts.toMap(),
            tally = when {
                mode == Mode.TEST -> null
                counted != null && counted.faceMillis > 0 -> previous + counted
                else -> previous
            },
            durationMillis = (clock.nowNanos() - startedAt) / MILLI,
        )
        when (reason) {
            RapidBlinkEnd.COMPLETED -> say(RapidBlinkPrompt.END) {}
            RapidBlinkEnd.ROTATION, RapidBlinkEnd.NO_FRAMES, RapidBlinkEnd.NO_FACE -> say(RapidBlinkPrompt.STOPPED) {}
            RapidBlinkEnd.USER, RapidBlinkEnd.BACKGROUND, RapidBlinkEnd.NO_VOICE -> Unit
        }
    }

    private fun say(prompt: RapidBlinkPrompt, limitMillis: Long = config.speechLimitMillis, then: () -> Unit) {
        cutSpeech()
        speechId++
        speaking = true
        speechAt = clock.nowNanos()
        speechLimit = limitMillis
        afterSpeech = then
        output.say(speechId, prompt)
    }

    private fun speechEnded() {
        speaking = false
        silentAt = clock.nowNanos()
        val then = afterSpeech
        afterSpeech = null
        then?.invoke()
    }

    private fun cutSpeech() {
        if (speaking) output.stopSpeech()
        speaking = false
        afterSpeech = null
    }

    private fun median(values: List<Float>): Float = if (values.isEmpty()) Float.NaN else medianOf(values.toFloatArray())

    companion object {
        private const val NONE = Long.MIN_VALUE
        private const val MILLI = 1_000_000L

        /** Ordem dos pedidos: 6 de cada regra, nunca 3 iguais seguidos. */
        fun draw(seed: Long): List<BlinkRule> {
            val random = Random(seed)
            val all = BlinkRule.entries.flatMap { rule -> List(RapidBlinkResult.CUES_PER_RULE) { rule } }
            return generateSequence { all.shuffled(random) }.first { o -> o.windowed(3).none { it.distinct().size == 1 } }
        }
    }
}
