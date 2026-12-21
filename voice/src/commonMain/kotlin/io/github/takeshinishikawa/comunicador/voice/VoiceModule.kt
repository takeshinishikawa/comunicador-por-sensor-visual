package io.github.takeshinishikawa.comunicador.voice

/** Identificação do módulo `:voice` (andaime TK-014; substituída pela implementação real nos próximos lotes). */
internal object VoiceModule {
    const val NAME: String = "voice"
}

/** Nome da plataforma do adaptador nativo (cada alvo fornece o seu `actual`). */
internal expect val voicePlatformName: String
