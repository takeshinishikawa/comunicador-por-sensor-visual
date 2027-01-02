# `:ui:screens`

**Tipo:** KMP com Compose Multiplatform, só alvo Android (entra só com SDK) · **Pacote:** `io.github.takeshinishikawa.comunicador.ui.screens`

## Responsabilidade
As telas: recebem `AppUiState` (`core.ui`) e devolvem `UiAction`. Entrada única: `ComunicadorScreen(state, onAction, versionLabel, invite, diagnosis, position, alert, pin, copy, voice, credits, placement, place)`,
dentro de `ComunicadorTheme`.

| Arquivo | O quê |
| :--- | :--- |
| `ComunicadorScreen` | moldura comum: aviso de versão, estado do olhar, destaque, caminho, "Parar", barra com a campainha |
| `DirectionBoard` + `Slots` | frases, painel rápido e pausa: que ação está em cada lado; o meio fica vazio |
| `DirectionBoard`, forma do teclado | as mesmas proporções em todos os níveis; o fim do texto no meio, sem toque, e o texto inteiro na faixa de cima (`ComunicadorScreen`). O destaque da voz que falhou toma o lugar de uma faixa, com fundo de aviso, sem mexer nos lados |
| `PositionUi` (olhar travado ou conferindo o centro) | `DirectionBoard` mostra a mensagem e o guia do celular no meio; `ComunicadorScreen`, o ponto a olhar por cima, sem toque, **no lugar em que a calibração o mostra** (`LookTarget`), não no meio de cada tela |
| `AlertNotice` + `AlertStrip` | aviso do aparelho no lugar da faixa de estado, com "Fechar" à parte; o gesto da campainha ganha dele, e sem `onTop` só aparece quando a faixa diria que está tudo bem |
| `CalibrationScreen` | alvo na direção de `step`; falha e refazer um lado |
| `InviteContent` | pedido a quem cuida (permissão da câmera, calibrar), no lugar das frases; o texto vem de `:app`. O que toma o lugar de outro ignora o toque por 0,7 s (`Settling`) |
| `LivePlacement` | como pôr o celular, ao vivo, no convite de calibrar e na calibração que falhou: ocupa sempre o mesmo espaço, e só ali `placement` é coletada (é o que liga o sensor de luz) |
| `VoiceSection` | o alto da seção Voz e campainha (`VoiceSetup`): uma linha com a voz pronta; faltando, o que fazer e um botão; e o botão que testa a campainha, que só muda de texto |
| `PaceScreen` + `Pace` | a tela **Ajustes** (no código, `PACE`, `Pace` e `OpenPace`: ela já se chamou Ritmo). Primeira tela: editar frases, calibrar, tempo de olhar e as quatro seções; `ReachTest` guarda que em 360 dp nada pede arrastar. Fixar o app é `ScreenPin` (quem fixa é `:app`); os três tempos prontos partem do padrão de `AppSettings` |
| `SettingsPart` | `SettingsPart`: as partes dos Ajustes (quatro seções, diagnóstico e créditos). `ScreenPlace`: o aviso e a parte abertos, fora da tela para o Voltar do Android (`goBack`) alcançar; é ele que abre a seção da cópia a cada resposta nova, uma vez só. `PartHeader`: o alto de todas. Ao abrir e ao voltar, a parte nova ignora o toque por 0,7 s (`Settling`), menos na barra |
| `PhraseFileSection` | a cópia das frases em arquivo, na seção dela (`PhraseFile`): resposta e resumo a abrem sozinhos; sim e não trocados, em destaque |
| `CreditsScreen` | créditos e licenças, abertos por App e celular: a lista e, ao tocar, o texto inteiro. Quem lê os arquivos é `:app` |
| `DiagnosisScreen` | "Diagnóstico do app" (`DiagnosisSetup`), aberto por App e celular: o relatório, o botão que o copia como está na tela e, no fim, a medição de teste (`TestMeasurement`), que não é copiada. `report` só é chamado com ela à mostra |
| `PhraseEditorScreen` | editor de frases de quem cuida: lista e formulário, como vêm em `PhraseEditorUi`. Com o teclado do Android aberto, a campainha fica à vista. "Mudaram de lugar" e "não conseguiu guardar" ficam embaixo, fora do que rola, até um quarto da altura cada um. Com fonte de 1,3× ou mais, as setas de cada frase descem |

O único estado guardado aqui: o que está em `ScreenPlace` (o aviso inteiro, nunca por cima do formulário, e a parte dos Ajustes, que sair deles fecha), o texto digitado no editor (em `ComunicadorScreen`, para girar não o perder) e a confirmação de "Esquecer palavras aprendidas".

## Regras
- Depende só de `:core` e `:ui:designsystem`. Nada de regra de seleção, voz ou disco aqui: isso é de `:interaction` e `:app`.
- Código em `commonMain`, sem `android.*`. Exceção: `KeyboardThatDoesNotLearn`, em `androidMain`. As telas não se conhecem: quem troca de tela é `AppUiState.screen`.
- Modo só vertical (`AppSettings.isVertical`): nada fica à esquerda nem à direita; o que perdeu o lado (frases e pausa no painel) vai para a barra. `VERTICAL_WARNING` acompanha todo botão que o liga. Deitado, um grupo cheio de rótulos no limite do editor pode rolar.
- Letra que não cabe diminui ou rola, nunca corta: `LayoutTest` confere em retrato e paisagem de 6", fonte 1,3× e 2×; as de quem cuida, também em 320 dp. Tela nova entra nele.
- Tela que pode não caber usa `verticalScrollWithBar` (a barra diz que há mais embaixo); o aviso não rola.
- Nada muda de lugar quando o rosto some, a fala começa ou o gesto da campainha aparece: é para lá que a pessoa está olhando.
- Leitor de tela: o que se lê sozinho usa `readAloud`, que se cala enquanto a pessoa fala ou a campainha está em curso (`ComunicadorScreen` diz quando). Só o
  destaque da voz que falhou é lido sempre. Todo botão tem rótulo com palavra. Tela de quem cuida tem `paneTitle`; as do olhar e a calibração, não.
- Botões lado a lado nos Ajustes usam `SideBySide`: viram coluna com fonte de 1,3× ou mais. Ajuste novo entra numa seção e no `ReachTest`.
- O texto do aviso é obrigatório e fechado: não encurtar.

## Como escrever um teste de tela
Em `src/androidHostTest/kotlin`, herdando `UiHostTest` (Robolectric com gráficos nativos: a letra tem tamanho de verdade). Exemplo: `NoticeScreenTest`.
```kotlin
@OptIn(ExperimentalTestApi::class)
class MinhaTelaTest : UiHostTest() {
    @Test
    fun mostraOTitulo() = runComposeUiTest { // androidx.compose.ui.test.v2
        setContent { ComunicadorTheme { MinhaTela() } }
        onNodeWithText("Título").assertIsDisplayed()
    }
}
```
`./gradlew :ui:screens:testAndroidHostTest` (precisa do Android SDK; a CI roda pelo `allTests`). Conta e regra sem Compose: `commonTest`.
