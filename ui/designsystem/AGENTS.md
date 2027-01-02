# `:ui:designsystem`

**Tipo:** KMP com Compose Multiplatform, só alvo Android (entra só com SDK) · **Pacote:** `io.github.takeshinishikawa.comunicador.ui.designsystem`

## Responsabilidade
Tema e peças reutilizáveis das telas:
- `ComunicadorTheme` (escuro, letras em sp) e `Tone`: as únicas combinações de cor com texto. Cor nova = entrada nova em `Tone`, que os testes conferem.
- `GazeTarget` (alvo que enche), `RegionCard` (um lado da tela, com itens tocáveis um a um), `BellButton`, `BarButton`, `StatusStrip` + `statusLine` (estado do olhar e o que fazer).
- `LookPoint` (ponto para olhar) e `PlaceGuide` (molde, contorno do rosto e seta do celular): só desenho, sem toque.
- `FitText`: texto inteiro na maior letra que cabe, sem partir palavra; se não couber na menor, rola. `modifier` precisa limitar largura e altura.
- `Modifier.readAloud(texto)` + `LocalQuiet`: o que o leitor de tela lê sozinho quando muda, calado durante a fala da pessoa e a campainha. Nunca `liveRegion` direto.
- Só do teclado: `RegionCard(dense = true)` (letras com `MIN_KEY` = 36 dp em vez de 48, palavra longa partida com hífen) e `TailText` (o fim do texto).
- Contas sem Compose, testadas em `commonTest`: contraste (`Tone.kt`), ajuste da letra (`Fit.kt`), alternâncias (`SteadyFill.kt`), textos (`StatusLine.kt`), quando ler sozinho (`ReadAloud.kt`).

## Regras
- Depende só de `:core`. Expõe o Compose por `api`: `:ui:screens` não o declara de novo.
- Código em `commonMain`, sem `android.*`. Sem o plugin `org.jetbrains.compose` (não há recursos `Res`).
- Contraste ≥ 4,5:1, estado nunca só por cor, no máximo 3 alternâncias de brilho por segundo (todo andamento passa por `SteadyFill`).
- Fundo novo fica abaixo de 10% de luminância: trocar de um para outro nunca é clarão.

## Como escrever um teste de tela
Em `src/androidHostTest/kotlin`, herdando `UiHostTest` (Robolectric com gráficos nativos: a letra tem tamanho de verdade). Exemplo: `ComunicadorThemeTest`.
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
`./gradlew :ui:designsystem:testAndroidHostTest` (precisa do Android SDK; a CI roda pelo `allTests`). Conta e regra sem Compose: `commonTest`.
