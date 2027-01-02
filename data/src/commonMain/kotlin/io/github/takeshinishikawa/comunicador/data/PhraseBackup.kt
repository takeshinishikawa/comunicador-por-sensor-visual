package io.github.takeshinishikawa.comunicador.data

import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.model.PhraseNode
import io.github.takeshinishikawa.comunicador.core.model.PhraseText
import io.github.takeshinishikawa.comunicador.core.model.PhraseTree

/** O que um arquivo de cópia guarda. Sem `toString` de dados: as frases são da pessoa e não podem parar em log. @property date AAAA-MM-DD. */
class PhraseBackup(val date: String, val phrases: PhraseTree, val settings: AppSettings) {
    /**
     * Os ajustes depois de restaurar: do arquivo, só os que a tela Ajustes muda. Os outros ficam como estão em [now]: não têm botão no app, e quem cuida
     * não teria como desfazer o que um arquivo mudado à mão trouxesse.
     */
    fun settingsOver(now: AppSettings): AppSettings =
        now.copy(
            dwellMillis = settings.dwellMillis, yesNo = settings.yesNo, speechRate = settings.speechRate, speechPitch = settings.speechPitch,
            directionMode = settings.directionMode.takeIf { it in AppSettings.OFFERED_MODES } ?: now.directionMode,
        )
}

/** O que saiu de um arquivo escolhido. */
sealed interface BackupReading {
    class Copy(val backup: PhraseBackup) : BackupReading

    /** Feito por uma versão mais nova do app: só ela sabe ler. */
    data object Newer : BackupReading

    /** Não é uma cópia, está cortado ou tem algo que este app nunca escreveria. */
    data object Unreadable : BackupReading
}

/**
 * O arquivo da cópia, em texto UTF-8:
 * ```
 * comunicador-frases;1;2027-01-01
 * [frases]
 * (PhrasesCodec)
 * [ajustes]
 * (SettingsCodec, só os campos de FIELDS)
 * fim
 * ```
 * **Lista fechada:** só isto entra. Calibração, palavras aprendidas, texto não falado e campainha nunca; qualquer outro bloco torna o arquivo
 * ilegível. Mudou o sentido de um bloco, ou entrou outro? Suba [VERSION].
 *
 * **O arquivo não é confiável:** outro app ou uma pessoa pode tê-lo mudado. [read] é tudo ou nada: só aceita frases que o editor poderia ter
 * feito e ajustes dentro da faixa, e destes o app só usa os de [PhraseBackup.settingsOver]. Aceita o que um editor de texto ou app de mensagens
 * põe sem querer: marca no começo (BOM), CRLF e linha no fim.
 */
object PhraseBackupCodec {
    /** Uma cópia cheia não passa de algumas dezenas de KB. */
    const val MAX_BYTES: Int = 1_000_000

    private const val NAME = "comunicador-frases"
    private const val VERSION = 1
    private const val PHRASES = "[frases]"
    private const val SETTINGS = "[ajustes]"
    private const val END = "fim"

    /** Raiz = 0; as frases padrão vão até 3, e o editor não cria grupo. Sem limite, um arquivo fundo estouraria a pilha. */
    private const val MAX_LEVEL = 5

    /** Os ajustes que vão no arquivo. Campo novo em [AppSettings] fica fora até alguém decidir (`PhraseBackupAllowListTest` avisa). */
    internal val FIELDS = setOf(
        "dwellMillis", "directionMode", "accessMode", "yesNo", "speechRate", "speechPitch", "bellHoldMillis", "bellCapMinutes",
    )

    /** Os ids deste app. Os da sessão e do teclado têm `@` ou `:`, e uma frase com um deles faria outra coisa. */
    private val ID = Regex("[a-z0-9-]{1,64}")
    private val DATE = Regex("""\d{4}-(0[1-9]|1[0-2])-(0[1-9]|[12]\d|3[01])""")

    fun encode(backup: PhraseBackup): ByteArray {
        val settings = SettingsCodec.encode(backup.settings).removeSuffix("#").split(';')
            .filterIndexed { i, field -> i == 0 || field.substringBefore('=') in FIELDS }.joinToString(";", postfix = "#")
        return listOf("$NAME;$VERSION;${backup.date}", PHRASES, PhrasesCodec.encode(backup.phrases), SETTINGS, settings, END, "")
            .joinToString("\n").encodeToByteArray()
    }

    fun read(bytes: ByteArray): BackupReading {
        if (bytes.size > MAX_BYTES) return BackupReading.Unreadable
        val text = try {
            bytes.decodeToString(throwOnInvalidSequence = true)
        } catch (e: CharacterCodingException) {
            return BackupReading.Unreadable
        }
        val lines = text.removePrefix("\uFEFF").replace("\r\n", "\n").trimEnd().split('\n')
        val head = lines.first().split(';')
        if (head.size < 2 || head[0] != NAME) return BackupReading.Unreadable
        val version = head[1].toIntOrNull() ?: return BackupReading.Unreadable
        if (version > VERSION) return BackupReading.Newer
        val complete = version == VERSION && head.size == 3 && DATE.matches(head[2]) && lines.size >= 7 &&
            lines[1] == PHRASES && lines[lines.size - 3] == SETTINGS && lines.last() == END
        if (!complete) return BackupReading.Unreadable
        val fields = fieldsOf(lines[lines.size - 2])
        if (fields.any { it.first !in FIELDS }) return BackupReading.Newer // ajuste que este app não conhece
        val settings = settings(lines[lines.size - 2], fields) ?: return BackupReading.Unreadable
        val phrases = phrases(lines.subList(2, lines.size - 3)) ?: return BackupReading.Unreadable
        return BackupReading.Copy(PhraseBackup(head[2], phrases, settings))
    }

    /** Quantas frases quem cuida criou, mudou, ocultou ou pôs em outro lugar. Na troca de duas, as duas contam. */
    fun ownPhrases(tree: PhraseTree): Int {
        val own = mutableSetOf<String>()
        tree.root.visit { node ->
            val default = DefaultPhrases.TREE.find(node.id)
            if (default == null || node.label != default.label || node.spoken != default.spoken || node.hidden != default.hidden) own += node.id
            // Só entre as que já vinham no grupo: uma frase nova no meio não muda as outras de lugar.
            val now = node.children.map { it.id }
            val before = default?.children.orEmpty().map { it.id }.filter { it in now }
            now.filter { it in before }.forEachIndexed { i, id -> if (id != before[i]) own += id }
        }
        return own.size
    }

    private fun fieldsOf(text: String) = text.removeSuffix("#").split(';').drop(1).map { it.substringBefore('=') to it.substringAfter('=', "") }

    /** Campo ausente (arquivo de versão antiga) = padrão. Fora da faixa ou repetido, o do disco voltaria ao padrão; aqui, recusa. */
    private fun settings(text: String, fields: List<Pair<String, String>>): AppSettings? {
        val read = SettingsCodec.decode(text) ?: return null
        val written = fieldsOf(SettingsCodec.encode(read)).toMap()
        return read.takeIf { fields.all { (name, value) -> written[name] == value } && fields.toMap().size == fields.size }
    }

    private fun phrases(lines: List<String>): PhraseTree? {
        // Antes do PhrasesCodec, que é recursivo.
        val rows = lines.drop(1).map { it.removeSuffix("#") }
        if (rows.any { it.substringBefore(';').toIntOrNull() !in 0..MAX_LEVEL || it.substringAfterLast(';') !in setOf("0", "1") }) return null
        val base = DefaultPhrases.TREE
        val tree = PhrasesCodec.decode(lines.joinToString("\n"), base) ?: return null
        val root = tree.root
        // A tela inicial é sempre a mesma e na mesma ordem: as urgências estão a 2 escolhas de propósito.
        if (root.copy(children = base.root.children) != base.root || root.children.map { it.id } != base.root.children.map { it.id }) return null
        var valid = true
        root.visit { if (it !== root && !isValid(it, base.find(it.id))) valid = false }
        return tree.takeIf { valid }
    }

    private fun isValid(node: PhraseNode, default: PhraseNode?): Boolean {
        if (!ID.matches(node.id)) return false
        // O texto de um item fixo vem do app; sem isto, um "Chamar ajuda" com itens dentro viraria grupo e não tocaria a campainha.
        if (default?.fixed == true) return node.isLeaf == default.isLeaf
        val spoken = node.spoken
        return node.label == PhraseText.clean(node.label) && PhraseText.isValid(node.label, spoken.orEmpty()) &&
            if (node.isLeaf) spoken != null && spoken == PhraseText.clean(spoken) else spoken == null
    }

    private fun PhraseNode.visit(action: (PhraseNode) -> Unit) {
        action(this)
        children.forEach { it.visit(action) }
    }
}
