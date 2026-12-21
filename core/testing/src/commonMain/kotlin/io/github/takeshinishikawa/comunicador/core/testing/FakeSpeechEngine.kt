package io.github.takeshinishikawa.comunicador.core.testing

import io.github.takeshinishikawa.comunicador.core.model.EventCode
import io.github.takeshinishikawa.comunicador.core.port.SpeechResult
import io.github.takeshinishikawa.comunicador.core.port.SpeechSynthesizer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * [SpeechSynthesizer] falso com latência e falha programáveis. A espera usa `delay` (tempo virtual com `runTest`).
 * Segue o contrato da porta: novo `speak` interrompe o atual; [stop] devolve `Stopped`; falha não lança.
 * Não é seguro entre threads.
 */
class FakeSpeechEngine(
    /** Tempo até o primeiro áudio, em ms (informado em `Completed`). */
    var firstAudioMillis: Long = 50L,
    /** Duração total da fala, em ms. */
    var totalMillis: Long = 500L,
) : SpeechSynthesizer {
    private val failures = ArrayDeque<EventCode>()
    private var current: CompletableDeferred<SpeechResult>? = null

    /** Textos recebidos, em ordem (só em memória do teste). */
    val spoken: MutableList<String> = mutableListOf()

    /** Faz as próximas chamadas falharem com [code], uma por chamada enfileirada. */
    fun failNext(code: EventCode = EventCode.SPEECH_FAILED, times: Int = 1) {
        repeat(times) { failures.addLast(code) }
    }

    override suspend fun speak(text: String): SpeechResult {
        spoken += text
        current?.complete(SpeechResult.Stopped)
        failures.removeFirstOrNull()?.let { return SpeechResult.Failed(it) }
        val interrupted = CompletableDeferred<SpeechResult>()
        current = interrupted
        val result = withTimeoutOrNull(totalMillis) { interrupted.await() }
        if (current === interrupted) current = null
        return result ?: SpeechResult.Completed(firstAudioMillis = minOf(firstAudioMillis, totalMillis), totalMillis = totalMillis)
    }

    override fun stop() {
        current?.complete(SpeechResult.Stopped)
        current = null
    }
}
