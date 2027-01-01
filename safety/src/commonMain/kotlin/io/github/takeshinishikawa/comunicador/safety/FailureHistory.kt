package io.github.takeshinishikawa.comunicador.safety

/** Um texto pequeno, lido e gravado na hora, na thread de quem chama. Pode lançar: quem trata é a [FailureHistory]. */
interface FailureFile {
    /** `null` = nunca gravado. */
    fun read(): String?
    fun write(text: String)
}

/**
 * Conta as vezes em que o app morreu com a tela à vista, sem nada rodar na hora da queda: uma marca fica em [file] enquanto a tela está à
 * vista ([onScreen]), e quem abre e a encontra sabe que a última vez acabou mal, seja exceção, falha nativa ou travamento. Sair da tela
 * a apaga: morrer em segundo plano, por falta de memória ou por quem cuida, não conta.
 *
 * **Criar é abrir o app:** já deixa a marca, para contar também a falha ao montar o resto. Uma por processo.
 *
 * Só guarda a marca e as horas. Disco que falha ou texto ilegível = nenhuma falha: o app abre normal.
 */
class FailureHistory(private val file: FailureFile, private val wallClockMillis: () -> Long) {
    private var marked = false

    /** As falhas dos últimos [WINDOW_MILLIS]. A de agora tem a hora desta abertura, que vem logo depois da queda. */
    private var failures: List<Long>

    /** A última vez acabou em falha. */
    val reopened: Boolean

    /** [REPEATED] falhas ou mais em [WINDOW_MILLIS], até agora: abrir sem a câmera, que é a causa mais provável. */
    val isRepeating: Boolean get() = recent(failures).size >= REPEATED

    init {
        val (wasOnScreen, before) = decode(quietly { file.read() })
        reopened = wasOnScreen
        failures = recent(before) + if (wasOnScreen) listOf(wallClockMillis()) else emptyList()
        onScreen(true)
    }

    fun onScreen(visible: Boolean) {
        if (visible == marked) return
        marked = visible
        save()
    }

    /** Alguém pediu para tentar de novo: a conta recomeça do zero. */
    fun forgive() {
        failures = emptyList()
        save()
    }

    /** Hora no futuro = o relógio voltou: não conta, para ninguém ficar preso. */
    private fun recent(times: List<Long>): List<Long> {
        val now = wallClockMillis()
        return times.filter { now - it in 0 until WINDOW_MILLIS }
    }

    private fun save() {
        quietly { file.write(encode(marked, failures)) }
    }

    private fun <T> quietly(block: () -> T): T? =
        try {
            block()
        } catch (e: Exception) {
            null
        }

    companion object {
        const val REPEATED: Int = 3
        const val WINDOW_MILLIS: Long = 5 * 60_000L
        private const val VERSION = "1"

        /** `1;marca;hora,hora…#` */
        private fun encode(onScreen: Boolean, failures: List<Long>) = "$VERSION;${if (onScreen) 1 else 0};${failures.joinToString(",")}#"

        private fun decode(text: String?): Pair<Boolean, List<Long>> {
            val parts = text?.takeIf { it.endsWith("#") }?.removeSuffix("#")?.split(';')
            if (parts?.size != 3 || parts[0] != VERSION || parts[1] !in listOf("0", "1")) return false to emptyList()
            return (parts[1] == "1") to parts[2].split(',').mapNotNull { it.toLongOrNull() }
        }
    }
}
