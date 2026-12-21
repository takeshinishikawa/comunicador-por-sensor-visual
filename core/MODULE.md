# `:core`

**Tipo:** KMP, só `commonMain` (alvos `jvm()` e Android — este só com SDK, ver AGENTS.md §5) · **Pacote:** `io.github.takeshinishikawa.comunicador.core`

## Responsabilidade
Tipos imutáveis do domínio e **contratos (portas)** que os outros módulos implementam ou consomem. Não depende de nenhum módulo.

## API pública prevista
- Tipos: `FaceFeatures` (escalares), `GazeSample`, `Direction`, `ScreenPoint`, `Target`, `SelectionEvent`, `AccessMode`, `PostureProfile`, `CalibrationModel`, `Phrase`, `VoiceProfile`, `DeviceTier`, `PipelineConfig`, `EventCode`.
- Portas: `FeatureSource`, `SpeechSynthesizer`, `PhraseRepository`, `SettingsRepository`, `BellPort`; utilitários `Clock`, `DispatcherProvider`, `SafeLog`.
- Fixtures de teste (`:core:testing`, futuro): `FakeClock`, `FakeFeatureSource`, `FakeSpeechEngine`, gerador sintético, leitor `.ffs`.

## Regras
- Contratos congelados no 1º lote de cada marco; mudar contrato = tarefa própria.
- Nada de `java.*`/`android.*`. `FaceFeatures` não é serializável (nada do rosto em disco).
- Hoje só existe o andaime (`CoreModule`).

## Como testar
`./gradlew :core:allTests` (`kotlin.test` em `commonTest`, roda na JVM).
