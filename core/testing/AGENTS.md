# `:core:testing`

**Tipo:** KMP, só `commonMain` (alvos `jvm()` e Android — este só com SDK, ver AGENTS.md da raiz §5) · **Pacote:** `io.github.takeshinishikawa.comunicador.core.testing`

## Responsabilidade
Fixtures de teste do domínio (ADR-008): tocar séries de `FaceFeatures` sem câmera, tempo virtual e voz falsa.

## Quem pode depender
**Só `commonTest` de outros módulos:** `commonTest.dependencies { implementation(project(":core:testing")) }`.
Nunca `commonMain`/`androidMain`, nunca `:app` nem `:lab:*` — o escritor `.ffs` e o gerador não podem entrar em binário.
Única exceção: ferramentas JVM em `:tools:*` (ex.: `:tools:replay`, que lê `.ffs`), que não entram em binário; nenhum
outro módulo pode depender de `:tools:*`.
Guarda: `gradle/module-rules.gradle.kts` (aplicada pelas duas raízes) falha o build se uma configuração que não
seja de teste (fora de `:tools:*`) declarar `project(":core:testing")`, se um módulo fora de `:tools:*` depender de
`:tools:*`, ou se um módulo `:tools:*` aplicar plugin Android (não pode virar APK/AAR).

## API pública
- `FakeClock` — `Clock` de tempo virtual (`advanceMillis`, `setNanos`; monotônico).
- `FakeFeatureSource(frames, clock?, paced, failAtEnd?)` — `FeatureSource` que toca uma série; `paced` espera pelos
  `tsNanos` (tempo virtual do `runTest`, sem erro acumulado); `failAtEnd` simula falha da câmera.
- `FakeSpeechEngine(firstAudioMillis, totalMillis)` — `SpeechSynthesizer` com latência e `failNext(code)`; grava `spoken`.
- `FakePhraseRepository` (árvore `SAMPLE`), `FakeSettingsRepository` (`saved`), `FakeCalibrationRepository` (`stored`, `unreadable`),
  `FakeLearnedWordsRepository` (`stored`, `failReads`, `saves`), `FakeKeyboard` (`Keyboard` de um nível por lado; é o valor, sem estado escondido),
  `FakeBell` (`rings`, `tests`; sem repetição, teto nem fim do teste), `FakeBellSessionStore` — em memória; o fluxo é `MutableStateFlow`, o teste escreve nele.
- `Ffs` — formato `.ffs` v2 (a v1 não tinha `faceX`/`faceY` e é recusada): `#ffs 2`, `#columns a,b,…` (ordem livre, conjunto exato `Ffs.COLUMNS`), comentários `#`,
  uma linha por quadro separada por vírgula. `write`/`writeToString`/`read`; erro = `FfsFormatException` (versão
  desconhecida, colunas faltando/desconhecidas, campo inválido). `Float` em texto mínimo que volta exato, sem
  `Float.toString` (igual em toda plataforma); `NaN`, `-0`, booleanos `1`/`0`. Leitura estrita (só a gramática que o escritor produz: sem `f`, hexa, espaços, `+`).
  Golden: `FfsGoldenTest` compara o `.ffs` de uma semente fixa a um hash FNV-1a versionado.
- `SyntheticSeries.generate(SyntheticParams)` → `Sequence<FaceFeatures>`; `writeFfs`/`ffsString` → `.ffs`.
  Parâmetros: semente, fps, duração, σ por eixo (íris x/y, yaw/pitch/roll), piscadas/min + histograma (`BlinkBin`),
  deriva/min, sacadas/min (salto ±amplitude em 4 direções), perdas de rosto/min, roteiro de alvos (`TargetStep`),
  blendshapes on/off; opcionais (desligados por padrão, série idêntica à v1): `blinkRampMillis` (piscada fecha em
  rampa e reabre em 2×) e `lidDownOpenFactor`/`lidDownBlink`/`lidNeutralY`/`lidDownFullY` (pálpebra cai e `eyeBlink`
  sobe com o olhar para baixo) e `closures` (`ClosureStep`: fechamento com hora marcada, parcial, com a íris descendo ou visto
  por um sinal só). Séries sintéticas servem de **sanidade, não de evidência** (modelo simples, sem
  tremulação nem assimetria). Taxas = eventos por minuto de tempo disponível. PRNG próprio `SplitMix64` e só aritmética
  IEEE-754 básica (normal por Irwin–Hall, sem `sin`/`ln`): mesma semente = mesma série em qualquer plataforma.
  Mudou o algoritmo → suba `GENERATOR_VERSION` e justifique a troca de goldens no PR.

## Regras
- `commonMain` depende só de `:core` (e `kotlinx-coroutines-core` via `:core`). `kotlinx-coroutines-test` só no
  `commonTest` deste e dos módulos consumidores (traga você mesmo se usar `runTest`).
- Nada de quadros nem landmarks: só `FaceFeatures`.

## Tolerâncias das estatísticas (SyntheticSeriesTest)
σ por eixo ±5% (20 min); piscadas e sacadas ±15%, perdas de rosto ±30% (60 min, Poisson); faixa do histograma ±0,07;
deriva ±3%; média por alvo ±0,005. Folga ≥ 3 erros-padrão; os testes rodam com semente fixa (determinísticos).

## Como testar
`./gradlew :core:testing:allTests`.
