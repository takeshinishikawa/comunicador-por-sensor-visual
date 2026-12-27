package io.github.takeshinishikawa.comunicador.gaze

/**
 * Oval de um rosto na tela **espelhada**: centro a partir do meio da área ([right], [down]) e tamanho, tudo em frações do lado
 * menor dela. Rosto perto = oval maior.
 */
data class FaceOval(val right: Float, val down: Float, val width: Float, val height: Float) {
    companion object {
        // Rosto adulto, cm: só dá o tamanho do desenho.
        private const val FACE_WIDTH_CM = 15f
        private const val FACE_HEIGHT_CM = 21f

        /**
         * Como num espelho, o rosto à direita de quem olha fica à direita da tela. Por isso o molde de "celular para a direita" aparece à
         * **esquerda**, e levar o celular para a direita leva o contorno até ele: é essa parte da tela que vai para a frente do rosto.
         */
        fun of(faceX: Float, faceY: Float, distanceCm: Float): FaceOval {
            val scale = 1f / (distanceCm * PoseCompensation.TAN_PER_FACE_UNIT)
            return FaceOval(faceX, -faceY, FACE_WIDTH_CM * scale, FACE_HEIGHT_CM * scale)
        }

        fun mold(target: GuideTarget): FaceOval = of(target.faceX, target.faceY, target.distanceCm)

        /** `null` sem rosto. */
        fun outline(guide: PhoneGuide): FaceOval? =
            if (guide.seesFace) of(guide.outlineX, guide.outlineY, guide.outlineDistanceCm) else null
    }
}
