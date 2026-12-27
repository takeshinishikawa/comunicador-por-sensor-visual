package io.github.takeshinishikawa.comunicador.vision.landmarks

/**
 * Representação **neutra** (sem tipos do MediaPipe) do resultado do Landmarker para um quadro (TK-025/026).
 * `internal`: não sai de `:vision` (AGENTS.md §1); a única saída de pontos é a cópia de 44 deles para o Teste do olhar do
 * `:lab:f0` (`lab/LabFacePoints`). Buffers reaproveitados entre quadros (sem alocação por quadro); vive só em RAM.
 *
 * Coordenadas normalizadas 0…1 relativas a [imageWidth] × [imageHeight] do quadro de **entrada, não girado** (o
 * bitmap entregue ao MediaPipe): é nesse sistema que o MediaPipe devolve os landmarks, mesmo quando a rotação vai em
 * `ImageProcessingOptions`. Nunca trocar largura/altura pela rotação (escala anisotrópica distorceria íris e abertura).
 */
internal class LandmarkFrame(capacity: Int = FaceMesh.LANDMARK_COUNT_WITH_IRIS) {
    val xs: FloatArray = FloatArray(capacity)
    val ys: FloatArray = FloatArray(capacity)
    val zs: FloatArray = FloatArray(capacity)

    /** Landmarks válidos em [xs]/[ys]/[zs] (478 com íris; 468 sem). */
    var count: Int = 0

    var tsNanos: Long = 0L
    var facePresent: Boolean = false
    var imageWidth: Int = 0
    var imageHeight: Int = 0

    /**
     * `rotationDegrees` do quadro (CameraX: giro **horário** que põe o quadro de entrada em pé; 0, 90, 180 ou 270). A
     * matriz de pose vem no referencial da câmera do quadro não girado; o extrator compensa o roll com este valor.
     */
    var rotationDegrees: Int = 0

    /** Blendshapes usados, na ordem de [Blendshape]; válidos se [hasBlendshapes]. */
    val blendshapes: FloatArray = FloatArray(Blendshape.entries.size)
    var hasBlendshapes: Boolean = false

    /** Matriz de transformação facial 4×4 do MediaPipe, **coluna-maior** (`m[col * 4 + row]`), translação em cm. */
    val matrix: FloatArray = FloatArray(16)
    var hasMatrix: Boolean = false

    /** Há rosto com malha completa (com ou sem íris) e tamanho de quadro: sem isso, o quadro vale como sem rosto. */
    val hasUsableFace: Boolean
        get() = facePresent && count >= FaceMesh.LANDMARK_COUNT && imageWidth > 0 && imageHeight > 0

    /** Limpa para um quadro sem rosto (tamanho e rotação do quadro são de quem preenche). */
    fun setNoFace(tsNanos: Long) {
        this.tsNanos = tsNanos
        facePresent = false
        count = 0
        hasBlendshapes = false
        hasMatrix = false
    }
}

/** Blendshapes do Face Landmarker que o extrator usa (nomes exatos do MediaPipe em [mediaPipeName]). */
internal enum class Blendshape(val mediaPipeName: String) {
    EYE_BLINK_LEFT("eyeBlinkLeft"),
    EYE_BLINK_RIGHT("eyeBlinkRight"),
    EYE_LOOK_IN_LEFT("eyeLookInLeft"),
    EYE_LOOK_OUT_LEFT("eyeLookOutLeft"),
    EYE_LOOK_UP_LEFT("eyeLookUpLeft"),
    EYE_LOOK_DOWN_LEFT("eyeLookDownLeft"),
    EYE_LOOK_IN_RIGHT("eyeLookInRight"),
    EYE_LOOK_OUT_RIGHT("eyeLookOutRight"),
    EYE_LOOK_UP_RIGHT("eyeLookUpRight"),
    EYE_LOOK_DOWN_RIGHT("eyeLookDownRight"),
}

/**
 * Índices da malha do Face Landmarker (478 pontos com íris). "Direito"/"esquerdo" são **do usuário** (anatômicos):
 * o modelo rotula pela anatomia num quadro não espelhado, que é o que a câmera entrega à análise.
 */
internal object FaceMesh {
    const val LANDMARK_COUNT: Int = 468
    const val LANDMARK_COUNT_WITH_IRIS: Int = 478

    const val RIGHT_EYE_OUTER: Int = 33
    const val RIGHT_EYE_INNER: Int = 133
    const val RIGHT_EYE_UPPER: Int = 159
    const val RIGHT_EYE_LOWER: Int = 145
    const val RIGHT_IRIS_CENTER: Int = 468
    const val RIGHT_IRIS_RING_A: Int = 469
    const val RIGHT_IRIS_RING_B: Int = 470
    const val RIGHT_IRIS_RING_C: Int = 471
    const val RIGHT_IRIS_RING_D: Int = 472

    const val LEFT_EYE_OUTER: Int = 263
    const val LEFT_EYE_INNER: Int = 362
    const val LEFT_EYE_UPPER: Int = 386
    const val LEFT_EYE_LOWER: Int = 374
    const val LEFT_IRIS_CENTER: Int = 473
    const val LEFT_IRIS_RING_A: Int = 474
    const val LEFT_IRIS_RING_B: Int = 475
    const val LEFT_IRIS_RING_C: Int = 476
    const val LEFT_IRIS_RING_D: Int = 477
}
