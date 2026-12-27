package io.github.takeshinishikawa.comunicador.tools.replay

import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.model.QualityFlags
import io.github.takeshinishikawa.comunicador.core.port.Clock
import io.github.takeshinishikawa.comunicador.gaze.EightWay
import io.github.takeshinishikawa.comunicador.gaze.GuidedBeep
import io.github.takeshinishikawa.comunicador.gaze.LookPrompt
import io.github.takeshinishikawa.comunicador.gaze.LookTestOutput
import io.github.takeshinishikawa.comunicador.gaze.LookTestProtocol.Step
import io.github.takeshinishikawa.comunicador.gaze.LookTestResult
import io.github.takeshinishikawa.comunicador.gaze.ScreenGeometry
import io.github.takeshinishikawa.comunicador.gaze.prompt
import io.github.takeshinishikawa.comunicador.lab.recording.LookRecording
import io.github.takeshinishikawa.comunicador.lab.recording.LookRecordingInfo
import io.github.takeshinishikawa.comunicador.lab.recording.LookTestRecorder
import io.github.takeshinishikawa.comunicador.lab.recording.RecordedPoints
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.tan
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

internal val PHONE = ScreenGeometry(1080, 2200, 403.4f, 401.9f)

/** Os 44 índices de `:vision` (a ferramenta não depende dele). */
internal val MESH = listOf(
    33, 246, 161, 160, 159, 158, 157, 173, 133, 155, 154, 153, 145, 144, 163, 7,
    263, 466, 388, 387, 386, 385, 384, 398, 362, 382, 381, 380, 374, 373, 390, 249,
    468, 469, 470, 471, 472, 473, 474, 475, 476, 477, 98, 327,
)

/**
 * Pessoa **sintética** que faz o teste do olhar inteiro, conduzindo o gravador de verdade como o Lab conduz: câmera irregular, ~30
 * quadros por segundo, tique a cada 50 ms, pontos antes do quadro. O relógio anda a **cada** leitura, como o real: sem o relógio parado,
 * refazer não daria o mesmo resultado. O celular é levado **só pela voz e pelo bipe**, olhando para longe da tela até o "solte", e nas
 * setas ela olha o lado que **ouviu**: nada aqui lê o guia nem a seta do roteiro. Íris linear na tela e na cabeça, com ruído em todos os dígitos. Sanidade, não evidência.
 */
internal class LookPerson(
    private val seed: Long = 5L,
    private val record: Boolean = true,
    private val charsPerSecond: Double = 60.0,
    private val synchronousSpeech: Boolean = false,
    /** Quanto o relógio anda a cada leitura. */
    private val readNanos: Long = 1_237L,
    maxFrames: Int = LookTestRecorder.MAX_FRAMES,
    /** Mão: cm por segundo. */
    private val handSpeed: Double = 8.0,
    /** Gira o celular em vez de deslizar, e insiste. */
    private val turns: Boolean = false,
    /** Roda antes de cada quadro: incidentes. */
    private val incident: LookPerson.() -> Unit = {},
) : LookTestOutput {
    private var nanos = 7_000_000_000_123L
    private var pointsFail = false
    private val clock = Clock {
        if (pointsFail) throw OutOfMemoryError("sintético")
        nanos += readNanos
        nanos
    }
    private val random = Random(seed)
    val recorder = LookTestRecorder(clock, this, seed, initialRotation = 0, maxFrames = maxFrames).apply {
        setPlace(0, 97, 1080, 2340)
        setScreen(PHONE)
    }
    val prompts = mutableListOf<LookPrompt>()

    /** Para [incident] mexer. */
    var visible = true
    var cameraOn = true
    var eyes = 0.3f
    var audible = true
    var pointsOn = true

    /** O próximo `onPoints` lança por dentro, no meio dele. */
    var failNextPoints = false
    var dropNext = false
    val done = HashSet<String>()

    /** Tudo o que saiu da câmera, na ordem, para conferir com o arquivo. */
    val sent = mutableListOf<Pair<RecordedPoints?, FaceFeatures?>>()

    /** Hora do quadro em curso: o que a pessoa faz não depende de quantas vezes o relógio foi lido. */
    private var frameAt = nanos
    private var pending: Int? = null
    private var spokenAt = 0L
    private var arrivesAt = 0L
    private var gaze = 0f to 0f
    private var next = gaze
    private var nextTick = 0L

    /** Graus somados à altura do celular. */
    var tilt = 0f

    // Celular em relação à calibração: cm e, girado, graus (girar para a direita leva o rosto para o mesmo lado que deslizar).
    var right = 0.0
    var up = 0.0
    private var turnRight = 0.0

    /** Para onde leva o celular agora (direita, cima). */
    private var push: Pair<Int, Int>? = null

    /** De volta ao lugar da calibração, de memória. */
    private var goBack = false

    /** Do pedido de levar o celular ao "solte": o olho fica longe da tela. */
    private var lookingAway = false
    private var guideBeepAt = 0L
    private var gapMillis = 900.0
    private var bestGapMillis = 900.0

    val step get() = recorder.step
    val result: LookTestResult get() = assertNotNull(recorder.result)
    val recording: LookRecording get() = assertNotNull(recorder.recording)
    val seconds get() = frameAt / 1e9

    override fun say(id: Int, prompt: LookPrompt) {
        prompts += prompt
        if (synchronousSpeech) {
            val before = nanos
            recorder.onSpeechDone(id, true)
            assertEquals(before, nanos) // só anotado: roda quando a chamada em curso acabar
            return
        }
        pending = id
        spokenAt = frameAt
        // Quem já parou reage à ordem de parar no meio dela; as outras, ouve até o fim.
        if (prompt == LookPrompt.RELEASE) understand(prompt)
    }

    override fun stopSpeech() {
        pending = null
    }

    override fun beep(beep: GuidedBeep) {
        if (beep == GuidedBeep.GUIDE) {
            val gap = (frameAt - guideBeepAt) / 1e6
            guideBeepAt = frameAt
            if (gap > 1_000) return // a voz falou no meio
            // Voltou a ficar lento: passou do lugar.
            if (gap > bestGapMillis + 90 && !goBack) {
                push = push?.let { -it.first to -it.second }
                bestGapMillis = gap
            }
            gapMillis = gap
            bestGapMillis = minOf(bestGapMillis, gap)
            return
        }
        if (beep != GuidedBeep.TARGET) return
        look(recorder.displayTarget?.let { PHONE.xCm(it.xFrac - 0.5f) to PHONE.yCm(it.yFrac - 0.5f) } ?: (0f to 0f), 250)
    }

    private fun look(at: Pair<Float, Float>, millis: Long) {
        if (frameAt >= arrivesAt) gaze = next
        next = at
        arrivesAt = frameAt + millis * 1_000_000L
    }

    private fun understand(prompt: LookPrompt) {
        EightWay.entries.firstOrNull { it.prompt == prompt }?.let { way ->
            look(way.dx * (PHONE.widthCm / 2 + 4) to -way.dy * (PHONE.heightCm / 2 + 4), 860) // devagar, mas dentro de 1 s
        }
        gapMillis = 900.0
        bestGapMillis = 900.0
        when (prompt) {
            LookPrompt.MOVE_PHONE, LookPrompt.MORE_RIGHT -> push = 1 to 0
            LookPrompt.MORE_LEFT -> push = -1 to 0
            LookPrompt.MORE_UP -> push = 0 to 1
            LookPrompt.MORE_DOWN -> push = 0 to -1
            LookPrompt.LEFT_PLACE -> { goBack = true; push = 0 to 0 }
            LookPrompt.RELEASE -> { push = null; lookingAway = false }
            else -> Unit
        }
        if (prompt == LookPrompt.MOVE_PHONE) lookingAway = true
    }

    /** Anda mais devagar com o bipe mais rápido e para no mais rápido de todos. */
    private fun moveHand(seconds: Double) {
        val (x, y) = push ?: return
        val full = handSpeed * seconds
        if (goBack) {
            right -= right.coerceIn(-full, full)
            up -= up.coerceIn(-full, full)
            goBack = right != 0.0 || up != 0.0
            return
        }
        if (gapMillis <= 240) return
        val pace = ((gapMillis - 200) / 700).coerceIn(0.2, 1.0) * full
        if (turns) {
            turnRight += x * pace
        } else {
            right += x * pace
            up += y * pace
        }
    }

    /** Uma vez só, quando [condition] valer. */
    fun once(name: String, condition: Boolean, action: () -> Unit) {
        if (condition && done.add(name)) action()
    }

    fun step() {
        val before = frameAt
        frameAt += 33_333_333L + random.nextInt(-3_000_000, 3_000_000)
        nanos = maxOf(nanos, frameAt)
        val id = pending
        if (id != null && frameAt - spokenAt >= prompts.last().text.length / charsPerSecond * 1e9) {
            pending = null
            understand(prompts.last())
            recorder.onSpeechDone(id, audible)
        }
        moveHand((frameAt - before) / 1e9)
        if (frameAt >= nextTick) {
            nextTick = frameAt + 50_000_000L
            recorder.onTick()
        }
        incident()
        if (!cameraOn) return
        val f = frame()
        val p = if (pointsOn) points(f) else null
        if (p != null) {
            pointsFail = failNextPoints
            failNextPoints = false
            try { // a ponte de :vision engole o que o ouvinte lança
                recorder.onPoints(p.tsNanos, p.facePresent, p.imageWidth, p.imageHeight, p.rotationDegrees, p.points, p.matrix)
            } catch (_: Throwable) {
            } finally {
                pointsFail = false
            }
        }
        val delivered = !dropNext
        dropNext = false
        if (step != Step.FINISHED) sent += p to f.takeIf { delivered }
        if (delivered) recorder.onFrame(f)
    }

    fun start() {
        if (record) recorder.startRecording(MESH) { LookRecordingInfo("0.0.1-teste", "Fabricante Modelo\ncom quebra", "padrão", "pedido 640×480") } else recorder.start()
    }

    fun finish(maxSeconds: Int = 900): LookPerson {
        if (step == Step.NOT_STARTED) start()
        var n = 0
        while (step != Step.FINISHED && n++ < maxSeconds * 30) step()
        assertTrue(step == Step.FINISHED, "parou em $step; falas $prompts")
        return this
    }

    private fun noise(scale: Float) = (random.nextFloat() + random.nextFloat() - 1f) * scale

    private fun frame(): FaceFeatures {
        val ts = frameAt + 3_600_000_000_000L - 12_345_678L // base própria, como a da câmera
        if (!visible) return FaceFeatures.noFace(ts)
        val field = (2 * tan(31.5 * PI / 180)).toFloat()
        // Celular à direita: o rosto vai para a esquerda na imagem. Girado para lá: igual, e o ângulo da cabeça sobe junto.
        fun face(phone: Double, turn: Double) = (tan(-atan(phone / 45) - turn * PI / 180) / field).toFloat() + noise(0.004f)
        val faceX = face(right, turnRight)
        val faceY = face(up, 0.0)
        val yaw = 1f + turnRight.toFloat() + noise(0.3f)
        val pitch = -2f + tilt + noise(0.3f)
        fun head(degrees: Float, face: Float) = (degrees * PI / 180).toFloat() + atan(face * field)
        val (x, y) = if (lookingAway) 12f to 15f else if (frameAt < arrivesAt) gaze else next
        val h = 0.01f + 0.009f * x - 0.2f * head(yaw, faceX)
        val v = 0.05f - 0.007f * y - 0.15f * head(pitch, faceY)
        fun blend() = random.nextFloat()
        return FaceFeatures(
            tsNanos = ts, facePresent = true,
            irisLeftX = h + noise(0.004f), irisLeftY = v + noise(0.004f), irisRightX = h + noise(0.004f), irisRightY = v + noise(0.004f),
            openLeft = eyes + noise(0.01f), openRight = eyes + noise(0.01f), hasBlendshapes = true,
            eyeLookInLeft = blend(), eyeLookOutLeft = blend(), eyeLookUpLeft = blend(), eyeLookDownLeft = blend(),
            eyeLookInRight = blend(), eyeLookOutRight = blend(), eyeLookUpRight = blend(), eyeLookDownRight = blend(),
            eyeBlinkLeft = (if (eyes < 0.1f) 0.9f else 0.05f) + noise(0.02f), eyeBlinkRight = (if (eyes < 0.1f) 0.9f else 0.05f) + noise(0.02f),
            headYaw = yaw, headPitch = pitch, headRoll = noise(1f), headZ = 45f + noise(0.4f), faceX = faceX, faceY = faceY,
            irisDiameterPx = 12f + noise(0.5f), faceLuma = random.nextFloat(), qualityFlags = QualityFlags.NONE,
        )
    }

    /** Pontos plausíveis em volta de um lugar fixo da imagem: só o tamanho e a ida e volta importam. */
    private fun points(f: FaceFeatures) = RecordedPoints(
        f.tsNanos, 0L, f.facePresent, 640, 480, 270,
        if (f.facePresent) FloatArray(MESH.size * 2) { 0.3f + it * 0.004f + noise(0.003f) } else FloatArray(0),
        if (f.facePresent) FloatArray(16) { if (it % 4 == 3) (if (it == 15) 1f else 0f) else it - 7f + noise(0.05f) } else FloatArray(0),
    )
}
