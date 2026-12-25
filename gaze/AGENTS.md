# `:gaze`

**Tipo:** KMP, só `commonMain` (alvos `jvm()` e Android — este só com SDK, ver AGENTS.md da raiz §5) · **Pacote:** `io.github.takeshinishikawa.comunicador.gaze`

## Responsabilidade
Transformar `FaceFeatures` em direção do olhar e posição na grade: estimadores, filtros (One Euro/EMA), deriva, piscada longa, calibração/validação e qualidade do sinal com histerese.

## API pública (L04, recorte)
- `SignalVariant { BLENDSHAPES, IRIS_ONLY }` e `DirectionSignals` — sinais brutos sem calibração: horizontal da íris = média
  da íris x; horizontal por blendshapes (`horizontalBlendshapes`) = `((InLeft − OutLeft) + (OutRight − InRight))/2`
  na convenção do ARKit (`eyeLookInLeft`/`eyeLookOutRight` = olhar para a direita do usuário; se o modelo trocar os
  rótulos dos olhos, o sinal inverte inteiro sem se anular e a calibração absorve); `HorizontalSource { IRIS,
  BLENDSHAPES }`; vertical = `(eyeLookUp L+R − eyeLookDown L+R)/2` (BLENDSHAPES) ou média da íris y
  (IRIS_ONLY). `eyesClosed(f, EyeClosure, neutralOpenness, neutralBlink)`: com o neutro calibrado, fechado só se as
  duas aberturas < `0,5 × abertura do neutro` **e** os dois `eyeBlink` > `neutro + 0,6 × (1 − neutro)` (só o critério
  disponível, se faltar blendshape/abertura) — olhar para baixo abaixa a pálpebra e sobe `eyeBlink` sem ser piscada;
  sem neutro, limites fixos (abertura < 0,10 ou `eyeBlink` > 0,55).
- `AxisCalibration(neutral, positive, negative, neutralMad)` — medianas no centro e nos dois extremos do eixo (positive
  = alvo à direita/em cima) e MAD do sinal no centro (ruído do neutro). `minSpanFor(base)` = `max(base, 3 × MAD)`
  (só `base` sem MAD): lado menor que o ruído do neutro não conta. `normalize` = `(bruto − neutro)` dividido pela amplitude **do lado** correspondente: 0 no neutro,
  ±1 no extremo. Independe da convenção de sinal do bruto. Lado com amplitude < mínimo (ou do mesmo lado do outro e
  menor) é inutilizável → 0.
- `VariantCalibration(horizontal, vertical, horizontalSource)` e `DirectionCalibration(blendshapes?, irisOnly,
  neutralOpenness, neutralBlink, downOpenness, downBlink, horizontalBlendshapes?)` — a variante só íris usa a íris nos
  dois eixos; a com blendshapes usa no horizontal o sinal de **maior amplitude calibrada** (`chooseHorizontal`:
  `axisQuality` = menor lado ÷ amplitude mínima efetiva, empate → íris); `horizontalBlendshapes` guarda o eixo
  `eyeLookIn/Out` medido. `weakSides()` = lados que a variante principal não reconhece (quem coleta refaz);
  `weakSides(variante)` = o mesmo para cada variante (relatório das duas).
  Medianas da abertura e do `eyeBlink` no centro (referência de olho
  fechado) e no alvo de baixo (piso da piscada longa; `NaN` em calibração antiga). Uma calibração **por
  orientação da tela** (quem guarda escolhe pela orientação; o neutro muda com a posição da câmera). `blendshapes` nulo
  se a coleta não teve blendshapes.
- `CalibratedDirectionEstimator(calibration, variant, Config)` — sinal normalizado, limiar de entrada 0,5 e saída 0,3
  (frações do extremo), eixo de maior módulo vence; a histerese libera a troca de eixo quando o outro eixo passa da
  entrada e fica maior que o atual; permanência mínima de 150 ms para qualquer troca (inclusive voltar ao centro).
  Amplitude mínima por lado `max(0,005 íris | 0,03 blend, 3 × MAD do neutro)` (`minSpanHorizontal`/`minSpanVertical`);
  olho fechado relativo ao neutro (`lastEyesClosed`). Sem rosto, olhos fechados, sinal ausente ou sem calibração da variante → `UNKNOWN`. Expõe sinais brutos e
  normalizados (`lastRaw*`, `lastNormalized*`) para o laboratório.
- **Filtros (TK-030)**, sem alocação por amostra, aritmética básica (iguais em toda plataforma):
  `OneEuroFilter(Params(minCutoffHz = 1, beta = 0,5, dCutoffHz = 1))` por tempo (`tsNanos`); `RampedEma(Params(alpha =
  0,3))` por amostra, com rampa (média simples até o peso chegar a `alpha`); `MajorityWindow(size, minVotes = size/2+1)`
  para `Direction` (troca só com maioria; `UNKNOWN` zera e sai na hora). `NaN` zera os filtros de sinal; no One Euro,
  Δt = 0 devolve a última saída e Δt < 0 (relógio voltou) chama `reset` e a amostra recomeça o filtro. Padrões =
  valores de partida para o sinal normalizado (±1 no extremo), a ajustar na F0. **A maioria conta por quadros e soma
  latência à permanência mínima:** até `150 ms + minVotes / fps` (janela 5: +100 ms a 30 fps, +200 ms a 15 fps) —
  conta no tempo de seleção por permanência.
- `CalibratedDirectionEstimator.Config.signalFilter` (`SignalFilter.NONE` padrão, `ONE_EURO`, `EMA`) filtra os sinais
  normalizados antes do limiar; `majorityWindow` (0 = desligada) aplica maioria à direção depois da permanência mínima.
  Sem rosto ou sinal ausente zeram os filtros. **Olho fechado congela** (não zera) filtros, maioria e direção atual (só
  cancela a troca pendente) e o tempo dos filtros não anda durante o fechamento: o 1º quadro depois da piscada, com a
  pálpebra ainda baixando (puxa o vertical para BAIXO), é suavizado pelo estado anterior em vez de virar semente, e a
  direção volta sem nova permanência. Fechamento ou intervalo entre quadros filtrados > `filterFreezeMaxMillis`
  (300 ms) zera tudo. A saída durante a piscada continua `UNKNOWN` (manter a direção nas piscadas curtas antes da
  seleção por dwell é tarefa futura).
- `DirectionCalibrationCollector(Config)` — coleta guiada: centro 2 s, depois cima, baixo, esquerda e direita 1,5 s
  cada; descarta os primeiros 0,5 s de cada alvo; rejeita sem rosto/olhos fechados; mediana por sinal (as duas
  variantes sobre as mesmas amostras); no centro guarda também MAD de cada sinal e medianas de abertura/`eyeBlink`, e
  dos alvos seguintes em diante "olho fechado" é relativo a esse neutro (o alvo de baixo não perde amostras por causa
  da pálpebra); no alvo de baixo guarda as medianas de abertura/`eyeBlink` (`downOpenness`/`downBlink`); refaz o alvo com < 8 amostras, até 3 tentativas (depois `FAILED`). Tempo pelos
  `tsNanos`; só agregados em `result`.
- `DirectionAccuracyTrial(seed, scoreBlendshapes, Config)` — teste de acerto (TK-033 simplificado): 5 alvos de cada
  direção embaralhados **sem o mesmo alvo duas vezes seguidas**, descanso no centro antes de cada um (2 s o primeiro,
  1 s os demais), até 3 s por alvo. O alvo só aparece depois do descanso **e** de centro estável por 0,3 s: `onFrame(..., centered)`
  recebe o "centro" de quem chama — no lab, `CenterStabilityPolicy` (|h| e |v| **calibrados** < 0,35 ou, com
  `isCentered(estimador)`, sinal bruto a menos de `noiseMads` = 3 MAD do neutro: **piso de ruído** para lado calibrado
  estreito, onde o ruído do neutro sozinho passava de 0,35; lado ≥ ~8,6 MAD não muda; `horizontalCentered`/
  `verticalCentered` por eixo; o estimador expõe `neutralHorizontal/Vertical` e `neutralMadHorizontal/Vertical`); sem ele, CENTRO em todas as variantes pontuadas. Sem centro em 3 s extras = tentativa perdida; até 3
  tentativas por alvo (`centerAttempt`; com `pauseForCenterPrompt` para em `HOLD` até `resumeAfterCenterPrompt()`, para o
  aviso por voz); depois o alvo é **descartado** (`discarded`, `discardedByDirection`, fora do total) e o teste **segue**
  — nunca encerra por descartes. Com `pauseBeforeTarget`, o centro estável leva a `CUE` (alvo já em `currentTarget`,
  tempo parado) até `beginTargetAfterCue()`, para falar o lado antes; o tempo do alvo começa no quadro seguinte.
  `finishedTargets`/`lastHit(variante)` servem ao bipe de acerto/erro. Acerto = direção calibrada igual ao alvo por 0,3 s sem interrupção; tempo
  até acertar inclui esses 0,3 s e a permanência de 150 ms do estimador. **Erro** = antes do acerto, direção errada
  (não centro) estável por 0,3 s — no máximo um por alvo e variante, guardando para onde foi lido. As duas variantes
  são pontuadas sobre os mesmos quadros e o alvo só avança quando todas acertaram ou deu o tempo; sem
  `scoreBlendshapes` a variante de blendshapes não é acompanhada. `results()` = acertos e erros (total, por direção do
  alvo e "lido como") e tempo médio, por variante; `planned` (20) e `hitRateOverPlanned` contam descarte como não
  acerto (`hitRate` = só sobre os válidos); só contadores em RAM.

- `DirectionCalibrationCollector.Config.pacedByCaller` — cada alvo (e cada nova tentativa) espera `beginTarget()`
  (`awaitingStart`), para falar a instrução antes de colher; `restartCurrentTarget()`; `redo(lado)` refaz só um lado
  de uma coleta terminada e recalcula `result` (sem amostras: mantém a anterior, `lastRedoFailed`).
- `GuidedOrientationProtocol(clock, output, seed, initialRotation, Config, order)` — roteiro guiado **retrato × paisagem**
  por voz (L04): preparação → 1ª orientação de `order` (quem usa alterna retrato→paisagem / paisagem→retrato entre
  execuções; avisa/espera orientação errada, rosto visível 1 s) → calibração por voz (lado fraco da variante principal
  refeito até 2×; coleta que falha recomeça até `maxCalibrationRestarts` = 3 vezes, depois aviso por voz e a parte fica
  **sem medida**, `OrientationResult.calibration = null`) → 20 alvos → 2ª orientação → recalibra → teste → fim.
  **Alvos além da borda:** `GuidedPrompt.LookAt(lado)` na calibração (seguido de `GuidedPrompt.ReturnToCenter` entre
  um lado e outro) e `GuidedPrompt.TrialCue(lado)` (fala curta) em cada alvo do teste, antes de o tempo do alvo correr
  (etapa `TRIAL_CUE`); no teste, o fim do alvo não tem fala (o bipe de acerto/erro é a deixa para voltar ao centro).
  Teste no roteiro: descanso 0,5 s (1º 1 s), espera do centro 2,5 s por tentativa; tempo do alvo, estável e centro
  estável como no `DirectionAccuracyTrial`. **Centro instável:** `maxConsecutiveDiscards` (3) alvos seguidos
  descartados encerram a parte (`GuidedPrompt.CenterUnstable`, `stoppedForUnstableCenter`, `targetsNotRun`); aviso de
  centro menos de `centerPromptGapMillis` (2,5 s) depois do fim de outro é pulado (`skippedCenterPrompts`).
  `displayTarget` = lado pedido (a tela desenha uma seta na borda) ou `CENTER` (ponto no meio da tela).
  **Centro neutro:** o alvo só aparece com `CenterStabilityPolicy` satisfeita nas **duas** variantes pontuadas (nenhuma
  decide sozinha); a fração dos quadros de descanso em que cada uma estava no centro sai em `centerFractionByVariant` e,
  por eixo, em `centerAxes` (`CenterAxisStats`: fração no centro, mediana de |sinal calibrado| × limiar, sem sinal ou olho fechado); olho fechado nunca é centro.
  Fala → `GuidedOutput.say(id, GuidedPrompt)`; quem fala chama `onSpeechDone(id, audible)`; **nenhuma coleta antes do
  fim da fala + 200 ms** (fala travada conta como concluída em 30 s). `audible = false` (a cadeia caiu em texto + bipe)
  numa etapa de coleta **pausa** (`pauseReason = NO_VOICE`): nunca se colhe com texto novo na tela. Bipes
  `GuidedBeep { TARGET, HIT, MISS, END }`. **Qualquer giro** na calibração/teste (inclusive 90° ↔ 270°,
  `Interrupted(flipped = true)`) interrompe e refaz a calibração da parte; `pause()`/`resume()` recomeçam o passo
  atual (girou na pausa = refaz a calibração). `results`/`orientationFinished` = `OrientationResult` (só agregados:
  lados fracos por variante, interrupções, pausas, pausas sem voz, recomeços, parte na ordem, medianas de `headZ`/yaw/pitch
  em `headPose`). `TestOrientation`: retrato = 0°, paisagem = 90° ou 270°.
- `LongBlinkDetector(calibration | neutralOpenness, neutralBlink, Config, downOpenness, downBlink)` (TK-035) — olhos
  fechados por ≥ `minHoldMillis`. Fechado = critério relativo ao neutro de `eyesClosed` **mais o piso do BAIXO
  calibrado** (olhar para baixo não pode virar piscada longa): abertura < `min(0,5 × neutro, 0,6 × BAIXO)`
  (`downOpennessRatio`) **e** `eyeBlink` > `max(limiar do neutro, BAIXO + 0,3 × (1 − BAIXO))` (`downBlinkMargin`), com
  **histerese**: depois de fechado, reabre a `releaseFraction` (0,25) do caminho entre o limite de entrada e a
  referência (BAIXO, ou neutro) — maior que isso prendia fechada uma piscada feita olhando mais fundo para baixo que o
  calibrado. Fixo e sem histerese sem calibração. `minHoldMillis` vale 500–3.000 (**padrão 1.000 ms, a
  confirmar na F0**); o gesto emite `SwitchEvent(LONG_BLINK, holdMillis)` **ao reabrir**. Sem rosto no meio cancela; fechamento
  > `maxHoldMillis` (5 s) é descanso e é ignorado; gesto que começa < `refractoryMillis` (1 s) depois do último evento é
  ignorado; `gapToleranceMillis` (reabertura curta tratada como ruído) vem **desligada** (0): com 100 ms emendou duas
  piscadas lentas seguidas em 3 falsos/10 min na série de estresse. Contadores para o lab: `closuresEnded`,
  `lastClosureMillis`, `cancelledByFaceLoss`, `ignoredRefractory`, `ignoredTooLong`, `isClosed`, `currentHoldMillis`.
  **Séries sintéticas de 10 min = teste de SANIDADE, não evidência:** 0 falsos em 10 min (129 piscadas naturais de
  100–400 ms, sacadas, perdas de rosto), em 10 min de estresse com 20% de piscadas lentas (400–800 ms) e em 10 min
  "mais realistas" (piscada com rampa de 80/160 ms, pálpebra caindo com o olhar para baixo, BAIXO sustentado de 1,5–3 s
  mais fundo que o calibrado; o controle sem o piso do BAIXO dá falsos nessa série). O gerador continua simples (sem
  tremulação, olhos iguais, abertura sem ruído): só mostra que nada óbvio quebrou. A taxa real sai do aparelho
  (TK-036/037, ≥ 30 min efetivos).
- `LongBlinkTrial(calibration, seed, Config)` (TK-036) — agregador do teste de piscada do lab: fase **natural**
  (padrão 10 min; todo evento = falso; `naturalTarget` alterna os alvos pelo `NATURAL_SCHEDULE` — ciclo de 16 s com
  BAIXO sustentado de 2/3/1,5 s —, desligável com `naturalTargets = false`; histograma de duração dos fechamentos em
  faixas <100, 100–200, 200–400, 400–700, 700–1000, ≥1000 ms; tempo sem rosto; tempo e falsos com alvo em BAIXO) e **pedidos** (`intentionalCount`, descanso aleatório 3–6 s pela semente, janela
  de 5 s; acerto = gesto começado depois do pedido; reação = pedido → reabertura; evento fora do pedido = falso da fase).
  `skipNatural()`/`finish()` interrompem sem perder contagens; `summary()` com falsos por 10 min **de tempo efetivo**
  (`naturalEffectiveMillis` = natural − sem rosto), acertos, perdas e reação média/mín/máx. Meta de falsos (≤ 1 por
  10 min): `FalseRateTally` soma sessões nas mesmas condições e `verdict` só dá `MEETS` com ≥ 30 min efetivos
  (`MIN_EVIDENCE_MILLIS`); antes disso `INSUFFICIENT`. Só contadores em RAM.
- **Goldens de direção (TK-032, `commonTest`)**: `DirectionGoldenTest` passa 5 cenários do gerador sintético (semente
  fixa: sustentadas com piscadas, sacadas, perda de rosto, baixo com piscadas, sem blendshapes) pelas duas variantes,
  sem filtro e com One Euro + maioria 5, e compara a saída em trechos `<letra><ms>` com `DirectionGoldens`. Mudou o
  estimador, os filtros, a coleta ou o gerador e a saída mudou → o teste quebra e imprime as linhas novas
  (`GOLDEN nome=valor`); atualize `DirectionGoldens` só com justificativa no PR.

## API pública (L08, grade; tela no lab: `GridTestScreen`)
- `GridTarget(xFrac, yFrac)` (frações da tela, origem no canto superior esquerdo) e `GridLayouts.fivePoints()`/
  `ninePoints()` (centro primeiro; cantos/3×3 a 10% da borda). `GridSignals` = índices fixos dos sinais brutos (íris
  h/v, `eyeLook*` h/v, de `DirectionSignals`); `indicesFor(IRIS_ONLY)` = íris, `indicesFor(BLENDSHAPES)` = íris +
  `eyeLook*` (mesmas amostras).
- `GridCalibrationCollector(targets, Config, neutralOpenness?, neutralBlink?)` (TK-061) — um alvo por vez
  (`pointMillis` 1,5 s), descarta os primeiros `settleMillis` (300 ms), rejeita sem rosto, olho fechado (relativo ao
  neutro: o do **ponto central** da lista, onde estiver, ou o recebido, para as coletas depois da calibração) e baixa confiança (`rejectFlags`:
  íris instável/olho encoberto; íris ausente), guarda a **mediana** de cada sinal por alvo (`GridPointSample`;
  blendshape só se cobriu a maioria das amostras). Alvo com < 8 amostras é refeito, até 3 tentativas (depois
  `FAILED`; com `skipFailedPoints`, o alvo vai para `skipped` e a coleta segue). O tempo de um alvo só começa no 1º
  quadro entregue: falar entre alvos = não entregar quadros. Contadores `rejectedNoFace`/`rejectedEyesClosed`/`rejectedLowConfidence`; só agregados.
- `ScreenGeometry(widthPx, heightPx, xdpi, ydpi)` (dpi → cm). `GridRegression.fit(samples, screen, variant)`/
  `fitBoth(...)` (TK-062) → `CalibrationModel` por variante, em `GridCalibration(blendshapes?, irisOnly, neutro)`:
  **ridge** dos sinais padronizados para (x, y) em cm; 1º grau sempre, 2º grau (quadrados + produtos) só com ≥ 9
  pontos e só se o **LOO** médio cair ≥ 10%; **λ fixo** (0,01 no 1º grau, 0,1 no 2º; penalidade `λ·n·‖β‖²` em termos
  padronizados, intercepto livre) — não escolhido por LOO, que com 5 pontos sobreajustaria a escolha. Erro estimado =
  erro médio do LOO do grau escolhido (`looMeanErrorCm`, `looMaxErrorCm`, `looMeanErrorByDegree`); com 5 pontos o LOO
  de um canto é extrapolação (pessimista); o LOO mede contra o **alvo**, então inclui o erro de fixação de cada ponto da
  calibração (nos testes σ 0,35 cm por eixo ≈ 0,44 cm de média), e o erro 3×4 dos testes abaixo mede contra onde o olho
  olhou — os dois números não se comparam (LOO 1,18 × 0,4 cm não é só extrapolação). `predict(FaceFeatures | GridPointSample)` → `ScreenPoint` (cm, sem limitar à
  tela; `errorCm` = LOO); `null` sem rosto/sinal. Sem alocação além do `ScreenPoint`; uma thread por modelo.
  **Números sintéticos** (`GridRegressionTest`, linhas `GRADE` no log; erro por alvo contra onde o olho de fato olhou,
  mediana das previsões, 12 centros 3×4, calibração com erro de fixação σ 0,35 cm por ponto): ~0,4 cm nas duas
  variantes (por quadro, sem filtro, ~1,4 cm); com a hipótese da pálpebra do retrato (íris vertical com 40% do ganho e
  mais tremor na metade de baixo) íris sobe a 0,7 (9 pontos, 2º grau) – 0,9 cm (5 pontos) e `eyeLook*` fica em ~0,5 cm. Sanidade, não evidência: o gerador faz `eyeLook* = 2 × íris`
  com o mesmo ruído, então só o aparelho (TK-064/065) diz qual variante é melhor.
- `DriftCorrection.correct(model | calibration, sample)` (TK-063) — 1 ponto colhido de novo (ex.: centro, por um
  `GridCalibrationCollector` de 1 alvo com o neutro da calibração) → `withOffset`: `deslocamento += alvo − previsão`.
  Só translação. `DriftCorrectionTest` (linhas `DERIVA`, 20 sementes, deriva de ~1,3 × 1,1 cm): corrigir sempre
  melhora em relação a não corrigir; com o ponto bem medido (sem erro de fixação, 3 s) a razão média corrigido/original
  fica em 0,9–1,05 (**DoD ≤ 1,2 × vale na média, não por semente**: 15–35% das sementes passam de 1,2, pior ~1,5); com
  o erro de fixação realista no ponto (σ 0,35 cm, 1,5 s) o erro absoluto vai de ~0,4–0,5 para ~0,65 cm (abaixo de meia
  célula 3×4), razão média 1,35–1,57. **Risco para o portão:** o erro de um único olhar vira viés da grade inteira.
  Por isso `correct(model, samples)` aceita **várias fixações** (média dos deslocamentos) e o critério virou absoluto
  (abaixo); a TK-064 mede 1 × 3 fixações nos mesmos alvos.
- `GridCells(3, 4)` (células, centros, `cellAt`, ordem aleatória sem repetir a célula em seguida), `GridScore` (acerto
  **estrito** por alvo pela mediana do alvo; `hitsWithEdge` = aceitando até meia célula fora da área, só informativo; erro
  por linha em cm, viés, `framesInCell` = fração dos quadros na célula sem filtro) e `GridCriteria` (acerto ≥ 90%; ≤ 1,5
  cm nas 2 linhas de cima; deriva corrigida ≤ meia célula do menor lado; ≥ 80% dos alvos medidos). Alvo não medido = não
  acerto.
- `GridTestProtocol(clock, output, seed, rotation, Config)` (TK-064) — teste em **retrato**: uma regra falada, depois só
  bipes. 9 pontos de calibração → 24 alvos → mexer a cabeça → 5 pontos (3 fixações no centro) → 12 alvos. Todos os
  modelos (5 e 9 pontos × duas variantes; deriva sem correção, com cada fixação e com a média das 3) são pontuados sobre
  as **mesmas amostras**: uma execução em vez de várias. O modelo de 5 pontos usa o centro e os cantos da coleta de 9.
  Nada fica preso: calibração recomeça 1×; no teste, alvo ruim é pulado e 3 seguidos encerram; a espera por rosto/retrato
  tem limite (45 s; 20 s com o teste feito, que nunca se perde); 3 s sem quadros pausam. Girar ou pausar recomeça a fase.
  **Esperas de um teste sem erro (fala instantânea): 75 s** (`GridTestProtocolTest` trava em ≤ 80 s). Números sintéticos
  da deriva (20 sementes, 5 pontos, blend): teste 0,60 cm; depois de mexer 1,96 sem corrigir, 0,75 com 1 fixação, 0,65
  com 3. Sanidade, não evidência.

Fora deste recorte: compensação de pose, "melhor olho", modos
2/3 e só vertical.

## Regras
- Depende só de `:core`. Aritmética pura, sem alocação por amostra no caminho quente.
- Nunca recebe quadros nem landmarks.

## Como testar
`./gradlew :gaze:allTests`. Testes por replay de séries de características (`.ffs` sintético) e `FakeClock`; nunca quadros.
