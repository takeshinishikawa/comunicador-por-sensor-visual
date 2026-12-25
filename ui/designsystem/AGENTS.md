# `:ui:designsystem`

**Tipo:** KMP com Compose Multiplatform, só alvo Android (entra só com SDK) · **Pacote:** `io.github.takeshinishikawa.comunicador.ui.designsystem`

## Responsabilidade
Tema e peças reutilizáveis das telas. Hoje: `ComunicadorTheme` (provisório: tema escuro padrão do Material).

## Regras
- Depende só de `:core`. Expõe o Compose por `api`: `:ui:screens` não o declara de novo.
- Código em `commonMain`, sem `android.*`. Sem o plugin `org.jetbrains.compose` (não há recursos `Res`).
- Contraste ≥ 4,5:1, estado nunca só por cor, no máximo 3 alternâncias de brilho por segundo.

## Como escrever um teste de tela
Em `src/androidHostTest/kotlin`, herdando `UiHostTest` (Robolectric, sem aparelho). Exemplo: `ComunicadorThemeTest`.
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
