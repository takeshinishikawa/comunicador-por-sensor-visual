# `:tools:replay`

**Tipo:** KMP só `jvm()` (ferramenta de desenvolvimento; **fora de qualquer binário**) · **Pacote:** `io.github.takeshinishikawa.comunicador.tools.replay`

## Responsabilidade
CLI de replay (TK-067, ADR-008): lê um `.ffs` (formato de `:core:testing`) e passa os quadros pelos componentes reais
de `:gaze`, imprimindo os eventos. Serve para depurar e comparar mudanças do estimador/piscada sem câmera.

## Uso
```bash
./gradlew :tools:replay:run --args="caminho/serie.ffs"
```
A série precisa **começar com o roteiro da calibração de direção padrão** (`DirectionCalibrationCollector`: centro 2 s,
cima, baixo, esquerda, direita 1,5 s cada). Depois da calibração, cada quadro passa pelo `CalibratedDirectionEstimator`
de cada variante calibrada (padrões, sem filtro) e pelo `LongBlinkDetector` com as referências da calibração; se a
calibração falhar, só a piscada longa, com limites fixos.

Saída (uma linha por evento, `t` em ms desde o 1º quadro):
```
# replay arquivo=serie.ffs
CALIBRACAO t=8000 estado=DONE variantes=BLENDSHAPES,IRIS_ONLY horizontalBlend=IRIS fracos=BLENDSHAPES:-;IRIS_ONLY:-
DIRECAO t=9166 variante=BLENDSHAPES direcao=RIGHT
PISCADA_LONGA t=15300 duracaoMs=1300
FIM quadros=570 eventos=20
```
`CALIBRACAO estado=FAILED` (coleta falhou) ou `INCOMPLETA` (série acabou antes). Saída 0 = ok, 1 = arquivo ilegível ou
`.ffs` inválido, 2 = argumentos errados.

## Regras
- Pode depender de `:core:testing` em main (leitor `.ffs`): a guarda `gradle/module-rules.gradle.kts` libera só
  `:tools:*`, proíbe qualquer outro módulo de depender de `:tools:*` e proíbe `:tools:*` de aplicar plugin Android.
- Séries só sintéticas (gerador de `:core:testing`); séries reais só com a exceção de laboratório (PREMISSA-8, não
  aprovada). Nada é gravado: só imprime eventos.
- O passo de replay na CI entra na TK-068.

## Repouso ruidoso (só em `jvmTest`)
`RestSimulation` gera repouso com os números do A56 (25/12), passa pelo `CalibratedDirectionEstimator` e pela `TalkSession` e conta
campainhas, falas e seleções falsas. `RestFalseSelectionTest` trava a meta na CI; as tabelas saem com
(`REPOUSO_SEMENTE=1000` = as sementes que escolheram os parâmetros):
```bash
REPOUSO_TABELA=1 ./gradlew :tools:replay:jvmTest --tests '*RestTableTest*' -i | grep '|'
```
Sim = cima, permanência de 1.000 ms, 24 h por linha, por hora. **Antes** = centro só da calibração; **depois** = descanso torto
descontado (`RestCentering` de `:gaze`, ligado no app). Sementes de conferência (50.000 em diante), fora das que escolheram os
parâmetros. Perfis = as três partes medidas (|v| mediano; quadros no centro):

| Ruído | Perfil | Fala nas frases | Seleção nas frases | Fala no painel | Campainha |
| :--- | :--- | ---: | ---: | ---: | ---: |
| base | A | 0,0 → 0,0 | 0,0 → 0,0 | 0,0 → 0,0 | 0,0 → 0,0 |
| base | B | 24,9 → **18,0** | 27,5 → **19,9** | 55,8 → **40,6** | 6,8 → **3,2** |
| base | C | 0,2 → 0,0 | 0,6 → 0,2 | 1,5 → 0,5 | 0,0 → 0,0 |
| tremor rápido | B | 4,5 → **3,0** | 7,3 → 4,8 | 16,0 → **10,4** | 0,6 → **0,3** |
| lento | B | 18,6 → **12,7** | 21,3 → **14,7** | 41,4 → **27,6** | 10,6 → **6,1** |
| lento | C | 1,2 → 0,0 | 2,4 → 0,3 | 4,6 → 0,3 | 0,8 → **0,1** |
| desvio que muda | A | 3,5 → 0,5 | 4,9 → 1,1 | 9,3 → **2,1** | 2,5 → **0,6** |
| desvio que muda | B | 30,7 → **29,2** | 34,3 → **32,6** | 67,0 → **63,2** | 15,1 → **10,7** |
| desvio que muda | C | 7,0 → **2,8** | 9,2 → 4,0 | 18,1 → **7,7** | 4,1 → **1,4** |

Em negrito, fora da meta (0 campainha, ≤ 1 fala por hora, ≤ 6 seleções por hora). **B não cabe:** o descanso dele chega ao olhar
de propósito.

Resposta em até 3 s depois de 1 min de descanso torto, **por lado** (do desvio = para onde a pessoa já descansa; oposto = o outro).
"Só o descanso" = de propósito, ela olha para o extremo calibrado; 600 respostas por número (± 4 pontos):

| Perfil | Extremo | Sim ou não, do desvio | Sim ou não, oposto | Campainha, do desvio | Campainha, oposto |
| :--- | ---: | ---: | ---: | ---: | ---: |
| A | 100% | 64% → 100% | 63% → 100% | 43% → 63% | 37% → 63% |
| A | 80% | 55% → 77% | 59% → 90% | 21% → 29% | 26% → 40% |
| B | 100% | 81% → 88% | 80% → 91% | 51% → 51% | 45% → 50% |
| B | 80% | 60% → 63% | 66% → 72% | 27% → **23%** | 24% → 26% |
| C | 100% | 90% → 99% | 86% → 99% | 60% → 61% | 53% → 60% |
| C | 80% | 68% → 74% | 73% → 79% | 27% → 26% | 28% → 30% |

Campainha em até 6 s: igual ou melhor em todos, menos B a 80% do lado do desvio (58% → **54%**).
**Posição mudada** (o desvio também se soma ao olhar de propósito): o lado do desvio melhora (A 64 → 100%, B 86 → 95%, C 90 → 100%)
e o **oposto segue sem sair, como antes** (A 0 → 1%, B 40 → 42%, C 35 → 36%): deixá-lo mais fácil fazia ler um lado da tela virar fala
e campainha. O remédio é calibrar de novo.

20 "sim" seguidos, olhada = permanência + 0,8 s (menor e maior acerto entre os quatro trechos de 5 respostas):

| Descanso | 2.500 ms / 1,5 s | 2.500 / 2 s | 4.000 / 1,5 s | 4.000 / 3 s |
| :--- | ---: | ---: | ---: | ---: |
| no centro, σ 0,08 | 98–99% → 98–99% | 98–99% → 98–99% | 96–97% → 96–97% | 97% → 97% |
| no centro, σ 0,08, a 80% | 75–80% → 75–80% | 77–80% → 77–80% | 75–79% → 74–78% | 75–80% → 75–80% |
| A | 20–29% → 88–91% | 23–32% → 93–95% | 20–29% → 86–90% | 31–40% → 95–96% |
| B | 51–57% → 66–70% | 58–60% → 71–74% | 51–56% → 64–69% | 65–68% → 73–76% |
| C | 56–64% → 85–89% | 64–67% → 89–92% | 57–62% → 85–87% | 73–76% → 91–93% |

Situações que não são escolha (parte das 400 séries que falou no painel / tocou na pausa). Com σ 0,08, todas 0 / 0 antes e depois:

| σ 0,16 | Fala | Campainha |
| :--- | ---: | ---: |
| descansa em −0,41, lê em +0,4 por 1,5 s | 1,3% → 1,0% | 0 → 0 |
| descansa em −0,41, lê em +0,4 por 3 s | 1,0% → 0,8% | 0 → 0 |
| descansa no centro, lê em +0,4 por 3 s | 0,3% → 0,3% | 0 → 0 |
| o descanso muda de −0,41 para +0,41 | 4,8% → 1,5% | 0,8% → 0,5% |
| o descanso muda de +0,41 para −0,41 | 4,0% → 2,5% | 0 → 0 |
| lê 10 s de um lado e 4 s do outro, por hora | 5,5 → 2,6 | 0,1 → 0,1 |

Rosto ausente por 60 s, descanso do outro lado na volta: 4 s depois, acerto 93% → 99% nos dois lados.

- **Onde piora:** quem descansa a 0,7 ou mais do extremo, ou a 0,6 com ruído de B (fala por hora: σ 0,08 em 0,7, 5 → 6;
  σ 0,16 em 0,7, 32 → 37, e em 0,8, 11 → 13; σ 0,26 em 0,6, 142 → 162, e em 0,7, 117 → 190). Já era inutilizável: é celular fora do lugar, caso de calibrar de novo.
- **Por que só enfraquece:** a versão anterior contava o lado oposto a partir do descanso novo. Reduzia B a 0,3 fala por hora, mas fazia
  ler um lado da tela falar em 79% e chamar em até 60% das vezes, e respostas repetidas puxavam o centro até nada sair.
- **O dial que sobra** é `extraPerNoise`: mais alto, B fala menos e quem só chega a 80% perde o lado do desvio. Só o ruído medido no
  aparelho justifica mexer; o app tem o interruptor "Correção do descanso" para comparar.
- A campainha de propósito passa de 3 s em mais de um terço das vezes, antes e depois: é o ruído e a piscada no meio do gesto (calmo
  e sem piscar, sempre ≤ 3 s).
- A correlação do ruído no tempo e o desvio que muda são **suposição**; o A56 só deu medianas e frações.
- Nenhuma permanência de 600 a 1.500 ms faz B caber na meta, nem subir `enter`/`exit`.

## Como testar
`./gradlew :tools:replay:allTests` (`ReplayTest`: série sintética de exemplo com calibração, direita/cima/esquerda e uma
piscada longa de 1,3 s; `RestFalseSelectionTest`: repouso ruidoso, acima).
