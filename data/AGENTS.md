# `:data`

**Tipo:** KMP (alvos `jvm()` e Android — este só com SDK, ver AGENTS.md da raiz §5) · **Pacote:** `io.github.takeshinishikawa.comunicador.data`

## Responsabilidade
Frases padrão, ajustes, calibração, palavras aprendidas e o texto não falado: `PhraseRepository`, `SettingsRepository`, `CalibrationRepository`,
`LearnedWordsRepository`, `DraftRepository`, `BellSessionStore`.

## API pública
**commonMain**
- `StoredPhraseRepository(store, scope)` (`PhraseRepository`): as frases editadas, num texto só. Até ler, e se está ilegível, são `DefaultPhrases.TREE`,
  que é código. Disco que falhou ao ler não é "sem frases": tenta de novo, e até conseguir `save` não grava. Som, campainha, teclado e item fixo
  nunca vêm do disco. Item fixo novo pede versão nova do formato. A **ordem da raiz** importa (Dor, Respirar, Algo errado, Chamar ajuda e Escrever a 2 seleções): leia o KDoc antes de mexer.
- `KeyValueStore`: textos por chave; é o único contato com o disco, e pode lançar. Quem trata são os repositórios.
- `StoredSettingsRepository(store, scope)`: lê ao ser criado; `awaitLoaded()` volta quando a leitura terminou (`false` = o disco falhou: o que está na memória é o padrão).
- `PhraseBackupCodec`, `PhraseBackup`: o arquivo da cópia das frases e dos ajustes, em bytes. Lista fechada do que entra; `read` é tudo ou nada e não confia no arquivo; `settingsOver` escolhe os ajustes que restaurar troca. Mudou `PhrasesCodec`, `SettingsCodec` ou a tela inicial? Um arquivo antigo tem de continuar legível (`PhraseBackupTest`).
- `StoredLearnedWordsRepository(store)` (contagens, nunca a frase; `load` `null` = disco falhou agora, não grave por cima), `StoredCalibrationRepository(store)` e `StoredBellSession(store)` (`BellSessionStore`).
- `StoredDraftRepository(store, wallClockMillis)`: o texto do teclado ainda não falado, com a hora da última mudança; com 12 h ou ilegível, não volta, e é `load` (uma por abertura do app) que o apaga, não o relógio.

**androidMain:** `openKeyValueStore(context)`, sobre o DataStore (`files/datastore/comunicador.preferences_pb`). Arquivo
corrompido recomeça vazio.

Cada repositório é criado **uma vez por processo**: a cópia em memória é a que vale quando o disco falha.

## Regras
- Formatos gravados em `Codecs.kt`, com versão no começo e `#` no fim. Ajuste inválido volta sozinho ao padrão; frases,
  calibração e palavras aprendidas são tudo ou nada.
- Depende só de `:core`; nunca de `:vision` (build falha). Único módulo que pode usar Room e DataStore, e só em `androidMain`.
- Codificar e decodificar ficam em `commonMain`, testados na JVM. Dado ilegível = padrão, nunca exceção para a tela.
- Do rosto, só `StoredCalibration` (agregados). Quadro, ponto do rosto ou série por quadro: nunca (AGENTS.md §1).

## Como testar
`./gradlew :data:jvmTest` (sem SDK); `:data:allTests` roda também no alvo Android. O DataStore de verdade é
testado em `androidHostTest` (Robolectric), que só roda na CI. Fakes em `:core:testing`.
