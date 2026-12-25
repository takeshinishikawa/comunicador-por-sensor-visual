package io.github.takeshinishikawa.comunicador.core.model

/** Direções que o olhar usa no modo direção (RF-10). Como cada modo volta um nível é regra do navegador (`:interaction`). */
enum class DirectionMode { TWO_VERTICAL, TWO_HORIZONTAL, THREE, FOUR }

/** Quem comanda. Em [TOUCH_ONLY] o olhar não seleciona nada; o toque vale nos dois modos. */
enum class AccessMode { GAZE, TOUCH_ONLY }

/** De onde veio uma seleção. O toque tem prioridade e vale na hora. */
enum class SelectionSource { GAZE, TOUCH }

/** Direção que diz "Sim" no Painel rápido; a direção oposta diz "Não" (RF-11). */
enum class YesNoMapping { UP_YES, DOWN_YES, LEFT_YES, RIGHT_YES }
