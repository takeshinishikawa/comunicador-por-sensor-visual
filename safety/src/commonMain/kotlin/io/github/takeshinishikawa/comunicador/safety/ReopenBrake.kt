package io.github.takeshinishikawa.comunicador.safety

/**
 * O freio da tela-vigia: a abertura e mais [MAX_REOPENINGS] em [WINDOW_MILLIS]; daí em diante [mayOpen] nega até [release], para o app
 * que não consegue abrir não ficar piscando sem fim.
 *
 * @param saved [times] de antes de a tela ser recriada.
 */
class ReopenBrake(saved: LongArray = LongArray(0)) {
    private var opened = saved.toList()

    /** As aberturas ainda na conta, na base de tempo de [mayOpen]. */
    val times: LongArray get() = opened.toLongArray()

    /** @param nowMillis desde que o aparelho ligou: depois de religado, as de antes estão no futuro e não contam. */
    fun mayOpen(nowMillis: Long): Boolean {
        opened = opened.filter { nowMillis - it in 0 until WINDOW_MILLIS }
        if (opened.size > MAX_REOPENINGS) return false
        opened += nowMillis
        return true
    }

    fun release() {
        opened = emptyList()
    }

    companion object {
        const val MAX_REOPENINGS: Int = 5
        const val WINDOW_MILLIS: Long = 5 * 60_000L
    }
}
