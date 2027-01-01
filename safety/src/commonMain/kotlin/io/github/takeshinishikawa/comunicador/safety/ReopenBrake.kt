package io.github.takeshinishikawa.comunicador.safety

/**
 * O freio da tela-vigia: a abertura e mais [MAX_REOPENINGS] em [WINDOW_MILLIS]; daí em diante [mayOpen] nega até [release], para o app
 * que não consegue abrir não ficar piscando sem fim.
 *
 * A conta fica em [file], gravada antes de cada abertura: o Android às vezes encerra a vigia junto com o app, sem ela salvar nada.
 * Disco que falha ou texto ilegível = conta vazia.
 */
class ReopenBrake(private val file: FailureFile) {
    private var opened: List<Long> = decode(quietly { file.read() })

    /** @param nowMillis desde que o aparelho ligou: depois de religado, as de antes estão no futuro e não contam. */
    fun mayOpen(nowMillis: Long): Boolean {
        opened = opened.filter { nowMillis - it in 0 until WINDOW_MILLIS }
        if (opened.size > MAX_REOPENINGS) return false
        opened += nowMillis
        save()
        return true
    }

    fun release() {
        opened = emptyList()
        save()
    }

    private fun save() {
        quietly { file.write(encode(opened)) }
    }

    companion object {
        const val MAX_REOPENINGS: Int = 5
        const val WINDOW_MILLIS: Long = 5 * 60_000L
        private const val VERSION = "1"

        /** `1;hora,hora…#` */
        private fun encode(times: List<Long>) = "$VERSION;${times.joinToString(",")}#"

        private fun decode(text: String?): List<Long> {
            val parts = text?.takeIf { it.endsWith("#") }?.removeSuffix("#")?.split(';')
            if (parts?.size != 2 || parts[0] != VERSION) return emptyList()
            return parts[1].split(',').mapNotNull { it.toLongOrNull() }
        }
    }
}
