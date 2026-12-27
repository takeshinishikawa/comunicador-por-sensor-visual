package io.github.takeshinishikawa.comunicador.vision.lab

import io.github.takeshinishikawa.comunicador.vision.landmarks.FaceMesh
import io.github.takeshinishikawa.comunicador.vision.landmarks.LandmarkFrame

/**
 * Marca a única saída de pontos do rosto de `:vision`: exceção de privacidade só para o Teste do olhar do `:lab:f0`
 * (AGENTS.md §1). `scripts/check-face-points` reprova qualquer uso fora de `vision/` e `lab/f0/`.
 */
@RequiresOptIn(
    level = RequiresOptIn.Level.ERROR,
    message = "Pontos do rosto: só o Teste do olhar do :lab:f0 pode usar (AGENTS.md §1).",
)
annotation class LabFacePointsApi

/**
 * Cópia de 44 pontos (olhos, íris, narinas) e da posição da cabeça de um quadro, para a gravação do Teste do olhar.
 * Não é o [LandmarkFrame] nem aponta para ele: pode ser guardada depois que o quadro é reaproveitado.
 *
 * [facePresent] é igual ao do `FaceFeatures` do mesmo [tsNanos]. Malha sem íris (468 pontos): os 34 pontos de olhos e
 * narinas valem e os 10 da íris vêm `NaN`; com menos que isso não há rosto.
 *
 * Sem `data class` nem `toString` de propósito: os valores não vão parar num log por descuido.
 */
@LabFacePointsApi
class LabFacePoints(
    val tsNanos: Long,
    val facePresent: Boolean,
    /** Tamanho do quadro de entrada, não girado, em pixels. */
    val imageWidth: Int,
    val imageHeight: Int,
    /** Giro horário que põe o quadro de entrada em pé: 0, 90, 180 ou 270. */
    val rotationDegrees: Int,
    /**
     * x0, y0, x1, y1… na ordem de [MESH_INDICES], em frações de [imageWidth] e [imageHeight] (quadro não girado, não
     * espelhado). Vazio sem rosto.
     */
    val points: FloatArray,
    /** Matriz de transformação facial 4×4, coluna-maior (`m[col * 4 + row]`), translação em cm. Vazio se não há. */
    val matrix: FloatArray,
) {
    companion object {
        /** Índices na malha de 478 pontos do Face Landmarker. "Direito" e "esquerdo" são do usuário. */
        val MESH_INDICES: List<Int> = listOf(
            // Contorno do olho direito, com os 2 cantos (33 e 133).
            33, 246, 161, 160, 159, 158, 157, 173, 133, 155, 154, 153, 145, 144, 163, 7,
            // Contorno do olho esquerdo, com os 2 cantos (263 e 362).
            263, 466, 388, 387, 386, 385, 384, 398, 362, 382, 381, 380, 374, 373, 390, 249,
            // Íris direita e esquerda: centro e 4 da borda.
            468, 469, 470, 471, 472, 473, 474, 475, 476, 477,
            // Narinas: com os 4 cantos dos olhos, os 6 pontos da pose do BullsEye.
            98, 327,
        )
    }
}

/** Copia do quadro só o que [LabFacePoints] leva. Chame antes de liberar o quadro. */
@LabFacePointsApi
internal fun LandmarkFrame.copyLabFacePoints(): LabFacePoints {
    val face = hasUsableFace
    val indices = LabFacePoints.MESH_INDICES
    return LabFacePoints(
        tsNanos = tsNanos,
        facePresent = face,
        imageWidth = imageWidth,
        imageHeight = imageHeight,
        rotationDegrees = rotationDegrees,
        points = if (!face) {
            FloatArray(0)
        } else {
            FloatArray(indices.size * 2) { k ->
                val i = indices[k / 2]
                when {
                    // Sem íris no quadro, o buffer reaproveitado ainda tem a íris de um quadro anterior.
                    i >= FaceMesh.LANDMARK_COUNT && count < FaceMesh.LANDMARK_COUNT_WITH_IRIS -> Float.NaN
                    k % 2 == 0 -> xs[i]
                    else -> ys[i]
                }
            }
        },
        matrix = if (face && hasMatrix) matrix.copyOf() else FloatArray(0),
    )
}

/**
 * Fim do quadro no pipeline: copia os pontos (só com [listener]), libera o quadro, avisa o [listener] e só então
 * entrega o `FaceFeatures` ([emit]). O quadro já está livre quando o [listener] roda, e uma falha dele é engolida: não
 * segura o quadro nem impede a entrega. `inline` para não alocar por quadro no app, onde o [listener] é nulo.
 */
@LabFacePointsApi
internal inline fun finishFrame(
    frame: LandmarkFrame,
    noinline listener: ((LabFacePoints) -> Unit)?,
    release: () -> Unit,
    emit: () -> Unit,
) {
    val points = if (listener != null) frame.copyLabFacePoints() else null
    release()
    if (listener != null && points != null) {
        try {
            listener(points)
        } catch (_: Throwable) { // também Error: a gravação cresce em RAM e a falha mais provável é falta de memória
        }
    }
    emit()
}
