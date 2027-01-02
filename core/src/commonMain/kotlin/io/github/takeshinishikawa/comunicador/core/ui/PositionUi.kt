package io.github.takeshinishikawa.comunicador.core.ui

import io.github.takeshinishikawa.comunicador.core.model.Direction

/**
 * Como pôr o celular em relação ao rosto. Dois usos:
 * - o celular ou o rosto saiu do lugar da calibração e o olhar está travado: o que mostrar por cima do quadro de direções, sem mexer nele;
 * - ainda não há calibração, ou ela acabou de falhar: a orientação ao vivo, só com [message], [mold], [outline] e [arrow].
 *
 * @property look para onde a pessoa olha agora, no mesmo ponto da calibração: [Direction.CENTER] ou [Direction.UP]; `null` = nenhum ponto, só o guia.
 * @property mold onde o rosto tem de aparecer. @property outline onde ele está; `null` sem rosto.
 * @property arrow para onde levar o **celular**, de quem olha para a tela.
 * @property offersCalibration os acertos não deram: vale oferecer calibrar de novo, por toque.
 */
data class PositionUi(
    val message: String,
    val look: Direction? = null,
    val mold: FaceMark? = null,
    val outline: FaceMark? = null,
    val arrow: Direction? = null,
    val offersCalibration: Boolean = false,
) {
    init {
        require(look == null || look == Direction.CENTER || look == Direction.UP) { "ponto inesperado: $look" }
        arrow?.let(::requireSide)
    }
}

/** Oval de um rosto na tela espelhada: centro a partir do meio da área ([right], [down]) e tamanho, em frações do lado menor dela. */
data class FaceMark(val right: Float, val down: Float, val width: Float, val height: Float)
