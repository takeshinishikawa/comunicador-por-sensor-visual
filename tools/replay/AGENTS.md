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
Sim = cima, permanência de 1.000 ms, 24 h por linha, por hora. **Antes** = centro só da calibração, o **padrão do app**;
**depois** = descanso torto descontado (`RestCentering` de `:gaze`), que no app é o interruptor de teste "Correção do descanso". Sementes de conferência (50.000 em diante), fora das que escolheram os
parâmetros. Perfis = as três partes medidas (|v| mediano; quadros no centro):

| Ruído | Perfil | Fala nas frases | Seleção nas frases | Fala no painel | Campainha |
| :--- | :--- | ---: | ---: | ---: | ---: |
| base | A | 0,0 → 0,0 | 0,0 → 0,0 | 0,0 → 0,0 | 0,0 → 0,0 |
| base | B | 24,9 → **24,3** | 27,5 → **26,4** | 55,8 → **52,8** | 6,8 → **5,2** |
| base | C | 0,2 → 0,0 | 0,6 → 0,2 | 1,5 → 0,5 | 0,0 → 0,0 |
| tremor rápido | B | 4,5 → **7,7** | 7,3 → **9,6** | 16,0 → **19,7** | 0,6 → **0,7** |
| lento | B | 18,6 → **12,9** | 21,3 → **15,2** | 41,4 → **28,5** | 10,6 → **6,4** |
| lento | C | 1,2 → 0,0 | 2,4 → 0,3 | 4,6 → 0,3 | 0,8 → **0,1** |
| desvio que muda | A | 3,5 → 0,5 | 4,9 → 1,1 | 9,3 → **2,1** | 2,5 → **0,6** |
| desvio que muda | B | 30,7 → **35,5** | 34,3 → **40,1** | 67,0 → **76,1** | 15,1 → **14,0** |
| desvio que muda | C | 7,0 → **2,8** | 9,2 → 4,1 | 18,1 → **7,8** | 4,1 → **1,4** |

Em negrito, fora da meta (0 campainha, ≤ 1 fala por hora, ≤ 6 seleções por hora). **B é lacuna conhecida, com
ou sem a correção:** o descanso dele chega ao olhar de propósito. Com ela, chama menos, mas fala **mais** com tremor rápido e com
desvio que muda. Tremor rápido em A e C: tudo 0,0.

Resposta em até 3 s depois de 1 min de descanso torto, **por lado** (do desvio = para onde a pessoa já descansa; oposto = o outro).
"Só o descanso" = de propósito, ela olha para o extremo calibrado; 600 respostas por número (± 4 pontos):

| Perfil | Extremo | Sim ou não, do desvio | Sim ou não, oposto | Campainha, do desvio | Campainha, oposto |
| :--- | ---: | ---: | ---: | ---: | ---: |
| A | 100% | 64% → 100% | 63% → 100% | 43% → 63% | 37% → 63% |
| A | 80% | 55% → 77% | 59% → 90% | 21% → 29% | 26% → 40% |
| B | 100% | 81% → 89% | 80% → 90% | 51% → 55% | 45% → 50% |
| B | 80% | 60% → 66% | 66% → 71% | 27% → 28% | 24% → 26% |
| C | 100% | 90% → 99% | 86% → 99% | 60% → 61% | 53% → 60% |
| C | 80% | 68% → 74% | 73% → 79% | 27% → 26% | 28% → 30% |
| descanso 0,2, σ 0,2 | 80% | 75% → 74% | 77% → 77% | 28% → 27% | 28% → 28% |

Campainha em até 6 s: igual ou melhor em todos.
**Posição mudada** (o desvio também se soma ao olhar de propósito): o lado do desvio melhora (A 64 → 100%, B 86 → 95%, C 90 → 100%)
e o **oposto segue sem sair, como antes** (A 0 → 1%, B 40 → 42%, C 35 → 36%): deixá-lo mais fácil fazia ler um lado da tela virar fala
e campainha. O remédio é calibrar de novo.

20 "sim" seguidos, olhada = permanência + 0,8 s (menor e maior acerto entre os quatro trechos de 5 respostas):

| Descanso | 2.500 ms / 1,5 s | 2.500 / 2 s | 4.000 / 1,5 s | 4.000 / 3 s |
| :--- | ---: | ---: | ---: | ---: |
| no centro, σ 0,08 | 98–99% → 98–99% | 98–99% → 98–99% | 96–97% → 96–97% | 97% → 97% |
| no centro, σ 0,08, a 80% | 75–80% → 75–80% | 77–80% → 77–80% | 75–79% → 74–78% | 75–80% → 75–80% |
| no centro, σ 0,16, a 80% | 65–68% → 63–68% | 66–68% → 65–68% | 62–66% → **60–66%** | 62–68% → 61–67% |
| no centro, σ 0,20, a 80% | 61–64% → 60–64% | 62–65% → 61–65% | 57–63% → **53–61%** | 58–65% → 57–63% |
| A | 20–29% → 88–91% | 23–32% → 93–94% | 20–29% → 86–90% | 31–40% → 95–96% |
| B | 51–57% → 68–71% | 58–60% → 72–75% | 51–56% → 65–70% | 65–68% → 77–78% |
| C | 56–64% → 85–89% | 64–67% → 89–91% | 57–62% → 85–86% | 73–76% → 91–93% |

Em negrito, a perda que sobra: 1 a 4 pontos para quem descansa no centro, tremendo muito, e só chega a 80%.

**Ler e responder** (12 vezes: lê 3 s do lado da resposta, meio 1 s, responde 1,8 s ou chama 4 s, meio 1 s; sem desvio), menor e
maior acerto entre os três terços de 4, 300 séries. Ler em 0,4 ou 0,5 dá o mesmo (± 1):

| Ruído | Extremo | Sim ou não | Campainha |
| :--- | ---: | ---: | ---: |
| σ 0,05 | 80% | 90–91% → 89–91% | 88% → 86–87% |
| σ 0,05 | 85% / 90% | 99% / 100% → 99% / 99–100% | 99% / 100% → iguais |
| σ 0,08 | 80% | 80–83% → **78–81%** | 76–77% → **74–75%** |
| σ 0,08 | 85% | 95–96% → 94–95% | 94–95% → 93–94% |
| σ 0,08 | 90% | 99% → 99% | 99% → 99% |

Situações que não são escolha (parte das 400 séries que falou no painel / tocou na pausa). Com σ 0,08, todas 0 / 0 antes e depois:

| σ 0,16 | Fala | Campainha |
| :--- | ---: | ---: |
| descansa em −0,41, lê em +0,4 por 1,5 s | 1,3% → 1,0% | 0 → 0 |
| descansa em −0,41, lê em +0,4 por 3 s | 1,0% → 1,0% | 0 → 0 |
| descansa no centro, lê em +0,4 por 3 s | 0,3% → 0,3% | 0 → 0 |
| o descanso muda de −0,41 para +0,41 | 4,8% → 2,8% | 0,8% → 0,8% |
| o descanso muda de +0,41 para −0,41 | 4,0% → 3,3% | 0 → 0 |
| lê 10 s de um lado e 4 s do outro, por hora | 5,5 → 5,1 | 0,1 → 0,1 |

Rosto ausente por 60 s, descanso do outro lado na volta: 4 s depois, acerto 93% → 99% nos dois lados.

- **Onde piora:** quem descansa a 0,7 ou mais do extremo, ou a 0,5 ou mais com ruído de B (fala por hora: σ 0,08 em 0,7, 5 → 6;
  σ 0,16 em 0,7, 32 → 37, e em 0,8, 11 → 13; σ 0,26 em 0,5, 117 → 123, em 0,6, 142 → 171, e em 0,7, 117 → 192). Já era inutilizável: é celular fora do lugar, caso de calibrar de novo.
- **Por que só enfraquece:** a versão anterior contava o lado oposto a partir do descanso novo. Reduzia B a 0,3 fala por hora, mas fazia
  ler um lado da tela falar em 79% e chamar em até 60% das vezes, e respostas repetidas puxavam o centro até nada sair.
- **Por que o tremor não entra na regra:** subir a exigência de quem descansa trêmulo segurava B em ~41 falas por hora, mas ler um lado
  da tela parecia tremor: em ciclos de ler e responder, o acerto a 80–85% do extremo caía de 87–98% para 27–50%.
- **Por que vem desligada no app:** o ganho é claro para quem descansa torto (A, B e C respondem mais; A e C falam sozinhos menos), mas B
  fala sozinho mais com desvio que muda ou tremor rápido, e quem treme e só chega a 80% perde alguns pontos. Só o aparelho diz
  com quem a pessoa se parece; ligar é uma constante no `AppController`.
- A campainha de propósito passa de 3 s em mais de um terço das vezes, antes e depois: é o ruído e a piscada no meio do gesto (calmo
  e sem piscar, sempre ≤ 3 s).
- A correlação do ruído no tempo e o desvio que muda são **suposição**; o A56 só deu medianas e frações.
- Nenhuma permanência de 600 a 1.500 ms faz B caber na meta, nem subir `enter`/`exit`.

## Como testar
`./gradlew :tools:replay:allTests` (`ReplayTest`: série sintética de exemplo com calibração, direita/cima/esquerda e uma
piscada longa de 1,3 s; `RestFalseSelectionTest`: repouso ruidoso, acima).
