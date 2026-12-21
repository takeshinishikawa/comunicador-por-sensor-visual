package io.github.takeshinishikawa.comunicador.vision

/** Identificação do módulo `:vision` (andaime TK-014; substituída pela implementação real nos próximos lotes). */
internal object VisionModule {
    const val NAME: String = "vision"
}

/** Nome da plataforma do adaptador nativo (cada alvo fornece o seu `actual`). */
internal expect val visionPlatformName: String
