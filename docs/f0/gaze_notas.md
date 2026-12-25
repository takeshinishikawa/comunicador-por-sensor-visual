# `:gaze`: números e motivos

**Quando abrir:** antes de mudar limiar, filtro, regularização, piscada longa, grade ou correção de deriva. O que o código faz
e os valores atuais estão no KDoc; aqui ficam os números medidos e o porquê das escolhas. O guia do módulo é
[`gaze/AGENTS.md`](../../gaze/AGENTS.md).

**Todos os números abaixo são de séries sintéticas: sanidade, não evidência.** O gerador é simples (sem tremulação, olhos
iguais, abertura sem ruído) e faz `eyeLook* = 2 × íris` com o mesmo ruído: só o aparelho (TK-064/065) diz qual variante é
melhor. Os testes citados imprimem os números de novo.

## Filtros (TK-030)
Os parâmetros padrão (One Euro: corte 1 Hz, beta 0,5; EMA: alfa 0,3) são valores de partida para o sinal normalizado, a
ajustar na F0. A maioria em janela soma latência à permanência mínima, até `150 ms + minVotes / fps`: janela 5 = +100 ms a
30 fps, +200 ms a 15 fps.

## Centro estável
O piso de ruído (3 MAD) existe porque, com lado calibrado estreito, o ruído do neutro sozinho passava do limiar 0,35 e o
centro quase nunca ficava estável. Lado com amplitude ≥ ~8,6 MAD não muda com o piso.

## Piscada longa (TK-035/036, `LongBlinkDetectorTest`)
- 0 falsos em 10 min com 129 piscadas naturais de 100–400 ms, sacadas e perdas de rosto.
- 0 falsos em 10 min de estresse com 20% de piscadas lentas (400–800 ms).
- 0 falsos em 10 min "mais realistas": piscada com rampa de 80/160 ms, pálpebra caindo com o olhar para baixo e BAIXO
  sustentado de 1,5–3 s mais fundo que o calibrado. O controle **sem o piso do BAIXO** dá falsos nessa série.
- `gapToleranceMillis` desligado: com 100 ms, emendou duas piscadas lentas seguidas em 3 falsos por 10 min na série de
  estresse.
- `releaseFraction` = 0,25: fração maior prendia fechada uma piscada feita olhando mais fundo para baixo que o calibrado.
- `minHoldMillis` = 1.000 ms, a confirmar na F0. A taxa real de falsos sai do aparelho (TK-036/037, ≥ 30 min efetivos).

## Regressão da grade (TK-062, `GridRegressionTest`, linhas `GRADE` no log)
Erro por alvo contra onde o olho de fato olhou, mediana das previsões, 12 centros 3×4, calibração com erro de fixação
σ 0,35 cm por eixo em cada ponto.

| Cenário | Íris | `eyeLook*` + íris |
| :--- | :--- | :--- |
| plano, 5 ou 9 pontos | ~0,4 cm | ~0,4 cm |
| pálpebra do retrato, 9 pontos | 0,7 cm (2º grau) | ~0,5 cm |
| pálpebra do retrato, 5 pontos | 0,9 cm | ~0,5 cm |

- "Pálpebra do retrato" = hipótese: íris vertical com 40% do ganho e mais tremor na metade de baixo da tela.
- Por quadro, sem filtro, o erro é de ~1,4 cm.
- **λ fixo** (0,01 no 1º grau, 0,1 no 2º), não escolhido por LOO: com 5 pontos isso sobreajustaria a escolha.
- **LOO × erro 3×4 não se comparam.** O LOO mede contra o **alvo** e inclui o erro de fixação de cada ponto (σ 0,35 cm por
  eixo ≈ 0,44 cm de média); o erro 3×4 mede contra onde o olho olhou. Com 5 pontos, o LOO de um canto é ainda extrapolação
  (pessimista). LOO 1,18 × 0,4 cm não é só extrapolação.

## Deriva (TK-063, `DriftCorrectionTest`, linhas `DERIVA`)
20 sementes, deriva de ~1,3 × 1,1 cm:
- Corrigir com 1 ponto sempre melhora em relação a não corrigir.
- Ponto bem medido (sem erro de fixação, 3 s): razão média corrigido/original de 0,9–1,05. A meta **≤ 1,2 × vale na média,
  não por semente**: 15–35% das sementes passam de 1,2, a pior ~1,5.
- Erro de fixação realista no ponto (σ 0,35 cm, 1,5 s): o erro vai de ~0,4–0,5 para ~0,65 cm (abaixo de meia célula 3×4),
  razão média 1,35–1,57.
- **Risco para o portão da Fase 0:** o erro de um único olhar vira viés da grade inteira. Por isso
  `DriftCorrection.correct(model, samples)` aceita **várias fixações** (média dos deslocamentos) e o critério virou
  absoluto: erro corrigido ≤ meia célula (`GridCriteria`). A TK-064 mede 1 × 3 fixações nos mesmos alvos.

## Teste da grade (TK-064, `GridTestProtocolTest`)
- Esperas de um teste sem erro, com fala instantânea: **75 s** (o teste trava em ≤ 80 s).
- Deriva no roteiro (20 sementes, 5 pontos, blendshapes): teste 0,60 cm; depois de mexer a cabeça, 1,96 cm sem corrigir,
  0,75 cm com 1 fixação e 0,65 cm com a média de 3.
- Todos os modelos (5 e 9 pontos × duas variantes; deriva sem correção, com cada fixação e com a média) saem das mesmas
  amostras: uma execução em vez de várias.

## Teste guiado (`GuidedOrientationProtocolTest`)
Roteiro perfeito com fala instantânea: ~80 s de esperas e 67 falas (o teste trava em < 85 s). Histórico e estimativa com fala
em [`lab_notas.md`](lab_notas.md).
