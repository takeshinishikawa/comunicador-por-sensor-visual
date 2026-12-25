package com.google.android.datatransport

// Substitutos vazios da biblioteca de telemetria do Google (com.google.android.datatransport), excluída em
// vision/build.gradle.kts (AGENTS.md §1: sem telemetria). O MediaPipe não oferece como desligá-la: criar o Face Landmarker
// passa por com.google.mediapipe.tasks.core.logging.RemoteLoggingClient, que chama estas classes. Sem elas, o rastreio cai
// no aparelho com NoClassDefFoundError. Aqui nada é guardado, agendado nem enviado: o evento é descartado na hora.
//
// Escritas para este projeto (nenhum código copiado). Nome, pacote e assinatura de cada membro seguem exatamente o que o
// bytecode de RemoteLoggingClient chama (tasks-core 0.10.35), e só isso. Ao subir a versão do MediaPipe, confira esse
// bytecode de novo: TelemetryStubsTest só cobre a criação, logEvent e outra classe que passe a usar telemetria.

internal interface Transport {
    fun send(event: Event)
}

internal interface TransportFactory {
    fun getTransport(name: String, payloadType: Class<*>, encoding: Encoding, transformer: Transformer): Transport
}

/** O MediaPipe entrega aqui a função que serializaria o evento. Nunca é chamada. */
internal fun interface Transformer {
    fun apply(payload: Any?): Any?
}

internal object Encoding {
    @JvmStatic
    fun of(@Suppress("UNUSED_PARAMETER") name: String): Encoding = this
}

/** Não guarda o conteúdo: [ofData] o descarta. */
internal object Event {
    @JvmStatic
    fun ofData(@Suppress("UNUSED_PARAMETER") payload: Any?): Event = this
}
