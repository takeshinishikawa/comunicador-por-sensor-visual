# `:gaze`

**Tipo:** KMP, só `commonMain` (alvos `jvm()` e Android — este só com SDK, ver AGENTS.md da raiz §5) · **Pacote:** `io.github.takeshinishikawa.comunicador.gaze`

## Responsabilidade
Transformar `FaceFeatures` em direção do olhar, ponto na grade e piscada longa: calibração, estimadores, filtros, deriva e
os roteiros de teste do lab. Parâmetros, valores padrão e casos de borda estão no KDoc de cada tipo; aqui fica só o que não
se vê num arquivo só.

## Por onde começar
| Tipo | Contrato |
| :--- | :--- |
| `DirectionSignals`, `EyeClosure` | sinais brutos sem calibração (`NaN` = indisponível) e critério de olho fechado |
| `DirectionCalibrationCollector` → `DirectionCalibration` | coleta guiada (centro, cima, baixo, esquerda, direita; com `Config.verticalOnly`, só os três primeiros); só agregados. `verticalOnly()` desliga o horizontal de uma completa; `weakSides()` = lados que quem coleta refaz (`redo`) |
| `CalibrationGuide`, `DirectionCalibrationCodec` | o roteiro por voz da calibração do **app** (≤ 20 s, toda espera com limite, lado fraco refeito uma vez, decidido por `Config.variant`: a leitura que quem usa vai usar; `start(…, mode)` e `isUsable(…, mode)`: só `TWO_VERTICAL` muda algo, o padrão é quatro lados; `verticalOfFailed` = o que se aproveita da coleta que falhou só pelos lados) e a ida e volta para `StoredCalibration`, só agregados |
| `PositionGuard` (`PositionLimits`, `PositionChange`) | a trava do **app**: fora do lugar da calibração o olhar para (`suspended`), a voz avisa, e um olhar no meio + um em cima + a volta ao meio refazem só o centro (`CenterReading`), em RAM; longe demais, chama o cuidador e guia com `PhoneGuide`. De volta ao lugar, sem passar pelo meio (`doubtCenter`) ou depois de > 3 s sem ser vista (`unwatched`), fica **em dúvida** (`checkingCenter`) até o olho mostrar o centro (`CenterCheck`) |
| `AppDirectionReading` | como o **app** lê o olhar, num lugar só: `IRIS_ONLY`, limiares, olho fechado na dúvida, sem compensação de pose; o motivo medido está no KDoc. O lab não usa |
| `CalibratedDirectionEstimator` | um por `SignalVariant`; `update(FaceFeatures)` → `GazeSample`. Filtros (`Filters.kt`) e compensação de pose opcionais, desligados por padrão |
| `PoseCompensationParams`, `NeutralPose` | compensação de pose (`Config.poseCompensation`): desconta do neutro a mudança de ângulo, posição do rosto e distância desde a calibração; `forScreen` dá o centro da tela em relação à câmera; `lastPoseShift*` = o que foi descontado |
| `RestCenteringParams` | descanso torto descontado do vertical (`Config.restCentering`, `null` = desligado; só o interruptor de teste do app liga). **Só enfraquece o sinal**, nunca fortalece; esquece depois de 10 s sem ver os olhos; `lastVerticalFromCalibration` = o valor sem isso |
| `ClosedEyesParams` (`Config.closedEyes`, só o app liga) | olho fechado **na dúvida**: um sinal (abertura **ou** `eyeBlink`) além do BAIXO calibrado basta, **só com a leitura em BAIXO**; fora dele, os dois sinais, como antes (senão a campainha se perde). Depois de fechamento longo ou que oscila, BAIXO pede prova de olho aberto. Desligado, a saída é a de antes |
| `LongBlinkDetector` | `update` → `SwitchEvent(LONG_BLINK)` **ao reabrir** o olho |
| `RapidBlinkCounter` (`BlinkRule`, só Lab) | séries de 3 e de 4 piscadas rápidas, ao mesmo tempo, sobre os fechamentos do `LongBlinkDetector`; `update` → `RapidBlinkSeries` **1 s depois** da última. Limites escritos antes do teste: não se reajustam depois |
| `GridCalibrationCollector` → `GridRegression.fitBoth` → `CalibrationModel` | medianas por alvo → `predict` → `ScreenPoint` em cm (não limitado à tela) ou `null`; `DriftCorrection` só translada |
| `GridScore`, `GridCriteria` | acerto por célula e critérios da Fase 0 da grade |
| `Homography`, `LookTrial` → `LookResult` | teste do olhar (só Lab): 3 modelos (hoje, recentrar, homografia) sobre as mesmas amostras; só agregados |
| `PhoneGuide` (`GuideTarget`, `PhonePose` → `PhoneCue`) | guia quem leva o celular até uma posição: contorno, molde, erro, encaixou, girou e para onde o **celular** anda (rosto à direita do molde = celular para a direita). Só a conta; tempo, fala, bipe e tela são de quem usa. Folgas em `GuideLimits` |
| `FaceOval` | molde e contorno do guia na tela **espelhada**: celular para a direita = molde à esquerda; perto = maior |
| `PhonePlacement` → `Placement` | como o celular está posto **antes** de haver calibração (distância, lugar, ângulo por `PhoneAdvice`, luz que vem de fora): uma orientação por vez, com folga; só orienta. Limites provisórios, sem régua |
| `EightWay`, `EightWayTrial` | 8 direções além da borda, só do Lab; canto = soma dos lados, `ClosedEyes` diz se o alvo seria lido fechado |
| `LookCriteria` | vereditos do teste do olhar; valores escritos antes do teste, **não mudam depois do resultado** |
| `GuidedOrientationProtocol` (retrato × paisagem), `LookTestProtocol` (olhar) | roteiros por voz: máquinas de estado sem tela nem áudio; quem usa implementa `GuidedOutput`/`LookTestOutput`. As falas do olhar estão em `LookPrompt`; `LookTestProtocol.guide`, `inPlace` e `phoneArrow` são o que a tela desenha e o Lab grava. `LookTestProtocol.collector` é público **só para leitura** do `:tools:replay` (contar quadros recusados por motivo): ninguém de fora lhe entrega quadros |
| `LookSummary`, `EightWayRuns` | textos do resumo do teste do olhar, com a posição por etapa e a execução que não vale (`invalid`), e soma das 8 direções (anterior + atual, só RAM; a que não vale não soma) |
| `MovementPlan` → `GuidedOrientationProtocol(movement = …)` | teste de movimento no mesmo roteiro: uma calibração, a medida parada e uma por movimento; um `OrientationResult.movement` por etapa (4 leituras, deslocamento do centro medido × previsto) |
| `RapidBlinkProtocol` → `RapidBlinkResult`, `RapidBlinkSummary`, `RapidBlinkTally` | teste por voz das piscadas rápidas (só Lab): pedidos sorteados, conversa, TV e a contagem de 30 min; quem usa implementa `RapidBlinkOutput`. Sem pausa: interrompeu, não vale e refaz. Passar não prova a meta; só os 30 min sem falso provam |
| `DirectionAccuracyTrial`, `LongBlinkTrial` | contam acertos, erros e falsos dentro dos testes |

## Invariantes
- **Duas variantes, mesmas amostras:** `BLENDSHAPES` e `IRIS_ONLY` são colhidas, calibradas e pontuadas sobre os mesmos
  quadros; nenhuma decide sozinha o início de um alvo. Sem blendshapes na calibração, só a íris é pontuada e decide.
- **Nenhum sinal bruto tem lado garantido** (depende do extrator, do espelhamento e da rotação): o lado vem da calibração.
  Só o normalizado tem sentido fixo: 0 no neutro, ±1 no extremo, > 0 = direita/cima.
- **Uma calibração por rotação da tela** (o neutro muda com a posição da câmera); quem guarda escolhe pela rotação atual.
- **Olhar para baixo abaixa a pálpebra e sobe `eyeBlink` sem ser piscada.** Com calibração, olho fechado é relativo ao
  neutro, e na piscada longa também ao BAIXO calibrado; limite fixo só sem essa referência.
- **Só vertical = eixo horizontal desligado** (`AxisCalibration.isOff`: extremos iguais ao neutro e sem MAD; cabe no `SCHEMA` de hoje). Desligado não
  é fraco: não conta na distância, na deriva nem no "olhar parado" do acerto da trava, e nunca sai ESQUERDA nem DIREITA. Quem divide pelo tamanho de
  um lado ou soma ao eixo trata `isOff` antes. Nele BAIXO fraco reprova; calibração só vertical não serve para quatro lados.
- **Ruído do neutro (MAD) é o piso:** lado calibrado com menos de 3 MAD não conta. "A menos de 3 MAD do neutro é centro"
  vale só na `CenterStabilityPolicy` (início do alvo e diagnóstico do centro no teste guiado); direção, acerto e erro seguem
  o sinal calibrado.
- **Descontar o descanso não facilita lado nenhum:** do lado do desvio, a exigência de força da sessão vale o mesmo sinal calibrado
  de antes, ou mais se o descanso for muito torto; o lado oposto não muda. O tremor não entra: ler um lado parecia tremor.
  Os parâmetros saíram de repouso simulado (`tools/replay/AGENTS.md`); mudou um, refaça as tabelas de lá.
- **Pálpebra baixa faz a íris lida descer:** olho fechado sem ser visto como fechado vira BAIXO forte ("Não" falso no A56, 26/12). Por isso
  o app usa `closedEyes`: mudar os limites dele pede as tabelas de `tools/replay/AGENTS.md` ("Olhos fechados").
- **Olho fechado congela** o estado do estimador (saída `UNKNOWN`) por até 300 ms (500 ms no app); acima disso, ou sem rosto ou sinal, zera.
- **A calibração guarda 5 números da pose do neutro** (`neutralPose`: yaw, pitch, z, `faceX`, `faceY`), nada mais do rosto.
  Sem eles, ou com a compensação desligada, a saída do estimador é idêntica à de antes. Os testes guiado e do olhar rodam sem ela e sem o centro refeito.
- **Teste de movimento não compara com o neutro:** o alvo começa com o olhar *parado* (`StillGaze`), igual nas 4 leituras; quem
  já lia a direção pedida antes do alvo não acerta. A espera pelo movimento tem limite (10 s) e giro depois da 1ª medida
  repete a etapa com a mesma calibração, só na rotação dela.
- **Tempo da coleta = `tsNanos` dos quadros; tempo do roteiro = `Clock`.** As bases podem ser diferentes: só valem
  diferenças dentro de cada uma. Não entregar quadros pausa a coleta (é assim que se fala entre alvos).
- **Os roteiros nunca colhem durante a fala nem com texto novo na tela:** coleta só 200 ms depois do fim da fala (30 s sem o
  aviso do fim contam como fim). Fala inaudível pausa (`NO_VOICE`): no guiado, só nas etapas de coleta; no do olhar, em todas.
- **Os roteiros não ficam presos nem perdem o que já está pronto:** a espera por orientação e rosto tem limite (guiado 60 s;
  olhar 45 s, 20 s com os alvos parados prontos), 3 s sem quadros na coleta pausam (`NO_FRAMES`; o guiado também avisa por voz) e sair na
  pausa mostra o resultado (`endEarly`: guiado com 1 parte ou etapa pronta, olhar com os 24 alvos parados).
- **Recomeços:** calibração que falha tem teto (guiado 3×, olhar 1×); giro e pausa, não. Pausa numa etapa de movimento repete
  o pedido e a etapa inteira, com a mesma calibração. Giro na calibração ou no teste
  (inclusive 90° ↔ 270°) refaz a calibração da parte.
- **No teste do olhar nada mistura posições nem perde etapa pronta** (`restartStage`): pausa ou giro nos 9 pontos ou nos 24 alvos volta
  aos 9 pontos; depois, refaz só a etapa. Quando a voz pede para mexer no celular o toque não pausa (`onTouch`; vale a etapa em que o dedo
  encostou, `onTouchDown`).
- **Setas do teste do olhar:** a voz diz o lado e só se mede 1,0 s depois do **fim** da fala, por 0,8 s; nunca antes. A tela não é necessária.
- **Posição no teste do olhar:** fora de `PositionLimits.LEAVE` por mais de 1 s nos 24 alvos, a execução não vale (`leftPlace`), e o teste segue.
  O conselho de altura e o aviso antes dos 24 alvos só orientam: toda espera tem limite.
- **Levar o celular no teste do olhar:** encaixou, solta e fica 1,5 s parado; nada do trajeto entra na medida. Voz e bipe bastam sem ver a tela,
  e a seta desenhada nunca contradiz a última fala. Só a correção falada corre junto com o guia; as outras falas seguram o roteiro.
- **Fora do lugar o app não lê o olhar** (`PositionGuard`): o centro deslocado já é lido como um lado, e o lado não se prevê. Só um acerto
  **confirmado** devolve o olhar (e, no lugar conhecido, ler o meio por 0,6 s): sem a volta ao meio, quem não está atendendo o recebia 9 a 16 vezes mais (`tools/replay/AGENTS.md`). Os limites ficam só
  em `PositionLimits`. Calibração sem `neutralPose` não vale para o app (`CalibrationGuide.isUsable`).
- **Posição só tira o olhar; quem devolve é o olho.** Dentro de `BACK` o meio já foi lido a 0,5 a 0,8 lado do centro (medianas de gravações do A56, 27/12): toda volta ao lugar e toda
  calibração que não acabou de ser medida (disco, giro) passa pela dúvida, e também o olhar que valia quando ninguém viu a posição por mais de 3 s
  (rosto, câmera) ou alguém pegou o celular (segundo plano, calibração cancelada). Nela nunca se chama o cuidador, nem se diz que o celular saiu, nem se pede nada
  a quem está de olhos fechados. O ritmo dos pedidos só recomeça com o centro provado (3 s no meio), toque ou trava.
  Centro já visto ali só troca com CIMA e a volta duas vezes: com uma, quem vê TV trocava o centro certo ~1 vez por hora. O que segue **sem** proteção: o
  meio que entorta com o olhar valendo, sem sair de `LEAVE`, até a pessoa ficar 4 s sem armar. **Dívida**, no app simulado com desvio de 1,2: lido como BAIXO,
  fala um "Não", o 1º pedido não muda nada (lugar provado) e o 2º, 20 s depois, refaz o centro em 32,2 s; com olhada a cada 15 s, também; a cada 6 s, não refez
  em 5 min. Lido como CIMA, fala "Sim", toca a campainha e não refez em 5 min.
- Alvo descartado ou não medido conta como **não acerto** na taxa sobre os previstos.
- **Nada daqui grava.** Amostras e pose por quadro ficam só em RAM, até virar mediana; saem só agregados. Quem grava calibração
  é o lab.

## Regras
- Depende só de `:core`. Aritmética pura, sem alocação por amostra no caminho quente. Uma thread por vez em cada objeto.
- Nunca recebe quadros nem landmarks.
- Fora deste recorte: inclinação da cabeça para o ombro (roll) na compensação, compensação na grade, "melhor olho" e só horizontal.

## Armadilhas
- A maioria em janela (`MajorityWindow`) conta por quadros e **soma** latência aos 150 ms de permanência: entra no tempo de
  seleção.
- Durante a piscada a saída é `UNKNOWN`: manter a direção nas piscadas curtas antes da seleção por permanência é tarefa
  futura.
- `gapToleranceMillis` da piscada vem desligado de propósito (emenda duas piscadas lentas num falso).
- `minHoldMillis` = 1.000 ms é provisório, a confirmar na F0. A meta de falsos (≤ 1 por 10 min) só vale com ≥ 30 min
  efetivos somados (`FalseRateTally`).
- O erro LOO mede contra o alvo; o erro 3×4 dos testes, contra onde o olho olhou: **não se comparam**.
- **Número de série sintética é sanidade, não evidência:** variante, grade e taxa de falsos só o aparelho decide
  (TK-036/037, TK-064/065).
- **Piscadas rápidas: o começo do pedido é o último quadro já recebido**, não o `Clock` (bases diferentes). A série se confirma 1 s depois, e por isso
  pedido e trecho esperam uma série já começada (até 3,6 s).

## Como testar
`./gradlew :gaze:allTests`, por replay de séries de características (`.ffs` sintético) e `FakeClock`; nunca quadros.
- `DirectionGoldenTest` quebra se a saída de direção mudar (estimador, filtros, coleta ou gerador) e imprime as linhas
  novas; atualize `DirectionGoldens` **só com justificativa no PR**.
- `LookTestProtocolTest` e `GuidedOrientationProtocolTest` travam a duração dos roteiros (velocidade é princípio do
  produto).

Abra [`docs/f0/gaze_notas.md`](../docs/f0/gaze_notas.md) antes de mudar limiar, regularização, piscada, compensação de pose ou correção de deriva
(números sintéticos e por que cada escolha foi feita). O que a pessoa faz em cada teste: [`docs/f0/lab_roteiro.md`](../docs/f0/lab_roteiro.md).
