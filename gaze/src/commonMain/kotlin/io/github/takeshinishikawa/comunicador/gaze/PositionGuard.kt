package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures

/** O que a tela mostra com o olhar travado. Lados e molde de quem olha para a tela. */
data class PositionScene(
    val message: String,
    /** Para onde a pessoa olha agora: [Direction.CENTER] ou [Direction.UP]; `null` = nenhum ponto, só o guia. */
    val look: Direction? = null,
    /** Onde o rosto tem de aparecer e onde ele está; [outline] `null` sem rosto. */
    val mold: FaceOval? = null,
    val outline: FaceOval? = null,
    /** Para onde levar o **celular**; nunca contradiz a última correção falada. */
    val arrow: PhoneSide? = null,
)

/**
 * A trava de posição do **app**: com o celular ou o rosto fora do lugar da calibração, o centro é lido como um lado e o app falaria
 * sozinho (A56, 27/12/2026). Decide quando o olhar para de valer, chama ajuda e devolve o olhar com um acerto **sem mãos**. Sem tela,
 * áudio nem corrotina, no molde de [CalibrationGuide]: quem usa entrega quadros e tempo, faz o que [Output] pede e mostra [scene].
 *
 * 1. Fora de [PositionLimits.LEAVE] por [Config.leaveMillis]: [suspended], em silêncio. Voltou logo: segue como se nada.
 * 2. Fora por [Config.lockMillis]: [locked] e avisa.
 * 3. **Acerto:** dentro de [PositionLimits.RECENTER] e parado, a pessoa olha o meio ([CenterReading]), depois para cima, e volta ao meio.
 *    Só o centro muda. **Um olhar só não prova nada** (ela pode ter virado para uma visita). CIMA mostra que está atendendo; a volta
 *    ao meio, que o "meio" medido era o meio: quem olhava para baixo leria CIMA ao olhar a tela, e o app diria "Sim" sozinho.
 * 4. Longe demais, sem parar, ou acerto que falhou: chama o cuidador e guia o celular ([PhoneGuide]). Repete com intervalo.
 * 5. De volta ao lugar da calibração, ou ao do último acerto, a qualquer hora: destrava sozinho.
 *
 * **Nada fica preso nem insiste sem fim:** toda espera tem limite; entre dois avisos cabem poucas tentativas de acerto e um tempo de bipe.
 * O que é refeito vale só em RAM. Tempos do roteiro por `nowNanos` (`Clock`), coleta do olhar por `tsNanos`; uma thread por vez.
 */
class PositionGuard(private val output: Output, private val config: Config = Config()) {
    /** O que a trava manda fazer. Nenhuma chamada pode reentrar aqui antes de voltar. */
    interface Output {
        /**
         * Fala [text], com o som que chama o cuidador antes se [attention], e no fim (ou na falha) chama [speechEnded] com o mesmo [id].
         * Corta a fala anterior da trava.
         */
        fun say(id: Int, text: String, attention: Boolean)

        /** Para a fala da trava. */
        fun stopVoice()
        fun beep(beep: Beep)

        /** O olhar volta a valer, lido por [calibration]: estimador novo, nada do que havia antes. Nunca vai para o disco. */
        fun resume(calibration: DirectionCalibration)
    }

    enum class Beep {
        /** Enquanto o celular anda: mais rápido perto do lugar. */
        GUIDE,

        /** Um olhar do acerto foi lido. */
        SEEN,

        /** O olhar voltou a valer. */
        BACK,
    }

    data class Config(
        val leaveMillis: Long = 100L,
        val lockMillis: Long = 1_000L,
        val backMillis: Long = 300L,
        /** Celular e rosto parados antes do acerto. */
        val settleMillis: Long = 1_500L,
        /** Do fim da fala ao começo da leitura, e o mínimo para ler a tela quando nenhuma voz falou. */
        val afterSpeechMillis: Long = 200L,
        val readMillis: Long = 1_800L,
        val centerMillis: Long = 800L,
        val confirmMillis: Long = 300L,
        /** Limite de cada olhar pedido. */
        val lookLimitMillis: Long = 3_500L,
        /** Centro novo e CIMA no máximo a tantos lados calibrados do centro. */
        val maxSides: Float = 2f,
        /** Depois do bipe de CIMA quase todos voltam ao meio sozinhos; só depois disto a voz pede. */
        val returnHintMillis: Long = 1_500L,
        /** Saiu do lugar por tanto durante o acerto: não vale. */
        val movedMillis: Long = 300L,
        /** Do primeiro aviso ao chamado, se nada se resolveu. */
        val firstCallMillis: Long = 4_000L,
        /** Entre chamados: os [soonCalls] primeiros intervalos, os seguintes, e todos com o app em pausa. */
        val soonMillis: Long = 30_000L,
        val soonCalls: Int = 4,
        val laterMillis: Long = 120_000L,
        val pausedMillis: Long = 300_000L,
        /** Acertos tentados entre dois chamados porque a posição mudou de novo. */
        val extraTries: Int = 3,
        /** Correção falada: silêncio antes dela. Bipe e correções somam no máximo [guideMillis] por chamado ou toque. */
        val cueMillis: Long = 4_000L,
        val guideMillis: Long = 25_000L,
        /** Silêncio depois de um toque: alguém está mexendo. */
        val touchMillis: Long = 3_000L,
        /**
         * Quem vira e volta: saiu de novo até [relapseMillis] depois de voltar sozinho, o aviso (e o acerto) espera [relapseWaitMillis];
         * da 3ª vez seguida em diante, [relapseLongWaitMillis].
         */
        val relapseMillis: Long = 60_000L,
        val relapseWaitMillis: Long = 4_000L,
        val relapseLongWaitMillis: Long = 8_000L,
        /** Fala que não termina: desiste dela. Enquanto nenhuma terminar, as próximas só têm [hungSpeechLimitMillis]. */
        val speechLimitMillis: Long = 10_000L,
        val hungSpeechLimitMillis: Long = 3_000L,
        /** Sem quadro por tanto, nada do que vinha sendo contado vale. */
        val frameGapMillis: Long = 500L,
    ) {
        init {
            require(leaveMillis in 0..lockMillis && backMillis > 0 && settleMillis > 0) { "tempos da trava inválidos" }
            require(centerMillis > 0 && confirmMillis > 0 && lookLimitMillis > centerMillis && maxSides > 0f) { "acerto inválido" }
            require(minOf(soonMillis, laterMillis, pausedMillis) > guideMillis && extraTries >= 0) { "avisos em rajada" }
        }
    }

    private enum class State { OFF, NO_REFERENCE, IN_PLACE, AWAY, LOCKED }

    private enum class Step { WAITING, CENTER, UP, RETURN }

    private class Place(val calibration: DirectionCalibration) {
        val pose = checkNotNull(calibration.neutralPose)
    }

    // region O que quem usa informa

    /** A campainha toca: silêncio, e nada de acerto. */
    var bellRinging = false

    /** A pessoa está falando (ou alguém tocou numa frase): a trava espera a vez. */
    var personSpeaking = false

    /** Uma tela em que os avisos atrapalham quem está mexendo (Ritmo). */
    var adjusting = false

    /** App em pausa: os avisos se espaçam. */
    var paused = false

    /** Calibração em curso: a trava some e não ouve quadros. Cancelada, volta como estava; pronta, chame [watch]. */
    var calibrating = false
        set(value) {
            if (field == value) return
            field = value
            interrupt()
        }

    // endregion

    private var state = State.OFF
    private var original: Place? = null
    private var adjusted: Place? = null
    private var current: Place? = null

    private var lastFrame: FaceFeatures? = null
    private var lastFrameAt = NONE
    private var outSince = NONE
    private var backSince = NONE
    private var backTo: Place? = null
    private var selfReturnAt = NONE
    private var relapses = 0
    private val still = StillPose()
    private var stirredAt = NONE
    private var movingAt = NONE

    // Trava.
    private var step = Step.WAITING
    private var guide: PhoneGuide? = null
    private var lockedAt = 0L
    private var announced = false
    private var calls = 0
    private var callNow = false
    private var quietSince = 0L
    private var touchedAt = NONE
    private var failed = false

    // Acerto.
    private var due = false
    private var triesLeft = 0
    private var retried = false
    private var triedAt: NeutralPose? = null
    private var anchor: NeutralPose? = null
    private var movedSince = NONE
    private var center: CenterReading? = null
    private var candidate: DirectionCalibration? = null
    private var reading: CalibratedDirectionEstimator? = null
    private var heldSince = NONE
    private var hinted = false

    // Voz e bipe.
    private var speechId = 0
    private var speaking = false
    private var speechAt = 0L
    private var spokeAt = 0L
    private var cueing = false
    private var beginAt = NONE
    private var voiceHung = false
    private var guideLeft = 0L
    private var guideAt = NONE
    private var beepAt = NONE
    private var said: PhoneSide? = null

    /** O olhar não vale agora: nem escolha, nem campainha. Consulte depois de [onFrame], no mesmo quadro. */
    val suspended: Boolean get() = state != State.OFF && state != State.IN_PLACE

    /** Suspenso há mais que um instante: a voz avisa e há [scene]. A faixa de estado não espera por isto: muda já com [suspended]. */
    val locked: Boolean get() = state == State.LOCKED

    /** A calibração que vale: a original ou a do último acerto; `null` sem nenhuma. */
    val calibration: DirectionCalibration? get() = current?.calibration

    /** Vários acertos não deram: vale oferecer calibrar de novo. */
    val suggestsCalibration: Boolean get() = locked && failed

    /** O que desenhar; `null` se não está travado. Monte só quando for desenhar. */
    val scene: PositionScene? get() = when {
        state != State.LOCKED || calibrating -> null
        step == Step.UP -> PositionScene("Olhe para cima.", Direction.UP)
        step != Step.WAITING -> PositionScene("Olhe para o meio.", Direction.CENTER)
        else -> guide?.let { g ->
            PositionScene(
                if (failed) "$CALL_TEXT Se não voltar, calibre de novo." else CALL_TEXT,
                mold = FaceOval.mold(g.target), outline = FaceOval.outline(g), arrow = arrow(g),
            )
        }
    }

    /**
     * Vigia a posição de [calibration] a partir de agora; `null` = não há calibração. Esquece trava e acertos anteriores e cala a
     * trava. Sem posição guardada ([CalibrationGuide.isUsable]) não há como vigiar: o olhar fica suspenso.
     */
    fun watch(calibration: DirectionCalibration?) {
        interrupt()
        original = calibration?.takeIf { it.neutralPose?.isUsable == true }?.let(::Place)
        adjusted = null
        current = original
        selfReturnAt = NONE
        state = if (calibration == null) State.OFF else if (original == null) State.NO_REFERENCE else State.IN_PLACE
        forgetFrames()
    }

    /** Alguém tocou na tela. */
    fun touched(nowNanos: Long) {
        touchedAt = nowNanos
        refill()
    }

    /** Larga a fala e o acerto em curso e continua travado: segundo plano, ou quem usa precisa da voz. */
    fun interrupt() {
        hush()
        if (step != Step.WAITING) abandon()
        forgetFrames()
    }

    /** A fala [id] acabou; [heard] = alguma voz falou. Notícia de fala antiga é ignorada. */
    fun speechEnded(id: Int, heard: Boolean, nowNanos: Long) {
        if (id != speechId || !speaking) return
        voiceHung = false
        endSpeech(if (heard) nowNanos else maxOf(nowNanos, speechAt + config.readMillis * MILLI), nowNanos)
    }

    /** Antes do estimador: neste mesmo quadro [suspended] já diz se ele serve. */
    fun onFrame(f: FaceFeatures, nowNanos: Long) {
        if (calibrating || original == null) return
        if (lastFrameAt != NONE && nowNanos - lastFrameAt > config.frameGapMillis * MILLI) forgetFrames()
        lastFrame = f
        lastFrameAt = nowNanos
        if (still.update(f, nowNanos)) {
            // Sair da faixa uma vez pode ser tremor; duas seguidas é alguém levando o celular.
            if (lasts(stirredAt, nowNanos, MOVING_MILLIS)) movingAt = nowNanos
            stirredAt = nowNanos
        }
        if (state == State.IN_PLACE) leave(f, nowNanos) else comeBack(f, nowNanos)
        if (state == State.LOCKED) {
            guide?.update(f)
            if (step != Step.WAITING && !blocked) adjust(f, nowNanos)
        }
        onTick(nowNanos)
    }

    /** O tempo andou, com ou sem quadros: chame a cada ~100–250 ms. */
    fun onTick(nowNanos: Long) {
        if (calibrating || state != State.LOCKED) return
        if (blocked) { // a vez é de outra voz, ou de quem está ajustando: o que faltava vem depois
            hush()
            if (step != Step.WAITING) abandon()
            return
        }
        val limit = if (voiceHung) config.hungSpeechLimitMillis else config.speechLimitMillis
        if (speaking && nowNanos - speechAt >= limit * MILLI) {
            voiceHung = true
            hush()
            endSpeech(nowNanos, nowNanos)
        }
        if (step == Step.WAITING) waitOrCall(nowNanos) else checkLimits(nowNanos)
    }

    private val blocked: Boolean get() = bellRinging || personSpeaking || adjusting

    // region No lugar ou fora dele

    private fun leave(f: FaceFeatures, now: Long) {
        val here = checkNotNull(current)
        // Sem rosto não há o que ler, nem prova de que saiu.
        if (!f.facePresent || PositionChange.isWithin(PositionLimits.LEAVE, f, here.pose)) {
            outSince = NONE
            return
        }
        if (outSince == NONE) outSince = now
        if (lasted(outSince, now, config.leaveMillis)) {
            state = State.AWAY
            backSince = NONE
        }
    }

    private fun comeBack(f: FaceFeatures, now: Long) {
        val place = placeOf(f)
        if (place == null || place !== backTo) backSince = NONE
        backTo = place
        if (place != null) {
            if (backSince == NONE) backSince = now
            if (lasted(backSince, now, config.backMillis)) returned(place, now)
            return
        }
        if (state != State.AWAY) return
        // Saiu e não se viu voltar: rosto que pisca ou some não recomeça a conta, senão o olhar ficaria parado sem ninguém saber.
        if (outSince == NONE) outSince = now
        if (lasted(outSince, now, config.lockMillis)) lock(now)
    }

    /** O lugar conhecido em que este quadro está: o que vale agora, senão o da calibração, senão o do último acerto. */
    private fun placeOf(f: FaceFeatures): Place? {
        val now = current
        if (now != null && isBack(f, now)) return now
        return original?.takeIf { isBack(f, it) } ?: adjusted?.takeIf { isBack(f, it) }
    }

    private fun isBack(f: FaceFeatures, place: Place) = PositionChange.isWithin(PositionLimits.BACK, f, place.pose)

    private fun returned(place: Place, now: Long) {
        val told = state == State.LOCKED && announced
        if (state == State.LOCKED) selfReturnAt = now
        val same = state == State.AWAY && place === current
        resume(place)
        if (!same) output.resume(place.calibration)
        if (told && !blocked) output.beep(Beep.BACK)
    }

    private fun resume(place: Place) {
        hush()
        current = place
        state = State.IN_PLACE
        step = Step.WAITING
        outSince = NONE
        backSince = NONE
        center = null
        candidate = null
        reading = null
        guide = null
    }

    private fun lock(now: Long) {
        state = State.LOCKED
        step = Step.WAITING
        lockedAt = now
        relapses = if (lasts(selfReturnAt, now, config.relapseMillis)) relapses + 1 else 0
        quietSince = now
        announced = false
        calls = 0
        callNow = false
        failed = false
        retried = false
        due = true
        triedAt = null
        said = null
        beginAt = NONE
        beepAt = NONE
        guideAt = NONE
        refill()
        guide = PhonePose.of(checkNotNull(original).pose)?.let { PhoneGuide(GuideTarget.middle(it)) }
    }

    private fun refill() {
        triesLeft = config.extraTries
        guideLeft = config.guideMillis * MILLI
    }

    private fun forgetFrames() {
        lastFrame = null
        lastFrameAt = NONE
        outSince = NONE
        backSince = NONE
        backTo = null
        movedSince = NONE
        heldSince = NONE
        still.reset()
        stirredAt = NONE
        movingAt = NONE
    }

    // endregion

    // region Avisos

    private fun waitOrCall(now: Long) {
        if (speaking || now < beginAt || lasts(touchedAt, now, config.touchMillis)) return
        val near = seesNow(now) && PositionChange.isWithin(PositionLimits.RECENTER, checkNotNull(lastFrame), checkNotNull(original).pose)
        if (!announced) {
            val wait = if (relapses == 0) 0L else if (relapses <= 2) config.relapseWaitMillis else config.relapseLongWaitMillis
            if (now - lockedAt < wait * MILLI) return
            if (near) say(MOVED_TEXT, now) else call(now)
            announced = true
            return
        }
        when {
            near && canTry(now) -> askCenter(ASK_CENTER, now)
            callNow || now - quietSince >= callGapMillis() * MILLI -> call(now)
            else -> lead(near, now)
        }
    }

    private fun callGapMillis(): Long = when {
        calls == 0 -> config.firstCallMillis
        paused -> config.pausedMillis
        calls <= config.soonCalls -> config.soonMillis
        else -> config.laterMillis
    }

    /** Chama o cuidador. Cada chamado dá direito a mais um acerto. */
    private fun call(now: Long) {
        calls++
        callNow = false
        due = true
        said = null
        quietSince = now
        refill()
        say(CALL_TEXT, now, attention = true)
    }

    /** Bipe e correções, só enquanto o celular anda. */
    private fun lead(near: Boolean, now: Long) {
        val g = guide ?: return
        if (calls == 0) return // ainda não chamou ninguém
        val before = guideAt
        guideAt = now
        // Parou fora do lugar: ainda cabe uma correção.
        if (!seesNow(now) || !lasts(movingAt, now, MOVING_MILLIS + config.cueMillis) || guideLeft <= 0) return
        if (before != NONE) guideLeft -= (now - before).coerceIn(0L, config.frameGapMillis * MILLI)
        val cue = cueTo(checkNotNull(lastFrame), g, checkNotNull(original).pose)
        if (!near && cue != null && now - spokeAt >= config.cueMillis * MILLI) {
            said = cue.side
            cueing = true
            return say(cue.text, now)
        }
        if (lasts(movingAt, now, MOVING_MILLIS) && (beepAt == NONE || now - beepAt >= beepGapNanos(if (near) g.error else maxOf(g.error, NOT_YET_ERROR)))) {
            beepAt = now
            output.beep(Beep.GUIDE)
        }
    }

    private fun arrow(g: PhoneGuide): PhoneSide? {
        val f = lastFrame ?: return null
        val from = checkNotNull(original).pose
        if (PositionChange.isWithin(PositionLimits.RECENTER, f, from)) return null
        val side = cueTo(f, g, from)?.side
        return side.takeIf { said == null || side != checkNotNull(said).opposite }
    }

    private fun beepGapNanos(error: Float): Long =
        ((NEAR_BEEP_MILLIS + (FAR_BEEP_MILLIS - NEAR_BEEP_MILLIS) * ((error - 1f) / (FAR_ERROR - 1f)).coerceIn(0f, 1f)) * MILLI).toLong()

    // endregion

    // region Acerto

    private fun canTry(now: Long): Boolean {
        if (still.millis(now) < config.settleMillis) return false
        val tried = triedAt
        return due || (triesLeft > 0 && (tried == null || !PositionChange.isWithin(PositionLimits.LEAVE, checkNotNull(lastFrame), tried)))
    }

    private fun askCenter(text: String, now: Long) {
        if (due) due = false else triesLeft--
        val f = checkNotNull(lastFrame)
        anchor = NeutralPose(f.headYaw, f.headPitch, f.headZ, f.faceX, f.faceY)
        movedSince = NONE
        candidate = null
        reading = null
        center = CenterReading(checkNotNull(original).calibration, config.centerMillis, config.maxSides)
        step = Step.CENTER
        say(text, now)
    }

    private fun adjust(f: FaceFeatures, now: Long) {
        val inPlace = !f.facePresent || (PositionChange.isWithin(PositionLimits.LEAVE, f, checkNotNull(anchor)) &&
            PositionChange.isWithin(PositionLimits.RECENTER, f, checkNotNull(original).pose))
        if (inPlace) movedSince = NONE else if (movedSince == NONE) movedSince = now
        if (lasted(movedSince, now, config.movedMillis)) {
            hush()
            return abandon()
        }
        val ready = !speaking && now >= beginAt
        if (step == Step.CENTER) {
            if (ready && checkNotNull(center).update(f)) onCenter(now)
            return
        }
        val gaze = checkNotNull(reading)
        val direction = gaze.update(f).direction
        val wanted = if (step == Step.UP) direction == Direction.UP && gaze.lastNormalizedVertical <= config.maxSides else direction == Direction.CENTER
        if (!ready || !wanted) heldSince = NONE else if (heldSince == NONE) heldSince = f.tsNanos
        if (!lasted(heldSince, f.tsNanos, config.confirmMillis)) return
        heldSince = NONE
        if (step == Step.RETURN) return accept(now)
        output.beep(Beep.SEEN)
        step = Step.RETURN
        hinted = false
        beginAt = now
    }

    private fun onCenter(now: Long) {
        val new = checkNotNull(center).result() ?: return fail(now)
        candidate = new
        reading = AppDirectionReading.estimator(new)
        heldSince = NONE
        output.beep(Beep.SEEN)
        step = Step.UP
        say("Agora para cima.", now)
    }

    private fun accept(now: Long) {
        val place = Place(checkNotNull(candidate))
        adjusted = place
        resume(place)
        output.resume(place.calibration)
        output.beep(Beep.BACK)
        output.say(++speechId, "Pronto.", attention = false) // o fim desta não interessa a ninguém
    }

    private fun checkLimits(now: Long) {
        if (speaking || beginAt == NONE) return
        if (step == Step.RETURN && !hinted) {
            if (now - beginAt >= config.returnHintMillis * MILLI) {
                hinted = true
                say("E de volta ao meio.", now)
            }
        } else if (now - beginAt >= config.lookLimitMillis * MILLI) {
            fail(now)
        }
    }

    /** O olhar não veio, ou veio onde não podia. A primeira vez pede de novo; a segunda, e as seguintes, ficam para o cuidador. */
    private fun fail(now: Long) {
        if (!seesNow(now)) return abandon() // sem rosto ou sem câmera não foi o olhar que falhou
        if (!retried && calls == 0) {
            retried = true
            due = true
            return askCenter("De novo. $ASK_CENTER", now)
        }
        failed = true
        abandon()
        triedAt = anchor
        quietSince = now
        if (calls == 0) callNow = true
    }

    /** Não terminou por motivo que não é o olhar da pessoa: ao parar de novo, tenta outra vez, se ainda couber. */
    private fun abandon() {
        step = Step.WAITING
        center = null
        candidate = null
        reading = null
        triedAt = null
        beginAt = NONE
    }

    // endregion

    private fun say(text: String, now: Long, attention: Boolean = false) {
        speaking = true
        speechAt = now
        beginAt = NONE
        output.say(++speechId, text, attention)
    }

    private fun endSpeech(readUntil: Long, now: Long) {
        speaking = false
        spokeAt = now
        // A correção não adia o próximo chamado, e gasta o tempo do guia.
        if (cueing) guideLeft -= now - speechAt else quietSince = now
        cueing = false
        beginAt = readUntil + config.afterSpeechMillis * MILLI
    }

    private fun hush() {
        if (!speaking) return
        speaking = false
        cueing = false
        speechId++
        output.stopVoice()
    }

    /** Há rosto com pose num quadro recente. */
    private fun seesNow(now: Long): Boolean =
        still.seesFace && lastFrame != null && now - lastFrameAt <= config.frameGapMillis * MILLI

    /** Aconteceu há menos de [millis]? */
    private fun lasts(at: Long, now: Long, millis: Long) = at != NONE && now - at < millis * MILLI

    private fun lasted(since: Long, now: Long, millis: Long) = since != NONE && now - since >= millis * MILLI

    internal companion object {
        const val NONE = Long.MIN_VALUE
        const val MILLI = 1_000_000L
        const val MOVED_TEXT = "O celular saiu do lugar."
        const val CALL_TEXT = "$MOVED_TEXT Ponha na frente do rosto."
        const val ASK_CENTER = "Olhe para o meio."

        /** Fora de [PositionLimits.RECENTER] o bipe nunca é o de quem chegou. */
        const val NOT_YET_ERROR = 2f

        /** Mexeu há menos que isto: ainda está andando. */
        const val MOVING_MILLIS = 1_500L

        // Os mesmos do teste do olhar.
        const val NEAR_BEEP_MILLIS = 200f
        const val FAR_BEEP_MILLIS = 900f
        const val FAR_ERROR = 5f

        /**
         * O que falta para o acerto caber, fora de [PositionLimits.RECENTER]. O molde confere giro e posição um a um, e `H − K` é a soma
         * deles: na altura (15° de giro + ~5,6° de posição) o molde encaixa onde o acerto ainda recusa, e aí o celular sobe ou desce.
         */
        fun cueTo(f: FaceFeatures, guide: PhoneGuide, from: NeutralPose): PhoneCue? = guide.cue ?: when {
            !PhonePose.hasPose(f) || PositionChange.isWithin(PositionLimits.RECENTER, f, from) -> null
            PositionChange.heightDegrees(f, from) > 0f -> PhoneCue.UP
            else -> PhoneCue.DOWN
        }

        val PhoneCue.side: PhoneSide? get() = when (this) {
            PhoneCue.RIGHT -> PhoneSide.RIGHT
            PhoneCue.LEFT -> PhoneSide.LEFT
            PhoneCue.UP -> PhoneSide.UP
            PhoneCue.DOWN -> PhoneSide.DOWN
            PhoneCue.CLOSER, PhoneCue.FARTHER, PhoneCue.DO_NOT_TURN -> null
        }

        val PhoneSide.opposite: PhoneSide get() = when (this) {
            PhoneSide.RIGHT -> PhoneSide.LEFT
            PhoneSide.LEFT -> PhoneSide.RIGHT
            PhoneSide.UP -> PhoneSide.DOWN
            PhoneSide.DOWN -> PhoneSide.UP
        }

        // O lado é o de quem olha para a tela: quem segura pode estar atrás dela.
        val PhoneCue.text: String get() = when (this) {
            PhoneCue.RIGHT -> "Mais para o lado direito de quem olha."
            PhoneCue.LEFT -> "Mais para o lado esquerdo de quem olha."
            PhoneCue.UP -> "Um pouco mais para cima."
            PhoneCue.DOWN -> "Um pouco mais para baixo."
            PhoneCue.CLOSER -> "Mais perto do rosto."
            PhoneCue.FARTHER -> "Mais longe do rosto."
            PhoneCue.DO_NOT_TURN -> "Volte a tela de frente para o rosto."
        }
    }
}
