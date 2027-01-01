package io.github.takeshinishikawa.comunicador.data

import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.model.CalibrationKey
import io.github.takeshinishikawa.comunicador.core.model.LearnedWords
import io.github.takeshinishikawa.comunicador.core.model.PhraseNode
import io.github.takeshinishikawa.comunicador.core.model.PhraseTree
import io.github.takeshinishikawa.comunicador.core.model.StoredCalibration

// Formatos de texto gravados: a versão vem primeiro e `#` marca o fim (sem ele, o texto foi cortado). Mudou o
// sentido de um campo? Versão nova. Campo novo cabe na mesma versão.

/** `1;dwellMillis=1000;directionMode=THREE;…#` */
internal object SettingsCodec {
    private const val VERSION = "1"

    fun encode(s: AppSettings): String = listOf(
        VERSION,
        "dwellMillis=${s.dwellMillis}",
        "directionMode=${s.directionMode.name}",
        "accessMode=${s.accessMode.name}",
        "yesNo=${s.yesNo.name}",
        "speechRate=${s.speechRate}",
        "speechPitch=${s.speechPitch}",
        "bellHoldMillis=${s.bellHoldMillis}",
        "bellCapMinutes=${s.bellCapMinutes}",
    ).joinToString(";", postfix = END)

    /** `null` se o texto não é desta versão ou está cortado. Um campo ausente ou inválido volta sozinho ao padrão. */
    fun decode(text: String): AppSettings? {
        val parts = text.completeOrNull()?.split(';') ?: return null
        if (parts.first() != VERSION) return null
        val fields = parts.drop(1).associate { it.substringBefore('=') to it.substringAfter('=', "") }
        val default = AppSettings()
        return AppSettings(
            dwellMillis = fields["dwellMillis"]?.toLongOrNull()?.takeIf { it in AppSettings.DWELL_MILLIS } ?: default.dwellMillis,
            directionMode = fields.enumOr("directionMode", default.directionMode),
            accessMode = fields.enumOr("accessMode", default.accessMode),
            yesNo = fields.enumOr("yesNo", default.yesNo),
            speechRate = fields["speechRate"]?.toFloatOrNull()?.takeIf { it in AppSettings.SPEECH_RATE } ?: default.speechRate,
            speechPitch = fields["speechPitch"]?.toFloatOrNull()?.takeIf { it in AppSettings.SPEECH_PITCH } ?: default.speechPitch,
            bellHoldMillis = fields["bellHoldMillis"]?.toLongOrNull()?.takeIf { it in AppSettings.BELL_HOLD_MILLIS }
                ?: default.bellHoldMillis,
            bellCapMinutes = fields["bellCapMinutes"]?.toIntOrNull()?.takeIf { it in AppSettings.BELL_CAP_MINUTES }
                ?: default.bellCapMinutes,
        )
    }

    private inline fun <reified E : Enum<E>> Map<String, String>.enumOr(field: String, default: E): E =
        enumValues<E>().firstOrNull { it.name == this[field] } ?: default
}

/** `1;schema;quantos;v1,v2,…#` */
internal object CalibrationCodec {
    /** Começo de toda chave de calibração: apagar por ele apaga todas. */
    const val PREFIX = "calibration/"
    private const val VERSION = "1"

    fun key(key: CalibrationKey): String = "$PREFIX${key.rotationDegrees}/${key.frameWidth}x${key.frameHeight}"

    fun encode(c: StoredCalibration): String =
        "$VERSION;${c.schema};${c.values.size};${c.values.joinToString(",")}$END"

    /** Tudo ou nada: um número ilegível invalida a calibração inteira, porque o olhar sairia torto sem ninguém saber. */
    fun decode(text: String): StoredCalibration? {
        val parts = text.completeOrNull()?.split(';') ?: return null
        if (parts.size != 4 || parts[0] != VERSION) return null
        val schema = parts[1].toIntOrNull() ?: return null
        val values = parts[3].split(',').map { it.toFloatOrNull() ?: return null }
        if (parts[2].toIntOrNull() != values.size) return null
        return try {
            StoredCalibration(schema, values)
        } catch (e: IllegalArgumentException) {
            null
        }
    }
}

/** `1;palavra=3,outra=1;^>palavra=3,palavra>outra=1#` */
internal object LearnedWordsCodec {
    private const val VERSION = "1"

    /** Palavra que quebraria o formato fica de fora; o teclado só escreve letras e hífen. */
    fun encode(learned: LearnedWords): String {
        val words = learned.words.filterKeys(::isWord).map { (word, uses) -> "$word=$uses" }
        val pairs = learned.pairs.filterKeys { it == LearnedWords.START || isWord(it) }.flatMap { (previous, next) ->
            next.filterKeys(::isWord).map { (word, uses) -> "$previous>$word=$uses" }
        }
        return "$VERSION;${words.joinToString(",")};${pairs.joinToString(",")}$END"
    }

    /** Tudo ou nada; `null` se ilegível. */
    fun decode(text: String): LearnedWords? {
        val parts = text.completeOrNull()?.split(';') ?: return null
        if (parts.size != 3 || parts[0] != VERSION) return null
        val words = LinkedHashMap<String, Int>()
        val pairs = LinkedHashMap<String, LinkedHashMap<String, Int>>()
        for (item in parts[1].items()) words[item.substringBefore('=')] = item.substringAfter('=').toIntOrNull() ?: return null
        for (item in parts[2].items()) {
            val uses = item.substringAfter('=').toIntOrNull() ?: return null
            pairs.getOrPut(item.substringBefore('>')) { LinkedHashMap() }[item.substringAfter('>').substringBefore('=')] = uses
        }
        return try {
            LearnedWords(words, pairs)
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    private fun String.items(): List<String> = if (isEmpty()) emptyList() else split(',')
    private fun isWord(word: String): Boolean = word.isNotEmpty() && word.all { it.isLetter() || it == '-' }
}

/**
 * `1`, e por linha um item: `nível;id;texto;texto falado;1 se oculto`, cada grupo seguido do que tem dentro; `#` no fim.
 *
 * Som de chamada, campainha, teclado e quem é fixo não são gravados: vêm de [base], pelo id. De um item fixo vem de lá também o texto.
 */
internal object PhrasesCodec {
    private const val VERSION = "1"

    fun encode(tree: PhraseTree): String = buildString {
        append(VERSION)
        fun add(node: PhraseNode, level: Int) {
            append('\n').append(listOf("$level", node.id, node.label, node.spoken.orEmpty(), if (node.hidden) "1" else "0").joinToString(";", transform = ::escape))
            node.children.forEach { add(it, level + 1) }
        }
        add(tree.root, 0)
        append(END)
    }

    /** Tudo ou nada; `null` também se falta um item fixo de [base]: ninguém pode ficar sem "Chamar ajuda". */
    fun decode(text: String, base: PhraseTree): PhraseTree? {
        val lines = text.completeOrNull()?.split('\n') ?: return null
        if (lines.first() != VERSION) return null
        val rows = lines.drop(1).map { line -> line.split(';').map(::unescape).takeIf { it.size == 5 } ?: return null }
        var next = 0
        fun read(level: Int): PhraseNode {
            val (_, id, label, spoken, hidden) = rows[next++]
            val children = ArrayList<PhraseNode>()
            while (next < rows.size && rows[next][0] == "${level + 1}") children += read(level + 1)
            val known = base.find(id)
            if (known?.fixed == true) return known.copy(children = children)
            return PhraseNode(
                id, label, spoken.ifEmpty { null }, children, known?.alertCaregiver == true, known?.ringsBell == true,
                known?.opensKeyboard == true, hidden = hidden == "1",
            )
        }
        return try {
            val tree = PhraseTree(read(0))
            val fixed = base.root.children.filter { it.fixed }.map { it.id }
            tree.takeIf { next == rows.size && it.root.id == base.root.id && it.root.children.map { child -> child.id }.containsAll(fixed) }
        } catch (e: IllegalArgumentException) {
            null
        } catch (e: IndexOutOfBoundsException) {
            null
        }
    }

    private fun escape(text: String): String = ESCAPES.fold(text) { done, (raw, code) -> done.replace(raw, code) }
    private fun unescape(text: String): String = ESCAPES.reversed().fold(text) { done, (raw, code) -> done.replace(code, raw) }

    /** O `%` primeiro na ida e por último na volta. */
    private val ESCAPES = listOf("%" to "%25", ";" to "%3B", "\n" to "%0A", "#" to "%23")
}

/** `1;hora em que foi escrito;texto#` */
internal object DraftCodec {
    private const val VERSION = "1"

    fun encode(savedAtEpochMillis: Long, draft: String): String = "$VERSION;$savedAtEpochMillis;$draft$END"

    /** A hora e o texto, ou `null`. */
    fun decode(text: String): Pair<Long, String>? {
        val parts = text.completeOrNull()?.split(';', limit = 3) ?: return null
        if (parts.size != 3 || parts[0] != VERSION) return null
        return (parts[1].toLongOrNull() ?: return null) to parts[2]
    }
}

private const val END = "#"

private fun String.completeOrNull(): String? = if (endsWith(END)) removeSuffix(END) else null
