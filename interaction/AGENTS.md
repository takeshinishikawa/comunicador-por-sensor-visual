# `:interaction`

**Tipo:** KMP, só `commonMain` (alvos `jvm()` e Android — este só com SDK, ver AGENTS.md da raiz §5) · **Pacote:** `io.github.takeshinishikawa.comunicador.interaction`

## Responsabilidade
Máquina do app inteiro, pura: olhar (`GazeSample`), toque (`UiAction`) e tempo entram; `AppUiState` e `AppEffect` saem. Permanência,
divisão sucessiva por direção, comando global da campainha, pausa e prioridade entre toque e olhar.

## Regras
- Depende só de `:core`. Sem Compose, sem Android, sem corrotina própria: quem chama dá o tempo (`Clock` ou carimbo).
- Seleção falsa é o pior defeito aqui: toda regra nova vem com teste de repouso ruidoso.
- Toque vale na hora e a campainha responde em todos os estados, inclusive na Pausa.

## Como testar
`./gradlew :interaction:jvmTest` (sem SDK); `:interaction:allTests` roda também no alvo Android. Fakes em `:core:testing`.
