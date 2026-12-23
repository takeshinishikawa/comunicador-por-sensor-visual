package io.github.takeshinishikawa.comunicador.voice

import io.github.takeshinishikawa.comunicador.core.model.EventCode
import io.github.takeshinishikawa.comunicador.core.port.Clock
import io.github.takeshinishikawa.comunicador.core.port.SafeLog
import io.github.takeshinishikawa.comunicador.core.port.SpeechResult
import io.github.takeshinishikawa.comunicador.core.port.SpeechSynthesizer
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** Como terminou a tentativa de um motor. */
enum class AttemptOutcome { COMPLETED, FAILED, WATCHDOG, STOPPED }

/** Uma tentativa da cadeia (só rótulos e números). */
data class Attempt(val engine: EngineKind, val outcome: AttemptOutcome)

/** Resultado de [SpeechOrchestrator.speakDetailed]: o da porta + qual motor falou + tentativas, em ordem. */
data class ChainOutcome(val result: SpeechResult, val spokenBy: EngineKind?, val attempts: List<Attempt>)

/**
 * Cadeia "nunca mudo" (ADR-004): tenta os [engines] em ordem (ex.: embutido → TTS do sistema → texto + bipe).
 * Um motor que falha passa a vez ao próximo; um motor que não fica audível em [watchdogMillis] (1,5 s no ADR-004) é
 * parado e passa a vez também. O **último** motor não tem watchdog (é o recurso final).
 *
 * Um motor que **lança** exceção (fora do contrato: ex. sessão fechada, `AudioTrack` inválido) conta como `FAILED` e
 * passa a vez: a exceção nunca escapa da cadeia (só `CancellationException` é relançada). Depois de audível, um motor
 * que não termina em [speechTimeoutMillis] (do texto) é parado e conta como `FAILED` também (o próximo fala de novo:
 * melhor repetir do que travar a cadeia).
 *
 * Tempos de [SpeechResult.Completed] são medidos aqui, com [clock], desde a chamada de `speak`: incluem o tempo
 * perdido com motores que falharam. Implementa a porta [SpeechSynthesizer]: novo `speak` interrompe o atual (que
 * devolve `Stopped`); [stop] para a fala atual. Log só com [EventCode] e números.
 */
class SpeechOrchestrator(
    private val engines: List<SpeechEngine>,
    private val clock: Clock,
    private val log: SafeLog? = null,
    private val watchdogMillis: Long = DEFAULT_WATCHDOG_MILLIS,
    private val speechTimeoutMillis: (String) -> Long = { defaultSpeechTimeoutMillis(it) },
) : SpeechSynthesizer {
    init {
        require(engines.isNotEmpty()) { "cadeia sem motores" }
        require(watchdogMillis > 0) { "watchdog precisa ser > 0" }
    }

    private val mutex = Mutex()

    // Incrementado por stop(): uma fala em curso que veja o valor mudar devolve Stopped.
    @Volatile private var generation = 0L
    @Volatile private var active: SpeechEngine? = null

    override suspend fun speak(text: String): SpeechResult = speakDetailed(text).result

    /** Como [speak], dizendo qual motor falou e o que houve com cada um. */
    suspend fun speakDetailed(text: String): ChainOutcome {
        stop()
        return mutex.withLock { runChain(text) }
    }

    override fun stop() {
        generation++
        active?.let(::stopQuietly)
    }

    private suspend fun runChain(text: String): ChainOutcome {
        val myGeneration = generation
        val start = clock.nowNanos()
        val attempts = ArrayList<Attempt>(engines.size)
        log?.event(EventCode.SPEECH_STARTED)
        for ((index, engine) in engines.withIndex()) {
            if (generation != myGeneration) return ChainOutcome(SpeechResult.Stopped, null, attempts)
            val firstAudio = CompletableDeferred<Long>()
            val isLast = index == engines.lastIndex
            active = engine
            val (outcome, result) = try {
                coroutineScope {
                    val job = async { speakSafely(engine, text) { firstAudio.complete(clock.nowNanos()) } }
                    val audible = isLast || withTimeoutOrNull(watchdogMillis) {
                        select<Unit> {
                            firstAudio.onAwait {}
                            job.onAwait {}
                        }
                        true
                    } == true
                    if (!audible) {
                        stopQuietly(engine)
                        job.cancel()
                        AttemptOutcome.WATCHDOG to null
                    } else {
                        when (val r = withTimeoutOrNull(speechTimeoutMillis(text)) { job.await() }) {
                            null -> {
                                stopQuietly(engine)
                                job.cancel()
                                AttemptOutcome.FAILED to SpeechResult.Failed(EventCode.SPEECH_FAILED)
                            }
                            is SpeechResult.Completed -> AttemptOutcome.COMPLETED to r
                            is SpeechResult.Stopped -> AttemptOutcome.STOPPED to r
                            is SpeechResult.Failed -> AttemptOutcome.FAILED to r
                        }
                    }
                }
            } finally {
                active = null
            }
            attempts += Attempt(engine.kind, outcome)
            val stoppedByUser = generation != myGeneration
            when {
                outcome == AttemptOutcome.COMPLETED && !stoppedByUser -> {
                    val end = clock.nowNanos()
                    val first = if (firstAudio.isCompleted) firstAudio.await() else end
                    val completed = SpeechResult.Completed(
                        firstAudioMillis = (first - start) / NANOS_PER_MILLI,
                        totalMillis = (end - start) / NANOS_PER_MILLI,
                    )
                    log?.event(EventCode.SPEECH_COMPLETED, completed.firstAudioMillis, completed.totalMillis, engine.kind.code.toLong())
                    return ChainOutcome(completed, engine.kind, attempts)
                }
                stoppedByUser -> return ChainOutcome(SpeechResult.Stopped, null, attempts)
                isLast -> {
                    val code = (result as? SpeechResult.Failed)?.code ?: EventCode.SPEECH_FAILED
                    log?.event(EventCode.SPEECH_FAILED, engine.kind.code.toLong())
                    return ChainOutcome(SpeechResult.Failed(code), null, attempts)
                }
                // Falha, watchdog ou parada que não veio do usuário (ex.: outro app tomou o TTS): próximo motor.
                else -> log?.event(
                    EventCode.SPEECH_ENGINE_FALLBACK,
                    engine.kind.code.toLong(),
                    if (outcome == AttemptOutcome.WATCHDOG) REASON_WATCHDOG else REASON_FAILED,
                )
            }
        }
        error("inalcançável: o último motor sempre devolve")
    }

    // Exceção do motor (fora do contrato) = falha desse motor; a cadeia segue. Cancelamento sempre propaga.
    private suspend fun speakSafely(engine: SpeechEngine, text: String, onFirstAudio: () -> Unit): SpeechResult =
        try {
            engine.speak(text, onFirstAudio)
        } catch (e: CancellationException) {
            // Cancelamento da cadeia propaga; um CancellationException interno do motor (ex.: tempo-limite dele) é falha.
            currentCoroutineContext().ensureActive()
            SpeechResult.Failed(EventCode.SPEECH_FAILED)
        } catch (e: Exception) {
            SpeechResult.Failed(EventCode.SPEECH_FAILED)
        }

    private fun stopQuietly(engine: SpeechEngine) {
        try {
            engine.stop()
        } catch (e: Exception) {
            // stop() não deveria lançar; se lançar, a cadeia segue (o motor é abandonado).
        }
    }

    companion object {
        /** ADR-004: o motor embutido tem 1,5 s para ficar audível. */
        const val DEFAULT_WATCHDOG_MILLIS: Long = 1_500L

        /** `v2` de [EventCode.SPEECH_ENGINE_FALLBACK]. */
        const val REASON_FAILED: Long = 1L
        const val REASON_WATCHDOG: Long = 2L

        /** Tempo-limite depois de audível: 10 s + 200 ms por caractere (~2,5× a fala normal, ~80 ms/caractere). */
        const val SPEECH_TIMEOUT_BASE_MILLIS: Long = 10_000L
        const val SPEECH_TIMEOUT_PER_CHAR_MILLIS: Long = 200L

        fun defaultSpeechTimeoutMillis(text: String): Long =
            SPEECH_TIMEOUT_BASE_MILLIS + SPEECH_TIMEOUT_PER_CHAR_MILLIS * text.length

        private const val NANOS_PER_MILLI = 1_000_000L
    }
}
