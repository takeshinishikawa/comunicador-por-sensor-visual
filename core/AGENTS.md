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
- Previstos para a v1.0 (TK-073): `Target`, `SelectionEvent`, `AccessMode`, `PostureProfile`, `CalibrationModel`, `Phrase`, `VoiceProfile`;
  portas `PhraseRepository`, `SettingsRepository`, `BellPort`.

## Fixtures de teste
Em `:core:testing` (ver `core/testing/AGENTS.md`): `FakeClock`, `FakeFeatureSource`, `FakeSpeechEngine`, formato `.ffs`, gerador sintético.

## Regras
- Contratos congelados no 1º lote de cada marco; mudar contrato = tarefa própria.
- Nada de `java.*`/`android.*`. `FaceFeatures` não é serializável (nada do rosto em disco) — `FaceFeaturesPrivacyTest` (jvmTest) falha se virar.
- `SafeLog` nunca ganha parâmetro de texto — `SafeLogSignatureTest` (jvmTest) falha se ganhar.
- Convenções de sinal/unidade dos campos de `FaceFeatures` estão no KDoc da classe.

## Como testar
`./gradlew :core:allTests` (`kotlin.test` em `commonTest`; guardas por reflexão em `jvmTest`).
