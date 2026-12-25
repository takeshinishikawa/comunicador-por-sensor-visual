# `:safety`

**Tipo:** KMP (alvos `jvm()` e Android — este só com SDK, ver AGENTS.md da raiz §5) · **Pacote:** `io.github.takeshinishikawa.comunicador.safety`

## Responsabilidade
Campainha: `BellPort` e a retomada da chamada depois de reabrir o app (`BellSessionStore`).

## Regras
- Depende só de `:core`; nunca de `:vision` (build falha).
- A máquina de estados fica em `commonMain`, com `Clock` injetado; em `androidMain`, só o serviço e o som.
- Nada aqui lança para a tela: a campainha tem de funcionar com câmera, voz e disco falhando.

## Como testar
`./gradlew :safety:jvmTest` (sem SDK); `:safety:allTests` roda também no alvo Android. Fakes em `:core:testing`.
