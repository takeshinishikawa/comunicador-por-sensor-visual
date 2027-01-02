package io.github.takeshinishikawa.comunicador.wiring

import io.github.takeshinishikawa.comunicador.core.model.DirectionMode
import io.github.takeshinishikawa.comunicador.core.model.GazeUnavailableReason
import io.github.takeshinishikawa.comunicador.gaze.PhonePlacement
import kotlin.math.abs
import kotlin.math.roundToInt

/** A calibração em uso. [WEAK_DOWN] = serve, com o olhar para baixo fraco: outro lado fraco o app não aceita. */
enum class CalibrationHealth { GOOD, WEAK_DOWN, MISSING }

/**
 * Como o app está, para quem cuida mandar a quem o ajuda; [lines] é o que se vê e o que se copia. `null` = não se sabe.
 *
 * **Só número, `Boolean` e `enum`**, para nada que a pessoa disse ou escreveu caber aqui; do rosto, só distância e ângulo. Um teste lista os
 * campos: campo novo é decisão de privacidade. As contas são desta abertura, só em RAM.
 */
data class Diagnosis(
    val openMillis: Long = 0,
    val afterFailure: Boolean = false,
    val dwellMillis: Long = 0,
    val directions: DirectionMode = DirectionMode.THREE,
    val gazeCalls: Int = 0,
    val touchCalls: Int = 0,
    val resumedCalls: Int = 0,
    val unansweredCalls: Int = 0,
    val voice: VoiceState = VoiceState.CHECKING,
    val unheardPhrases: Int = 0,
    /** `null` = a câmera ainda abre. */
    val gazeWorks: Boolean? = null,
    val gazeOffReason: GazeUnavailableReason? = null,
    val calibration: CalibrationHealth? = null,
    val fps: Float? = null,
    /** Quanto demora ler o rosto: metade dos quadros, e 95% deles, levam até isto. */
    val faceReadMillisHalf: Float? = null,
    val faceReadMillis95: Float? = null,
    val seesFace: Boolean? = null,
    val distanceCm: Float? = null,
    /** Em graus: > 0 = rosto para cima. */
    val pitch: Float? = null,
    /** Em graus: > 0 = rosto para a direita da pessoa. */
    val yaw: Float? = null,
    val lux: Float? = null,
    val batteryPercent: Int? = null,
    val plugged: Boolean? = null,
    /** O estado do Android, de 0 a 6. */
    val heat: Int? = null,
    val cameraStops: Int = 0,
    val faceReadStops: Int = 0,
    val otherFailures: Int = 0,
)

/** Os únicos textos do relatório que não nascem de um [Diagnosis]. */
class AboutPhone(val version: String, val model: String, val android: String)

fun Diagnosis.lines(about: AboutPhone): List<String> = listOf(
    "Comunicador ${about.version}",
    "Celular: ${about.model}, Android ${about.android}",
    "Aberto há ${time(openMillis)}. Abriu depois de uma falha: ${yesOrNo(afterFailure)}",
    "Tempo para escolher: ${decimal(dwellMillis / 1_000f, 10)} s. Direções: ${directions.label}",
    "Campainha: $gazeCalls pelo olhar, $touchCalls por toque" + if (resumedCalls > 0) ", $resumedCalls retomada depois de uma falha" else "",
    "Campainha que parou sem ninguém silenciar: $unansweredCalls",
    "Voz em português: ${voice.label}. Frases que não saíram em voz: $unheardPhrases",
    "Olhar: ${gazeLabel()}",
    "Calibração: ${calibration?.label ?: UNKNOWN}",
    "Quadros por segundo agora: ${decimal(fps, 10)}",
    "Leitura do rosto: metade em até ${whole(faceReadMillisHalf)} ms, 95% em até ${whole(faceReadMillis95)} ms",
    "Posição agora: ${positionLabel()}",
    "Luz no celular: ${whole(lux)} lux" + if (lux != null && lux < PhonePlacement.DARK_LUX) " (escuro)" else "",
    "Bateria: ${batteryPercent?.let { "$it%" } ?: UNKNOWN}. Na tomada: ${plugged?.let(::yesOrNo) ?: UNKNOWN}",
    "Calor do celular: ${heat?.let(HEAT::getOrNull) ?: UNKNOWN}",
    "Falhas desde que abriu: câmera $cameraStops, leitura do rosto $faceReadStops, outras peças $otherFailures",
)

private const val UNKNOWN = "–"

/** Na ordem dos estados do Android, de `THERMAL_STATUS_NONE` a `THERMAL_STATUS_SHUTDOWN`. */
private val HEAT = listOf("normal", "um pouco quente", "quente", "muito quente", "quente demais", "quente demais, pode desligar", "desligando pelo calor")

private val DirectionMode.label
    get() = when (this) {
        DirectionMode.TWO_VERTICAL -> "só cima e baixo"
        DirectionMode.TWO_HORIZONTAL -> "só os lados"
        DirectionMode.THREE -> "três lados"
        DirectionMode.FOUR -> "quatro lados"
    }

private val VoiceState.label
    get() = when (this) {
        VoiceState.CHECKING -> "conferindo"
        VoiceState.READY -> "pronta"
        VoiceState.TO_DOWNLOAD -> "falta baixar"
        VoiceState.TO_INSTALL -> "falta instalar"
        VoiceState.NOT_ANSWERING -> "não respondeu"
    }

private val CalibrationHealth.label
    get() = when (this) {
        CalibrationHealth.GOOD -> "boa"
        CalibrationHealth.WEAK_DOWN -> "serve, mas olhar para baixo está fraco"
        CalibrationHealth.MISSING -> "falta calibrar"
    }

private fun Diagnosis.gazeLabel() = when (gazeOffReason) {
    null -> if (gazeWorks == true) "funcionando" else "ligando a câmera"
    GazeUnavailableReason.SAFE_MODE -> "desligado, o app falhou várias vezes"
    GazeUnavailableReason.NO_PERMISSION -> "sem permissão para a câmera"
    GazeUnavailableReason.CAMERA_ERROR -> "a câmera deu erro"
    GazeUnavailableReason.NO_FRAMES -> "a câmera parou"
    GazeUnavailableReason.NO_FACE -> "não vê o rosto"
    GazeUnavailableReason.NOT_CALIBRATED -> "falta calibrar"
    GazeUnavailableReason.OUT_OF_PLACE -> "parado, o celular saiu do lugar"
    GazeUnavailableReason.CENTER_CHECK -> "conferindo o meio da tela"
    GazeUnavailableReason.TOUCH_ONLY -> "desligado, só toque"
}

private fun Diagnosis.positionLabel(): String {
    if (seesFace != true) return if (seesFace == false) "não vê o rosto" else UNKNOWN
    return "rosto a ${whole(distanceCm)} cm (estimativa), ${degrees(pitch, "para cima", "para baixo")}, ${degrees(yaw, "para a direita", "para a esquerda")}"
}

private fun degrees(value: Float?, more: String, less: String) = "${whole(value?.let(::abs))}° ${if ((value ?: 0f) >= 0f) more else less}"

private fun whole(value: Float?) = value?.roundToInt()?.toString() ?: UNKNOWN

private fun yesOrNo(value: Boolean) = if (value) "sim" else "não"

private fun time(millis: Long): String {
    val minutes = millis / 60_000
    return when {
        minutes < 1 -> "menos de 1 min"
        minutes < 60 -> "$minutes min"
        else -> "${minutes / 60} h ${minutes % 60} min"
    }
}
