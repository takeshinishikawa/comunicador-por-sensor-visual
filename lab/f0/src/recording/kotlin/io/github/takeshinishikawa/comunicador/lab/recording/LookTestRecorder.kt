package io.github.takeshinishikawa.comunicador.lab.recording

import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.port.Clock
import io.github.takeshinishikawa.comunicador.gaze.EightWay
import io.github.takeshinishikawa.comunicador.gaze.GridTarget
import io.github.takeshinishikawa.comunicador.gaze.LookTestOutput
import io.github.takeshinishikawa.comunicador.gaze.LookTestProtocol
import io.github.takeshinishikawa.comunicador.gaze.LookTestResult
import io.github.takeshinishikawa.comunicador.gaze.PhoneGuide
import io.github.takeshinishikawa.comunicador.gaze.PhoneSide
import io.github.takeshinishikawa.comunicador.gaze.ScreenGeometry

/**
 * Única porta de entrada do [LookTestProtocol] no Lab, gravando ou não (o teste é o mesmo nos dois casos). Uma por execução.
 *
 * - **Relógio parado:** cada chamada lê [clock] uma vez, e o roteiro só vê esse valor até ela acabar. É ele que vai para a
 *   gravação, e por isso refazer as chamadas dá exatamente o mesmo resultado. A diferença para o relógio solto é a duração de
 *   uma chamada (microssegundos; alguns ms na conta do fim).
 * - **Reentrada:** chamada feita de dentro de outra (a saída que avisa o fim da fala dentro de `say`) espera a primeira acabar,
 *   também sem gravar. A ordem gravada é a executada.
 * - **Só em RAM:** com o teste em [LookTestProtocol.Step.FINISHED], [recording] tem tudo; antes disso não há nada a guardar. Passou de
 *   [maxFrames] quadros ou [maxEvents] entradas, para de anotar e marca a gravação como incompleta; o teste segue.
 * - **Pontos perdidos não passam calados** ([Incomplete.POINTS_LOST]): falha dentro de [onPoints], quadro sem pontos mais novo que o
 *   primeiro que os trouxe, ou nenhum ponto na execução inteira. Só os quadros de antes de o ouvinte ligar vêm sem pontos por direito.
 *
 * Uma thread por vez, menos [onPoints], que vem de outra.
 */
internal class LookTestRecorder(
    private val clock: Clock,
    output: LookTestOutput,
    private val seed: Long,
    initialRotation: Int,
    private val maxFrames: Int = MAX_FRAMES,
    private val maxEvents: Int = MAX_EVENTS,
) {
    private var heldNanos = 0L
    private var inside = false
    private val deferred = ArrayDeque<() -> Unit>()
    private val protocol = LookTestProtocol({ if (inside) heldNanos else clock.nowNanos() }, output, seed, initialRotation)

    @Volatile private var log: Log? = null
    private var info: (() -> LookRecordingInfo)? = null
    private var startRotation = initialRotation
    private var meshIndices: List<Int> = emptyList()
    private var place: LookEvent.Place? = null

    /** A execução gravada; só depois do fim, e só se [start] pediu para gravar. */
    var recording: LookRecording? = null
        private set

    /** Gravando agora: de um [startRecording] que de fato começou o teste até o fim dele. Só então vale ligar os pontos da câmera. */
    val isRecording: Boolean get() = log != null

    val step: LookTestProtocol.Step get() = protocol.step
    val pauseReason: LookTestProtocol.PauseReason? get() = protocol.pauseReason
    val restartStage: LookTestProtocol.Stage get() = protocol.restartStage
    val hasStill: Boolean get() = protocol.hasStill
    val collecting: Boolean get() = protocol.collecting
    val displayTarget: GridTarget? get() = protocol.displayTarget
    val displayArrow: EightWay? get() = protocol.displayArrow
    val guide: PhoneGuide? get() = protocol.guide
    val phoneArrow: PhoneSide? get() = protocol.phoneArrow
    val progress: Float get() = protocol.progress
    val result: LookTestResult? get() = protocol.result

    fun start() = begin(null, emptyList())

    /** Começa gravando. [info] é lido no fim; [meshIndices] = quais pontos da malha [onPoints] traz. */
    fun startRecording(meshIndices: List<Int>, info: () -> LookRecordingInfo) = begin(info, meshIndices)

    private fun begin(info: (() -> LookRecordingInfo)?, indices: List<Int>) = call(null) { now ->
        if (protocol.step != LookTestProtocol.Step.NOT_STARTED) return@call
        if (info != null) {
            this.info = info
            meshIndices = indices
            startRotation = protocol.rotation
            // O que veio antes do Começar não muda o roteiro, a não ser a rotação e a área.
            log = Log(maxFrames, maxEvents).also { l ->
                place?.let { l.add(it.copy(t = now)) }
                protocol.screen?.let { l.add(LookEvent.Screen(now, it)) }
                l.add(LookEvent.Start(now))
            }
        }
        protocol.start()
    }

    fun setScreen(geometry: ScreenGeometry) {
        if (geometry == protocol.screen) return
        call({ LookEvent.Screen(it, geometry) }) { protocol.screen = geometry }
    }

    /** Ver [LookEvent.Place]. */
    fun setPlace(leftPx: Int, topPx: Int, displayWidthPx: Int, displayHeightPx: Int) {
        val p = LookEvent.Place(0L, leftPx, topPx, displayWidthPx, displayHeightPx)
        if (p == place) return
        place = p
        call({ p.copy(t = it) }) {}
    }

    fun onTick() = call(LookEvent::Tick) { protocol.onTick() }
    fun onSpeechDone(id: Int, audible: Boolean) = call({ LookEvent.SpeechDone(it, id, audible) }) { protocol.onSpeechDone(id, audible) }
    fun onRotation(degrees: Int) = call({ LookEvent.Rotation(it, degrees) }) { protocol.onRotation(degrees) }
    fun onTouchDown() = call(LookEvent::TouchDown) { protocol.onTouchDown() }
    fun onTouch() = call(LookEvent::Touch) { protocol.onTouch() }
    fun pause(reason: LookTestProtocol.PauseReason) = call({ LookEvent.Pause(it, reason) }) { protocol.pause(reason) }
    fun resume() = call(LookEvent::Resume) { protocol.resume() }
    fun endEarly() = call(LookEvent::EndEarly) { protocol.endEarly() }

    fun onFrame(f: FaceFeatures) = call(null) { now ->
        log?.addFrame(now, LookMoment.of(protocol), f)
        protocol.onFrame(f)
    }

    /**
     * Pontos de um quadro, em qualquer thread, antes de [onFrame] do mesmo [tsNanos] (que pode nunca vir). Os vetores não podem mudar depois.
     * Não lança: quem chama engoliria o erro sem aviso, então a falha fica anotada aqui.
     */
    fun onPoints(
        tsNanos: Long, facePresent: Boolean, imageWidth: Int, imageHeight: Int, rotationDegrees: Int, points: FloatArray, matrix: FloatArray,
    ) {
        val l = log ?: return
        try {
            l.addPoints(RecordedPoints(tsNanos, clock.nowNanos(), facePresent, imageWidth, imageHeight, rotationDegrees, points, matrix))
        } catch (_: Throwable) { // também Error: a falha mais provável é falta de memória
            l.pointsLost = true
        }
    }

    private fun call(event: ((Long) -> LookEvent)?, action: (now: Long) -> Unit) {
        if (inside) {
            deferred += { call(event, action) }
            return
        }
        heldNanos = clock.nowNanos()
        inside = true
        try {
            if (event != null) log?.add(event(heldNanos))
            action(heldNanos)
        } finally {
            inside = false
        }
        close()
        deferred.removeFirstOrNull()?.invoke()
    }

    /** Fecha a gravação assim que o teste acaba: o que vem depois (a última fala, tiques) não faz parte dele. */
    private fun close() {
        val l = log ?: return
        val r = protocol.result ?: return
        log = null
        val events = l.close(heldNanos, LookMoment.of(protocol))
        recording = LookRecording(checkNotNull(info)(), seed, startRotation, meshIndices, events, l.incomplete, lookSummaryLines(r))
    }

    /** Anotações em RAM. Os pontos esperam em [waiting] até o quadro deles, ou um mais novo, chegar ao roteiro. */
    private class Log(private val maxFrames: Int, private val maxEvents: Int) {
        private val events = ArrayList<LookEvent>(INITIAL_CAPACITY)
        private val waiting = ArrayDeque<RecordedPoints>()
        private var frames = 0
        private var open = true
        private var truncated = false

        /** Quadro (tempo da câmera) dos primeiros pontos que chegaram: dele em diante todo quadro tem de ter os seus. */
        private var firstPointsNanos: Long? = null

        /** Só uma marca, sem trava nem alocação: também tem de funcionar sem memória. */
        @Volatile var pointsLost = false

        /** Depois de [close]. O teto vem primeiro: sem o resto dos eventos nem o resumo pode ser refeito. */
        val incomplete: Incomplete?
            get() = when {
                truncated -> Incomplete.OVER_LIMIT
                pointsLost || firstPointsNanos == null -> Incomplete.POINTS_LOST
                else -> null
            }

        @Synchronized
        fun add(e: LookEvent) {
            if (!open) return
            if (events.size >= maxEvents) truncate() else events += e
        }

        @Synchronized
        fun addPoints(p: RecordedPoints) {
            if (!open) return
            if (firstPointsNanos == null) firstPointsNanos = p.tsNanos
            if (frames + waiting.size >= maxFrames) truncate() else waiting += p
        }

        @Synchronized
        fun addFrame(t: Long, moment: LookMoment, f: FaceFeatures) {
            if (!open) return
            val index = waiting.indexOfFirst { it.tsNanos == f.tsNanos }
            repeat(index) { undelivered(t, moment) } // -1 = sem pontos: nada sai da espera
            if (!open) return
            val points = if (index >= 0) waiting.removeFirst() else null
            // Comparado pelo tempo do quadro: um mais velho que os primeiros pontos pode chegar depois deles, e é normal.
            if (points == null && firstPointsNanos?.let { f.tsNanos > it } == true) pointsLost = true
            if (frames + waiting.size >= maxFrames) return truncate()
            frames++
            add(LookEvent.Frame(t, moment, f, points))
        }

        @Synchronized
        fun close(t: Long, moment: LookMoment): List<LookEvent> {
            while (open && waiting.isNotEmpty()) undelivered(t, moment)
            open = false
            return events
        }

        private fun undelivered(t: Long, moment: LookMoment) {
            val p = waiting.removeFirstOrNull() ?: return
            frames++
            add(LookEvent.Undelivered(t, moment, p))
        }

        private fun truncate() {
            truncated = true
            open = false
            waiting.clear()
        }
    }

    companion object {
        /** ~10 min a 30 quadros por segundo; o teste leva uns 3 min e meio e, com tudo no limite, cabe uma vez inteira. */
        const val MAX_FRAMES = 18_000

        /** Os quadros e os tiques (20 por segundo) do mesmo tempo, com folga. */
        const val MAX_EVENTS = 32_000
        private const val INITIAL_CAPACITY = 8_192
    }
}
