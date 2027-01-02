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
 * 1. Fora de [PositionLimits.LEAVE] por [Config.leaveMillis]: [suspended], em silêncio. Voltou logo: item 5.
 * 2. Fora por [Config.lockMillis]: [locked] e avisa.
 * 3. **Acerto:** dentro de [PositionLimits.RECENTER] e parado, a pessoa olha o meio ([CenterReading]), depois para cima, e volta ao meio.
 *    Só o centro muda. **Um olhar só não prova nada** (ela pode ter virado para uma visita). CIMA mostra que está atendendo; a volta
 *    ao meio, que o "meio" medido era o meio: quem olhava para baixo leria CIMA ao olhar a tela, e o app diria "Sim" sozinho.
 * 4. Longe demais, sem parar, ou acerto que falhou: chama o cuidador e guia o celular ([PhoneGuide]). Repete com intervalo.
 * 5. De volta ao lugar da calibração, ou ao do último acerto, a qualquer hora: deixa de estar fora, mas fica **em dúvida**.
 *
 * **A posição só tira o olhar; quem devolve é o olho.** O mesmo lugar não garante o mesmo centro: nas gravações do A56, dentro de
 * [PositionLimits.BACK], o meio foi lido a até 0,8 lado do centro (mediana); em simulação, 0,95 de CIMA fala "Sim" e toca a campainha. Em dúvida ([checkingCenter]) o olhar segue suspenso, sem dizer que o celular saiu:
 * - entra quem voltou ao lugar, quem abre com calibração guardada ([watch]), quem há segundos não passa pelo meio ([doubtCenter]) e quem
 *   ficou sem ser visto ([unwatched], [Config.unseenMillis]): ninguém sabe o que mudou enquanto isso;
 * - [Config.checkMillis] lendo o meio pela calibração do lugar bastam, em silêncio. É a direção lida, e não o olhar parado: quem treme não
 *   fica mudo. A sessão ainda leva 300 ms no meio para armar: uma olhada de 0,7 s para o outro lado do meio torto não escolhe nada;
 * - senão pede o meio. Perto do centro conhecido, vale; longe, é o centro torto, e segue o acerto do item 3;
 * - centro já visto ali só é trocado com CIMA e a volta **duas vezes**: quem vê TV às vezes imita uma, e trocar um centro certo pela TV faria
 *   o app falar sozinho. Já **provado** ([Config.proofMillis]), volta em [Config.provenCheckMillis], para quem vê TV e precisa da campainha, e o
 *   1º pedido é só do meio;
 * - de olhos fechados ninguém ouve pedido: a espera conta de quando o olho abriu;
 * - quem não atende (visita, TV) ouve o pedido espaçado, e **nunca** o aviso de que o celular saiu, nem o chamado ao cuidador.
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
        /** Em dúvida: tanto tempo seguido lendo o meio devolve o olhar. */
        val checkMillis: Long = 600L,
        val provenCheckMillis: Long = 300L,
        /** Tanto tempo seguido no meio prova o centro do lugar; uma olhada curta para o outro lado, não. */
        val proofMillis: Long = 3_000L,
        /** Em dúvida, o meio pedido saiu a até tantos lados do conhecido: ele está certo, e não é preciso pedir CIMA. */
        val sameCenterSides: Float = 0.3f,
        /** Em dúvida por ter saído um instante, ou por ter aberto agora: só pede depois disto. */
        val askWaitMillis: Long = 4_000L,
        /**
         * Entre pedidos em dúvida, também de uma dúvida para outra; do [soonAsks]º em diante, [laterMillis] (em pausa, depois do 1º, [pausedMillis]).
         * A conta só recomeça com o centro provado, um toque ou uma trava: uma olhada curta para a tela não traz a voz de volta ao ritmo do começo.
         */
        val askGapMillis: Long = 20_000L,
        val soonAsks: Int = 3,
        /** Em dúvida, só se pede a quem teve o olho visto aberto há menos que isto (cabe uma piscada). */
        val awakeMillis: Long = 500L,
        /** Tanto tempo sem rosto com posição, com o olhar valendo: na volta o centro é conferido. De olho fechado, a espera do pedido recomeça. */
        val unseenMillis: Long = 3_000L,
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
            require(provenCheckMillis in 1..checkMillis && checkMillis <= proofMillis && askGapMillis > lookLimitMillis && soonAsks > 0) { "dúvida inválida" }
            require(minOf(soonMillis, laterMillis, pausedMillis) > guideMillis && extraTries >= 0) { "avisos em rajada" }
        }
    }

    private enum class State { OFF, NO_REFERENCE, IN_PLACE, AWAY, LOCKED, DOUBT }

    private enum class Step { WAITING, CENTER, UP, RETURN }

    private class Place(val calibration: DirectionCalibration) {
        val pose = checkNotNull(calibration.neutralPose)

        /** O olho já mostrou o centro aqui ([Config.proofMillis], calibração ou acerto) desde a última vez que o celular ou o rosto saiu. */
        var proven = false

        /** Idem, só pelo mínimo ([Config.checkMillis]): com o meio torto, uma olhada longa para o outro lado também faz isto. */
        var seen = false
    }

    // region O que quem usa informa

    /** A campainha toca: silêncio, e nada de acerto. */
    var bellRinging = false

    /** A pessoa está falando (ou alguém tocou numa frase): a trava espera a vez. */
    var personSpeaking = false

    /** Uma tela em que os avisos atrapalham quem está mexendo (Ajustes). */
    var adjusting = false

    /** App em pausa: os avisos se espaçam. */
    var paused = false

    /** Só toque: a sessão não pede o meio, e a dúvida também não, menos a que continua uma trava. */
    var touchOnly = false

    /** Outra orientação está sendo dita: o pedido da dúvida espera por ela; a trava, não. */
    var guidanceSpeaking = false

    /** Calibração em curso: a trava some e não ouve quadros. Cancelada, volta em dúvida (ou travada, se estava); pronta, chame [watch]. */
    var calibrating = false
        set(value) {
            if (field == value) return
            field = value
            if (value) unwatched() else interrupt()
        }

    // endregion

    private var state = State.OFF
    private var original: Place? = null

    /** O que vale no lugar da calibração: ela, ou o centro refeito ali. */
    private var home: Place? = null
    private var adjusted: Place? = null
    private var current: Place? = null

    private var lastFrame: FaceFeatures? = null
    private var lastFrameAt = NONE

    /** Último quadro com rosto e posição; ao contrário de [lastFrameAt], uma lacuna não o apaga. */
    private var poseAt = NONE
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

    // Dúvida.
    private var check: CenterCheck? = null

    /** O olho aberto: desde quando, e a última vez. */
    private var awakeSince = NONE
    private var awakeAt = NONE
    private var fromLock = false
    private var askWait = 0L
    private var asks = 0
    private var askedAt = NONE

    /** Já se falou algo desde que o olhar parou: a volta tem bipe. */
    private var told = false

    /** O último olhar do acerto foi o pedido, ou não se sabe: não é prova do meio antigo. */
    private var following = false

    /** CIMA e a volta já vieram uma vez neste acerto. */
    private var again = false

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

    /** No lugar, mas sem prova de que o centro ainda é o centro. */
    val checkingCenter: Boolean get() = state == State.DOUBT

    /** Fora do lugar há mais que um instante: a voz avisa e há [scene]. A faixa de estado não espera por isto: muda já com [suspended]. */
    val locked: Boolean get() = state == State.LOCKED

    /** A calibração que vale: a original ou a do último acerto; `null` sem nenhuma. */
    val calibration: DirectionCalibration? get() = current?.calibration

    /** Vários acertos não deram: vale oferecer calibrar de novo. */
    val suggestsCalibration: Boolean get() = (locked || checkingCenter) && failed

    /** O que desenhar; `null` com o olhar valendo ou parado só por um instante. Monte só quando for desenhar. */
    val scene: PositionScene? get() = when {
        calibrating || (state != State.LOCKED && state != State.DOUBT) || (state == State.DOUBT && blocked) -> null
        step == Step.UP -> PositionScene("Olhe para cima.", Direction.UP)
        step != Step.WAITING || state == State.DOUBT -> PositionScene("Olhe para o meio.", Direction.CENTER)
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
     *
     * @param fresh acabou de ser medida. A que veio do disco, de um giro ou do segundo plano começa em dúvida: alguém mexeu no celular.
     */
    fun watch(calibration: DirectionCalibration?, fresh: Boolean = true) {
        interrupt()
        original = calibration?.takeIf { it.neutralPose?.isUsable == true }?.let(::Place)
        home = original
        adjusted = null
        selfReturnAt = NONE
        told = false
        asks = 0
        poseAt = NONE
        val here = original
        if (here == null) {
            current = null
            state = if (calibration == null) State.OFF else State.NO_REFERENCE
        } else {
            here.proven = fresh
            resume(here)
            if (!fresh) doubt(here, config.askWaitMillis)
        }
    }

    /** O olhar vale, mas há segundos não passa pelo meio: ou a pessoa olha para outro lugar, ou o meio dela já não é o da calibração. */
    fun doubtCenter() {
        if (state == State.IN_PLACE && !calibrating) doubt(checkNotNull(current), 0L)
    }

    /** A posição ficou, ou vai ficar, sem ser vista (segundo plano, calibração): o olhar que valia volta em dúvida e nada do que se provou vale. */
    fun unwatched() {
        interrupt()
        if (state != State.IN_PLACE && state != State.DOUBT) return
        val here = checkNotNull(current)
        here.proven = false
        here.seen = false
        if (state == State.IN_PLACE) doubt(here, config.askWaitMillis)
    }

    /** Alguém tocou na tela. */
    fun touched(nowNanos: Long) {
        touchedAt = nowNanos
        asks = minOf(asks, 1)
        refill()
    }

    /** Larga a fala e o acerto em curso e continua travado: quem usa precisa da voz. */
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
        if (PhonePose.hasPose(f)) {
            if (!locked && poseAt != NONE && !lasts(poseAt, nowNanos, config.unseenMillis)) unwatched()
            poseAt = nowNanos
        }
        lastFrame = f
        lastFrameAt = nowNanos
        if (still.update(f, nowNanos)) {
            // Sair da faixa uma vez pode ser tremor; duas seguidas é alguém levando o celular.
            if (lasts(stirredAt, nowNanos, MOVING_MILLIS)) movingAt = nowNanos
            stirredAt = nowNanos
        }
        if (state == State.IN_PLACE || state == State.DOUBT) leave(f, nowNanos) else comeBack(f, nowNanos)
        if (state == State.LOCKED) guide?.update(f)
        if ((state == State.LOCKED || state == State.DOUBT) && step != Step.WAITING && !blocked) adjust(f, nowNanos)
        if (state == State.DOUBT || state == State.IN_PLACE) check(f, nowNanos)
        onTick(nowNanos)
    }

    /** O tempo andou, com ou sem quadros: chame a cada ~100–250 ms. */
    fun onTick(nowNanos: Long) {
        if (calibrating || (state != State.LOCKED && state != State.DOUBT)) return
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
        if (step != Step.WAITING) return checkLimits(nowNanos)
        if (state == State.DOUBT) waitOrAsk(nowNanos) else waitOrCall(nowNanos)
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
            if (state == State.DOUBT) {
                hush()
                abandon()
            }
            state = State.AWAY
            here.proven = false
            here.seen = false
            check = null
            backSince = NONE
        }
    }

    private fun comeBack(f: FaceFeatures, now: Long) {
        if (step == Step.UP || step == Step.RETURN) return // o meio daqui já foi medido: terminar prova mais, e não corta a voz
        val place = placeOf(f)
        if (place == null || place !== backTo) backSince = NONE
        backTo = place
        if (place != null) {
            if (backSince == NONE) backSince = now
            if (lasted(backSince, now, config.backMillis)) backInPlace(place, now)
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
        return home?.takeIf { isBack(f, it) } ?: adjusted?.takeIf { isBack(f, it) }
    }

    private fun isBack(f: FaceFeatures, place: Place) = PositionChange.isWithin(PositionLimits.BACK, f, place.pose)

    private fun backInPlace(place: Place, now: Long) {
        if (state != State.LOCKED) return doubt(place, config.askWaitMillis)
        selfReturnAt = now
        if (announced) told = true
        val asking = step == Step.CENTER // o pedido em curso segue: é o mesmo
        doubt(place, maxOf(config.settleMillis, relapseWait()))
        if (asking) asked(now)
    }

    /** O olhar para até o olho mostrar que o centro de [place] ainda é o centro. */
    private fun doubt(place: Place, wait: Long) {
        fromLock = state == State.LOCKED
        if (step != Step.CENTER) hush()
        current = place
        state = State.DOUBT
        outSince = NONE
        backSince = NONE
        guide = null
        failed = asks >= config.soonAsks
        check = CenterCheck(AppDirectionReading.estimator(place.calibration))
        awakeSince = NONE
        awakeAt = NONE
        askWait = wait
    }

    /** O olho no meio devolve o olhar; ficando mais um pouco, prova o centro do lugar. */
    private fun check(f: FaceFeatures, now: Long) {
        val place = checkNotNull(current)
        // Subindo o olho a pedido, o meio torto para BAIXO seria lido como o meio certo. Lugar provado: só até a voz pedir a volta.
        val asked = (step == Step.UP || step == Step.RETURN) && following && !(hinted && place.proven)
        val eye = check ?: return
        val millis = eye.update(f, counts = !asked)
        if (eye.seesEye) {
            if (!lasts(awakeAt, now, config.unseenMillis)) awakeSince = now
            awakeAt = now
        }
        if (state == State.DOUBT && millis >= if (place.proven) config.provenCheckMillis else config.checkMillis) confirmed()
        if (millis < config.proofMillis) return
        place.proven = true
        asks = 0
        if (state == State.IN_PLACE) check = null
    }

    /** O centro conhecido está certo: vale como estava. */
    private fun confirmed() {
        val place = checkNotNull(current)
        place.seen = true
        val beeps = told && !blocked
        val counting = check
        resume(place)
        check = counting // segue contando até provar
        output.resume(place.calibration) // também no mesmo lugar: o estimador parado há minutos ainda estaria no lado de antes
        if (beeps) output.beep(Beep.BACK)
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
        check = null
        told = false
        failed = false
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
        asks = 0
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

    /** Em dúvida: pede o meio, espaçado, e nunca chama ninguém. */
    private fun waitOrAsk(now: Long) {
        if (!seesNow(now)) return
        if (!lasts(awakeAt, now, config.awakeMillis)) return // dorme ou descansa os olhos: não há a quem pedir
        if (speaking || now < beginAt || guidanceSpeaking || (touchOnly && !fromLock)) return
        if (lasts(touchedAt, now, config.touchMillis) || lasts(awakeSince, now, askWait)) return
        val due = if (fromLock && asks == 0) {
            still.millis(now) >= config.settleMillis || !lasts(awakeSince, now, askWait + config.askWaitMillis) // quem não para quieto também é atendido
        } else {
            !lasts(askedAt, now, askGapMillis())
        }
        if (!due) return
        askCenter(ASK_CENTER, now)
        asked(now)
    }

    private fun asked(now: Long) {
        askedAt = now
        told = true
        if (++asks >= config.soonAsks) failed = true
    }

    private fun askGapMillis(): Long = when {
        paused -> if (asks == 0) config.askGapMillis else config.pausedMillis
        else -> if (asks < config.soonAsks) config.askGapMillis else config.laterMillis
    }

    private fun relapseWait(): Long =
        if (relapses == 0) 0L else if (relapses <= 2) config.relapseWaitMillis else config.relapseLongWaitMillis

    private fun waitOrCall(now: Long) {
        if (speaking || now < beginAt || lasts(touchedAt, now, config.touchMillis)) return
        if (seesNow(now) && lasted(backSince, now, config.backMillis)) return // voltou: o próximo quadro cuida
        val near = seesNow(now) && PositionChange.isWithin(PositionLimits.RECENTER, checkNotNull(lastFrame), checkNotNull(original).pose)
        if (!announced) {
            if (now - lockedAt < relapseWait() * MILLI) return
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
        val known = if (state == State.DOUBT) current else original
        center = CenterReading(checkNotNull(known).calibration, config.centerMillis, config.maxSides)
        step = Step.CENTER
        say(text, now)
    }

    private fun adjust(f: FaceFeatures, now: Long) {
        val inPlace = !f.facePresent || (PositionChange.isWithin(PositionLimits.LEAVE, f, checkNotNull(anchor)) &&
            // Em dúvida, um lugar já acertado na borda de RECENTER ainda serve: senão a pessoa ficaria ali sem o olhar e sem pedido.
            (PositionChange.isWithin(PositionLimits.RECENTER, f, checkNotNull(original).pose) || state == State.DOUBT))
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
        following = direction == Direction.UP || direction == Direction.CENTER || direction == Direction.UNKNOWN
        val wanted = if (step == Step.UP) direction == Direction.UP && gaze.lastNormalizedVertical <= config.maxSides else direction == Direction.CENTER
        if (!ready || !wanted) heldSince = NONE else if (heldSince == NONE) heldSince = f.tsNanos
        if (!lasted(heldSince, f.tsNanos, config.confirmMillis)) return
        heldSince = NONE
        val twice = state == State.DOUBT && checkNotNull(current).let { it.seen || it.proven }
        if (step == Step.RETURN && (again || !twice)) return accept(now)
        output.beep(Beep.SEEN)
        if (step == Step.RETURN) {
            again = true
            step = Step.UP
            return say("Mais uma vez, para cima.", now)
        }
        step = Step.RETURN
        hinted = false
        beginAt = now
    }

    private fun onCenter(now: Long) {
        val measured = checkNotNull(center)
        val new = measured.result() ?: return fail(now)
        if (state == State.DOUBT) {
            val place = checkNotNull(current)
            if (measured.sidesFrom(place.calibration) <= config.sameCenterSides) return confirmed()
            if (place.proven && asks < 2) return abandon() // o mais provável é estar vendo outra coisa
        }
        candidate = new
        following = true
        again = false
        hinted = false
        reading = AppDirectionReading.estimator(new)
        heldSince = NONE
        output.beep(Beep.SEEN)
        step = Step.UP
        say("Agora para cima.", now)
    }

    private fun accept(now: Long) {
        val place = Place(checkNotNull(candidate)).also { it.proven = true }
        // Dois centros para a mesma posição leriam o meio de um como CIMA do outro: o novo toma o lugar do que valia ali.
        val here = checkNotNull(lastFrame).at(place.pose)
        val atHome = isBack(here, checkNotNull(home))
        if (!atHome || adjusted?.let { isBack(here, it) } == true) adjusted = place
        if (atHome) home = place
        asks = 0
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
        if (!seesNow(now) || state == State.DOUBT) return abandon() // sem rosto ou sem câmera não foi o olhar que falhou; em dúvida, só espera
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

    private fun FaceFeatures.at(p: NeutralPose) = copy(headYaw = p.headYaw, headPitch = p.headPitch, headZ = p.headZ, faceX = p.faceX, faceY = p.faceY)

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
