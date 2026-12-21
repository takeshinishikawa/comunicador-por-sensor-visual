# `:core`

**Tipo:** KMP, só `commonMain` (alvos `jvm()` e Android — este só com SDK, ver AGENTS.md §5) · **Pacote:** `io.github.takeshinishikawa.comunicador.core`

## Responsabilidade
Tipos imutáveis do domínio e **contratos (portas)** que os outros módulos implementam ou consomem. Não depende de nenhum módulo.

## API pública (F0, congelada no L02)
- `core.model`: `FaceFeatures` (só escalares; `noFace(ts)`), `QualityFlags` (máscara de bits, `value class`),
  `Direction`, `GazeSample`, `ScreenPoint`, `SwitchEvent`/`SwitchSource`, `DeviceTier`, `PipelineConfig`/`InferenceDelegate`,
  `PerfState`, `EventCode` (código numérico estável).
- Previstos para a v1.0 (TK-073): `Target`, `SelectionEvent`, `AccessMode`, `PostureProfile`, `CalibrationModel`, `Phrase`, `VoiceProfile`.

## Regras
- Contratos congelados no 1º lote de cada marco; mudar contrato = tarefa própria.
- Nada de `java.*`/`android.*`. `FaceFeatures` não é serializável (nada do rosto em disco) — `FaceFeaturesPrivacyTest` (jvmTest) falha se virar.
- Convenções de sinal/unidade dos campos de `FaceFeatures` estão no KDoc da classe.

## Como testar
`./gradlew :core:allTests` (`kotlin.test` em `commonTest`; guardas por reflexão em `jvmTest`).
