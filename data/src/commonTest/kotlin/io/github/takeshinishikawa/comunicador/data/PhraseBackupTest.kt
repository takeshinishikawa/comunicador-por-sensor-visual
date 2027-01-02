package io.github.takeshinishikawa.comunicador.data

import io.github.takeshinishikawa.comunicador.core.model.AccessMode
import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.model.DirectionMode
import io.github.takeshinishikawa.comunicador.core.model.PhraseNode
import io.github.takeshinishikawa.comunicador.core.model.PhraseText
import io.github.takeshinishikawa.comunicador.core.model.PhraseTree
import io.github.takeshinishikawa.comunicador.core.model.YesNoMapping
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PhraseBackupTest {
    private val settings = AppSettings(dwellMillis = 1_500, yesNo = YesNoMapping.DOWN_YES, speechRate = 1.2f, speechPitch = 0.8f, bellCapMinutes = 5)

    /** Banheiro com uma frase nova, uma mudada e uma oculta. Os sinais do formato fazem parte do texto. */
    private val edited = DefaultPhrases.TREE.with("banheiro") { group ->
        val (go, change) = group.children
        group.copy(
            children = listOf(change.copy(label = "Trocar; 100%", spoken = "Quero me trocar #já"), go.copy(hidden = true), PhraseNode("minha-1", "Pão 🥖 [ajustes]", "fim")),
        )
    }

    private fun PhraseTree.with(id: String, change: (PhraseNode) -> PhraseNode): PhraseTree {
        fun visit(node: PhraseNode): PhraseNode = if (node.id == id) change(node) else node.copy(children = node.children.map(::visit))
        return PhraseTree(visit(root))
    }

    private fun file(phrases: PhraseTree = edited, settings: AppSettings = this.settings) =
        PhraseBackupCodec.encode(PhraseBackup("2027-01-01", phrases, settings)).decodeToString()

    private fun read(text: String) = PhraseBackupCodec.read(text.encodeToByteArray())
    private fun copy(text: String) = assertIs<BackupReading.Copy>(read(text)).backup
    private fun assertRefused(what: String, text: String) = assertEquals(BackupReading.Unreadable, read(text), what)

    /** O arquivo com [old] trocado por [new]; falha se [old] não está lá, para o caso não virar outro. */
    private fun changed(old: String, new: String): String {
        val whole = file()
        assertEquals(2, whole.split(old).size, "\"$old\" devia aparecer uma vez")
        return whole.replace(old, new)
    }

    @Test
    fun whatWasSavedComesBackWhole() {
        for (tree in listOf(DefaultPhrases.TREE, edited)) for (adjusts in listOf(AppSettings(), settings)) {
            val back = copy(file(tree, adjusts))
            assertEquals(tree, back.phrases)
            assertEquals(adjusts, back.settings)
            assertEquals("2027-01-01", back.date)
        }
        assertEquals(0, PhraseBackupCodec.ownPhrases(DefaultPhrases.TREE))
        assertEquals(3, PhraseBackupCodec.ownPhrases(edited))
    }

    /** Mudar de lugar também é de quem cuida, e se perderia; uma frase nova no meio não tira as outras do lugar. */
    @Test
    fun phrasesMovedInsideAGroupAreCounted() {
        fun count(change: (List<PhraseNode>) -> List<PhraseNode>) = PhraseBackupCodec.ownPhrases(DefaultPhrases.TREE.with("banheiro") { it.copy(children = change(it.children)) })
        val new = PhraseNode("minha-1", "Oi", "Oi")
        assertEquals(2, count { it.reversed() })
        assertEquals(3, count { it.reversed() + new })
        assertEquals(1, count { listOf(new) + it })
        assertEquals(2, count { (go, change) -> listOf(change.copy(hidden = true), go) })
        assertEquals(0, count { it.drop(1) })
    }

    /** Os que não têm botão no app ficam como estão: quem cuida não teria como desfazê-los. */
    @Test
    fun onlyTheAdjustsOfThePaceScreenComeFromTheFile() {
        val now = AppSettings(
            directionMode = DirectionMode.FOUR, accessMode = AccessMode.TOUCH_ONLY, bellHoldMillis = 2_000, bellCapMinutes = 7, dwellMillis = 700, speechRate = 0.9f,
        )
        val file = settings.copy(directionMode = DirectionMode.TWO_HORIZONTAL)
        val expected = now.copy(dwellMillis = 1_500, yesNo = YesNoMapping.DOWN_YES, speechRate = 1.2f, speechPitch = 0.8f)
        assertEquals(expected, copy(file(settings = file)).settingsOver(now))
    }

    /** Três lados e só cima e baixo têm botão nos Ajustes: vêm do arquivo, nos dois sentidos. */
    @Test
    fun theDirectionsOfferedOnThePaceScreenComeFromTheFile() {
        for (mode in AppSettings.OFFERED_MODES) for (now in DirectionMode.entries) {
            assertEquals(mode, copy(file(settings = settings.copy(directionMode = mode))).settingsOver(AppSettings(directionMode = now)).directionMode)
        }
    }

    /** Cheio até o limite do editor, ainda cabe. */
    @Test
    fun theFullestCopyFits() {
        fun fill(node: PhraseNode): PhraseNode = if (node.isLeaf) node else node.copy(
            children = (node.children.map(::fill) + List(12) { PhraseNode("minha-${node.id}-$it", "🥖".repeat(10) + "ab", "ç;".repeat(60)) }).take(12),
        )
        val full = PhraseTree(DefaultPhrases.TREE.root.let { root -> root.copy(children = root.children.map(::fill)) })
        assertEquals(full, copy(file(full)).phrases)
        assertTrue(file(full).encodeToByteArray().size < PhraseBackupCodec.MAX_BYTES / 10)
    }

    @Test
    fun whatAnEditorOrAMessageAppAddsIsHarmless() {
        for (text in listOf("\uFEFF" + file(), file().replace("\n", "\r\n"), "\uFEFF" + file().replace("\n", "\r\n") + "\r\n \r\n", file().trimEnd())) {
            assertEquals(edited, copy(text).phrases)
        }
    }

    /** Um arquivo desta versão, como ficou no celular de alguém: mudar o formato ou a tela inicial não pode invalidá-lo sem ninguém ver. */
    @Test
    fun anOldCopyIsStillReadAndAMissingAdjustIsTheDefault() {
        val old = """
            comunicador-frases;1;2027-01-01
            [frases]
            1
            0;raiz;Frases;;0
            1;sentimentos;Sentimentos;;0
            2;minha-1;Saudade;Estou com saudade.;0
            1;espera;Espera;;0
            2;espera-repete;Repete;Repete, por favor.;0
            1;dor;Dor;;0
            2;dor-cabeca;Cabeça;;0
            3;dor-cabeca-forte;Forte;Dor forte na cabeça.;0
            1;respirar;Respirar;;0
            2;respirar-falta-de-ar;Falta de ar;Estou com falta de ar.;0
            1;desconforto;Desconforto;;1
            2;desconforto-frio;Frio;Estou com frio.;0
            1;banheiro;Banheiro;;0
            2;banheiro-ir;Ir ao banheiro;Preciso ir ao banheiro.;0
            1;posicao;Virar;Quero virar %3B agora.;0
            1;algo-errado;Texto antigo;Texto antigo.;0
            1;sim;Sim;Sim.;0
            1;nao;Não;Não.;0
            1;escrever;Escrever;;0
            1;ajuda;Chamar ajuda;Preciso de ajuda. Venha aqui.;0#
            [ajustes]
            1;dwellMillis=700;yesNo=LEFT_YES#
            fim
        """.trimIndent()
        val back = copy(old)
        assertEquals(AppSettings(dwellMillis = 700, yesNo = YesNoMapping.LEFT_YES), back.settings)
        assertEquals("Quero virar ; agora.", back.phrases.find("posicao")?.spoken)
        assertEquals(true, back.phrases.find("desconforto")?.hidden)
        // O que é fixo vem do app, não do arquivo.
        for (id in listOf("ajuda", "algo-errado", "sim", "nao", "escrever")) assertEquals(DefaultPhrases.TREE.find(id), back.phrases.find(id))
        assertNull(back.phrases.find("banheiro-troca"))
    }

    /** Cortado em qualquer ponto, nunca é lido pela metade. */
    @Test
    fun aCutFileIsNeverReadInPart() {
        val whole = file().trimEnd().encodeToByteArray()
        for (size in whole.indices) assertEquals(BackupReading.Unreadable, PhraseBackupCodec.read(whole.copyOf(size)), "cortado em $size")
    }

    @Test
    fun aNewerFileIsNamedAsSuch() {
        assertEquals(BackupReading.Newer, read(changed("comunicador-frases;1;", "comunicador-frases;2;")))
        assertEquals(BackupReading.Newer, read("comunicador-frases;3;qualquer coisa\n{}"))
        assertEquals(BackupReading.Newer, read(changed("bellCapMinutes=5", "bellCapMinutes=5;corDaTela=AZUL")))
    }

    @Test
    fun whatIsNotACopyIsRefused() {
        assertRefused("vazio", "")
        assertRefused("outro texto", "Oi, tudo bem?\nfim")
        assertRefused("versão", changed("comunicador-frases;1;", "comunicador-frases;0;"))
        for (date in listOf("2027-13-01", "2027-01-32", "01/01/2027", "")) assertRefused("data $date", changed(";2027-01-01", ";$date"))
        val badText = file().encodeToByteArray().also { it[it.indexOf(0xC3.toByte())] = 0xFF.toByte() } // um acento estragado, no meio de uma frase
        assertEquals(BackupReading.Unreadable, PhraseBackupCodec.read(badText), "UTF-8 ruim")
        assertEquals(BackupReading.Unreadable, PhraseBackupCodec.read(ByteArray(PhraseBackupCodec.MAX_BYTES + 1) { ' '.code.toByte() }), "gigante")
        assertRefused("gigante válido", file() + " ".repeat(PhraseBackupCodec.MAX_BYTES))
        assertRefused("fundo", "comunicador-frases;1;2027-01-01\n[frases]\n1\n" + (0..30_000).joinToString("\n") { "$it;a$it;A;A;0" } + "#\n[ajustes]\n1#\nfim")
    }

    /** O que o editor de frases não deixaria fazer também não entra pelo arquivo. */
    @Test
    fun phrasesTheEditorWouldNotMakeAreRefused() {
        val go = "2;banheiro-ir;Ir ao banheiro;Preciso ir ao banheiro.;1"
        fun row(new: String) = changed(go, new)
        assertEquals(edited, copy(row(go)).phrases)
        assertRefused("letras demais", row("2;banheiro-ir;${"a".repeat(PhraseText.MAX_LABEL + 1)};Oi;0"))
        assertRefused("fala demais", row("2;banheiro-ir;Ir;${"a".repeat(PhraseText.MAX_SPOKEN + 1)};0"))
        assertRefused("só sinais", row("2;banheiro-ir;Ir;...;0"))
        assertRefused("sem fala", row("2;banheiro-ir;Ir;;0"))
        assertRefused("espaço sobrando", row("2;banheiro-ir; Ir;Oi;0"))
        assertRefused("quebra de linha", row("2;banheiro-ir;Ir%0Aagora;Oi;0"))
        assertRefused("oculto", row("2;banheiro-ir;Ir;Oi;2"))
        assertRefused("campo a mais", row("2;banheiro-ir;Ir;Oi;0;0"))
        assertRefused("nível", row("9;banheiro-ir;Ir;Oi;0"))
        assertRefused("nível ilegível", row("x;banheiro-ir;Ir;Oi;0"))
        assertRefused("id repetido", row("2;minha-1;Ir;Oi;0"))
        // Ids da sessão e do teclado fariam outra coisa ao toque.
        for (id in listOf("@sim", "@voltar", "@parar", "tecla:a", "", "Maiúscula", "a".repeat(65))) assertRefused("id $id", row("2;$id;Ir;Oi;0"))
        assertRefused("13 num grupo", row((1..11).joinToString("\n") { "2;extra-$it;Ir;Oi;0" }))
        assertRefused("grupo que fala", changed("1;banheiro;Banheiro;;0", "1;banheiro;Banheiro;Oi;0"))
    }

    @Test
    fun theFirstScreenAndTheUrgentItemsCannotBeChanged() {
        assertRefused("sem item fixo", changed("\n1;sim;Sim;Sim.;0", ""))
        assertRefused("sem item comum", changed("\n1;posicao;Mudar posição;Quero mudar de posição.;0", ""))
        assertRefused("item a mais", changed("\n1;sim;Sim;Sim.;0", "\n1;minha-9;Oi;Oi;0\n1;sim;Sim;Sim.;0"))
        assertRefused("outra ordem", changed("\n1;sim;Sim;Sim.;0\n1;nao;Não;Não.;0", "\n1;nao;Não;Não.;0\n1;sim;Sim;Sim.;0"))
        // Com itens dentro, "Chamar ajuda" viraria um grupo: não falaria nem tocaria a campainha.
        assertRefused("ajuda virou grupo", changed("Preciso de ajuda. Venha aqui.;0#", "Preciso de ajuda. Venha aqui.;0\n2;minha-9;Oi;Oi;0#"))
        assertRefused("raiz com outro nome", changed("0;raiz;Frases;;0", "0;raiz;Outra;;0"))
        assertRefused("duas raízes", changed("[ajustes]\n", "0;raiz;Frases;;0#\n[ajustes]\n"))
        // Oculto no arquivo, o item fixo continua à vista.
        assertEquals(edited, copy(changed("1;sim;Sim;Sim.;0", "1;sim;Sim;Sim.;1")).phrases)
    }

    /** No disco, um ajuste inválido volta ao padrão sozinho; do arquivo, ele recusa tudo: quem cuida não saberia o que mudou. */
    @Test
    fun adjustsOutOfRangeRefuseTheWholeFile() {
        for ((old, new) in listOf(
            "dwellMillis=1500" to "dwellMillis=50", "dwellMillis=1500" to "dwellMillis=", "yesNo=DOWN_YES" to "yesNo=MEIO",
            "speechRate=1.2" to "speechRate=9", "speechRate=1.2" to "speechRate=NaN", "speechPitch=0.8" to "speechPitch=x",
            "bellCapMinutes=5" to "bellCapMinutes=600", "bellCapMinutes=5" to "bellCapMinutes=5;bellCapMinutes=5", "bellCapMinutes=5#" to "bellCapMinutes=5",
        )) assertRefused(new, changed(old, new))
    }
}
