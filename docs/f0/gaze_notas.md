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

## Compensação de pose (TK-222, `PoseCompensationSimulationTest`, linhas `POSE`)
Modelo 3D (`EyeScene`): 40 pessoas sorteadas por linha, olho, câmera (48–68° no lado menor), ganho dos blendshapes e escala da
pose (±20%) diferentes do que o compensador supõe. **O modelo foi escrito por nós: mostra que a conta fecha, não quanto ganha
no aparelho.** Cada célula é "acerto % / tempo em direção falsa olhando o centro %", **sem → com** compensação.

| Depois de calibrar | Retrato, blend | Retrato, íris | Paisagem, blend | Paisagem, íris |
| :--- | :--- | :--- | :--- | :--- |
| parado | 100/0 → 100/0 | 100/1 → 100/1 | 100/0 → 100/0 | 100/2 → 100/2 |
| parado, ruído em dobro | 100/0 → 100/0 | 97/22 → 97/22 | 100/0 → 100/0 | 90/17 → 90/17 |
| celular inclinado 6° no lugar | 100/0 → 100/0 | 100/0 → 100/0 | 100/0 → 100/0 | 100/2 → 100/2 |
| celular inclinado 12° no lugar | 100/0 → 100/1 | 100/0 → 100/1 | 100/0 → 99/2 | 100/2 → 98/4 |
| celular virado 12° no lugar | 100/0 → 99/2 | 100/1 → 100/1 | 100/0 → 100/0 | 100/2 → 100/2 |
| queixo 5° abaixo | 99/37 → 100/0 | 99/13 → 100/2 | 82/88 → 99/10 | 88/44 → 99/9 |
| queixo 10° abaixo | 69/100 → 98/1 | 85/60 → 98/10 | 38/100 → 94/26 | 64/86 → 95/22 |
| cabeça 5° à direita | 82/91 → 99/4 | 93/39 → 99/5 | 96/32 → 100/0 | 99/10 → 100/3 |
| cabeça 10° à direita | 31/100 → 95/19 | 72/86 → 98/14 | 70/98 → 98/1 | 90/60 → 99/9 |
| celular 5 cm ao lado | 78/96 → 99/4 | 90/44 → 99/5 | 97/36 → 100/1 | 98/14 → 100/3 |
| celular 12 cm ao lado | 27/100 → 90/32 | 46/97 → 95/17 | 42/98 → 93/0 | 75/80 → 98/11 |
| celular 5 cm acima | 98/46 → 100/2 | 99/19 → 100/3 | 78/96 → 100/8 | 88/48 → 98/11 |
| celular 10 cm abaixo | 63/100 → 92/3 | 81/74 → 97/13 | 28/100 → 95/17 | 57/93 → 93/27 |
| celular 10 cm mais longe | 99/0 → 99/0 | 99/1 → 99/0 | 100/0 → 100/0 | 98/2 → 98/2 |
| celular 20 cm mais longe | 97/0 → 98/0 | 88/2 → 92/0 | 95/0 → 98/0 | 88/2 → 88/2 |
| celular 10 cm mais perto | 100/0 → 100/0 | 100/2 → 100/1 | 100/1 → 100/0 | 100/2 → 100/2 |

- **Onde piora:** celular inclinado no lugar. Não há o que corrigir, e o erro de escala da pose e do campo da câmera vira
  correção falsa: pequena a 12° (até ~2 pontos), já ~20% do tempo em direção falsa no centro a 20° (blend).
  **Só com ângulo e distância** (sem `faceX`/`faceY`) o caso de 12° iria a 55–100%: por isso a posição do rosto é guardada.
- **Cabeça tombada para o ombro já ao calibrar** (comum em quem está deitado de lado): a conta mistura eixos da imagem com
  eixos da cabeça. Com o celular inclinado 12° no lugar, blend em retrato, o tempo em direção falsa vai de 0 a 19% (20° de
  tombo) e de 0 a 67% (30°); a 10°, nada relevante. Nos movimentos que já estragavam a leitura, ainda ajuda até 30°.
- **Distância** quase não estraga a leitura no modelo, então quase não há ganho a mostrar.
- **Ganho errado** (correção inteira multiplicada, nas duas variantes; tempo em direção falsa em retrato, sem → ×0,5 → ×1 →
  ×1,5 → ×2 → ×3): celular 5 cm ao lado, blend 96 → 45 → 4 → 10 → 35 → 60, íris 44 → 17 → 5 → 17 → 48 → 89. Metade ajuda em
  todos os casos testados; perto do dobro deixa de ajudar (em paisagem o mesmo movimento já piora no blend: 36 → 52).
- **Em movimento** (cabeça vira 10° em 0,5 s, olhar no centro, retrato): ~2,0 → 0,65 s em direção falsa (blend), 1,4 → 0,14 s
  (íris). A suavização de 150 ms saiu daí; com 300 ms o atraso cresce e parado não melhora.
- **Zona morta de 0,1:** sem ela, a cabeça parada piorava até ~2 pontos na íris com ruído em dobro. O preço é corrigir 0,1 a
  menos; `lastPoseShift*` já vem com esse desconto.
- **Limite de 1,25 extremo:** com 1 (medido antes da zona morta), o celular 12 cm ao lado em retrato ficava 52% do tempo em direção falsa.

**Geometria.** A íris é medida entre os cantos **na imagem**, então o que conta é o ângulo em relação à linha câmera–olho (K),
não ao eixo da câmera: `[r·sen(G − K) − d·sen(H − K)] / largura`. Com `r·sen G − d·sen H`, deslizar o celular sairia errado para
a íris quando r ≠ d. `eyeLook*` segue `G − H`.

**Números do olho.** Largura entre os cantos 2,66 cm e recuo do meio dos cantos: medidos no rosto canônico do MediaPipe
(`canonical_face_model.obj`, pontos 33, 133, 159, 145). Centro de rotação ~1,35 cm atrás da córnea e íris ~0,35 cm atrás dela
(r ≈ 1,0 cm): valores usuais de óptica do olho, **não conferidos na fonte**. O recuo d é o mais incerto (0,3 a 1 cm); o ganho
da cabeça na íris (0,20/rad) usa ~0,5 cm. O teste de movimento no aparelho (TK-221) compara previsto × medido e ajusta.

**Teste de movimento (TK-221, `MovementTestProtocolTest`, linhas `MOVIMENTO`):** o roteiro inteiro com 12 pessoas do `EyeScene` em
retrato, acertos sem → com (as duas variantes, de 288): parado 288 → 288, queixo 8° abaixo 213 → 287, celular 10 cm ao lado 60
→ 277, 20 cm mais longe 272 → 276; centro medido × previsto 0,58 × 0,63 (queixo) e 1,04 × 1,11 (ao lado). Parado, ~4% dos alvos
já têm direção falsa no centro pela regra do teste (uma leitura em qualquer quadro do olhar parado): compare as etapas com isso, não
com zero. "Meio palmo" ao lado porque com 20 cm a 45 cm (24°) o rosto passa da borda do quadro em retrato (campo de 48–68°).
O teste não sabe se a pessoa olhava mesmo para o centro: olhar parado em outro lugar conta como direção falsa nas quatro leituras.

**Fora:** inclinação para o ombro (roll) e o ângulo dos extremos, que também encolhe com a distância.

## Piscada longa (TK-035/036, `LongBlinkDetectorTest`)
- 0 falsos em 10 min com 129 piscadas naturais de 100–400 ms, sacadas e perdas de rosto.
- 0 falsos em 10 min de estresse com 20% de piscadas lentas (400–800 ms).
- 0 falsos em 10 min "mais realistas": piscada com rampa de 80/160 ms, pálpebra caindo com o olhar para baixo e BAIXO
  sustentado de 1,5–3 s mais fundo que o calibrado. O controle **sem o piso do BAIXO** dá falsos nessa série.
- `gapToleranceMillis` desligado: com 100 ms, emendou duas piscadas lentas seguidas em 3 falsos por 10 min na série de
  estresse.
- `releaseFraction` = 0,25: fração maior prendia fechada uma piscada feita olhando mais fundo para baixo que o calibrado.
- `minHoldMillis` = 1.000 ms, a confirmar na F0. A taxa real de falsos sai do aparelho (TK-036/037, ≥ 30 min efetivos).

## Olho fechado no app (TK-224, `ClosedEyes`)
No A56 (26/12/2026) fechar os olhos falou "Não". O critério antigo (`DirectionSignals.eyesClosed`) exige os dois olhos nos dois
sinais; num fechamento parcial, ou visto por um sinal só, o quadro seguia como olhar, e a íris lida tinha descido. Reproduzido em
simulação com as peças do app; os valores reais da pálpebra de quem testou **não são conhecidos**.
- Limites: abertura < 0,7 × BAIXO **ou** `eyeBlink` > BAIXO + 0,25 × (1 − BAIXO), pela média dos dois olhos, **só com a leitura vertical em
  BAIXO** (≤ −0,3) ou sem ela. Fora disso, o critério antigo: um sinal só em qualquer direção calava a campainha de quem quase não baixa a
  pálpebra (8% com ela 30% mais baixa que na calibração). Escolhidos por tabela
  (`tools/replay/AGENTS.md`, "Olhos fechados"): mais apertado, quem cansa perde o "Não"; mais frouxo, passa fechamento parcial.
- Fechado por mais de 500 ms, ou de novo em menos de 400 ms: BAIXO só volta com a pálpebra acima do meio entre BAIXO e centro por 100 ms, ou
  com o olhar fora de BAIXO por 300 ms (senão quem tem a pálpebra cansada ficaria sem olhar).
- **Limite físico:** pálpebra parada perto da altura do BAIXO dá os mesmos sinais de olhar para baixo.
- **Limite da regra:** fechamento parcial com a íris lida no lado ou em cima, vertical perto do meio, passa como antes.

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

## Teste da grade (TK-064; roteiro substituído pelo do olhar em 26/12/2026, números guardados)
- Esperas de um teste sem erro, com fala instantânea: **75 s** (o teste trava em ≤ 80 s).
- Deriva no roteiro (20 sementes, 5 pontos, blendshapes): teste 0,60 cm; depois de mexer a cabeça, 1,96 cm sem corrigir,
  0,75 cm com 1 fixação e 0,65 cm com a média de 3.
- Todos os modelos (5 e 9 pontos × duas variantes; deriva sem correção, com cada fixação e com a média) saem das mesmas
  amostras: uma execução em vez de várias.

## Teste do olhar (TK-227, `LookTrialSimulationTest`, linhas `OLHAR`)
- **O que compara:** hoje (íris, 9 pontos), mudança 1 (efeito da cabeça aprendido por pessoa), mudança 3 (recentrar com uma
  fixação), as duas, e homografia sem e com a 1. Tudo no fim, sobre as mesmas medianas. Critérios em `LookCriteria`, escritos antes.
- **Um número por eixo**, a inclinação da íris por `H − K`: na simulação da coordenação, uma regressão livre em 5 números da pose não
  ajudou (3,8 → 3,9 cm; um número só, 3,8 → 1,7) e corrigir pela distância ganhou menos de 0,1 cm.
- **O celular anda sem girar:** girado junto com o rosto, `H − K` não muda. As metades do diagnóstico alternam blocos de 0,5 s para cada
  posição ficar nas duas.
- **Mede-se parado em 5 posições** (TK-232), não andando: nas gravações de 27/12/2026 o celular girou em vez de deslizar.
- **Recentrar:** cada alvo corrige os outros (todos os pares), só com mudança percebida (3° ou 4 cm).
- **No `EyeScene`** (40 pessoas, celular 8 cm ao lado; sanidade, não evidência), erro parado / depois de mexer, em cm: hoje 0,69 / 4,98;
  mudança 1 0,73 / 0,79; mudança 3 0,69 / 1,01; as duas 0,73 / 1,05; homografia 0,71 / 5,20; homografia com a 1 0,74 / 0,80. Aprendida nas 5
  posições, com até 1,5 cm e 5° de erro da mão (celular andando sem parar, antes: 0,73 / 0,77).
- **Com uma posição lateral perdida** a mudança 1 ainda é medida, mas aprende pior: numa pessoa sem ruído, o erro depois de mexer foi de 0,4 a 2,4 cm,
  contra 0,4 com as 5. O resumo diz quantas foram medidas.
- **Movimento pequeno:** no mesmo modelo (100 pessoas, sementes i·7919, conta avulsa), o de hoje fica abaixo de 4,6 cm, e a mudança 1 sem julgamento,
  em 37% das pessoas com o celular 8 cm ao lado, 13% com 12 cm e 3% com 15 cm.
- **Piora parada:** a pose tem ruído, e a correção o passa à leitura; 13 das mesmas 100 pessoas passam do limite de 0,1 cm
  só por isso.
- **8 direções × olho fechado:** o `ClosedEyes` recebe um quadro com as medianas do alvo; o primeiro quadro só depende dos limites.

## Teste guiado (`GuidedOrientationProtocolTest`)
Roteiro perfeito com fala instantânea: ~80 s de esperas e 67 falas (o teste trava em < 85 s). Histórico e estimativa com fala
em [`lab_notas.md`](lab_notas.md).
