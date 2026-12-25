package io.github.takeshinishikawa.comunicador.core.model

/**
 * Ajustes do app. Fora da faixa não constrói: quem lê do disco ou de um controle limita antes às faixas do companion.
 *
 * @property dwellMillis tempo olhando para selecionar.
 * @property speechRate velocidade da fala; 1 = normal da voz.
 * @property bellHoldMillis quanto o olhar para cima continua, depois do Painel rápido, até a campainha tocar.
 * @property bellCapMinutes por quanto tempo a campainha repete se ninguém a silenciar.
 */
data class AppSettings(
    val dwellMillis: Long = 1_000L,
    val directionMode: DirectionMode = DirectionMode.THREE,
    val accessMode: AccessMode = AccessMode.GAZE,
    val yesNo: YesNoMapping = YesNoMapping.UP_YES,
    val speechRate: Float = 1f,
    val bellHoldMillis: Long = 1_000L,
    val bellCapMinutes: Int = 10,
) {
    init {
        require(dwellMillis in DWELL_MILLIS) { "dwellMillis fora de $DWELL_MILLIS" }
        require(speechRate in SPEECH_RATE) { "speechRate fora de $SPEECH_RATE" }
        require(bellHoldMillis in BELL_HOLD_MILLIS) { "bellHoldMillis fora de $BELL_HOLD_MILLIS" }
        require(bellCapMinutes in BELL_CAP_MINUTES) { "bellCapMinutes fora de $BELL_CAP_MINUTES" }
    }

    companion object {
        val DWELL_MILLIS: LongRange = 400L..4_000L
        val SPEECH_RATE: ClosedFloatingPointRange<Float> = 0.5f..2.5f
        val BELL_HOLD_MILLIS: LongRange = 1_000L..4_000L
        val BELL_CAP_MINUTES: IntRange = 1..30
    }
}
