package io.github.takeshinishikawa.comunicador.core.ui

import io.github.takeshinishikawa.comunicador.core.model.AppSettings

/**
 * A cópia das frases e dos ajustes em arquivo, na tela Ajustes. Como [PositionUi], sai de `:app`, à parte de [AppUiState].
 *
 * @property busy o que está sendo feito agora; enquanto não é `null`, não há botões.
 * @property message o que aconteceu no último pedido. @property failed ele não deu certo.
 * @property summary o arquivo lido, à espera de confirmação; nada mudou ainda.
 */
data class PhraseCopyUi(
    val busy: String? = null,
    val message: String? = null,
    val failed: Boolean = false,
    val summary: PhraseCopySummary? = null,
)

/**
 * O que restaurar vai mudar. Só números e ajustes: nenhuma frase.
 *
 * @property date dia da cópia, AAAA-MM-DD.
 * @property inFile frases criadas, mudadas, ocultas ou em outro lugar, no arquivo; [today], no app.
 * @property samePhrases as frases são as mesmas.
 * @property settings os do arquivo; os de hoje estão em [AppUiState.settings]. Restaurar só troca os que têm botão no app.
 */
data class PhraseCopySummary(val date: String, val inFile: Int, val today: Int, val samePhrases: Boolean, val settings: AppSettings)
