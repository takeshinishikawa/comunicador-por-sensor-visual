# `:data`

**Tipo:** KMP (alvos `jvm()` e Android — este só com SDK, ver AGENTS.md da raiz §5) · **Pacote:** `io.github.takeshinishikawa.comunicador.data`

## Responsabilidade
Frases padrão, ajustes, calibração e palavras aprendidas: `PhraseRepository`, `SettingsRepository`, `CalibrationRepository`,
`LearnedWordsRepository`, `BellSessionStore`.

## API pública
**commonMain**
- `DefaultPhraseRepository` (`PhraseRepository`) serve `DefaultPhrases.TREE`: as frases padrão são código, sem arquivo e sem
  espera. A **ordem da raiz** importa (Dor, Respirar, Algo errado, Chamar ajuda e Escrever a 2 seleções): leia o KDoc antes de mexer.
- `KeyValueStore`: textos por chave; é o único contato com o disco, e pode lançar. Quem trata são os repositórios.
- `StoredSettingsRepository(store, scope)`: lê ao ser criado; `awaitLoaded()` volta quando a leitura terminou, bem ou mal.
- `StoredLearnedWordsRepository(store)` (contagens, nunca a frase; `load` `null` = disco falhou agora, não grave por cima), `StoredCalibrationRepository(store)` e `StoredBellSession(store)` (`BellSessionStore`).

**androidMain:** `openKeyValueStore(context)`, sobre o DataStore (`files/datastore/comunicador.preferences_pb`). Arquivo
corrompido recomeça vazio.

Cada repositório é criado **uma vez por processo**: a cópia em memória é a que vale quando o disco falha.

## Regras
- Formatos gravados em `Codecs.kt`, com versão no começo e `#` no fim. Ajuste inválido volta sozinho ao padrão; calibração e
  palavras aprendidas são tudo ou nada.
- Depende só de `:core`; nunca de `:vision` (build falha). Único módulo que pode usar Room e DataStore, e só em `androidMain`.
- Codificar e decodificar ficam em `commonMain`, testados na JVM. Dado ilegível = padrão, nunca exceção para a tela.
- Do rosto, só `StoredCalibration` (agregados). Quadro, ponto do rosto ou série por quadro: nunca (AGENTS.md §1).

## Como testar
`./gradlew :data:jvmTest` (sem SDK); `:data:allTests` roda também no alvo Android. O DataStore de verdade é
testado em `androidHostTest` (Robolectric), que só roda na CI. Fakes em `:core:testing`.
