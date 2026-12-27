package io.github.takeshinishikawa.comunicador.lab.recording

import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.gaze.EightWay
import io.github.takeshinishikawa.comunicador.gaze.GridTarget
import io.github.takeshinishikawa.comunicador.gaze.LookPrompt
import io.github.takeshinishikawa.comunicador.gaze.LookSummary
import io.github.takeshinishikawa.comunicador.gaze.LookTestProtocol
import io.github.takeshinishikawa.comunicador.gaze.LookTestResult
import io.github.takeshinishikawa.comunicador.gaze.ScreenGeometry

// Gravação do Teste do olhar (TK-230), só do Lab: exceção de privacidade aprovada pelo dono para ele mesmo (AGENTS.md §1).
// Kotlin puro, compilado por :lab:f0 (grava) e por :tools:replay (lê e prova). Nunca entra no :app.

/** Pontos escolhidos do rosto num quadro, como `:vision` os entregou; [arrivedNanos] no relógio do roteiro. */
internal class RecordedPoints(
    val tsNanos: Long,
    val arrivedNanos: Long,
    val facePresent: Boolean,
    val imageWidth: Int,
    val imageHeight: Int,
    val rotationDegrees: Int,
    /** x0, y0, x1, y1… na ordem de [LookRecording.meshIndices]; vazio sem rosto. */
    val points: FloatArray,
    /** 16 valores, coluna-maior; vazio se não há. */
    val matrix: FloatArray,
)

/** O que o roteiro pedia quando o quadro chegou a ele (antes de o quadro ser contado). */
internal data class LookMoment(
    val step: LookTestProtocol.Step,
    val target: GridTarget?,
    val arrow: EightWay?,
    val collecting: Boolean,
    /** Se o celular estava no novo lugar ([LookTestProtocol.inPlace], pelo quadro anterior); `null` = nenhum lugar pedido. */
    val inPlace: Boolean?,
    /** A fala em curso. */
    val spoken: LookPrompt?,
) {
    companion object {
        fun of(p: LookTestProtocol) = LookMoment(p.step, p.displayTarget, p.displayArrow, p.collecting, p.inPlace, p.spoken)
    }
}

/** Uma entrada do [LookTestProtocol], na ordem em que aconteceu; [t] = o relógio que o roteiro leu nela. */
internal sealed interface LookEvent {
    val t: Long

    data class Screen(override val t: Long, val geometry: ScreenGeometry) : LookEvent

    /** Canto da área dos alvos na tela física e tamanho dela, em px: dá a posição da câmera em relação aos alvos. Não entra no roteiro. */
    data class Place(override val t: Long, val leftPx: Int, val topPx: Int, val displayWidthPx: Int, val displayHeightPx: Int) : LookEvent
    data class Start(override val t: Long) : LookEvent
    data class Tick(override val t: Long) : LookEvent
    data class SpeechDone(override val t: Long, val id: Int, val audible: Boolean) : LookEvent
    data class Rotation(override val t: Long, val degrees: Int) : LookEvent
    data class TouchDown(override val t: Long) : LookEvent
    data class Touch(override val t: Long) : LookEvent
    data class Pause(override val t: Long, val reason: LookTestProtocol.PauseReason) : LookEvent
    data class Resume(override val t: Long) : LookEvent
    data class EndEarly(override val t: Long) : LookEvent

    /** Quadro entregue ao roteiro. [points] = `null` nos primeiros quadros, extraídos antes de a gravação ligar. */
    class Frame(override val t: Long, val moment: LookMoment, val features: FaceFeatures, val points: RecordedPoints?) : LookEvent

    /** Quadro que saiu da câmera e foi trocado por um mais novo antes de chegar ao roteiro: só há os pontos. */
    class Undelivered(override val t: Long, val moment: LookMoment, val points: RecordedPoints) : LookEvent
}

/** Condições da execução, em texto livre. */
internal data class LookRecordingInfo(val labVersion: String, val device: String, val mode: String, val resolution: String)

/** Por que a gravação não tem tudo; [code] vai no arquivo e [text] completa "a gravação …" na tela e no leitor. */
internal enum class Incomplete(val code: String, val text: String) {
    /** Os eventos param no meio e o resumo não pode ser refeito. */
    OVER_LIMIT("teto", "passou de 10 minutos e parou no meio"),

    /** O teste está inteiro e o resumo pode ser refeito; as contas sobre os pontos têm buracos. */
    POINTS_LOST("pontos", "perdeu pontos do rosto em pelo menos um quadro"),
}

/** Uma execução inteira. [incomplete] = `null` se tem tudo. */
internal class LookRecording(
    val info: LookRecordingInfo,
    val seed: Long,
    val initialRotation: Int,
    val meshIndices: List<Int>,
    val events: List<LookEvent>,
    val incomplete: Incomplete?,
    /** [lookSummaryLines] do resultado mostrado no aparelho. */
    val summary: List<String>,
)

/** O resumo **desta** execução em texto (na tela, as 8 direções podem vir somadas com a anterior). */
internal fun lookSummaryLines(r: LookTestResult): List<String> = buildList {
    LookSummary.invalid(r)?.let(::add)
    val look = r.look
    if (look == null) {
        add("SEM MEDIDA")
    } else {
        LookSummary.verdicts(look, r.eightWay).forEach { add("${it.title} | ${it.detail}") }
        addAll(LookSummary.modelTable(look))
        addAll(LookSummary.axisLines(look))
        addAll(LookSummary.headLines(look))
    }
    r.eightWay?.let { s ->
        LookSummary.compass(s).forEach { add(it.joinToString("  ")) }
        add(LookSummary.eightWayNote(s))
    }
    addAll(LookSummary.positionLines(r))
    addAll(LookSummary.incidents(r))
    add("duração ${r.durationMillis} ms")
}
