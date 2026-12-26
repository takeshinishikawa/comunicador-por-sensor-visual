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
Sim = cima, permanência de 1.000 ms, 24 h por linha, por hora. **Antes** = centro só da calibração; **depois** = centro refeito em
repouso (`RestCentering` de `:gaze`, ligado no app). Sementes de conferência, fora das que escolheram os parâmetros. Perfis = as três
partes medidas (|v| mediano; quadros no centro):

| Ruído | Perfil | Fala nas frases | Seleção nas frases | Fala no painel | Campainha |
| :--- | :--- | ---: | ---: | ---: | ---: |
| base | A | 0,0 → 0,0 | 0,0 → 0,0 | 0,0 → 0,0 | 0,0 → 0,0 |
| base | B | 24,9 → 0,0 | 27,5 → 0,2 | 55,8 → 0,3 | 6,8 → **0,04** |
| base | C | 0,2 → 0,0 | 0,6 → 0,0 | 1,5 → 0,0 | 0,0 → 0,0 |
| lento | B | 18,6 → 1,3 | 21,3 → 2,3 | 41,4 → **3,8** | 10,6 → **0,5** |
| lento | C | 1,2 → 0,2 | 2,4 → 0,5 | 4,6 → **1,4** | 0,8 → 0,0 |
| desvio que muda | A | 3,5 → 0,0 | 4,9 → 0,1 | 9,3 → 0,4 | 2,5 → 0,0 |
| desvio que muda | B | 30,7 → 0,7 | 34,3 → 1,5 | 67,0 → **2,8** | 15,1 → **0,1** |
| desvio que muda | C | 7,0 → 0,0 | 9,2 → 0,2 | 18,1 → 0,3 | 4,1 → 0,0 |

Resposta depois de 1 min de repouso torto: parte que sai certa em até 3 s (p95 das que saíram, em s). "Só o descanso" = de propósito,
a pessoa olha para o extremo calibrado; "posição mudou" = o desvio também se soma ao olhar de propósito:

| Perfil | Desvio | Extremo | Sim/não | Campainha, da pausa |
| :--- | :--- | ---: | ---: | ---: |
| A | só o descanso | 100% | 62% (1,5) → 100% (1,5) | 40% → 63% |
| A | só o descanso | 80% | 56% (3,4) → 92% (1,7) | 23% → 49% |
| A | posição mudou | 100% | 31% (1,4) → 100% (1,5) | 20% → 63% |
| A | posição mudou | 80% | 31% (1,4) → 96% (1,8) | 20% → 54% |
| B | só o descanso | 100% | 80% (2,2) → 79% (2,7) | 48% → **40%** |
| B | só o descanso | 80% | 62% (4,8) → **56%** (2,9) | 26% → 32% |
| B | posição mudou | 100% | 63% (4,0) → 97% (1,7) | 36% → 57% |
| B | posição mudou | 80% | 48% (4,2) → 82% (3,4) | 30% → 33% |
| C | só o descanso | 100% | 88% (1,5) → 98% (1,7) | 57% → 58% |
| C | só o descanso | 80% | 70% (4,3) → 71% (1,7) | 28% → 36% |
| C | posição mudou | 100% | 62% (4,0) → 100% (1,5) | 34% → 62% |
| C | posição mudou | 80% | 45% (1,7) → 93% (2,0) | 31% → 47% |

- **A meta cabe nos três perfis com o ruído base (menos a campainha rara em B) e com tremor rápido; em negrito, onde não cabe:** B e C com ruído lento, B com desvio
  que muda, e a pessoa do perfil B que só descansa torta e alcança pouco (o repouso dela quase encosta no olhar de propósito).
- Campainha sozinha no perfil B com ruído base: 1 em 24 h aqui, 2 em 72 h somando outras sementes. A meta é 0; a CI confere 15 h.
- A campainha de propósito passa de 3 s em mais de um terço das vezes, antes e depois: é o ruído e a piscada no meio do gesto (calmo
  e sem piscar, sempre ≤ 3 s).
- **Medido e deixado de fora:** permanência 1,4 a 1,6 vez maior no vertical do painel (mais lento para todos; não reduz mais que a
  margem do ruído); só descontar o desvio, sem mexer na escala (zera os falsos, mas quem descansa torto perde aquele lado); escala
  fixa, sem olhar o ruído da pessoa (B volta a 28 falas por hora).
- A correlação do ruído no tempo e o desvio que muda são **suposição**; o A56 só deu medianas e frações.
- Sem refazer o centro, nenhuma permanência de 600 a 1.500 ms faz B caber na meta, nem subir `enter`/`exit`.

## Como testar
`./gradlew :tools:replay:allTests` (`ReplayTest`: série sintética de exemplo com calibração, direita/cima/esquerda e uma
piscada longa de 1,3 s; `RestFalseSelectionTest`: repouso ruidoso, acima).
