# `:core`

**Tipo:** KMP, só `commonMain` (alvos `jvm()` e Android — este só com SDK, ver AGENTS.md da raiz §5) · **Pacote:** `io.github.takeshinishikawa.comunicador.core`

## Responsabilidade
Tipos imutáveis do domínio e **contratos (portas)** que os outros módulos implementam ou consomem. Não depende de nenhum módulo.

## API pública (F0, congelada no L02)
- `core.model`: `FaceFeatures` (só escalares; `noFace(ts)`), `QualityFlags` (máscara de bits, `value class`),
  `Direction`, `GazeSample`, `ScreenPoint`, `SwitchEvent`/`SwitchSource`, `DeviceTier`, `PipelineConfig`/`InferenceDelegate`,
  `PerfState`, `EventCode` (código numérico estável).
- `core.port` (KDoc com contrato de thread e de erro): `FeatureSource` (`Flow<FaceFeatures>` frio; falha = `FeatureSourceException(code)`),
  `SpeechSynthesizer` → `SpeechResult`, `Clock` (monotônico, ns), `DispatcherProvider` (`pipeline` = 1 tarefa por vez),
  `SafeLog` (só `EventCode` + `Long`; sem parâmetro de texto).
- Dependência exposta: `kotlinx-coroutines-core` (`api`).

## API do app (primeira fatia, congelada no TK-073)
- `core.model`: `LearnedWords` (contagens do teclado, com limite; nem erro nem `toString` mostram palavra); `DirectionMode`, `AccessMode`, `SelectionSource`, `YesNoMapping`; `PhraseNode`/`PhraseTree` (≤ 12 por nível, ids únicos; `hidden` guarda o lugar, `fixed` quem cuida não muda; todo grupo tem 1 à vista), `PhraseText` (regra do texto que quem cuida digita);
  `AppSettings` (faixas no companion; `OFFERED_MODES` = modos com botão nos Ajustes; `panelYesNo` = onde Sim e Não ficam de fato, que no modo só vertical nunca é nos lados); `CalibrationKey`/`StoredCalibration` (≤ 64 números, só agregados); `GazeAvailability` (`OUT_OF_PLACE` = saiu do lugar; `CENTER_CHECK` = no lugar, conferindo o centro; `SAFE_MODE` = o app falhou várias vezes e abriu sem a câmera); `BellState`.
- `core.ui` (dados, sem Compose): `AppUiState` (o que as telas mostram), `PositionUi` (olhar travado por posição, e como pôr o celular antes de calibrar) e `PhraseCopyUi` (cópia em arquivo), que saem de `:app`, à parte do estado, `UiAction` (o que o toque pede), `AppEffect` (o que `:app` executa).
  Caminho: olhar, toque e tempo → `:interaction` → `AppUiState` + `AppEffect`.
- `core.port`: `PhraseRepository`, `SettingsRepository`, `CalibrationRepository`, `BellPort`, `BellSessionStore`. Leitura que falha
  devolve o padrão; nada disso lança para a tela. `PhraseRepository.storage` diz se as frases já foram lidas e guardadas: sem ler, não se edita. `SettingsRepository.awaitLoaded` e `update` dizem se o disco respondeu. `LearnedWordsRepository`, idem, mas `load` devolve `null` se não deu para ler agora: aí não se grava por cima. `DraftRepository`: o texto ainda não falado; dado pessoal, apagado quando falado ou, se velho, na abertura seguinte do app.
- `core.port.Keyboard` (`KeyStep`, `KeyCommand`): o teclado visto por `:interaction`, imutável; quem implementa é `:communication`.

## Fixtures de teste
Em `:core:testing` (ver `core/testing/AGENTS.md`): `FakeClock`, `FakeFeatureSource`, `FakeSpeechEngine`, um fake por porta do app, formato `.ffs`, gerador sintético.

## Regras
- Contratos congelados no 1º lote de cada marco; mudar contrato = tarefa própria.
- Nada de `java.*`/`android.*`. `FaceFeatures` não é serializável (nada do rosto em disco) — `FaceFeaturesPrivacyTest` (jvmTest) falha se virar.
- `SafeLog` nunca ganha parâmetro de texto — `SafeLogSignatureTest` (jvmTest) falha se ganhar.
- Convenções de sinal/unidade dos campos de `FaceFeatures` estão no KDoc da classe.

## Como testar
`./gradlew :core:allTests` (`kotlin.test` em `commonTest`; guardas por reflexão em `jvmTest`).
