package io.github.takeshinishikawa.comunicador.lab.f0

import android.content.Context
import android.content.Intent
import io.github.takeshinishikawa.comunicador.core.port.Clock
import io.github.takeshinishikawa.comunicador.voice.EmbeddedVoice
import io.github.takeshinishikawa.comunicador.voice.EmbeddedVoices
import io.github.takeshinishikawa.comunicador.voice.OnnxPiperEngine
import io.github.takeshinishikawa.comunicador.voice.SpeechOrchestrator
import io.github.takeshinishikawa.comunicador.voice.SystemTtsEngine
import io.github.takeshinishikawa.comunicador.voice.SystemVoiceChoice
import io.github.takeshinishikawa.comunicador.voice.SystemVoiceStatus
import io.github.takeshinishikawa.comunicador.voice.TextBeepEngine
import io.github.takeshinishikawa.comunicador.voice.orderEngines
import io.github.takeshinishikawa.comunicador.voice.speechChainOrder

/**
 * Cadeia de voz do lab na ordem do L07b: voz do sistema pt-BR **offline** (se houver) → voz embutida → texto + bipe.
 * Sem voz offline, a voz do sistema fica fora (só restaria voz de rede: a frase sairia do aparelho).
 */
internal fun labSpeechChain(
    system: SystemTtsEngine?,
    systemOffline: Boolean,
    embedded: OnnxPiperEngine?,
    beep: TextBeepEngine,
    clock: Clock,
): SpeechOrchestrator {
    val order = speechChainOrder(systemOffline = systemOffline && system != null, embeddedAvailable = embedded != null)
    return SpeechOrchestrator(orderEngines(order, listOfNotNull(system, embedded, beep)), clock)
}

/** Uma linha sobre a voz do sistema para a tela: motor, voz escolhida, offline ou por que ficou fora. */
internal fun describeSystemVoice(status: SystemVoiceStatus?): String {
    if (status == null) return "Voz do sistema: o motor não respondeu."
    val engine = status.enginePackage?.let { engineLabel(it) } ?: "nenhum motor"
    return when (val c = status.choice) {
        is SystemVoiceChoice.Offline -> if (status.applied) {
            "Voz do sistema: $engine · ${c.voice.name} (${c.voice.language}-${c.voice.country}) · OFFLINE · " +
                "qualidade ${c.voice.quality} · latência ${c.voice.latency}"
        } else {
            "Voz do sistema: $engine · ${c.voice.name} offline, mas o motor recusou a troca de voz — fora da cadeia."
        }
        SystemVoiceChoice.OnlyNetworkOrNotInstalled ->
            "Voz do sistema: $engine só tem português por internet ou não baixado — fora da cadeia (privacidade). $SETUP_HINT"
        SystemVoiceChoice.NoPortuguese -> "Voz do sistema: $engine sem voz em português — fora da cadeia. $SETUP_HINT"
    }
}

/** Como deixar a voz do sistema boa (o que o dono fez no A56). */
internal const val SETUP_HINT = "Para usar a voz do Google: instale \"Serviços de fala do Google\", escolha-o como " +
    "mecanismo preferido em Configurações > Saída de texto para voz e baixe a voz Português (Brasil) para uso offline."

private fun engineLabel(pkg: String): String = when (pkg) {
    "com.google.android.tts" -> "Google ($pkg)"
    "com.samsung.SMT" -> "Samsung ($pkg)"
    else -> pkg
}

/** Abre as configurações de "Saída de texto para voz" do sistema (sem permissão). */
internal fun openTtsSettings(context: Context) {
    runCatching {
        context.startActivity(Intent(TTS_SETTINGS_ACTION).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

internal const val TTS_SETTINGS_ACTION = "com.android.settings.TTS_SETTINGS"

/**
 * Voz embutida escolhida no seletor da tela "Lab F0 · Voz" (só o id fica em `SharedPreferences` `lab_voice`); o teste
 * guiado usa a mesma.
 */
internal object LabEmbeddedVoices {
    private const val PREFS = "lab_voice"
    private const val KEY = "embedded_voice"

    fun selected(context: Context): EmbeddedVoice =
        EmbeddedVoices.byId(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null))

    fun select(context: Context, voice: EmbeddedVoice) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, voice.id).apply()
    }
}
