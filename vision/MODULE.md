# `:vision`

**Tipo:** KMP (`commonMain` + `androidMain` + `jvm` para testes do comum) · **Pacote:** `io.github.takeshinishikawa.comunicador.vision`

## Responsabilidade
Câmera frontal + MediaPipe Face Landmarker + extração de características + desempenho adaptativo. Único módulo que vê quadros e landmarks.

## API pública prevista
- Expõe só `FeatureSource` (de `:core`) e `PerfState`.
- Em `commonMain`: extrator de características, `AdaptiveController`, política térmica sem SO.
- Em `androidMain`: CameraX (`KEEP_ONLY_LATEST`, limitador de taxa), Landmarker, `ThermalMonitor`.

## Regras
- **Quadros e landmarks só em RAM**, nunca gravados; landmarks `internal`; `MPImage`/`ImageProxy`/`NormalizedLandmark` fora da API pública.
- 1 quadro em processamento; resolução não cai sozinha durante a sessão; zero alocação por quadro.
- `androidMain` só com CameraX/MediaPipe. Código copiado do Gameface mantém cabeçalho Apache-2.0.

## Como testar
`./gradlew :vision:allTests` (testes do comum na JVM). Medidas de aparelho pelo `:lab:f0`.
