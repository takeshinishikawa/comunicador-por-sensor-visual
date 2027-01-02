package io.github.takeshinishikawa.comunicador.wiring

import io.github.takeshinishikawa.comunicador.core.model.CalibrationKey
import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.EventCode
import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.model.PerfState
import io.github.takeshinishikawa.comunicador.core.model.QualityFlags
import io.github.takeshinishikawa.comunicador.core.model.StoredCalibration
import io.github.takeshinishikawa.comunicador.core.port.BellPort
import io.github.takeshinishikawa.comunicador.core.port.CalibrationRepository
import io.github.takeshinishikawa.comunicador.core.port.Clock
import io.github.takeshinishikawa.comunicador.core.port.DraftRepository
import io.github.takeshinishikawa.comunicador.core.port.LearnedWordsRepository
import io.github.takeshinishikawa.comunicador.core.port.PhraseRepository
import io.github.takeshinishikawa.comunicador.core.port.SafeLog
import io.github.takeshinishikawa.comunicador.core.port.SettingsRepository
import io.github.takeshinishikawa.comunicador.core.testing.FakeBell
import io.github.takeshinishikawa.comunicador.core.testing.FakeDraftRepository
import io.github.takeshinishikawa.comunicador.core.testing.FakeLearnedWordsRepository
import io.github.takeshinishikawa.comunicador.core.testing.FakePhraseRepository
import io.github.takeshinishikawa.comunicador.core.testing.FakeSettingsRepository
import io.github.takeshinishikawa.comunicador.core.ui.AppUiState
import io.github.takeshinishikawa.comunicador.core.ui.UiAction
import io.github.takeshinishikawa.comunicador.safety.DevicePort
import io.github.takeshinishikawa.comunicador.safety.DeviceReading
import io.github.takeshinishikawa.comunicador.safety.FailureFile
import io.github.takeshinishikawa.comunicador.safety.FailureHistory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.math.PI
import kotlin.math.tan

/**
 * O celular longe de onde estava ao calibrar, sem girar: [side] e [height] em graus vistos do olho (> 0 = foi para a esquerda, desceu),
 * [distance] em fração, e para que lado isso desloca a leitura do olhar, em [by] do extremo: o meio passa a ser lido como [reads].
 */
data class Place(val side: Float = 0f, val height: Float = 0f, val distance: Float = 0f, val reads: Direction = Direction.CENTER, val by: Float = 1.2f) {
    val faceX get() = slide(side)
    val faceY get() = slide(height)
    val irisX get() = when (reads) { Direction.LEFT -> -by * 0.15f; Direction.RIGHT -> by * 0.15f; else -> 0f }
    val irisY get() = when (reads) { Direction.DOWN -> -by * 0.15f; Direction.UP -> by * 0.15f; else -> 0f }

    private companion object {
        fun slide(degrees: Float) = (tan(degrees * PI / 180) / (2 * tan(31.5 * PI / 180))).toFloat() // campo de 63°, como em `:gaze`
    }
}

/** Câmera de mentira a ~30 fps, em tempo virtual: a pessoa olha para [look]. Conta coletas = Landmarkers vivos. */
class FakeCamera(private val clock: Clock) : CameraPort {
    var look: () -> Direction = { Direction.CENTER }
    var face = true
    var muted = false

    /** Desvio vertical somado a todo olhar, em frações do extremo (a pessoa ajeitou o celular, ou descansa torta). */
    var skew = 0f

    /** Queixo ~6° mais baixo, com os números do A56 (25/12): pose, +1,35 no vertical dos blendshapes e +0,31 no da íris. */
    var chinDown = false

    /** Onde o celular está agora. */
    var place = Place()

    /** Altura do rosto vista do celular, em graus: > 0 = celular baixo ou reclinado. */
    var pitch = 0f

    /** Olhos fechados: abertura e `eyeBlink` lidos. A pálpebra não muda com o olhar aberto: 0,30 e 0,05 em qualquer direção. */
    var shut: Pair<Float, Float>? = null

    /** A íris não acompanha o olhar para este lado; os blendshapes, sim. */
    var irisMisses: Direction? = null

    /** Lançado ao ligar, enquanto não for `null`. */
    var broken: (() -> Throwable)? = null
    override var isFailing = false
    override var perf: PerfState? = null
    override var frameSize: Pair<Int, Int>? = null

    /** As próximas aberturas, uma a uma; depois delas, a câmera funciona. */
    val openings = ArrayDeque<Opening>()

    enum class Opening { FAILS, MUTE, GOOD }

    var opened = 0
    var alive = 0
    var mostAlive = 0

    override val features: Flow<FaceFeatures> = flow {
        opened++
        alive++
        mostAlive = maxOf(mostAlive, alive)
        try {
            val opening = openings.removeFirstOrNull()
            broken?.let { throw it() }
            if (opening == Opening.FAILS) throw IllegalStateException()
            if (opening == Opening.MUTE) awaitCancellation()
            delay(400)
            while (true) {
                delay(33)
                if (muted) continue
                emit(frame())
                frameSize = 640 to 480
            }
        } finally {
            withContext(NonCancellable) { delay(200) } // a câmera de verdade também demora a desligar
            alive--
        }
    }

    private fun frame(): FaceFeatures {
        val ts = clock.nowNanos()
        if (!face) return FaceFeatures.noFace(ts)
        val at = look()
        val noise = if (ts / 33_000_000L % 2 == 0L) 0.002f else -0.002f
        val x = noise + when (at) { Direction.LEFT -> -0.15f; Direction.RIGHT -> 0.15f; else -> 0f } + place.irisX
        val iris = if (at == irisMisses) Direction.CENTER else at
        val y = noise + when (iris) { Direction.UP -> 0.15f; Direction.DOWN -> -0.15f; else -> 0f } + 0.15f * (skew + if (chinDown) 0.31f else 0f) + place.irisY
        val up = 0.1f + noise + 0.4f * (skew + if (chinDown) 1.35f else 0f) + if (at == Direction.UP) 0.4f else 0f
        val down = 0.1f + if (at == Direction.DOWN) 0.4f else 0f
        return FaceFeatures(
            tsNanos = ts, facePresent = true, irisLeftX = x, irisLeftY = y, irisRightX = x, irisRightY = y,
            openLeft = shut?.first ?: 0.3f, openRight = shut?.first ?: 0.3f, hasBlendshapes = true,
            eyeLookInLeft = 0f, eyeLookOutLeft = 0f, eyeLookUpLeft = up, eyeLookDownLeft = down,
            eyeLookInRight = 0f, eyeLookOutRight = 0f, eyeLookUpRight = up, eyeLookDownRight = down,
            eyeBlinkLeft = shut?.second ?: 0.05f, eyeBlinkRight = shut?.second ?: 0.05f, headYaw = if (chinDown) 2.3f else 0f,
            headPitch = pitch + if (chinDown) -5.7f else 0f, headRoll = 0f, headZ = (if (chinDown) 43.9f else 45f) * (1 + place.distance),
            faceX = place.faceX + if (chinDown) 0.01f else 0f, faceY = place.faceY + if (chinDown) -0.02f else 0f, irisDiameterPx = 12f, faceLuma = Float.NaN, qualityFlags = QualityFlags.NONE,
        )
    }
}

/** Voz de mentira: guarda o que falou e quando. */
class FakeVoice(private val clock: Clock) : VoiceOutput {
    class Said(val text: String, val rate: Float, val pitch: Float, val fromMillis: Long, var toMillis: Long? = null)

    override val state = MutableStateFlow(VoiceState.READY)
    val said = mutableListOf<Said>()
    val beeps = mutableListOf<Beep>()
    var attentions = 0

    /** Quando o som curto saiu pelo canal de alarme. */
    val alarmCalls = mutableListOf<Long>()
    var heard = true
    var hangs = false

    /** Cancelada, volta como se tivesse acabado, em vez de propagar o cancelamento. */
    var swallowsCancel = false
    var failure: (() -> Throwable)? = null
    val texts get() = said.map { it.text }

    /** O que a pessoa falou, sem a orientação, que sai mais rápida. */
    val phrases get() = said.filter { it.rate == 1f }.map { it.text }

    override suspend fun say(text: String, rate: Float, pitch: Float): Boolean {
        failure?.let { throw it() }
        val entry = Said(text, rate, pitch, clock.nowNanos() / 1_000_000L)
        said += entry
        try {
            if (hangs) awaitCancellation()
            delay((250 + 65 * text.length / rate).toLong())
        } catch (e: CancellationException) {
            if (!swallowsCancel) throw e
        } finally {
            entry.toMillis = clock.nowNanos() / 1_000_000L
        }
        return heard
    }

    override suspend fun attentionOnAlarm() {
        alarmCalls += clock.nowNanos() / 1_000_000L
        delay(600)
    }

    override suspend fun attention() {
        attentions++
        delay(600)
    }

    override fun beep(beep: Beep) {
        failure?.let { throw it() }
        beeps += beep
    }
}

class FakeDisk : CalibrationRepository {
    val stored = mutableMapOf<CalibrationKey, StoredCalibration>()
    var failure: (() -> Throwable)? = null
    var hangs = false

    /** Quanto demora cada leitura. */
    var delayMillis = 0L

    override suspend fun load(key: CalibrationKey): StoredCalibration? {
        if (hangs) awaitCancellation()
        delay(delayMillis)
        failure?.let { throw it() }
        return stored[key]
    }

    override suspend fun save(key: CalibrationKey, value: StoredCalibration) {
        failure?.let { throw it() }
        stored[key] = value
    }

    override suspend fun clearAll() = stored.clear()
}

/** Aparelho de mentira: na tomada, com carga, frio e com som. */
class FakeDevice : DevicePort {
    var reading = DeviceReading(batteryPercent = 80, plugged = true, overheated = false, alarmMuted = false, totalSilence = false, voiceMuted = false)
    var failure: (() -> Throwable)? = null

    /** `false` = o volume não sai do lugar, como com o Não Perturbe calando os alarmes. */
    var obeys = true
    var reads = 0

    /** Da campainha, de 0 a 10. */
    var bellVolume = 3

    var bellRaises = 0

    override fun read(): DeviceReading {
        reads++
        failure?.let { throw it() }
        return reading
    }

    override fun raiseMutedVolumes() {
        failure?.let { throw it() }
        if (obeys) reading = reading.copy(alarmMuted = false, voiceMuted = false)
    }

    override fun raiseBellVolume() {
        failure?.let { throw it() }
        bellRaises++
        if (!obeys) return
        bellVolume = if (bellVolume < 7 || reading.alarmMuted == true) 7 else 10
        reading = reading.copy(alarmMuted = false)
    }

    override fun isBellAtMaximum(): Boolean? {
        failure?.let { throw it() }
        return bellVolume == 10
    }
}

/** O sensor de luz: manda [value] ao ligar e a cada mudança. Conta quantos estão ligados. */
class FakeLight : LightPort {
    val value = MutableStateFlow(300f)

    /** Celular sem sensor: o fluxo acaba sem mandar nada. */
    var missing = false
    var failure: (() -> Throwable)? = null
    var on = 0
    var mostOn = 0
    override val lux: Flow<Float> = flow {
        if (missing) return@flow
        on++
        mostOn = maxOf(mostOn, on)
        try {
            value.collect { now ->
                failure?.let { throw it() }
                emit(now)
            }
        } finally {
            on--
        }
    }
}

/** O arquivo das falhas, que fica de um processo para o outro, e a hora do dia. */
class FakeFailureFile : FailureFile {
    var text: String? = null
    var now = 1_798_000_000_000L
    override fun read(): String? = text
    override fun write(text: String) { this.text = text }
}

/** Os arquivos da tela do Android: o que foi gravado em cada endereço, e como o app que os serve falha. */
class FakeCopyFiles : CopyFiles {
    val files = mutableMapOf<String, ByteArray>()
    var failure: (() -> Throwable)? = null
    var hangs = false
    var delayMillis = 0L

    /** O que de fato fica gravado: disco cheio, sobra do arquivo antigo. */
    var stored: (ByteArray) -> ByteArray = { it }

    private suspend fun answer() {
        if (hangs) awaitCancellation()
        delay(delayMillis)
        failure?.let { throw it() }
    }

    override suspend fun read(place: String, limit: Int): ByteArray {
        answer()
        return files.getValue(place).let { it.copyOf(minOf(it.size, limit)) }
    }

    override suspend fun write(place: String, bytes: ByteArray) {
        answer()
        files[place] = stored(bytes)
    }
}

/** O app inteiro sem Android: [AppController] com câmera, voz, disco e campainha de mentira. */
@OptIn(ExperimentalCoroutinesApi::class)
class AppRig(
    private val test: TestScope,
    val disk: FakeDisk = FakeDisk(),
    val settings: SettingsRepository = FakeSettingsRepository(),
    phrases: PhraseRepository = FakePhraseRepository(),
    val bell: FakeBell = FakeBell(),
    bellPort: BellPort = bell,
    val words: LearnedWordsRepository = FakeLearnedWordsRepository(),
    background: CoroutineContext? = null,
    drafts: DraftRepository = FakeDraftRepository(),
    failures: FakeFailureFile = FakeFailureFile(),
    files: CopyFiles = FakeCopyFiles(),
) {
    val clock = Clock { (1_000_000L + test.testScheduler.currentTime) * 1_000_000L }
    val camera = FakeCamera(clock)
    val voice = FakeVoice(clock)
    val device = FakeDevice()
    val light = FakeLight()
    val events = mutableListOf<EventCode>()
    val uncaught = mutableListOf<Throwable>()
    private val log = CountingLog(object : SafeLog {
        override fun event(code: EventCode, v1: Long, v2: Long, v3: Long) { events += code }
    })
    val scope = CoroutineScope(
        SupervisorJob() + StandardTestDispatcher(test.testScheduler) + CoroutineExceptionHandler { _, e -> uncaught += e },
    )
    val app = AppController(phrases, settings, disk, bellPort, voice, camera, clock, scope, log, words, drafts, background ?: StandardTestDispatcher(test.testScheduler), device, FailureHistory(failures) { failures.now }, files, { "2027-01-01" }, light)
    val state: AppUiState get() = app.state.value

    fun open(permission: Boolean = true) {
        app.onVisible(true)
        app.onCameraPermission(permission)
        pass(1_500)
    }

    fun pass(millis: Long) {
        test.advanceTimeBy(millis)
        test.runCurrent()
    }

    /** Anda até [until], no máximo [limit] ms; devolve quanto levou. */
    fun passUntil(limit: Long, until: () -> Boolean): Long {
        var spent = 0L
        while (spent < limit && !until()) { pass(20); spent += 20 }
        return spent
    }

    fun look(at: Direction, millis: Long) {
        camera.look = { at }
        pass(millis)
    }

    /** A pessoa olha para onde a trava pede, e para o meio quando ela não pede nada. */
    fun follow() {
        camera.look = { app.position.value?.look ?: Direction.CENTER }
    }

    /** Toca em Calibrar e a pessoa segue os alvos. */
    fun calibrate(): Long {
        camera.look = { state.calibration?.step ?: Direction.CENTER }
        app.act(UiAction.StartCalibration)
        return passUntil(60_000) { state.calibration == null }
    }
}

fun appTest(
    disk: FakeDisk = FakeDisk(),
    settings: SettingsRepository = FakeSettingsRepository(),
    bell: FakeBell = FakeBell(),
    bellPort: BellPort = bell,
    words: LearnedWordsRepository = FakeLearnedWordsRepository(),
    background: CoroutineContext? = null,
    phrases: PhraseRepository = FakePhraseRepository(),
    drafts: DraftRepository = FakeDraftRepository(),
    failures: FakeFailureFile = FakeFailureFile(),
    files: CopyFiles = FakeCopyFiles(),
    body: suspend AppRig.() -> Unit,
) = runTest {
    val rig = AppRig(this, disk, settings, phrases, bell, bellPort, words, background, drafts, failures, files)
    try {
        rig.body()
    } finally {
        rig.scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
    }
}
