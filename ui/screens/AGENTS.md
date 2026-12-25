# `:ui:screens`

**Tipo:** KMP com Compose Multiplatform, só alvo Android (entra só com SDK) · **Pacote:** `io.github.takeshinishikawa.comunicador.ui.screens`

## Responsabilidade
As telas: recebem `AppUiState` (`core.ui`) e devolvem `UiAction`. Hoje só `NoticeScreen`, provisória, com o aviso obrigatório (`NOTICE_TEXT`).

## Regras
- Depende só de `:core` e `:ui:designsystem`. Nada de regra de seleção, voz ou disco aqui: isso é de `:interaction` e `:app`.
- Código em `commonMain`, sem `android.*`. As telas não se conhecem: quem troca de tela é `AppUiState.screen`.
- O texto do aviso é obrigatório e fechado: não encurtar.

## Como escrever um teste de tela
Em `src/androidHostTest/kotlin`, herdando `UiHostTest` (Robolectric, sem aparelho). Exemplo: `NoticeScreenTest`.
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
