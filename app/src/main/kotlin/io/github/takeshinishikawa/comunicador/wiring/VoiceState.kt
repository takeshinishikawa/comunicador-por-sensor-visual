package io.github.takeshinishikawa.comunicador.wiring

/**
 * A voz em português do celular. Só diz que falta com resposta de motor: o que só demora é [CHECKING] e, depois de duas tentativas
 * seguidas sem resposta, [NOT_ANSWERING].
 */
enum class VoiceState {
    CHECKING, READY,

    /** O motor do Google está instalado, sem a voz. */
    TO_DOWNLOAD,

    /** Nenhum motor instalado tem a voz, e o do Google não está entre eles. */
    TO_INSTALL,
    NOT_ANSWERING;

    /** A pessoa escolhe uma frase e só sai o bipe. */
    val isMute: Boolean get() = this != CHECKING && this != READY
}

/**
 * O que um motor de voz respondeu.
 * @property serves tem voz em português sem rede; `null` = não chegou a dizer (não iniciou, ou não listou as vozes).
 * @property default pacote do motor padrão do celular.
 * @property installed pacotes dos motores instalados, o padrão também.
 */
class VoiceAnswer(val serves: Boolean?, val default: String?, val installed: List<String>)

/** O motor do Google: o único que sabidamente tem a voz em português para baixar, e de graça na loja. */
const val GOOGLE_VOICE: String = "com.google.android.tts"

/** Os motores a tentar quando o padrão não serve, na ordem. */
internal fun VoiceAnswer.others(): List<String> = installed.filter { it != default }.sortedBy { it != GOOGLE_VOICE }

/**
 * O que falta, se nenhum motor serviu; `null` = ainda não dá para dizer.
 * @param answered os que responderam que não têm a voz. Com o do Google calado, ela pode estar lá.
 */
internal fun missingVoice(installed: List<String>, answered: Set<String?>): VoiceState? = when {
    GOOGLE_VOICE in installed -> VoiceState.TO_DOWNLOAD.takeIf { GOOGLE_VOICE in answered }
    installed.isEmpty() || answered.isNotEmpty() -> VoiceState.TO_INSTALL
    else -> null
}
