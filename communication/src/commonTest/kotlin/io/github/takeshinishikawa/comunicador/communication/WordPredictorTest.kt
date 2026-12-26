package io.github.takeshinishikawa.comunicador.communication

import io.github.takeshinishikawa.comunicador.core.model.LearnedWords
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.launch
import kotlin.coroutines.CoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.measureTime

class WordPredictorTest {
    private val predictor = loadedPredictor()
    private val words = KeyboardData.PALAVRAS_PT_BR.lines().filter { it.isNotEmpty() }.map { it.split('\t') }
    private val sensitive = words.filter { it.size > 2 }.map { it[0] }.toSet()

    private fun suggest(typed: String, previous: String = "^", limit: Int = 4) = predictor.model.suggest(typed, previous, limit)
    private fun split(text: String) = text.split(' ')

    @Test
    fun dictionaryIsBrazilianPortuguese() {
        val all = words.map { it[0] }.toSet()
        assertTrue(all.size == words.size && all.size in 3_000..5_100, "${all.size}")
        assertEquals(emptyList(), split("ônibus celular trem fato equipe banheiro geladeira você gente").filter { it !in all })
        assertEquals(emptyList(), split("autocarro telemóvel comboio facto equipa connosco ecrã queres tens estás a-gente").filter { it in all })
        assertTrue(all.all { word -> typedForm(word).length == word.count { it != '-' } }, "letra que as teclas não escrevem")
        assertTrue(sensitive.isNotEmpty())
    }

    @Test
    fun spellingIsTheOneInUseToday() {
        val all = words.map { it[0] }
        assertEquals(emptyList(), split("idéia idéias vôo dia-a-dia cousas").filter { it in all })
        assertEquals(emptyList(), split("ideia ideias voo coisas dia herói papéis").filter { it !in all })
        // Ditongo aberto em paroxítona, ôo, êe, trema, acento diferencial e hífen que caíram com o acordo.
        val old = Regex(".*[éó]i[a-zç]*[aeo]s?|.*(ôo|êe|[äëïöü]).*|pára|p[êé]l[ao]s?|p[óô]los?|pêra|(auto|contra|infra|semi|ultra)-.*|.*-(a|de|e)-.*")
        assertEquals(emptyList(), all.filter(old::matches))
        assertEquals("ideias", suggest("ideia", "^").first { it.endsWith("s") })
    }

    @Test
    fun everydayWordsShowUpWithTwoLetters() {
        // Palavra anterior → palavras que a pessoa quer logo depois dela.
        val everyday = mapOf(
            "minha" to "cabeça boca perna barriga mão garganta mãe filha esposa irmã",
            "meu" to "braço peito pé olho pescoço pai filho marido irmão amigo",
            "minhas" to "costas",
            "com" to "dor frio calor sede fome sono enjoo coceira",
            "estou" to "cansado",
            "quero" to "escovar água café leite suco pão arroz sopa fruta comer beber virar",
            "tomar" to "banho",
            "ao" to "banheiro",
            "a" to "fralda toalha enfermeira cuidadora cadeira cama",
            "o" to "dente médico remédio travesseiro cobertor",
            "preciso" to "ajuda",
        ).flatMap { (previous, next) -> split(next).map { previous to it } }
        assertEquals(emptyList(), everyday.map { it.second }.filter { word -> words.none { it[0] == word } })
        val shown = everyday.count { (previous, word) -> word in suggest(typedForm(word).take(2), previous) }
        val alone = everyday.count { (_, word) -> word in suggest(typedForm(word).take(2)) }
        println("Do dia a dia, com 2 letras, entre as 4 sugestões: $shown de ${everyday.size} na frase, $alone como 1ª palavra")
        assertTrue(shown >= 38 && alone >= 36, "$shown na frase e $alone como 1ª palavra, de ${everyday.size}")
    }

    @Test
    fun threeUsesInTheSameSituationBecomeTheFirstSuggestionAndOneDoesNot() {
        // Começo de frase, palavra anterior muito comum, pouco comum e desconhecida; com e sem letras.
        val situations = listOf("^" to "", "^" to "m", "de" to "", "quero" to "", "quero" to "c", "geladeira" to "", "geladeira" to "p", "zzz" to "", "zzz" to "a")
        situations.forEach { (previous, typed) ->
            val leader = suggest(typed, previous).first()
            // Palavras fracas ali: uma do fim do dicionário e um nome que ele não tem.
            val rare = words.last { it.size == 2 && typedForm(it[0]).startsWith(typed) }[0]
            listOf(rare, typed + "xqzw").forEach { word ->
                fun after(uses: Int) = Model(dictionary, LearnedWords(mapOf(word to uses), mapOf(previous to mapOf(word to uses)))).suggest(typed, previous, 4)
                assertEquals(leader, after(1).first(), "1 uso depois de $previous com '$typed'")
                assertEquals(word, after(3).first(), "3 usos depois de $previous com '$typed'")
            }
        }
    }

    private val dictionary = Dictionary.parse(KeyboardData.PALAVRAS_PT_BR, KeyboardData.PARES_PT_BR)

    /** Quem chama (a tela) não espera nem trabalha: nada chega antes de a outra thread ler. */
    @Test
    fun theDictionaryIsReadOnlyWhereItWasToldTo() {
        val waiting = ArrayDeque<Runnable>()
        val background = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) = waiting.addLast(block)
        }
        val late = WordPredictor()
        val loading = CoroutineScope(Dispatchers.Unconfined).launch { late.load(background) }
        assertEquals(1, waiting.size)
        assertEquals(emptyList(), late.model.suggest("voc", "^", 4))
        waiting.removeFirst().run()
        assertTrue(loading.isCompleted)
        assertEquals("você", late.model.suggest("voc", "^", 4).first())
    }

    @Test
    fun learningCountsWordsAndPairsButNeverTheSentence() {
        val saved = predictor.learn("Quero ver o joaquim")
        assertEquals(mapOf("quero" to 1, "ver" to 1, "o" to 1, "joaquim" to 1), saved.words)
        assertEquals(mapOf("^" to mapOf("quero" to 1), "quero" to mapOf("ver" to 1), "ver" to mapOf("o" to 1), "o" to mapOf("joaquim" to 1)), saved.pairs)
        assertEquals(2, predictor.learn("Quero").words["quero"])
        assertTrue("joaquim" in suggest("joa", "o"))
        predictor.forget()
        assertFalse("joaquim" in suggest("joa", "o"))
        assertTrue(predictor.learn("").isEmpty)
    }

    @Test
    fun wordsSpokenBeforeTheDiskAnswersAreKept() {
        predictor.learn("oi joaquim")
        predictor.restore(LearnedWords(mapOf("oi" to 4), mapOf("^" to mapOf("oi" to 4))))
        val saved = predictor.learn("oi")
        assertEquals(mapOf("oi" to 6, "joaquim" to 1), saved.words)
        assertEquals(6, saved.pairs.getValue("^").getValue("oi"))
        assertEquals(1, saved.pairs.getValue("oi").getValue("joaquim"))
    }

    /** Memória cheia: [LearnedWords.MAX_WORDS] palavras e [LearnedWords.MAX_PAIRS] pares, todos com [uses] usos, menos o primeiro. */
    private fun full(uses: Int) = LearnedWords(
        (1..LearnedWords.MAX_WORDS).associate { "w$it" to if (it == 1) 9 else uses },
        mapOf("^" to (1..LearnedWords.MAX_PAIRS).associate { "w$it" to if (it == 1) 9 else uses }),
    )

    @Test
    fun aFullMemoryMakesRoomByForgettingTheLeastUsedAndOldest() {
        predictor.restore(full(uses = 1))
        assertEquals(LearnedWords.MAX_WORDS, predictor.learn("w2").words.size, "cheia, mas nada novo: ninguém sai")
        val saved = predictor.learn("nova palavra")
        val room = LearnedWords.MAX_WORDS / 10
        assertEquals(LearnedWords.MAX_WORDS - room, saved.words.size)
        assertEquals(LearnedWords.MAX_PAIRS * 9 / 10, saved.pairs.values.sumOf { it.size })
        assertTrue(listOf("w1", "w2", "nova", "palavra").all { it in saved.words }) // a mais usada, a repetida e as de agora
        // 1.002 palavras, saem as 102 mais antigas de 1 uso; w2, usada de novo, não está entre elas.
        assertEquals((3..104).map { "w$it" }, (1..LearnedWords.MAX_WORDS).map { "w$it" }.filter { it !in saved.words })
        assertEquals(1, saved.pairs.getValue("nova").getValue("palavra"))
        assertFalse("w3" in saved.pairs.getValue("^"))
    }

    /** Tudo com 2 usos ou mais: a palavra nova tem de ficar e crescer, mesmo com outras novas entre um uso e outro. */
    @Test
    fun aFullMemoryStillLearnsNewWords() {
        predictor.restore(full(uses = 2))
        repeat(3) { day ->
            assertEquals(day + 1, predictor.learn("oi joaquim").words["joaquim"])
            repeat(10) { predictor.learn("outra x${day}y$it") }
        }
        val saved = predictor.learn("")
        assertEquals(3, saved.words["joaquim"])
        assertEquals(3, saved.pairs["oi"]?.get("joaquim"))
        assertEquals("joaquim", suggest("", "oi").first())
    }

    @Test
    fun aTextLongerThanTheMemoryStaysWithinTheLimits() {
        val saved = predictor.learn((1..2_500).joinToString(" ") { "w$it" })
        assertTrue(saved.words.size <= LearnedWords.MAX_WORDS && saved.pairs.values.sumOf { it.size } <= LearnedWords.MAX_PAIRS)
    }

    @Test
    fun countsNeverOverflow() {
        val huge = LearnedWords(mapOf("oi" to Int.MAX_VALUE), mapOf("^" to mapOf("oi" to Int.MAX_VALUE)))
        predictor.restore(huge)
        assertEquals(LearnedCounts.MAX_USES, predictor.learn("oi").words["oi"])
        assertEquals("oi", suggest("").first())
    }

    @Test
    fun sensitiveWordsAreSuggestedOnlyAfterTheFirstUse() {
        val previous = listOf("^", "que", "de", "zzz")
        sensitive.forEach { word ->
            val key = typedForm(word)
            for (length in 0..key.length) previous.forEach { assertFalse(word in suggest(key.take(length), it, 50)) }
        }
        assertEquals(emptyList(), split("sexual burro burros bunda estúpido maldito").filter { it !in sensitive })
        // Palavra de cuidado não se esconde.
        assertEquals(emptyList(), split("bumbum xixi cocô fralda nádegas menstruação peito gostosa").filter { word -> words.none { it[0] == word } || word in sensitive })
        val word = "pênis"
        // Dá para escrever inteira, e ela sai com o acento.
        assertEquals("pênis", predictor.model.complete("penis", "^"))
        predictor.learn(word)
        assertTrue(word in suggest(typedForm(word)))
        predictor.forget()
        assertFalse(word in suggest(typedForm(word)))
    }

    @Test
    fun suggestingIsFastEvenWithNothingTypedAndEverythingLearned() {
        val common = words.take(LearnedWords.MAX_WORDS).map { it[0] }
        predictor.restore(LearnedWords(common.associateWith { 3 }, mapOf("^" to common.associateWith { 3 })))
        repeat(200) { suggest("") }
        val times = List(101) { measureTime { suggest("") } }.sorted()
        println("Sugestões sem letra digitada, no começo da frase: mediana ${times[50]}")
        assertTrue(times[50].inWholeMicroseconds <= 5_000, "${times[50]}")
    }
}
