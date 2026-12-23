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
- Pode depender de `:core:testing` em main (leitor `.ffs`): a guarda `gradle/core-testing-guard.gradle.kts` libera só
  `:tools:*`, proíbe qualquer outro módulo de depender de `:tools:*` e proíbe `:tools:*` de aplicar plugin Android.
- Séries só sintéticas (gerador de `:core:testing`); séries reais só com a exceção de laboratório (PREMISSA-8, não
  aprovada). Nada é gravado: só imprime eventos.
- O passo de replay na CI entra na TK-068.

## Como testar
`./gradlew :tools:replay:allTests` (`ReplayTest`: série sintética de exemplo com calibração, direita/cima/esquerda e uma
piscada longa de 1,3 s).
