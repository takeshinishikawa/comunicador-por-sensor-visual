package io.github.takeshinishikawa.comunicador.gaze

/** Textos do resultado das piscadas rápidas (PT-BR), curtos para caber numa foto. Só formata: quem decide é [RapidBlinkResult]. */
object RapidBlinkSummary {
    private const val MIN_FPS = 15f

    /** Um veredito por regra: da contagem longa se houver [RapidBlinkResult.tally], senão do teste de 3 minutos. */
    fun verdicts(r: RapidBlinkResult): List<VerdictLine> = BlinkRule.entries.map { rule -> r.tally?.let { long(rule, it) } ?: test(rule, r) }

    private fun test(rule: BlinkRule, r: RapidBlinkResult): VerdictLine {
        val v = r.verdict(rule)
        val word = when (v) {
            Verdict.PASSED -> "PASSA"
            Verdict.FAILED -> "REPROVA"
            else -> "NÃO VALE, refaça"
        }
        fun falses(p: RapidBlinkPart) = r.parts[p]?.falses?.get(rule)?.toString() ?: "—"
        val counts = "acertos ${r.hits(rule)} de ${RapidBlinkResult.CUES_PER_RULE}; falsos: conversa ${falses(RapidBlinkPart.TALK)}, TV ${falses(RapidBlinkPart.TV)}"
        return VerdictLine("${rule.blinks} piscadas: $word", if (v == Verdict.PASSED) "$counts. $NOT_PROOF" else counts, v)
    }

    private fun long(rule: BlinkRule, t: RapidBlinkTally): VerdictLine {
        val n = t.falses[rule] ?: 0
        val missing = (RapidBlinkTally.TARGET_MILLIS - t.faceMillis + 59_999) / 60_000
        val (word, v) = when {
            // Os falsos só somam: com 4 a meta já está perdida, mesmo antes dos 30 minutos.
            !t.complete -> "faltam $missing min${if (n >= FAIL) ", e já reprovaria" else ""}" to Verdict.NOT_MEASURED
            n == 0 -> "meta provada" to Verdict.PASSED
            n < FAIL -> "na meta, sem prova" to Verdict.PASSED
            else -> "reprova" to Verdict.FAILED
        }
        return VerdictLine("${rule.blinks} piscadas: $word", "$n ${if (n == 1) "falso" else "falsos"} em ${clock(t.faceMillis)} com rosto", v)
    }

    /** O que tirou a validade (ou encerrou a contagem) e a câmera lenta; vazio se nada. */
    fun warnings(r: RapidBlinkResult): List<String> = buildList {
        when (r.end) {
            RapidBlinkEnd.COMPLETED -> Unit
            RapidBlinkEnd.USER -> add("Encerrado antes do fim.")
            RapidBlinkEnd.BACKGROUND -> add("O Lab saiu da tela. Deixe-o aberto até o fim.")
            RapidBlinkEnd.ROTATION -> add("O celular girou. Apoie-o sem girar.")
            RapidBlinkEnd.NO_FRAMES -> add("A câmera parou. Feche e abra o Lab.")
            RapidBlinkEnd.NO_FACE -> add("O rosto sumiu da câmera. Ajuste o celular.")
            RapidBlinkEnd.NO_VOICE -> add("A voz falhou. Instale uma voz Português (Brasil) offline e refaça.")
        }
        if (r.tally == null && r.end == RapidBlinkEnd.COMPLETED) for (p in r.faceless) add("Rosto visto em menos de 80% do tempo: ${name(p)}.")
        if (r.parts.values.any { it.elapsedMillis >= 3_000 && it.fps < MIN_FPS }) add("Menos de 15 quadros por segundo: a câmera pode perder piscadas.")
    }

    fun details(r: RapidBlinkResult): List<String> = buildList {
        if (r.cues.isNotEmpty()) {
            for (rule in BlinkRule.entries) {
                add("fechamentos vistos nos pedidos de ${rule.blinks}: " + r.cues.filter { it.asked == rule }.joinToString(" ") { "${it.closures}" })
            }
            add("medianas: piscada ${LookSummary.number(r.medianClosureMillis, 0)} ms, intervalo ${LookSummary.number(r.medianIntervalMillis, 0)} ms")
        }
        for ((p, v) in r.parts) {
            add("${name(p)}: rosto ${clock(v.faceMillis)} de ${clock(v.elapsedMillis)} (${(v.faceShare * 100).toInt()}%), ${LookSummary.number(v.fps)} quadros/s")
        }
        r.tally?.let { add("soma de ${it.sessions} ${if (it.sessions == 1) "contagem" else "contagens"} desde que o Lab abriu") }
        add("durou ${clock(r.durationMillis)}")
    }

    private fun name(p: RapidBlinkPart) = when (p) {
        RapidBlinkPart.CUES -> "pedidos"
        RapidBlinkPart.TALK -> "conversa"
        RapidBlinkPart.TV -> "TV"
        RapidBlinkPart.LONG -> "contagem"
    }

    /** min:s */
    fun clock(millis: Long): String = "${millis / 60_000}:${(millis / 1_000 % 60).toString().padStart(2, '0')}"

    const val NOT_PROOF = "Ainda não prova a meta; falta a contagem de 30 minutos"
    private const val FAIL = 4
}
