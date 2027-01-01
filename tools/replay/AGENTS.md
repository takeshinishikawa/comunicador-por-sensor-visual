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

## Gravação do Teste do olhar (TK-230)
```bash
./gradlew :tools:replay:run --args="olhar /caminho/gravacao-olhar-….zip"                       # confere e resume
./gradlew :tools:replay:run --args="olhar /caminho/gravacao-olhar-….zip --csv /fora/do/repositorio/saida.csv"  # e escreve a tabela
```
Caminhos absolutos (a tarefa roda na pasta do módulo). `--csv` dentro de um repositório git é recusado: a tabela tem pontos do rosto. O arquivo sai do Lab ("Começar gravando"); o formato está em `LookRecordingFormat`
(`lab/f0/src/recording/kotlin`, compilado aqui). `LookReplay` passa cada entrada, na ordem e com o relógio gravado, por um
`LookTestProtocol` novo e compara o resumo com o do aparelho, linha a linha. Saída: 0 = **BATE** e a gravação tem tudo; 3 = NÃO BATE (mostra as linhas) ou
**INCOMPLETA** (passou do teto: não dá para conferir; ou perdeu pontos: confere, mas com ressalva); 1 = arquivo ilegível, cortado ou de outra
versão; 2 = argumentos ou `--csv` dentro de um repositório.
- **Não bate** se a conta de `:gaze` mudou depois do APK: use o commit do APK para conferir. O aparelho também pode arredondar a última casa
  de uma função matemática de outro jeito: diferença de um dígito no fim de um número é isso, não defeito da gravação.
- `QUADROS`: o que a coleta fez com cada um, lido dos contadores do próprio roteiro. "aceito" com `coleta` menor que a última da etapa foi
  descartado depois (pausa, giro, recomeço).
- Só lê o formato **3**: a versão 2 (com a parte do celular na mão) se lê no commit `9f79fca`, a 1 no `c04f4b6`. O erro diz qual.
- **CSV**: um quadro por linha, com `coleta`, `alvo`, `tentativa`, `no_lugar`/`fala` (o que o roteiro pedia e dizia), alvo em cm a partir do canto da área dos alvos, `area_esq_cm`/`area_topo_cm` = esse
  canto na tela física, `uso`/`aceito`, os números do quadro, os pontos `p<índice da malha>_x/_y` (frações do quadro **não girado**; ver
  `quadro_rotacao`) e a matriz `m0…m15` (coluna-maior, cm). Quadro não entregue ao teste só tem pontos e matriz.
- Provas em `LookRecordingTest` e `RecordingStoreTest` (e `LabBackupTest`: nada sai do Lab por backup), com pessoa sintética e o gravador de verdade.

## Regras
- Pode depender de `:core:testing` em main (leitor `.ffs`): a guarda `gradle/module-rules.gradle.kts` libera só
  `:tools:*`, proíbe qualquer outro módulo de depender de `:tools:*` e proíbe `:tools:*` de aplicar plugin Android.
- No repositório, séries só sintéticas. Única série real: a gravação do Teste do olhar do próprio dono, lida de **fora do repositório**; nem ela, nem
  o CSV, nem amostra deles entra em teste, issue, PR ou log, e os dois são apagados depois da comparação (no máximo 30 dias).
- Só `--csv` escreve arquivo, onde quem chama pedir, nunca dentro de um repositório.
- O passo de replay na CI entra na TK-068.

## A leitura do app: íris × a anterior (só em `jvmTest`)
O app lê pela `AppDirectionReading` de `:gaze` (só a íris, sem compensação) desde 26/12/2026; antes, blendshapes com compensação
("BLEND"). `IrisReadingTest` trava o principal na CI; as tabelas saem com `--tests '*RestTableTest.printReadings'` e `printChin` (comando
abaixo). 24 h por linha, sementes 50.000 em diante, sim = CIMA, permanência 1.000 ms. Cada leitura usa os perfis de repouso medidos
**nela** no A56, nas mesmas partes: A = retrato, B e C = paisagem. No simulador os dois sinais são iguais: a diferença é só a dos perfis.

| Ruído | Parte | Fala nas frases/h | Seleção nas frases/h | Fala no painel/h | Campainha/h |
| :--- | :--- | ---: | ---: | ---: | ---: |
| base | A | 0,0 → 0,0 | 0,0 → 0,0 | 0,0 → 0,0 | 0,0 → 0,0 |
| base | B | 24,9 → 11,8 | 27,5 → 14,1 | 55,8 → 27,3 | 6,8 → 2,5 |
| base | C | 0,2 → 0,3 | 0,6 → 0,9 | 1,5 → 1,9 | 0,0 → 0,0 |
| lento | B | 18,6 → 11,3 | 21,3 → 12,7 | 41,4 → 25,5 | 10,6 → 5,9 |
| lento | C | 1,2 → 1,6 | 2,4 → 2,8 | 4,6 → 5,3 | 0,8 → 0,9 |
| desvio que muda | A | 3,5 → 1,5 | 4,9 → 2,9 | 9,3 → 5,8 | 2,5 → 1,3 |
| desvio que muda | B | 30,7 → 22,0 | 34,3 → 25,1 | 67,0 → 48,5 | 15,1 → 9,5 |
| desvio que muda | C | 7,0 → 7,8 | 9,2 → 10,0 | 18,1 → 19,2 | 4,1 → 4,6 |

| Parte | Alcance | Sim ou não em 3 s | p95 ms | Campainha da pausa em 3 s | Lê e responde | Lê e chama |
| :--- | ---: | ---: | ---: | ---: | ---: | ---: |
| A | 100% | 62% → 97% | 1.503 → 1.523 | 40% → 61% | 100% → 100% | 100% → 100% |
| A | 85% | 62% → 94% | 1.744 → 1.908 | 34% → 50% | 95% → 91% | 94% → 90% |
| A | 80% | 56% → 84% | 3.420 → 3.728 | 23% → 36% | 80% → 76% | 76% → 72% |
| B | 100% | 80% → 89% | 2.226 → 2.046 | 48% → 52% | 89% → 89% | 88% → 88% |
| B | 85% | 70% → 78% | 4.006 → 4.006 | 30% → 35% | 70% → 70% | 66% → 66% |
| B | 80% | 62% → 69% | 4.814 → 4.814 | 26% → 28% | 61% → 61% | 55% → 55% |
| C | 100% | 88% → 85% | 1.534 → 1.523 | 57% → 54% | 98% → 98% | 98% → 98% |
| C | 85% | 81% → 77% | 3.194 → 3.466 | 37% → 35% | 81% → 81% | 79% → 79% |
| C | 80% | 70% → 67% | 4.331 → 4.415 | 28% → 26% | 69% → 69% | 63% → 63% |

"Lê e responde/chama" = o pior terço, sem desvio, só com o tremor da parte. **Perdas:** em C, uns pontos, porque ali a íris descansa um pouco
mais longe do centro (0,36); em A, 4 pontos ao ler e responder, porque o tremor saiu 0,10 na íris e 0,08 nos blendshapes. Com o mesmo
tremor, as duas são iguais.

**Queixo mais baixo:** o centro vertical anda e volta a cada 30 s (falsos) ou fica deslocado há 1 min (respostas, olhar até o extremo).
Descanso no centro; "do lado" = resposta para onde o centro andou. O mesmo vale para cima e para baixo:

| Leitura, deslocamento | Tremor | Fala no painel/h | Campainha/h | Resposta do lado | Resposta oposta |
| :--- | :--- | ---: | ---: | ---: | ---: |
| BLEND, +0,8 (o que sobra da compensação) | A / B / C | 62 / 86 / 64 | 60 / 73 / 61 | 0% / 11% / 2% | 0% / 1% / 0% |
| íris, 0,10 | A / B / C | 0 / 2–3 / 0 | 0 / 0 / 0 | 100% / 98% / 100% | 99% / 88% / 95% |
| íris, 0,15 | A / B / C | 0 / 4–5 / 0 | 0 / 0,3 / 0 | 100% / 97% / 100% | 95% / 82% / 89% |
| íris, 0,20 | A / B / C | 0 / 6–7 / 0 | 0 / 0,5 / 0 | 100% / 96% / 99% | 84% / 73% / 78% |
| **íris, 0,31 (medido)** | A / B / C | 0 / 18–20 / 0,1–0,3 | 0 / 3,1 / 0 | 96% / 91% / 93% | **33% / 52% / 45%** |
| íris, 0,40 | A / B / C | 0 / 36–40 / 2–3 | 0 / 10 / 0,3 | 73% / 80% / 78% | 4% / 36% / 19% |
| íris, 0,50 | A / B / C | 0,4–0,6 / 64–70 / 16–19 | 0 / 26 / 3 | 23% / 62% / 44% | 0% / 18% / 3% |

- **Limite sem falar sozinho** (≤ 1 fala por hora): 0,50 no tremor A, 0,31 no C, nenhum no B (já passa disso parado).
- **Limite para responder dos dois lados** (≥ ~90%, até o extremo): 0,15 em A, 0,10 em C. Com 0,31 o lado oposto só chega a 0,69 do extremo e
  escolher pede 0,75: sai em menos da metade das vezes, e quase nunca a quem só alcança 80%. O remédio é calibrar de novo.
- **Somado a um descanso já torto para o mesmo lado, falha antes:** com 0,31, 24 a 32 falas por hora em A e 61 a 64 em C (uma por queixo
  baixo); o limite cai para 0,20 em A e menos de 0,10 em C. No teste de movimento o centro parado da íris estava em +0,01, o que não sugere a soma.
- **Suposição:** a correlação do ruído no tempo; o sinal do desvio (metade para cada lado); o tremor de B e C na íris, que a mediana e a
  fração no centro não determinam (vale o da mesma parte nos blendshapes). Com σ 0,26 em todas, fala no painel: A 73 → 33, C 47 → 51 por hora.

## Olhos fechados (só em `jvmTest`)
`ClosedEyesTest` trava na CI que fechar os olhos não escolhe nada (série de `:core:testing` com a íris descendo) e `ClosedEyesTableTest`
imprime as tabelas (`printThresholds`, `printFractions`, `printElsewhere`, `printSlow`, `printRest`; `REPOUSO_AMOSTRA` = respostas por número; `--tests '*ClosedEyesTableTest*'` no comando abaixo). **Tudo da pálpebra é suposição:** abertura e `eyeBlink`
no centro e em BAIXO, tremor (6% e 0,03) e quanto a íris desce ao fechar. As tabelas das outras seções são de antes desta regra; o
efeito dela no repouso está na última tabela. Sementes 50.000 em diante, tremor A da íris, 4.000 respostas por número, 15 piscadas por minuto.

Regra = abertura abaixo de x × BAIXO **ou** `eyeBlink` acima de BAIXO + y × (1 − BAIXO), **só com a leitura vertical em BAIXO** (−0,3 ou além);
fora disso, o critério de antes. "Antes" = os quatro sinais além do neutro, em qualquer direção. Permanência 1.000 ms; "Não" em até 2 s, campainha
na pausa em até 5 s; as colunas "mais baixa" são a pálpebra que já não sobe como na calibração, sem calibrar de novo:

| Pálpebra (centro → BAIXO) | Regra | "Não" | mediana / p95 ms | "Não", 20% mais baixa | "Não", 30% mais baixa | Campainha: normal / 20% / 30% | mediana / p95 ms |
| :--- | :--- | ---: | ---: | ---: | ---: | ---: | ---: |
| comum (0,30 → 0,18) | antes | 99% | 1.179 / 1.705 | 99% | 99% | 100% / 100% / 100% | 2.907 / 3.405 |
|  | 0,6 / 0,3 | 97% | 1.178 / 1.525 | 95% | 69% | 100% / 100% / 100% | 2.907 / 3.316 |
|  | **0,7 / 0,25** | 97% | 1.178 / 1.534 | 69% | 8% | 100% / 100% / 100% | 2.907 / 3.316 |
|  | 0,75 / 0,2 | 96% | 1.179 / 1.547 | 37% | 1% | 100% / 100% / 100% | 2.907 / 3.316 |
|  | 0,85 / 0,15 | 81% | 1.190 / 1.602 | 1% | 0% | 100% / 100% / 100% | 2.907 / 3.316 |
| caída (0,16 → 0,10) | antes | 99% | 1.179 / 1.703 | 99% | 99% | 100% / 100% / 100% | 2.904 / 3.371 |
|  | 0,6 / 0,3 | 97% | 1.178 / 1.521 | 96% | 71% | 100% / 100% / 100% | 2.904 / 3.305 |
|  | **0,7 / 0,25** | 96% | 1.178 / 1.534 | 72% | 7% | 100% / 100% / 100% | 2.904 / 3.305 |
|  | 0,75 / 0,2 | 95% | 1.180 / 1.549 | 37% | 0% | 100% / 100% / 100% | 2.904 / 3.305 |
|  | 0,85 / 0,15 | 79% | 1.192 / 1.604 | 1% | 0% | 100% / 100% / 100% | 2.904 / 3.305 |
| desce muito (0,30 → 0,10) | antes | 42% | 1.654 / 4.679 | 42% | 42% | 100% / 100% / 100% | 2.907 / 3.405 |
|  | 0,6 / 0,3 | 85% | 1.184 / 1.559 | 67% | 43% | 100% / 100% / 100% | 2.907 / 3.316 |
|  | **0,7 / 0,25** | 72% | 1.191 / 1.594 | 40% | 15% | 100% / 100% / 100% | 2.907 / 3.316 |
|  | 0,75 / 0,2 | 60% | 1.196 / 1.596 | 26% | 8% | 100% / 100% / 100% | 2.907 / 3.316 |
|  | 0,85 / 0,15 | 39% | 1.219 / 1.604 | 8% | 1% | 100% / 100% / 100% | 2.907 / 3.316 |
| quase não desce (0,30 → 0,28) | antes | 100% | 1.178 / 1.584 | 100% | 100% | 100% / 100% / 100% | 2.907 / 3.405 |
|  | 0,6 / 0,3 | 96% | 1.178 / 1.525 | 96% | 84% | 100% / 100% / 100% | 2.907 / 3.316 |
|  | **0,7 / 0,25** | 96% | 1.178 / 1.534 | 86% | 2% | 100% / 100% / 100% | 2.907 / 3.316 |
|  | 0,75 / 0,2 | 96% | 1.178 / 1.540 | 43% | 0% | 100% / 100% / 100% | 2.907 / 3.316 |
|  | 0,85 / 0,15 | 94% | 1.181 / 1.551 | 0% | 0% | 100% / 100% / 100% | 2.907 / 3.316 |

**A campainha não muda** (as mesmas sementes, 100% em toda permanência, também com 30% a menos; `theBellComesAsBeforeWithAnyLidEvenATiredOne` trava).
Com o sinal único valendo em qualquer direção, como na 1ª versão, em quem quase não baixa a pálpebra ela caía para 97,5%, 92,8% e 8,4%.

"Não" nas outras permanências, antes → depois (em permanência + 1 s), pálpebra como na calibração:

| Permanência | comum | caída | desce muito | quase não desce |
| ---: | ---: | ---: | ---: | ---: |
| 400 ms | 100% → 98% | 100% → 98% | 58% → 82% | 100% → 98% |
| 700 ms | 99% → 97% | 99% → 97% | 49% → 77% | 100% → 97% |
| 1.000 ms | 99% → 97% | 99% → 96% | 42% → 72% | 100% → 96% |
| 4.000 ms | 92% → 90% | 93% → 89% | 10% → 44% | 97% → 89% |

Fechamentos de 3 s com a íris descendo e a pálpebra parada a uma fração da altura do BAIXO (1 = igual a olhar para baixo, 0 = fechado), que
escolheram algo com 400 ms de permanência; 1.000 por célula, a pior das quatro pálpebras:

| Regra | Sinais | 0,9 | 0,8 | 0,7 | 0,6 | 0,5 | 0,4 | 0 |
| :--- | :--- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| antes | os dois | 100% | 100% | 100% | 100% | 100% | 99% | 0% |
| antes | um só | 100% | 100% | 100% | 100% | 100% | 100% | 100% |
| 0,6 / 0,3 | os dois | 100% | 100% | 75% | 14% | 0% | 0% | 0% |
| 0,6 / 0,3 | um só | 100% | 100% | 100% | 91% | 10% | 0% | 0% |
| **0,7 / 0,25** | os dois | 100% | 95% | 24% | 0% | 0% | 0% | 0% |
| **0,7 / 0,25** | um só | 100% | 100% | 78% | 5% | 0% | 0% | 0% |
| 0,75 / 0,2 | os dois | 100% | 54% | 2% | 0% | 0% | 0% | 0% |
| 0,75 / 0,2 | um só | 100% | 94% | 25% | 0% | 0% | 0% | 0% |

- **Limite:** barrado até a metade da altura do BAIXO (0,1% num caso) e quase sempre até 0,6. Acima de 0,8 passa como olhar para baixo: os sinais são
  os mesmos.
- **Fora de BAIXO, um sinal só não fecha** (`printElsewhere`): se, ao fechar, a íris lida fosse parar no lado ou em cima, com o vertical perto do
  meio, o fechamento visto por um sinal escolheria, como antes: 100%. Visto pelos dois, só acima de 0,3 da altura do BAIXO (4% ali; 99% em 0,4).
  No A56 ela desceu.
- **Fechamento completo muito lento** (`printSlow`), descendo e reabrindo em 800 ms cada, sem ficar fechado: em quem **desce muito** a pálpebra
  escolhe em 9,5% com 400 ms de permanência, 0,2% com 700 e 0 com 1.000 (4.000 cada; a regra antiga, 0). O BAIXO da descida e o da volta se somam
  como numa piscada. Com 500 ms, 0,2%; com 1.200 ms, 2,2% (1,9% ficando 300 ms fechado). Nas outras pálpebras, 0. Dívida conhecida.
- **Por que 0,7 / 0,25:** entre 0,6 e 0,8 da altura do BAIXO, 0,6 / 0,3 deixa passar bem mais fechamento, e 0,75 / 0,2 cala o "Não" de quem está com a
  pálpebra 20% mais baixa. Com 30% a menos, 0,7 / 0,25 também quase cala.
- **Perde:** "Não" 2 a 4 pontos (até 8 com 4 s de permanência e pálpebra que quase não desce), por piscadas seguidas; e a pálpebra mais baixa que na
  calibração perde bem mais: o remédio é calibrar de novo. **Ganha** quem baixa muito a pálpebra: a regra antiga já o lia como fechado.

Repouso com a pálpebra comum, antes → depois, 24 h por linha, por hora:

| Ruído | Parte | Permanência | Fala nas frases | Escolha nas frases | Fala no painel | Campainha |
| :--- | :--- | ---: | ---: | ---: | ---: | ---: |
| base | A | 700 e 1.000 | 0,0 → 0,0 | 0,0 → 0,0 | 0,0 → 0,0 | 0,0 → 0,0 |
| base | B | 700 | 17,8 → 17,5 | 20,8 → 20,4 | 41,4 → 40,0 | 3,0 → 2,8 |
| base | B | 1.000 | 11,8 → 11,7 | 14,1 → 13,6 | 26,8 → 25,6 | 2,5 → 2,5 |
| base | C | 700 | 0,8 → 0,8 | 1,8 → 1,8 | 3,9 → 3,4 | 0,0 → 0,0 |
| base | C | 1.000 | 0,3 → 0,3 | 0,9 → 0,8 | 1,8 → 1,5 | 0,0 → 0,0 |
| desvio que muda | A | 700 | 2,2 → 1,9 | 3,5 → 3,2 | 6,9 → 5,5 | 1,4 → 1,3 |
| desvio que muda | A | 1.000 | 1,6 → 1,3 | 2,9 → 2,6 | 5,8 → 4,5 | 1,3 → 1,2 |
| desvio que muda | B | 700 | 28,7 → 27,5 | 32,9 → 31,8 | 62,8 → 59,9 | 10,4 → 10,0 |
| desvio que muda | B | 1.000 | 22,0 → 21,3 | 25,1 → 24,1 | 48,4 → 46,1 | 9,5 → 9,3 |
| desvio que muda | C | 700 | 9,7 → 8,8 | 11,9 → 11,1 | 23,5 → 20,7 | 4,9 → 4,7 |
| desvio que muda | C | 1.000 | 7,9 → 7,4 | 10,1 → 9,5 | 19,6 → 17,3 | 4,6 → 4,4 |

Com 700 ms em vez de 1.000 (versão nova), fala no painel sobe de 25,6 para 40,0 por hora em B e de 1,5 para 3,4 em C; em A fica em zero sem
o desvio que muda.

## Repouso com o teclado aberto (só em `jvmTest`)
`KeyboardRestTest`: a sessão de verdade na tela do teclado, com os perfis da íris, sobre uma **cópia das posições** do teclado (este módulo
não depende de `:communication`: mudou a árvore lá, mude em `KeyTree`). Por hora, 24 h por linha, sementes 50.000 em diante, permanência
1.000 ms. É medida, não ajuste. Tabela: `--tests '*KeyboardRestTest*'` no comando abaixo.

| Ruído | Parte | Palavra aceita | Letra | Fala | Campainha | Seleção | Sai, já falado |
| :--- | :--- | ---: | ---: | ---: | ---: | ---: | ---: |
| base | A | 0,0 | 0,0 | 0,0 | 0,0 | 0,0 | 0,0 |
| base | B | 0,0 | 2,3 | 0,0 | 2,1 | 30,5 | 0,0 |
| base | C | 0,0 | 0,1 | 0,0 | 0,0 | 1,9 | 0,0 |
| tremor rápido | A / C | 0,0 | 0,0 | 0,0 | 0,0 | 0,0 | 0,0 |
| tremor rápido | B | 0,0 | 0,4 | 0,0 | 0,0 | 4,3 | 0,0 |
| lento | A | 0,0 | 0,0 | 0,0 | 0,0 | 0,0 | 0,0 |
| lento | B | 0,0 | 0,8 | 0,0 | 5,4 | 31,5 | 0,0 |
| lento | C | 0,0 | 0,2 | 0,0 | 0,8 | 6,0 | 0,0 |
| desvio que muda | A | 0,0 | 0,1 | 0,0 | 1,2 | 7,0 | 0,0 |
| desvio que muda | B | 0,0 | 2,2 | 0,0 | 8,6 | 59,2 | 0,1 |
| desvio que muda | C | 0,0 | 0,8 | 0,0 | 4,0 | 23,4 | 0,0 |
| horizontal σ 0,29 | A | 0,2 | 0,0 | 0,0 | 0,0 | 0,2 | 0,0 |
| horizontal σ 0,29 | B | 0,0 | 2,3 | 0,0 | 2,0 | 31,5 | 0,0 |
| horizontal σ 0,29 | C | 0,1 | 0,2 | 0,0 | 0,0 | 2,4 | 0,0 |

- **Não fala nem aceita palavra:** Falar pede ESQUERDA e a sugestão pede DIREITA, e o ruído medido é quase só vertical. Nas frases, B fala 12
  a 22 vezes por hora. **Suposição** de peso: horizontal estável (σ 0,08), como no A56;
  com σ 0,29 sai até 0,2 palavra por hora, e nenhuma fala.
- **Sai, já falado:** saídas para as frases por hora com o texto sempre já falado, quando BAIXO e depois CIMA (dois lados do ruído medido) voltam às
  frases, onde o repouso fala mais (acima). Com permanência de 700 ms: 0,3 em B com desvio que muda, 0,0 nas outras linhas.
- As letras soltas vêm de três CIMAS seguidos (N–Z, `r s t`, `s`) sem BAIXO no meio. A campainha é a das outras telas: o gesto é o mesmo.

## Trava de posição (só em `jvmTest`)
`PositionGuardSessionTest`: quadros → `PositionGuard` → estimador do app → `TalkSession`, com voz de duração parecida com a do aparelho. Trava na CI que
mover o suporte para os quatro lados, com o centro lido andando para qualquer lado, não fala nem toca a campainha (sem a trava, fala). Só com o vertical, idem, e quem atende volta sem mãos. Tabelas:
`REPOUSO_TABELA=1` e `--tests '*PositionGuardSessionTest*'` no comando abaixo. **Tudo simulado.**

Parado, 48 h por linha. Tremor da pose: 98% dos quadros a ±1° do próprio centro, de 27/12/2026, no suporte; deriva AR(1) de 60 s em volta do
lugar da calibração. σ 1,3° dá os ~4° num minuto que apareceram; as outras linhas são **suposição**, e a posição que se afasta sem voltar trava de propósito:

| Deriva σ | Olhar parado por um instante/h | Travas/h | Tempo sem olhar |
| ---: | ---: | ---: | ---: |
| 0,7° | 0,0 | 0,0 | 0,00% |
| **1,3°** | 0,5 | 0,3 | 0,05% |
| 2,0° | 10,6 | 4,1 | 0,84% |
| 3,0° | 44,1 | 20,5 | 4,19% |

Do fim do movimento até o olhar valer, com quem atende (900 por linha; suporte a 11° ou 12°; ruído da íris no meio como nos perfis A, B e C; reação de
0,56 s = mediana do A56, 0,86 s = os mais lentos):

| Ruído, reação | De primeira | Em 60 s | Mediana / p95 | Centro errado em mais de 0,5 |
| :--- | ---: | ---: | ---: | ---: |
| σ 0,08 ou A, 0,56 s | 99% | 100% | 7,4 / 9,5 s | 0,0% |
| σ 0,08 ou A, 0,86 s | 99% | 100% | 7,7 / 10,0 s | 0,0% |
| C, 0,56 / 0,86 s | 99% | 100% | 7,4 / 9,7 e 7,9 / 10,2 s | 0,1% |
| B, 0,56 / 0,86 s | 97 / 96% | 100% | 7,8 / 11,5 e 8,8 / 12,3 s | 1,8% |

Quem **não** atende (o olhar salta a cada 0,4 a 4 s para um ponto sorteado a até tantos lados), acertos falsos por hora travada, todos → com o centro errado:

| Olhar até | Só meio e CIMA | Com a volta ao meio (usada) |
| ---: | ---: | ---: |
| 1,0 | 42 → 32 | 4,7 → 3,3 |
| 1,3 | 40 → 33 | 2,8 → 2,1 |
| 2,0 | 16 → 14 | 0,9 → 0,9 |

- **A volta ao meio custa 1,2 s** e é o que barra quem olhava para baixo no "meio". O resto é o limite do método: um olhar ao acaso às vezes imita os três.
- Confirmar por 500 ms, CIMA até 1,6 lado ou 2,5 s de limite cortam 8 a 46% desses falsos. O que mais corta, o limite, derruba B de 97% para 90% de primeira: não mudou.

### Em dúvida: no lugar, mas o centro pode ser outro
A CI trava os três quadros abaixo com folga. **Simulado:** olhadas, TV e tamanho do desvio são suposição; só os perfis e um desvio mediano de 0,5 a 0,8 têm medida.

Saiu 2,5 s e voltou, centro certo: do lugar até o olhar valer (antes, 0,3 s, sem conferir), 300 por linha. Com 0,3 / 0,9 s em vez de 0,6 s no meio,
a mediana é 0,7 / 1,3 s:

| Perfil | Mediana | p95 | Máximo |
| :--- | ---: | ---: | ---: |
| A | 1,0 s | 1,3 s | 2,2 s |
| B | 1,0 s | 2,2 s | 4,2 s |
| C | 1,0 s | 1,9 s | 4,4 s |

Voltou com o centro torto (0,7 a 1,5 lado, os quatro lados), olhando o meio com olhadas de 0,3 a 1 s: por pessoa, até refazer o centro ou 10 min
(192 por linha), antes → atende a voz → não atende:

| Perfil | "Sim" e "Não" falsos | Campainhas | Refeito em (atende) |
| :--- | ---: | ---: | ---: |
| A | 7,58 → 0,01 → 0,60 | 2,81 → 0,00 → 0,21 | 7,5 s |
| B | 9,05 → 0,10 → 1,96 | 3,02 → 0,03 → 0,47 | 8,4 s |
| C | 7,74 → 0,01 → 0,79 | 2,93 → 0,00 → 0,23 | 7,5 s |

Não atende, com o centro certo (48 h por linha), por hora, antes → depois; "voltou" = o suporte saiu e voltou antes:

| Olha | Falas falsas | Campainhas falsas | Centro certo trocado | Falas da voz em 10 min |
| :--- | ---: | ---: | ---: | ---: |
| TV de lado / voltou | 0,3 → 0,1 / 1,1 | 0 → 0 / 0 | 0,00 / 0,08 | 15 → 11 |
| TV acima / voltou | 30,7 → 20,2 / 12,3 | 30,4 → 20,1 / 12,3 | 0,00 / 0,00 | 15 → 11 |
| ao acaso, até 1,3 / voltou | 80,2 → 76,0 / 74,6 | 5,1 → 6,1 / 7,0 | 0,21 / 0,35 | 26 → 27 |

### Só cima e baixo, vendo TV
`VerticalTvTest` (`REPOUSO_TABELA=1`). **Tudo simulado**, com as mesmas TVs da tabela acima: ninguém atende, o centro está certo e o app começa no Painel rápido;
48 h por linha, Sim em cima, permanência de 1.000 ms. Em "como o app faz" a sessão fecha o painel em 15 s e a pessoa segue nas frases; nas outras, fica no painel:

| Olha | Modo | Falas falsas/h | delas, no painel | Campainhas falsas/h | Tempo com o painel aberto | Acaba na Pausa |
| :--- | :--- | ---: | ---: | ---: | ---: | ---: |
| TV de lado | três lados | 0,1 | 0,1 | 0,0 | 100% | 0% |
| TV de lado | só cima e baixo, se o painel não fechasse | 46,0 | 46,0 | 0,0 | 100% | 0% |
| TV de lado | **só cima e baixo, como o app faz** | 4,8 | 0,7 | 0,0 | 1% | 33% |
| TV acima | três lados | 20,2 | 20,2 | 20,1 | 100% | 0% |
| TV acima | só cima e baixo, se o painel não fechasse | 57,9 | 57,9 | 57,4 | 100% | 0% |
| TV acima | **só cima e baixo, como o app faz** | 8,8 | 8,8 | **57,0** | 24% | 0% |

- **O prazo conta também enquanto o app confere o centro:** contando só com o olhar valendo, a TV acima dava 56,4 falas por hora, porque cada volta ao meio
  vira outro "Sim", que recomeça o prazo, e entre eles o olhar fica parado na conferência.
- **As campainhas não mudam com o prazo:** com a TV acima, CIMA sustentado chama de qualquer tela, e no modo quase o triplo de vezes dos três lados.
- Num terço das meias horas com a TV de lado a pessoa acaba na Pausa pelo item das frases, calada, com a campainha valendo.

- **A conta dos pedidos não recomeça a cada olhada curta:** recomeçando, as falas da voz eram 25, 25 e 34. O preço: "ao acaso" troca o centro certo 0,21 vez por
  hora em vez de 0,08, e o torto que não atende fala 0,60 / 1,96 / 0,79 (A / B / C) em vez de 0,53 / 1,77 / 0,66.
- **Uma só confirmação não basta em dúvida:** com ela, a TV de lado trocava o centro certo 1,2 vez por hora e as falas falsas iam de 0,3 a 7,1.
- Lugar provado (3 s no meio) volta com 0,3 s no meio em vez de 0,6. Com 0,1 s, a TV acima ia de 31 a 133 falas falsas por hora. Prova com 1,5 s
  levava as falas falsas do B torto que atende de 0,10 a 0,34.
- Perto do centro (`sameCenterSides`) 0,3 ou 0,5 dá o mesmo: a leitura silenciosa quase sempre chega antes. Ficou 0,3.

## Repouso ruidoso (só em `jvmTest`)
Os perfis A, B e C desta seção são os medidos nos **blendshapes**, mais duros em A e B: servem de carga para a correção do descanso.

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
piscada longa de 1,3 s; `RestFalseSelectionTest`: repouso ruidoso, acima; `ClosedEyesTest`: olhos fechados; `PositionGuardSessionTest`: trava de posição).
