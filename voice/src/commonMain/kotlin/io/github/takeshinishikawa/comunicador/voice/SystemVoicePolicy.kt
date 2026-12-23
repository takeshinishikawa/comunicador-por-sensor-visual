package io.github.takeshinishikawa.comunicador.voice

/**
 * Uma voz anunciada pelo motor de TTS do sistema, só com o que a escolha precisa (código puro, testável na JVM).
 * [language]/[country] como o motor informa (`pt`/`por`, `BR`/`BRA`; maiúsculas e minúsculas tanto faz).
 * [networkRequired] = `Voice.isNetworkConnectionRequired`; [notInstalled] = `KEY_FEATURE_NOT_INSTALLED` nas features.
 * [quality]/[latency] como as constantes do Android (`QUALITY_*` maior = melhor; `LATENCY_*` menor = melhor).
 * [engineAlias] = voz "apelido" que o motor resolve por conta própria (Google: `<idioma>-language` / feature
 * `legacySetLanguageVoice`): não dá para saber se ela sintetiza local ou em rede, então fica fora.
 * [networkCapable] = a voz declara recursos de síntese em rede (`networkTimeoutMs`/`networkRetriesCount`) mesmo sem
 * exigir rede: aceita, mas só se não houver outra.
 */
data class SystemVoiceInfo(
    val name: String,
    val language: String,
    val country: String,
    val networkRequired: Boolean,
    val notInstalled: Boolean,
    val quality: Int = 0,
    val latency: Int = 0,
    val engineAlias: Boolean = false,
    val networkCapable: Boolean = false,
)

/** Resultado da escolha da voz do sistema. */
sealed interface SystemVoiceChoice {
    /** Voz pt-BR (ou `pt` sem país) instalada e **sem rede**: a única que a cadeia pode usar. */
    data class Offline(val voice: SystemVoiceInfo) : SystemVoiceChoice

    /** Há português, mas só voz que precisa de rede ou ainda não baixada: não usar (a frase sairia do aparelho). */
    data object OnlyNetworkOrNotInstalled : SystemVoiceChoice

    /** Nenhuma voz em português (ou o motor não lista vozes). */
    data object NoPortuguese : SystemVoiceChoice
}

/**
 * Escolhe a voz do sistema (TK do L07b). Regra de privacidade: **nunca** voz de rede — o motor mandaria a frase do
 * usuário para um servidor. Também descarta voz não instalada (falaria com outra voz ou baixaria na hora) e
 * português de Portugal (sotaque errado para o público) e voz "apelido" do motor ([SystemVoiceInfo.engineAlias]).
 * Entre as que sobram: `pt-BR` antes de `pt` sem país, sem recurso de rede antes de com, depois maior qualidade, menor
 * latência e nome (desempate estável).
 */
object SystemVoicePolicy {
    fun choose(voices: List<SystemVoiceInfo>): SystemVoiceChoice {
        val portuguese = voices.filter { isPortuguese(it) && acceptableCountry(it) }
        if (portuguese.isEmpty()) return SystemVoiceChoice.NoPortuguese
        val usable = portuguese.filter { isUsable(it) }
        val best = usable.minWithOrNull(
            compareBy<SystemVoiceInfo> { if (isBrazil(it)) 0 else 1 }
                .thenBy { if (it.networkCapable) 1 else 0 }
                .thenByDescending { it.quality }
                .thenBy { it.latency }
                .thenBy { it.name },
        ) ?: return SystemVoiceChoice.OnlyNetworkOrNotInstalled
        return SystemVoiceChoice.Offline(best)
    }

    /**
     * A voz pode receber a frase do usuário: português do Brasil (ou sem país), instalada, sem rede e não "apelido".
     * Conferida de novo antes de cada fala (a voz pode ser desinstalada ou trocada com o app aberto).
     */
    fun isUsable(v: SystemVoiceInfo): Boolean =
        isPortuguese(v) && acceptableCountry(v) && !v.networkRequired && !v.notInstalled && !v.engineAlias

    private fun isPortuguese(v: SystemVoiceInfo): Boolean = v.language.lowercase() in setOf("pt", "por")

    private fun isBrazil(v: SystemVoiceInfo): Boolean = v.country.uppercase() in setOf("BR", "BRA")

    private fun acceptableCountry(v: SystemVoiceInfo): Boolean = v.country.isEmpty() || isBrazil(v)
}

/**
 * Ordem da cadeia "nunca mudo" (L07b, decisão do dono): com voz do sistema pt-BR **offline**, ela vem primeiro (soa
 * melhor que a embutida) e a embutida fica de reserva; sem ela, a voz do sistema **sai** da cadeia (só sobraria voz de
 * rede ou nenhuma) e a embutida fala. Texto + bipe é sempre o último.
 */
fun speechChainOrder(systemOffline: Boolean, embeddedAvailable: Boolean): List<EngineKind> = buildList {
    if (systemOffline) add(EngineKind.SYSTEM_TTS)
    if (embeddedAvailable) add(EngineKind.EMBEDDED)
    add(EngineKind.TEXT_AND_BEEP)
}

/** Monta a lista de motores na ordem de [speechChainOrder] (motor ausente em [available] é pulado). */
fun orderEngines(order: List<EngineKind>, available: List<SpeechEngine>): List<SpeechEngine> =
    order.mapNotNull { kind -> available.firstOrNull { it.kind == kind } }
