# `:core:testing`

**Tipo:** KMP, só `commonMain` (alvos `jvm()` e Android — este só com SDK, ver AGENTS.md §5) · **Pacote:** `io.github.takeshinishikawa.comunicador.core.testing`

## Responsabilidade
Fixtures de teste do domínio (ADR-008): tocar séries de `FaceFeatures` sem câmera, tempo virtual e voz falsa.

## Quem pode depender
**Só `commonTest` de outros módulos:** `commonTest.dependencies { implementation(project(":core:testing")) }`.
Nunca `commonMain`/`androidMain`, nunca `:app` nem `:lab:*` — o escritor `.ffs` e o gerador não podem entrar em binário.

## API pública
- `FakeClock` — `Clock` de tempo virtual (`advanceMillis`, `setNanos`; monotônico).
- `FakeFeatureSource(frames, clock?, paced, failAtEnd?)` — `FeatureSource` que toca uma série; `paced` espera pelos
  `tsNanos` (tempo virtual do `runTest`, sem erro acumulado); `failAtEnd` simula falha da câmera.
- `FakeSpeechEngine(firstAudioMillis, totalMillis)` — `SpeechSynthesizer` com latência e `failNext(code)`; grava `spoken`.
- `Ffs` — formato `.ffs` v1: `#ffs 1`, `#columns a,b,…` (ordem livre, conjunto exato `Ffs.COLUMNS`), comentários `#`,
  uma linha por quadro separada por vírgula. `write`/`writeToString`/`read`; erro = `FfsFormatException` (versão
  desconhecida, colunas faltando/desconhecidas, campo inválido). `Float` em texto mínimo que volta exato, sem
  `Float.toString` (igual em toda plataforma); `NaN`, `-0`, booleanos `1`/`0`.

## Regras
- `commonMain` depende só de `:core` (e `kotlinx-coroutines-core` via `:core`). `kotlinx-coroutines-test` só no
  `commonTest` deste e dos módulos consumidores (traga você mesmo se usar `runTest`).
- Nada de quadros nem landmarks: só `FaceFeatures`.

## Como testar
`./gradlew :core:testing:allTests`.
