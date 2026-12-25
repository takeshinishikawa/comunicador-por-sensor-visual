# `:data`

**Tipo:** KMP (alvos `jvm()` e Android — este só com SDK, ver AGENTS.md da raiz §5) · **Pacote:** `io.github.takeshinishikawa.comunicador.data`

## Responsabilidade
Frases padrão, ajustes e calibração gravados: `PhraseRepository`, `SettingsRepository`, `CalibrationRepository`, `BellSessionStore`.

## Regras
- Depende só de `:core`; nunca de `:vision` (build falha). Único módulo que pode usar Room e DataStore, e só em `androidMain`.
- Codificar e decodificar ficam em `commonMain`, testados na JVM. Dado ilegível = padrão, nunca exceção para a tela.
- Do rosto, só `StoredCalibration` (agregados). Quadro, ponto do rosto ou série por quadro: nunca (AGENTS.md §1).

## Como testar
`./gradlew :data:jvmTest` (sem SDK); `:data:allTests` roda também no alvo Android. Fakes em `:core:testing`.
