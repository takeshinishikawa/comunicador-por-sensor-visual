package io.github.takeshinishikawa.comunicador.safety

/**
 * Onde está o teste da campainha.
 * @property text o que a faixa diz; nos Ajustes, o que o botão diz, menos em [OFFERED].
 * @property leads tocar na faixa testa, ou testa mais alto; senão, ela só informa.
 */
enum class BellTestStep(val text: String, val leads: Boolean) {
    OFFERED("Toque aqui para testar a campainha.", true),
    SOUNDING("Testando a campainha…", false),
    TOO_LOW("Não ouviu? Toque aqui para tocar mais alto.", true),
    AT_MAXIMUM("Está no volume máximo. Deixe o celular mais perto.", false),

    /** Tentou aumentar e segue sem som: nada tocou. */
    MUTED("Campainha sem som. Aumente o volume do alarme nos ajustes do celular.", false),
    TOTAL_SILENCE("Campainha sem som. Desligue o Não Perturbe do celular.", false),
}

/** O que a faixa do teste mostra agora. */
data class BellTestUi(val step: BellTestStep, val text: String = step.text)

/**
 * O convite a testar a campainha, ao abrir o app, e o que se diz durante e depois do teste. O menos urgente dos avisos: quem usa diz, em [tick], se
 * nada mais precisa da faixa. Sem relógio, som nem tela.
 *
 * O convite fica [OFFER_MILLIS] **à vista**: o prazo só anda com ele na tela. Aberto com o olhar ainda sem funcionar, aparece quando ele
 * funcionar; em segundo plano, para, e na volta segue de onde estava. A resposta do teste fica [ANSWER_MILLIS], à vista ou não.
 */
class BellTestRules {
    private var step: BellTestStep? = null
    private var offerLeft = 0L
    private var answerUntil = 0L

    /** O último [tick] com o convite na tela; `null` = não estava. */
    private var seenAt: Long? = null
    private var unplugged = false

    val shown: BellTestUi?
        get() = step?.let { if (it == BellTestStep.OFFERED && unplugged) BellTestUi(it, "Fora da tomada. ${it.text}") else BellTestUi(it) }

    /** O app foi aberto: convida. Não chame quando ele só voltou à frente, girou ou reabriu depois de uma queda. */
    fun opened() {
        if (step == BellTestStep.SOUNDING) return
        step = BellTestStep.OFFERED
        offerLeft = OFFER_MILLIS
        seenAt = null
    }

    fun started() {
        step = BellTestStep.SOUNDING
    }

    /** O teste acabou, ou nem tocou. */
    fun ended(answer: BellTestStep, nowMillis: Long) {
        step = answer
        answerUntil = nowMillis + ANSWER_MILLIS
    }

    /** Fecharam, ou a campainha tocou de verdade: quem a ouviu não precisa testar. */
    fun close() {
        step = null
    }

    /** @param onScreen a faixa é dele agora: app à frente e nenhum outro aviso ou estado a mostrar. */
    fun tick(nowMillis: Long, onScreen: Boolean, unplugged: Boolean) {
        this.unplugged = unplugged
        when (step) {
            null, BellTestStep.SOUNDING -> Unit
            BellTestStep.OFFERED -> {
                seenAt?.let { offerLeft -= nowMillis - it }
                seenAt = nowMillis.takeIf { onScreen }
                if (offerLeft <= 0) close()
            }
            else -> if (nowMillis >= answerUntil) close()
        }
    }

    companion object {
        const val OFFER_MILLIS = 120_000L
        const val ANSWER_MILLIS = 20_000L
    }
}
