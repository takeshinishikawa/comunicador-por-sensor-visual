package io.github.takeshinishikawa.comunicador.core.model

/**
 * Características escalares de **um quadro** da câmera frontal (arquitetura §3). Única coisa do rosto que sai de
 * `:vision` para o app; vive só em RAM. Exceção única, só no `:lab:f0`: a gravação do Teste do olhar (AGENTS.md §1).
 *
 * Regras (AGENTS.md §1, ADR-008):
 * - **Nunca serializável** (sem `@Serializable`, sem `java.io.Serializable`) e, fora daquela exceção, nunca gravada em
 *   disco, log ou rede. Séries `.ffs` de teste só existem em `:core:testing`, a partir do gerador sintético.
 * - Só escalares (sem landmarks, sem tipos de MediaPipe) para não alocar nem vazar geometria do rosto.
 *
 * Convenções (o extrator, TK-026, converte para elas):
 * - Íris: centro da íris relativo ao ponto médio entre os cantos do olho, dividido pela largura do olho.
 *   `x > 0` = olhar para a direita **do usuário**; `y > 0` = olhar para cima. Faixa típica −0,5…0,5.
 * - Abertura: altura/largura do olho (≥ 0; olho fechado ≈ 0).
 * - `eyeLook*`/`eyeBlink*`: blendshapes do Face Landmarker (0…1); `Float.NaN` quando [hasBlendshapes] é `false`.
 * - Pose da cabeça em graus (yaw > 0 = virada para a direita do usuário; pitch > 0 = para cima; roll > 0 = horário);
 *   [headZ] em cm ao longo do eixo da câmera.
 * - Posição do rosto na imagem ([faceX], [faceY]): ponto médio entre os dois olhos em relação ao centro do quadro em pé,
 *   em **frações do lado menor do quadro** nos dois eixos (±0,5 = borda desse lado). `x > 0` = para a direita do usuário;
 *   `y > 0` = para cima.
 * - Sem rosto ([facePresent] = `false`): todos os campos numéricos são `Float.NaN` (ver [noFace]).
 *
 * A igualdade de data class compara `Float` por `compare`, então `NaN == NaN` (necessário para ida e volta do `.ffs`).
 */
data class FaceFeatures(
    /** Carimbo monotônico do quadro, em ns (mesma base de [io.github.takeshinishikawa.comunicador.core.port.Clock]). */
    val tsNanos: Long,
    val facePresent: Boolean,
    val irisLeftX: Float,
    val irisLeftY: Float,
    val irisRightX: Float,
    val irisRightY: Float,
    val openLeft: Float,
    val openRight: Float,
    val hasBlendshapes: Boolean,
    val eyeLookInLeft: Float,
    val eyeLookOutLeft: Float,
    val eyeLookUpLeft: Float,
    val eyeLookDownLeft: Float,
    val eyeLookInRight: Float,
    val eyeLookOutRight: Float,
    val eyeLookUpRight: Float,
    val eyeLookDownRight: Float,
    val eyeBlinkLeft: Float,
    val eyeBlinkRight: Float,
    val headYaw: Float,
    val headPitch: Float,
    val headRoll: Float,
    val headZ: Float,
    val faceX: Float,
    val faceY: Float,
    /** Diâmetro aparente da íris em pixels do quadro analisado (proxy de distância e de resolução útil). */
    val irisDiameterPx: Float,
    /** Luminância média da região do rosto, 0…1. */
    val faceLuma: Float,
    val qualityFlags: QualityFlags,
) {
    companion object {
        private const val NAN: Float = Float.NaN

        /** Quadro sem rosto: numéricos em `NaN`, sem blendshapes. */
        fun noFace(tsNanos: Long, qualityFlags: QualityFlags = QualityFlags.NONE): FaceFeatures = FaceFeatures(
            tsNanos = tsNanos, facePresent = false,
            irisLeftX = NAN, irisLeftY = NAN, irisRightX = NAN, irisRightY = NAN,
            openLeft = NAN, openRight = NAN,
            hasBlendshapes = false,
            eyeLookInLeft = NAN, eyeLookOutLeft = NAN, eyeLookUpLeft = NAN, eyeLookDownLeft = NAN,
            eyeLookInRight = NAN, eyeLookOutRight = NAN, eyeLookUpRight = NAN, eyeLookDownRight = NAN,
            eyeBlinkLeft = NAN, eyeBlinkRight = NAN,
            headYaw = NAN, headPitch = NAN, headRoll = NAN, headZ = NAN, faceX = NAN, faceY = NAN,
            irisDiameterPx = NAN, faceLuma = NAN,
            qualityFlags = qualityFlags,
        )
    }
}
