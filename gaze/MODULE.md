# `:gaze`

**Tipo:** KMP, só `commonMain` (alvos `jvm()` e Android — este só com SDK, ver AGENTS.md §5) · **Pacote:** `io.github.takeshinishikawa.comunicador.gaze`

## Responsabilidade
Transformar `FaceFeatures` em direção do olhar e posição na grade: estimadores, filtros (One Euro/EMA), deriva, piscada longa, calibração/validação e qualidade do sinal com histerese.

## API pública (L04, recorte)
- `SignalVariant { BLENDSHAPES, IRIS_ONLY }` e `DirectionSignals` — sinais brutos sem calibração: horizontal = média da
  íris x nas duas variantes; vertical = `(eyeLookUp L+R − eyeLookDown L+R)/2` (BLENDSHAPES) ou média da íris y
  (IRIS_ONLY); `eyesClosed` por `eyeBlink` ou abertura.
- `AxisCalibration(neutral, positive, negative)` — medianas no centro e nos dois extremos do eixo (positive = alvo à
  direita/em cima). `normalize` = `(bruto − neutro)` dividido pela amplitude **do lado** correspondente: 0 no neutro,
  ±1 no extremo. Independe da convenção de sinal do bruto. Lado com amplitude < mínimo (ou do mesmo lado do outro e
  menor) é inutilizável → 0.
- `VariantCalibration(horizontal, vertical)` e `DirectionCalibration(blendshapes?, irisOnly)` — uma calibração **por
  orientação da tela** (quem guarda escolhe pela orientação; o neutro muda com a posição da câmera). `blendshapes` nulo
  se a coleta não teve blendshapes.
- `CalibratedDirectionEstimator(calibration, variant, Config)` — sinal normalizado, limiar de entrada 0,5 e saída 0,3
  (frações do extremo), eixo de maior módulo vence, permanência mínima de 150 ms para qualquer troca (inclusive voltar
  ao centro). Sem rosto, olhos fechados, sinal ausente ou sem calibração da variante → `UNKNOWN`. Expõe sinais brutos e
  normalizados (`lastRaw*`, `lastNormalized*`) para o laboratório.
- `DirectionCalibrationCollector(Config)` — coleta guiada: centro 2 s, depois cima, baixo, esquerda e direita 1,5 s
  cada; descarta os primeiros 0,5 s de cada alvo; rejeita sem rosto/olhos fechados; mediana por sinal (as duas
  variantes sobre as mesmas amostras); refaz o alvo com < 8 amostras, até 3 tentativas (depois `FAILED`). Tempo pelos
  `tsNanos`; só agregados em `result`.
- `DirectionAccuracyTrial(seed, scoreBlendshapes, Config)` — teste de acerto (TK-033 simplificado): 5 alvos de cada
  direção embaralhados, descanso no centro antes de cada um (2 s o primeiro, 1 s os demais), até 3 s por alvo. Acerto =
  direção calibrada igual ao alvo por 0,3 s sem interrupção; tempo até acertar inclui esses 0,3 s. As duas variantes
  são pontuadas sobre os mesmos quadros e o alvo só avança quando todas acertaram ou deu o tempo. `results()` = acertos
  total e por direção e tempo médio, por variante; só contadores em RAM.

Fora deste recorte: filtros One Euro/EMA e maioria em janela (TK-030), compensação de pose, "melhor olho", modos
2/3 e só vertical, goldens (TK-032), piscada longa (TK-035).

## Regras
- Depende só de `:core`. Aritmética pura, sem alocação por amostra no caminho quente.
- Nunca recebe quadros nem landmarks.

## Como testar
`./gradlew :gaze:allTests`. Testes por replay de séries de características (`.ffs` sintético) e `FakeClock`; nunca quadros.
