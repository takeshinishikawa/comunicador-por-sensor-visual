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
campainhas, falas e seleções falsas. `RestFalseSelectionTest` trava a meta na CI; a tabela inteira sai com:
```bash
REPOUSO_TABELA=1 ./gradlew :tools:replay:jvmTest --tests '*RestTableTest*' -i | grep '|'
```
Padrões do estimador (entra 0,5, sai 0,3), 8 h por perfil, por hora. Perfis = as três partes medidas (|v| mediano; quadros no centro):

| Permanência | Perfil | Campainha | Fala nas frases | Seleção nas frases | Fala, sim = cima | Fala, sim = esquerda |
| ---: | :--- | ---: | ---: | ---: | ---: | ---: |
| 600 | A | 0,0 | 0,0 | 0,0 | 0,0 | 0,0 |
| 600 | B | 7,3 | 38,4 | 42,9 | 85,9 | 0,0 |
| 600 | C | 0,0 | 0,4 | 1,0 | 3,4 | 0,0 |
| 800 | A | 0,0 | 0,0 | 0,0 | 0,0 | 0,0 |
| 800 | B | 6,5 | 28,4 | 34,3 | 65,3 | 0,0 |
| 800 | C | 0,0 | 0,0 | 0,4 | 1,8 | 0,0 |
| 1000 | A | 0,0 | 0,0 | 0,0 | 0,0 | 0,0 |
| 1000 | B | 6,1 | 22,4 | 26,4 | 51,0 | 0,0 |
| 1000 | C | 0,0 | 0,0 | 0,3 | 1,3 | 0,0 |
| 1500 | A | 0,0 | 0,0 | 0,0 | 0,0 | 0,0 |
| 1500 | B | 4,9 | 13,4 | 16,9 | 32,9 | 0,0 |
| 1500 | C | 0,0 | 0,0 | 0,3 | 0,9 | 0,0 |

Tempo de escolher de propósito com o mesmo ruído (mediana / p95): 600 → 0,78 / 1,2 s; 800 → 0,98 / 1,4 s; 1.000 → 1,18 / 1,7 s;
1.500 → 1,68 / 2,2 s.

- **A meta cabe em A e, com sim/não na horizontal, em C; não cabe em B** (vertical deslocado e largo o tempo todo), em nenhuma
  permanência. Subir `enter`/`exit` não ajuda.
- **Lacuna também em C:** com sim = cima, o padrão do app, C passa da meta de 1 fala por hora: 1,3 a 1.000 ms (só cabe a 1.500).
- **Sim/não na horizontal não falou nenhuma vez** em perfil nenhum; na vertical, sim.
- Refazer o centro (desvio a 1/3) derruba B de 51 para 3 falas por hora no painel e de 6 para 0,1 campainha.
- A correlação do ruído no tempo é **suposição** (tremor 0,25 s, deriva 5 s): mais lento, C chega a 5 falas por hora com sim = cima.

## Como testar
`./gradlew :tools:replay:allTests` (`ReplayTest`: série sintética de exemplo com calibração, direita/cima/esquerda e uma
piscada longa de 1,3 s; `RestFalseSelectionTest`: repouso ruidoso, acima).
