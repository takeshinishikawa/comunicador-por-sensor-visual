package io.github.takeshinishikawa.comunicador.gaze

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToLong

/**
 * Soma das 8 direções entre execuções do Lab, só em RAM: vale a **anterior + a atual**, no máximo duas, e só com a mesma tela.
 * Execução com menos de [LookCriteria.MIN_MEASURED] dos alvos medidos não é julgada: sai sozinha e não substitui a guardada.
 */
class EightWayRuns {
    private var last: Pair<ScreenGeometry, EightWayScore>? = null

    /** Há uma execução guardada para somar com a próxima. */
    val hasPrevious: Boolean get() = last != null

    /** Guarda [score] (de uma execução) e devolve o que vale agora. */
    fun add(screen: ScreenGeometry, score: EightWayScore): EightWayScore {
        if (score.measured < LookCriteria.MIN_MEASURED * score.planned) return score
        val previous = last?.takeIf { it.first == screen }?.second
        last = screen to score
        return if (previous == null) score else previous + score
    }

    fun clear() {
        last = null
    }
}

/** Uma linha de veredito: [title] já traz o resultado por extenso; [detail] = os números que decidem ou por que não mediu. */
data class VerdictLine(val title: String, val detail: String, val verdict: Verdict)

/** Textos do resumo do teste do olhar (PT-BR, vírgula decimal). Só formata: a decisão é de [LookCriteria]. */
object LookSummary {
    /** Os seis vereditos. A numeração é a das mudanças do estudo (1 cabeça, 2 oito direções, 3 recentrar). */
    fun verdicts(look: LookResult, eightWay: EightWayScore?): List<VerdictLine> {
        val verdicts = look.verdicts
        fun compared(name: String, change: LookChange, model: LookModel): VerdictLine {
            val v = verdicts.getValue(change)
            val retry = if (v == Verdict.SMALL_MOVEMENT) ". Refaça afastando mais o celular para o lado" else ""
            val bar = if (model == LookModel.HEAD) ". ${movingPart(look)}" else ""
            return line(name, v, if (v == Verdict.NOT_MEASURED) whyNot(look, model) else numbers(look.models.getValue(model)) + bar + retry)
        }
        val areas = checkNotNull(look.models.getValue(LookModel.TODAY).areas)
        val areasVerdict = verdicts.getValue(LookChange.AREAS_2X3)
        return listOf(
            compared("1. Efeito da cabeça", LookChange.HEAD, LookModel.HEAD),
            compared("3. Recentrar com 1 olhar", LookChange.RECENTER, LookModel.RECENTER),
            compared("Homografia", LookChange.HOMOGRAPHY, LookModel.HOMOGRAPHY),
            compared("Homografia com a 1", LookChange.HOMOGRAPHY_HEAD, LookModel.HOMOGRAPHY_HEAD),
            eightWayLine(eightWay),
            line(
                "Grade 2×3", areasVerdict,
                if (areasVerdict == Verdict.NOT_MEASURED) lost(areas.measured, areas.planned, "parados") else "${areas.hits} de ${areas.planned} (precisa de 90%)",
            ),
        )
    }

    private fun line(name: String, v: Verdict, detail: String) = VerdictLine("$name: ${word(v)}", detail, v)

    private fun word(v: Verdict): String = when (v) {
        Verdict.PASSED -> "PASSOU"
        Verdict.FAILED -> "NÃO PASSOU"
        Verdict.NOT_MEASURED -> "NÃO MEDIDO"
        Verdict.SMALL_MOVEMENT -> "NÃO MEDIDO (movimento pequeno)"
    }

    /**
     * Critério de saída da parte de mover o celular, escrito antes do reteste (27/12/2026): a mudança 1, sozinha ou com a 3, tem de
     * errar isto menos que só recentrar, nas duas execuções. Não muda nenhum veredito.
     */
    private const val MOVING_PART_GAIN_CM = 0.2f

    private fun movingPart(look: LookResult) =
        "Só recentrar: mexeu ${number(look.models.getValue(LookModel.RECENTER).moved.meanErrorCm)} cm; mover o celular só fica no teste se a 1, " +
            "sozinha ou com a 3 (a mesma nas duas execuções, com as 5 posições medidas), errar ${number(MOVING_PART_GAIN_CM)} cm menos que isso"

    private fun numbers(m: ModelScore): String {
        val moved = checkNotNull(m.moved.versus)
        val still = checkNotNull(m.still.versus)
        fun step(d: PairedDifference) = "${number(d.referenceErrorCm)} → ${number(d.meanErrorCm)} cm (${signed(d.differenceCm, 2)} ± ${number(d.standardErrorCm, 2)})"
        return "mexeu ${step(moved)}; parado ${step(still)}"
    }

    private fun whyNot(look: LookResult, model: LookModel): String {
        val m = look.models.getValue(model)
        val needsHead = model == LookModel.HEAD || model == LookModel.HOMOGRAPHY_HEAD
        val today = look.models.getValue(LookModel.TODAY)
        if (needsHead && !look.head.measured) return handProblem(look.head)
        if (today.moved.measured == 0) return "a parte depois de mexer não foi medida"
        // Os alvos que valem são os que o modelo e a referência mediram.
        val inStill = few(m.still.versus?.targets ?: 0, m.still.planned)
        val stage = if (inStill) "parados" else "depois de mexer"
        fun of(s: ModelScore) = if (inStill) s.still else s.moved
        val seen = of(today).measured
        val planned = of(m).planned
        // O de hoje só precisa da íris: se ele mediu, os olhos foram vistos e o que faltou foi outra coisa.
        if (few(seen, planned)) return lost(seen, planned, stage)
        val valid = "valeram ${of(m).versus?.targets ?: 0} de $planned alvos $stage"
        val homography = model == LookModel.HOMOGRAPHY || model == LookModel.HOMOGRAPHY_HEAD
        return if (homography && !few(of(look.models.getValue(model.reference!!)).measured, planned)) {
            "a conta da homografia não fechou: $valid"
        } else {
            "faltou a posição da cabeça: $valid"
        }
    }

    private fun few(measured: Int, planned: Int) = measured < LookCriteria.MIN_MEASURED * planned

    private fun handProblem(h: HeadEffectReport): String {
        val config = HeadMotion.Config()
        return when {
            h.frames == 0 -> "a parte do celular na mão não foi medida"
            h.acceptedMillis < h.requiredMillis ->
                "faltaram posições com o celular na mão: ${seconds(h.acceptedMillis)} s medidos de ${seconds(h.requiredMillis)}"
            h.frames < config.minFrames -> "sinal perdido com o celular na mão (${h.frames} quadros)"
            h.horizontalSpanDegrees < config.minSpanDegrees || h.verticalSpanDegrees < config.minSpanDegrees ->
                "o celular ficou quase no mesmo lugar, ou girou: variou ${span(h)}; precisa de ${number(config.minSpanDegrees, 0)}° nos dois"
            else -> "faltou a posição da cabeça na calibração"
        }
    }

    private fun lost(measured: Int, planned: Int, stage: String) = "sinal perdido: $measured de $planned alvos $stage"

    private fun eightWayLine(s: EightWayScore?): VerdictLine {
        val name = "2. Oito direções"
        if (s == null) return line(name, Verdict.NOT_MEASURED, "a parte das setas não foi medida")
        val v = LookCriteria.eightWay(s)
        val runs = if (s.runs == 1) "1 execução" else "soma de ${s.runs}"
        val score = "${s.totalHits} de ${s.planned}, $runs"
        return line(
            name, v,
            when {
                v != Verdict.NOT_MEASURED -> "$score (precisa de ${LookCriteria.EIGHT_WAY_MIN_HITS} de ${LookCriteria.EIGHT_WAY_PLANNED} e ${LookCriteria.EIGHT_WAY_MIN_CORNER_HITS} de 6 em cada canto)"
                s.measured < LookCriteria.MIN_MEASURED * s.planned -> "${lost(s.measured, s.planned, "com seta")}, $runs"
                else -> "$score; falta a 2ª execução"
            },
        )
    }

    /** Erro médio em cm por modelo; o nº entre parênteses são os alvos medidos, se faltou algum. A 1ª linha é o cabeçalho. */
    fun modelTable(look: LookResult): List<String> {
        fun cell(s: StageScore) = number(s.meanErrorCm) + if (s.measured in 1 until s.planned) " (${s.measured})" else ""
        fun row(name: String, still: String, moved: String, areas: String) = (name.padEnd(17) + still.padEnd(10) + moved.padEnd(10) + areas).trimEnd()
        return listOf(row("erro, cm", "parado", "mexeu", "2×3")) + LookModel.entries.map { m ->
            val s = look.models.getValue(m)
            row(MODEL_NAMES.getValue(m), cell(s.still), cell(s.moved), s.areas?.takeIf { it.measured > 0 }?.let { "${it.hits}/${it.planned}" } ?: "—")
        } + "3 mesmo sem mexer: parado ${number(look.alwaysRecenterStill.meanErrorCm)} cm"
    }

    /** Desvio, ganho e espalhamento por eixo (hoje e com a mudança 1), sinal por cm e tremor. */
    fun axisLines(look: LookResult): List<String> {
        fun axis(a: AxisReading) = "${signed(a.biasCm)} ×${number(a.gain, 2)} ±${number(a.spreadCm)}"
        val readings = listOf(LookModel.TODAY, LookModel.HEAD).flatMap { m ->
            val s = look.models.getValue(m)
            listOf("parado" to s.stillReading, "mexeu" to s.movedReading).mapNotNull { (stage, r) ->
                r?.let { "${MODEL_NAMES.getValue(m).padEnd(7)} ${stage.padEnd(6)} h ${axis(it.horizontal).padEnd(15)} v ${axis(it.vertical)}" }
            }
        }
        return listOf("desvio (+ = direita/baixo) ×ganho ±espalhamento, cm") + readings +
            "íris por cm h ${signed(look.irisPerCmHorizontal, 4)} v ${signed(look.irisPerCmVertical, 4)}; tremor h ${number(look.tremorHorizontalCm)} v ${number(look.tremorVerticalCm)} cm"
    }

    fun headLines(look: LookResult): List<String> {
        val h = look.head
        fun change(c: HeadChange?, f: (Float) -> String) =
            if (c == null) "sem medida" else "h ${f(c.horizontalDegrees)}° v ${f(c.verticalDegrees)}° distância ${f(c.distanceCm)} cm"
        return listOfNotNull(
            "cabeça entre alvos parados: ${change(look.headRangeStill) { number(it) }}",
            "mudou depois de mexer: ${change(look.stillToMoved) { signed(it) }}",
            if (h.frames == 0) null else "celular na mão: variou ${span(h)} em ${seconds(h.acceptedMillis)} s",
            if (!h.measured) null else "cabeça ÷ olhar: h ${signed(h.horizontalRatio, 2)} v ${signed(h.verticalRatio, 2)} (esperado perto de -0,6)",
            h.whileMoving?.let { "ponto fixo, celular em cada posição: ${number(it.beforeCm)} → ${number(it.afterCm)} cm" },
        )
    }

    /** Acertos em posição de bússola (3 linhas de 3, de cima para baixo); no meio, o total. */
    fun compass(s: EightWayScore): List<List<String>> = listOf(1, 0, -1).map { dy ->
        listOf(-1, 0, 1).map { dx ->
            val way = EightWay.entries.first { it.dx == dx && it.dy == dy }
            if (way == EightWay.CENTER) "${s.totalHits}/${s.planned}" else "${arrow(way)} ${s.hitsAt(way)}/${s.planned / 8}"
        }
    }

    private fun arrow(way: EightWay): String = when (way) {
        EightWay.CENTER -> "·"
        EightWay.UP -> "↑"
        EightWay.UP_RIGHT -> "↗"
        EightWay.RIGHT -> "→"
        EightWay.DOWN_RIGHT -> "↘"
        EightWay.DOWN -> "↓"
        EightWay.DOWN_LEFT -> "↙"
        EightWay.LEFT -> "←"
        EightWay.UP_LEFT -> "↖"
    }

    fun eightWayNote(s: EightWayScore): String =
        "medidos ${s.measured}; lidos como olho fechado ${s.closed}" + if (s.unseparated > 0) "; lados não separados ${s.unseparated}" else ""

    /** Só o que saiu do esperado; vazio num teste limpo. */
    fun incidents(r: LookTestResult): List<String> {
        val skipped = r.stillSkipped + r.movedSkipped + r.arrowsSkipped
        val counts = listOfNotNull(
            r.interruptions.takeIf { it > 0 }?.let { "giros $it" },
            r.pauses.takeIf { it > 0 }?.let { "pausas $it" },
            r.calibrationRestarts.takeIf { it > 0 }?.let { "recomeços da calibração $it" },
            skipped.takeIf { it > 0 }?.let { "alvos pulados: parado ${r.stillSkipped}, mexeu ${r.movedSkipped}, setas ${r.arrowsSkipped}" },
        )
        return listOfNotNull(
            if (r.signalLost) "SINAL PERDIDO: encerrado antes" else null,
            if (r.endedEarly) "ENCERRADO NA PAUSA: o resto não foi medido" else null,
            r.failedPoint?.let { "calibração falhou no ponto x ${percent(it.xFrac)} y ${percent(it.yFrac)} da tela (y 0% = em cima)" },
            r.hand?.takeIf { it.measured < it.planned }?.let(::handLine),
            if (r.movedSettled == false) "não vi o celular parar ao lado: os 12 alvos foram medidos como estava" else null,
            counts.takeIf { it.isNotEmpty() }?.joinToString("; "),
            // Piscadas rejeitam quadros em todo teste: só interessa quando faltou amostra.
            if (skipped > 0 || r.calibrationRestarts > 0) {
                "quadros rejeitados: sem rosto ${r.rejectedNoFace}, olho fechado ${r.rejectedEyesClosed}, baixa confiança ${r.rejectedLowConfidence}"
            } else {
                null
            },
        )
    }

    private fun handLine(h: HandPlaces): String {
        val why = PlaceLoss.entries.mapNotNull { loss ->
            h.lost.count { it == loss }.takeIf { it > 0 }?.let { n -> "$n " + when (loss) {
                PlaceLoss.TIME -> "sem encaixar a tempo"
                PlaceLoss.TURNED -> "com o celular girado"
                PlaceLoss.MOVED_AWAY -> "por sair do lugar"
                PlaceLoss.EYES -> "sem ver os olhos"
            } }
        }
        return "celular na mão: ${h.measured} de ${h.planned} posições medidas" + if (why.isEmpty()) "" else "; perdidas: ${why.joinToString(", ")}. Refaça a execução"
    }

    private fun span(h: HeadEffectReport) = "${number(h.horizontalSpanDegrees)}° para os lados e ${number(h.verticalSpanDegrees)}° para cima e para baixo"

    /** Arredonda para baixo: 7,96 s não pode aparecer como os 8,0 exigidos. */
    private fun seconds(millis: Long) = number(millis / 100 / 10f)

    private fun percent(fraction: Float) = "${(fraction * 100).roundToLong()}%"

    /** Casas decimais fixas, com vírgula; `NaN` = "—". */
    fun number(v: Float, decimals: Int = 1): String {
        if (!v.isFinite()) return "—"
        val scale = 10.0.pow(decimals).roundToLong()
        val r = (v.toDouble() * scale).roundToLong()
        val whole = "${if (r < 0) "-" else ""}${abs(r) / scale}"
        return if (decimals == 0) whole else "$whole,${(abs(r) % scale).toString().padStart(decimals, '0')}"
    }

    /** Como [number], com o sinal também nos positivos. */
    fun signed(v: Float, decimals: Int = 1): String = number(v, decimals).let { if (v > 0f && it.any { c -> c in '1'..'9' }) "+$it" else it }

    private val MODEL_NAMES = mapOf(
        LookModel.TODAY to "hoje",
        LookModel.HEAD to "com a 1",
        LookModel.RECENTER to "com a 3",
        LookModel.HEAD_RECENTER to "com a 1 e a 3",
        LookModel.HOMOGRAPHY to "homografia",
        LookModel.HOMOGRAPHY_HEAD to "homografia e a 1",
    )
}
