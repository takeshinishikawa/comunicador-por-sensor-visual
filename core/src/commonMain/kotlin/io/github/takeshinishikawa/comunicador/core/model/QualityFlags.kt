package io.github.takeshinishikawa.comunicador.core.model

import kotlin.jvm.JvmInline

/**
 * Conjunto de sinalizadores de qualidade de um quadro (máscara de bits; sem alocação, vira `int` na JVM).
 * Bits são estáveis: nunca reaproveitar um bit removido.
 */
@JvmInline
value class QualityFlags(val bits: Int) {
    /** `true` se todos os bits de [flag] estão presentes. */
    operator fun contains(flag: QualityFlags): Boolean = flag.bits != 0 && (bits and flag.bits) == flag.bits

    operator fun plus(other: QualityFlags): QualityFlags = QualityFlags(bits or other.bits)

    operator fun minus(other: QualityFlags): QualityFlags = QualityFlags(bits and other.bits.inv())

    val isEmpty: Boolean get() = bits == 0

    companion object {
        val NONE: QualityFlags = QualityFlags(0)

        /** Pouca luz no rosto. */
        val LOW_LIGHT: QualityFlags = QualityFlags(1 shl 0)

        /** Pose da cabeça fora do envelope da calibração (RF-08). */
        val HEAD_POSE_OUT_OF_RANGE: QualityFlags = QualityFlags(1 shl 1)

        /** Olho parcialmente encoberto (óculos, mão, cabelo). */
        val EYE_OCCLUDED: QualityFlags = QualityFlags(1 shl 2)

        /** Íris pequena ou instável demais para estimar direção. */
        val IRIS_UNRELIABLE: QualityFlags = QualityFlags(1 shl 3)

        /** Blendshapes desligados neste quadro (degrau da escada de desempenho). */
        val BLENDSHAPES_OFF: QualityFlags = QualityFlags(1 shl 4)
    }
}
