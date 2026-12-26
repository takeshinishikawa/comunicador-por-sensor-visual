package io.github.takeshinishikawa.comunicador.data

import io.github.takeshinishikawa.comunicador.core.model.PhraseNode
import io.github.takeshinishikawa.comunicador.core.model.PhraseTree
import io.github.takeshinishikawa.comunicador.core.port.PhraseRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** [PhraseRepository] desta fatia: ninguém edita frases ainda, então são sempre as [DefaultPhrases]. Não lê disco. */
class DefaultPhraseRepository : PhraseRepository {
    override val tree: StateFlow<PhraseTree> = MutableStateFlow(DefaultPhrases.TREE).asStateFlow()
}

/**
 * Frases padrão (RF-16, revisão de saúde §4), ainda **sem** o parecer de fonoaudiologia (RS-10). Linguagem adulta e neutra em
 * gênero ("Agradeço", "a sós"), porque a flexão ainda não existe.
 *
 * **Ordem da raiz:** com três direções, o olhar divide a lista em três grupos seguidos de 4, e cada um em 2 + 1 + 1 (os
 * maiores primeiro, como o `DirectionNavigator`): os dois primeiros itens de cada grupo saem em 3 seleções e os dois
 * últimos, em 2. Dor, Respirar, Algo errado, Chamar ajuda e Escrever estão entre os últimos. Sim e Não ficam em 3 porque
 * também estão no Painel rápido. Ao mudar a ordem ou a quantidade, veja `DefaultPhrasesTest`.
 */
object DefaultPhrases {
    val TREE: PhraseTree = PhraseTree(
        PhraseNode(
            id = "raiz",
            label = "Frases",
            children = listOf(
                PhraseNode(
                    id = "sentimentos",
                    label = "Sentimentos",
                    children = listOf(
                        PhraseNode("sentimentos-amo", "Te amo", "Te amo."),
                        PhraseNode("sentimentos-medo", "Medo", "Estou com medo."),
                        PhraseNode("sentimentos-tristeza", "Tristeza", "Estou triste."),
                        PhraseNode("sentimentos-bem", "Estou bem", "Estou bem."),
                        PhraseNode("sentimentos-agradeco", "Agradeço", "Agradeço."),
                        PhraseNode("sentimentos-a-sos", "Ficar a sós", "Quero ficar a sós."),
                        PhraseNode("sentimentos-privacidade", "Privacidade", "Privacidade, por favor."),
                        PhraseNode("sentimentos-comigo", "Fala comigo", "Fala comigo, não sobre mim."),
                    ),
                ),
                PhraseNode(
                    id = "espera",
                    label = "Espera",
                    children = listOf(
                        PhraseNode("espera-pensando", "Estou pensando", "Espera, estou pensando."),
                        PhraseNode("espera-repete", "Repete", "Repete, por favor."),
                        PhraseNode("espera-nao-sei", "Não sei", "Não sei."),
                    ),
                ),
                PhraseNode(id = "dor", label = "Dor", children = PLACES.map(::painAt)),
                PhraseNode(
                    id = "respirar",
                    label = "Respirar",
                    children = listOf(
                        PhraseNode("respirar-falta-de-ar", "Falta de ar", "Estou com falta de ar."),
                        PhraseNode("respirar-aspiracao", "Aspiração", "Preciso de aspiração."),
                        PhraseNode("respirar-mascara", "Ajustar máscara", "Preciso ajustar a máscara."),
                    ),
                ),
                PhraseNode(
                    id = "desconforto",
                    label = "Desconforto",
                    children = listOf(
                        PhraseNode("desconforto-coceira", "Coceira", "Estou com coceira."),
                        PhraseNode("desconforto-frio", "Frio", "Estou com frio."),
                        PhraseNode("desconforto-calor", "Calor", "Estou com calor."),
                        PhraseNode("desconforto-sede", "Sede", "Estou com sede."),
                        PhraseNode("desconforto-boca-seca", "Boca seca", "Estou com a boca seca."),
                        PhraseNode("desconforto-enjoo", "Enjoo", "Estou com enjoo."),
                        PhraseNode("desconforto-olhos", "Olhos ardendo", "Meus olhos estão ardendo."),
                        // Por último e só aqui: pode não servir para quem tem disfagia ou não come pela boca (RF-18).
                        PhraseNode("desconforto-agua", "Água", "Quero água."),
                    ),
                ),
                PhraseNode(
                    id = "banheiro",
                    label = "Banheiro",
                    children = listOf(
                        PhraseNode("banheiro-ir", "Ir ao banheiro", "Preciso ir ao banheiro."),
                        PhraseNode("banheiro-troca", "Troca", "Preciso de troca."),
                    ),
                ),
                PhraseNode("posicao", "Mudar posição", "Quero mudar de posição."),
                PhraseNode("algo-errado", "Algo errado", "Tem alguma coisa errada. Venha aqui.", alertCaregiver = true),
                PhraseNode("sim", "Sim", "Sim."),
                PhraseNode("nao", "Não", "Não."),
                PhraseNode("escrever", "Escrever", opensKeyboard = true),
                PhraseNode("ajuda", "Chamar ajuda", "Preciso de ajuda. Venha aqui.", alertCaregiver = true, ringsBell = true),
            ),
        ),
    )

    private class Place(val id: String, val label: String, val where: String)

    // get(): TREE é criada antes, na ordem do arquivo.
    private val PLACES: List<Place>
        get() = listOf(
            Place("cabeca", "Cabeça", "na cabeça"),
            Place("peito", "Peito", "no peito"),
            Place("barriga", "Barriga", "na barriga"),
            Place("costas", "Costas", "nas costas"),
            Place("braco", "Braço", "no braço"),
            Place("perna", "Perna", "na perna"),
        )

    private fun painAt(place: Place): PhraseNode = PhraseNode(
        id = "dor-${place.id}",
        label = place.label,
        children = listOf("Fraca", "Média", "Forte", "Muito forte").map { level ->
            PhraseNode(
                id = "dor-${place.id}-" + level.lowercase().replace(' ', '-').replace('é', 'e'),
                label = level,
                spoken = "Dor ${level.lowercase()} ${place.where}.",
            )
        },
    )
}
