package io.github.takeshinishikawa.comunicador.data

import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.model.CalibrationKey
import io.github.takeshinishikawa.comunicador.core.model.StoredCalibration

// Formatos de texto gravados: a versão vem primeiro e `#` marca o fim (sem ele, o texto foi cortado). Mudou o
// sentido de um campo? Versão nova. Campo novo cabe na mesma versão.

/** `1;dwellMillis=1000;directionMode=THREE;…#` */
internal object SettingsCodec {
    private const val VERSION = "1"

    fun encode(s: AppSettings): String = listOf(
        VERSION,
        "dwellMillis=${s.dwellMillis}",
        "directionMode=${s.directionMode.name}",
        "accessMode=${s.accessMode.name}",
        "yesNo=${s.yesNo.name}",
        "speechRate=${s.speechRate}",
        "bellHoldMillis=${s.bellHoldMillis}",
        "bellCapMinutes=${s.bellCapMinutes}",
    ).joinToString(";", postfix = END)

    /** `null` se o texto não é desta versão ou está cortado. Um campo ausente ou inválido volta sozinho ao padrão. */
    fun decode(text: String): AppSettings? {
        val parts = text.completeOrNull()?.split(';') ?: return null
        if (parts.first() != VERSION) return null
        val fields = parts.drop(1).associate { it.substringBefore('=') to it.substringAfter('=', "") }
        val default = AppSettings()
        return AppSettings(
            dwellMillis = fields["dwellMillis"]?.toLongOrNull()?.takeIf { it in AppSettings.DWELL_MILLIS } ?: default.dwellMillis,
            directionMode = fields.enumOr("directionMode", default.directionMode),
            accessMode = fields.enumOr("accessMode", default.accessMode),
            yesNo = fields.enumOr("yesNo", default.yesNo),
            speechRate = fields["speechRate"]?.toFloatOrNull()?.takeIf { it in AppSettings.SPEECH_RATE } ?: default.speechRate,
            bellHoldMillis = fields["bellHoldMillis"]?.toLongOrNull()?.takeIf { it in AppSettings.BELL_HOLD_MILLIS }
                ?: default.bellHoldMillis,
            bellCapMinutes = fields["bellCapMinutes"]?.toIntOrNull()?.takeIf { it in AppSettings.BELL_CAP_MINUTES }
                ?: default.bellCapMinutes,
        )
    }

    private inline fun <reified E : Enum<E>> Map<String, String>.enumOr(field: String, default: E): E =
        enumValues<E>().firstOrNull { it.name == this[field] } ?: default
}

/** `1;schema;quantos;v1,v2,…#` */
internal object CalibrationCodec {
    /** Começo de toda chave de calibração: apagar por ele apaga todas. */
    const val PREFIX = "calibration/"
    private const val VERSION = "1"

    fun key(key: CalibrationKey): String = "$PREFIX${key.rotationDegrees}/${key.frameWidth}x${key.frameHeight}"

    fun encode(c: StoredCalibration): String =
        "$VERSION;${c.schema};${c.values.size};${c.values.joinToString(",")}$END"

    /** Tudo ou nada: um número ilegível invalida a calibração inteira, porque o olhar sairia torto sem ninguém saber. */
    fun decode(text: String): StoredCalibration? {
        val parts = text.completeOrNull()?.split(';') ?: return null
        if (parts.size != 4 || parts[0] != VERSION) return null
        val schema = parts[1].toIntOrNull() ?: return null
        val values = parts[3].split(',').map { it.toFloatOrNull() ?: return null }
        if (parts[2].toIntOrNull() != values.size) return null
        return try {
            StoredCalibration(schema, values)
        } catch (e: IllegalArgumentException) {
            null
        }
    }
}

private const val END = "#"

private fun String.completeOrNull(): String? = if (endsWith(END)) removeSuffix(END) else null
