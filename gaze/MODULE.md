# `:gaze`

**Tipo:** KMP, só `commonMain` (alvos `jvm()` e Android — este só com SDK, ver AGENTS.md §5) · **Pacote:** `io.github.takeshinishikawa.comunicador.gaze`

## Responsabilidade
Transformar `FaceFeatures` em direção do olhar e posição na grade: estimadores, filtros (One Euro/EMA), deriva, piscada longa, calibração/validação e qualidade do sinal com histerese.

## API pública (L03)
- `ProvisionalDirectionEstimator` — **provisório** até o L04: direção sem calibração por limiar + histerese
  (horizontal pela íris anatômica; vertical por `eyeLookUp − eyeLookDown`, ou íris sem blendshapes). Só para o lab.

## API pública prevista
- Estimadores de direção e de grade que consomem `FaceFeatures` e emitem `GazeSample`/`Direction`.
- Calibração (`CalibrationModel`) e indicador de qualidade do sinal.

## Regras
- Depende só de `:core`. Aritmética pura, sem alocação por amostra no caminho quente.
- Nunca recebe quadros nem landmarks.

## Como testar
`./gradlew :gaze:allTests`. Testes por replay de séries de características (`.ffs` sintético) e `FakeClock`; nunca quadros.
