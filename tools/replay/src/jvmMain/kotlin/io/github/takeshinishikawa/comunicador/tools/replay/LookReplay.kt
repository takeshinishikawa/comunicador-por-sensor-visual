package io.github.takeshinishikawa.comunicador.tools.replay

import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.gaze.GridCalibrationCollector
import io.github.takeshinishikawa.comunicador.gaze.GuidedBeep
import io.github.takeshinishikawa.comunicador.gaze.HeadMotion
import io.github.takeshinishikawa.comunicador.gaze.LookPrompt
import io.github.takeshinishikawa.comunicador.gaze.LookTestOutput
import io.github.takeshinishikawa.comunicador.gaze.LookTestProtocol
import io.github.takeshinishikawa.comunicador.gaze.LookTestResult
import io.github.takeshinishikawa.comunicador.gaze.ScreenGeometry
import io.github.takeshinishikawa.comunicador.lab.recording.Incomplete
import io.github.takeshinishikawa.comunicador.lab.recording.LookEvent
import io.github.takeshinishikawa.comunicador.lab.recording.LookMoment
import io.github.takeshinishikawa.comunicador.lab.recording.LookRecording
import io.github.takeshinishikawa.comunicador.lab.recording.LookRecordingFormat
import io.github.takeshinishikawa.comunicador.lab.recording.RecordedPoints
import io.github.takeshinishikawa.comunicador.lab.recording.lookSummaryLines
import java.io.File
import java.io.IOException

/** O que a coleta do teste fez com um quadro. */
internal enum class FrameUse(val label: String) {
    ACCEPTED("aceito"),
    NO_FACE("sem_rosto"),
    EYES_CLOSED("olho_fechado"),
    LOW_CONFIDENCE("baixa_confianca"),

    /** Só com o celular na mão, que exige a posição da cabeça. */
    NO_POSE("sem_posicao"),

    /** O olho ainda chegando ao alvo, ou o quadro que fecha o alvo. */
    SETTLING("assentando"),
    NOT_COLLECTING("fora_da_coleta"),
    UNDELIVERED("nao_entregue"),
}

/**
 * Refaz uma gravação do Teste do olhar: passa os eventos, na ordem e com o relógio gravado, por um [LookTestProtocol] novo, e
 * conta o que ele fez com cada quadro ([LookTestProtocol.collector], [LookTestProtocol.attemptMotion]), sem critério próprio.
 */
internal class LookReplay(private val recording: LookRecording) : LookTestOutput {
    /** Um quadro, com o que a tabela precisa além do que está no evento. */
    class Row(
        val event: LookEvent,
        val moment: LookMoment,
        val features: FaceFeatures?,
        val points: RecordedPoints?,
        val use: FrameUse,
        /** Nº da coleta (muda a cada recomeço: vale a última de cada etapa), alvo e tentativa; −1 = nenhuma. */
        val collection: Int,
        val targetIndex: Int,
        val attempt: Int,
        val screen: ScreenGeometry?,
        val place: LookEvent.Place?,
    )

    private var now = 0L
    private val protocol = LookTestProtocol({ now }, this, recording.seed, recording.initialRotation)
    private var place: LookEvent.Place? = null
    private var current: Any? = null
    private var collections = 0

    val uses = LinkedHashMap<LookTestProtocol.Step, IntArray>()

    /** Quadros em que o roteiro refeito não estava na etapa e no alvo gravados. */
    var divergences = 0
        private set
    var framesWithoutPoints = 0
        private set
    val result: LookTestResult? get() = protocol.result

    fun run(onRow: (Row) -> Unit = {}) {
        for (e in recording.events) {
            now = e.t
            when (e) {
                is LookEvent.Screen -> protocol.screen = e.geometry
                is LookEvent.Place -> place = e
                is LookEvent.Start -> protocol.start()
                is LookEvent.Tick -> protocol.onTick()
                is LookEvent.SpeechDone -> protocol.onSpeechDone(e.id, e.audible)
                is LookEvent.Rotation -> protocol.onRotation(e.degrees)
                is LookEvent.TouchDown -> protocol.onTouchDown()
                is LookEvent.Touch -> protocol.onTouch()
                is LookEvent.Pause -> protocol.pause(e.reason)
                is LookEvent.Resume -> protocol.resume()
                is LookEvent.EndEarly -> protocol.endEarly()
                is LookEvent.Frame -> frame(e, onRow)
                is LookEvent.Undelivered -> {
                    if (LookMoment.of(protocol) != e.moment) divergences++
                    emit(Row(e, e.moment, null, e.points, FrameUse.UNDELIVERED, -1, -1, -1, protocol.screen, place), onRow)
                }
            }
        }
    }

    private class Counts(val noFace: Int, val closed: Int, val low: Int, val index: Int, val attempt: Int)

    private fun counts(c: GridCalibrationCollector) =
        Counts(c.rejectedNoFace, c.rejectedEyesClosed, c.rejectedLowConfidence, c.pointIndex, c.attempt)

    private fun frame(e: LookEvent.Frame, onRow: (Row) -> Unit) {
        if (LookMoment.of(protocol) != e.moment) divergences++
        if (e.points == null) framesWithoutPoints++
        val f = e.features
        val wasCollecting = protocol.collecting
        val targets = protocol.collector
        val before = targets?.let(::counts)
        val motion = protocol.attemptMotion
        val asked = protocol.place
        val motionBefore = motion?.let { it.accepted to it.rejected }
        protocol.onFrame(f)
        // O quadro pode acabar a coleta que o recebeu (some do roteiro) ou abrir a próxima e já entrar nela.
        val c = targets ?: protocol.collector
        val m = protocol.attemptMotion?.takeIf { it !== motion } ?: motion
        var use = FrameUse.NOT_COLLECTING
        var index = -1
        var attempt = -1
        if (c != null && (wasCollecting || protocol.collecting)) {
            val b = before ?: Counts(0, 0, 0, 0, 1)
            use = when {
                c.lastFrameAccepted -> FrameUse.ACCEPTED
                c.rejectedNoFace > b.noFace -> FrameUse.NO_FACE
                c.rejectedEyesClosed > b.closed -> FrameUse.EYES_CLOSED
                c.rejectedLowConfidence > b.low -> FrameUse.LOW_CONFIDENCE
                else -> FrameUse.SETTLING
            }
            index = b.index
            attempt = b.attempt
            enter(c)
        } else if (m != null) {
            val (accepted, rejected) = motionBefore?.takeIf { m === motion } ?: (0 to 0)
            if (m.accepted > accepted) use = FrameUse.ACCEPTED
            if (m.rejected > rejected) use = handRejection(f)
            if (use != FrameUse.NOT_COLLECTING) { // cada posição medida é uma coleta; refeita, vale a última
                index = asked?.ordinal ?: 0
                attempt = 1
                enter(m)
            }
        }
        emit(Row(e, e.moment, f, e.points, use, if (index < 0) -1 else collections, index, attempt, protocol.screen, place), onRow)
    }

    private fun enter(collection: Any) {
        if (collection !== current) collections++
        current = collection
    }

    /** [HeadMotion] recusou e não diz por quê: por eliminação, sem repetir limite nenhum (o que sobra é o olho fechado). */
    private fun handRejection(f: FaceFeatures): FrameUse {
        val iris = f.irisLeftX + f.irisLeftY + f.irisRightX + f.irisRightY
        val pose = f.headYaw + f.headPitch + f.faceX + f.faceY
        return when {
            !f.facePresent -> FrameUse.NO_FACE
            f.qualityFlags.bits and HeadMotion.Config().rejectFlags.bits != 0 || !iris.isFinite() -> FrameUse.LOW_CONFIDENCE
            !pose.isFinite() -> FrameUse.NO_POSE
            else -> FrameUse.EYES_CLOSED
        }
    }

    private fun emit(row: Row, onRow: (Row) -> Unit) {
        uses.getOrPut(row.moment.step) { IntArray(FrameUse.entries.size) }[row.use.ordinal]++
        onRow(row)
    }

    override fun say(id: Int, prompt: LookPrompt) = Unit
    override fun stopSpeech() = Unit
    override fun beep(beep: GuidedBeep) = Unit
}

/** Tabela plana: um quadro por linha. Centímetros a partir do canto superior esquerdo da área dos alvos; vazio = não há. */
internal class LookCsv(private val out: Appendable, private val meshIndices: List<Int>) {
    init {
        val points = meshIndices.flatMap { listOf("p${it}_x", "p${it}_y") }
        row(FIXED + LookRecordingFormat.FEATURE_COLUMNS + PICTURE + points + (0 until LookRecordingFormat.MATRIX_SIZE).map { "m$it" })
    }

    fun write(r: LookReplay.Row) {
        val s = r.screen
        val target = r.moment.target
        val f = r.features
        val p = r.points
        val place = r.place
        fun cm(px: Int, dpi: Float) = px / dpi * ScreenGeometry.CM_PER_INCH
        row(
            listOf(
                r.event.t, f?.tsNanos ?: p?.tsNanos, p?.arrivedNanos, r.moment.step.name, r.collection.orNull(), r.targetIndex.orNull(),
                r.attempt.orNull(), target?.let { s?.xCm(it.xFrac) }, target?.let { s?.yCm(it.yFrac) }, r.moment.arrow?.name,
                r.moment.place?.name, r.moment.place?.let { if (r.moment.inPlace) 1 else 0 }, r.moment.spoken?.name,
                s?.widthCm, s?.heightCm, place?.let { s?.let { g -> cm(it.leftPx, g.xdpi) } }, place?.let { s?.let { g -> cm(it.topPx, g.ydpi) } },
                place?.let { s?.let { g -> cm(it.displayWidthPx, g.xdpi) } }, place?.let { s?.let { g -> cm(it.displayHeightPx, g.ydpi) } },
                r.use.label, if (r.use == FrameUse.ACCEPTED) 1 else 0, if (f == null) 0 else 1,
                if (f?.facePresent ?: p?.facePresent == true) 1 else 0, f?.let { if (it.hasBlendshapes) 1 else 0 }, f?.qualityFlags?.bits,
                f?.irisLeftX, f?.irisLeftY, f?.irisRightX, f?.irisRightY, f?.openLeft, f?.openRight, f?.eyeBlinkLeft, f?.eyeBlinkRight,
                f?.headYaw, f?.headPitch, f?.headRoll, f?.headZ, f?.faceX, f?.faceY, f?.irisDiameterPx,
                p?.imageWidth, p?.imageHeight, p?.rotationDegrees,
            ) + values(p?.points, meshIndices.size * 2) + values(p?.matrix, LookRecordingFormat.MATRIX_SIZE),
        )
    }

    private fun Int.orNull() = takeIf { it >= 0 }
    private fun values(v: FloatArray?, size: Int): List<Any?> = List(size) { v?.getOrNull(it) }

    private fun row(values: List<Any?>) {
        values.forEachIndexed { i, v ->
            if (i > 0) out.append(',')
            if (v != null && !(v is Float && !v.isFinite())) out.append(v.toString())
        }
        out.append('\n')
    }

    private companion object {
        val FIXED = listOf(
            "t_ns", "quadro_ns", "chegada_ns", "etapa", "coleta", "alvo", "tentativa", "alvo_x_cm", "alvo_y_cm", "seta",
            "posicao", "no_lugar", "fala",
            "area_larg_cm", "area_alt_cm", "area_esq_cm", "area_topo_cm", "tela_larg_cm", "tela_alt_cm",
            "uso", "aceito", "entregue", "rosto", "blendshapes", "qualidade",
        )
        val PICTURE = listOf("quadro_larg_px", "quadro_alt_px", "quadro_rotacao")
    }
}

/**
 * [csv] cairia dentro de um repositório git? A tabela tem pontos do rosto e não pode ser versionada nem por descuido. Pega o caminho
 * relativo, que a tarefa do Gradle resolve em `tools/replay/`.
 */
private fun insideRepository(csv: File): Boolean = generateSequence(csv.canonicalFile.parentFile) { it.parentFile }.any { File(it, ".git").exists() }

/**
 * `olhar`: 0 = o resumo refeito é igual ao gravado e a gravação tem tudo; 1 = arquivo ilegível ou inválido; 2 = [csv] dentro de um
 * repositório; 3 = não bate, ou gravação incompleta.
 */
internal fun runLookCli(file: File, csv: File?, out: Appendable, err: Appendable): Int {
    if (csv != null && insideRepository(csv)) {
        err.append("a tabela tem pontos do rosto e não pode ficar dentro de um repositório: ${csv.canonicalPath}. Dê um caminho absoluto fora dele\n")
        return 2
    }
    val recording = try {
        file.inputStream().buffered().use { LookRecordingReader.read(it) }
    } catch (e: IOException) {
        err.append("não consegui ler ${file.path}: ${e.message}\n")
        return 1
    }
    val replay = LookReplay(recording)
    try {
        if (csv == null) {
            replay.run()
        } else {
            csv.bufferedWriter().use { w -> replay.run(LookCsv(w, recording.meshIndices)::write) }
        }
    } catch (e: IOException) {
        err.append("não consegui escrever ${csv?.path}: ${e.message}\n")
        return 1
    }
    return report(recording, replay, out)
}

private fun report(recording: LookRecording, replay: LookReplay, out: Appendable): Int {
    val info = recording.info
    out.append("# lab=${info.labVersion} aparelho=${info.device} modo=${info.mode} resolução=${info.resolution}\n")
    val again = replay.result?.let(::lookSummaryLines).orEmpty()
    again.forEach { out.append(it).append('\n') }
    val total = replay.uses.values.sumOf { it.sum() }
    out.append("QUADROS total=$total sem_pontos=${replay.framesWithoutPoints}\n")
    for ((step, counts) in replay.uses) {
        val used = FrameUse.entries.filter { counts[it.ordinal] > 0 }.joinToString(" ") { "${it.label}=${counts[it.ordinal]}" }
        out.append("QUADROS etapa=$step $used\n")
    }
    val incomplete = recording.incomplete
    if (incomplete == Incomplete.OVER_LIMIT) {
        out.append("INCOMPLETA: a gravação ${incomplete.text}; o resumo não pode ser conferido. Resumo mostrado no aparelho:\n")
        recording.summary.forEach { out.append("- ").append(it).append('\n') }
        return 3
    }
    if (again == recording.summary && replay.divergences == 0) {
        out.append("BATE: o resumo refeito é igual ao gravado, linha a linha\n")
        if (incomplete == null) return 0
        out.append("INCOMPLETA: a gravação ${incomplete.text}; o resumo confere, mas conta nova sobre os pontos sai com menos quadros\n")
        return 3
    }
    if (incomplete != null) out.append("INCOMPLETA: a gravação ${incomplete.text}\n")
    out.append("NÃO BATE: quadros em etapa ou alvo diferente do gravado: ${replay.divergences}\n")
    for (i in 0 until maxOf(again.size, recording.summary.size)) {
        val old = recording.summary.getOrNull(i)
        val new = again.getOrNull(i)
        if (old != new) out.append("- gravado: ${old ?: "(nada)"}\n+ refeito: ${new ?: "(nada)"}\n")
    }
    return 3
}
