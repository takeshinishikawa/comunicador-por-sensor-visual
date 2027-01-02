# `:interaction`

**Tipo:** KMP, só `commonMain` (alvos `jvm()` e Android — este só com SDK, ver AGENTS.md da raiz §5) · **Pacote:** `io.github.takeshinishikawa.comunicador.interaction`

## Responsabilidade
Máquina do app inteiro, pura: olhar (`GazeSample`), toque (`UiAction`) e tempo entram; `AppUiState` e `AppEffect` saem. Permanência,
divisão sucessiva por direção, comando global da campainha, pausa e prioridade entre toque e olhar.

## API pública
- `TalkSession(tree, settings, keyboard)`: entradas `onGaze(GazeSample)`, `onAction(UiAction, nowNanos)`, `onTick(nowNanos)`, `onGazeAvailability`,
  `onBell`, `onSpeech(SpeechUpdate)`, `onCalibration`, `onSettings`, `onPhrases`, `onPhraseStorage`, `onWordsChanged` (dicionário ou aprendizado mudou), `onUnspoken` (o texto do teclado guardado de outra abertura; sai em `unspoken`); cada uma devolve `List<AppEffect>` e atualiza `state`.
  Uma thread por vez. Contrato (bases de tempo, piscada, fala, centro que não vem) no KDoc.
- `SpeechUpdate`: `Started`/`Finished`/`Failed`, sempre com o texto de `AppEffect.Speak`. Notícia com outro texto é ignorada.
- `DirectionNavigator`: divisão sucessiva em 2, 3 e 4 direções; imutável. As ocultas entram na divisão e só depois saem; `paths()` diz como se chega a cada item.
- `Region.title` só vem preenchido em região de 1 item; `breadcrumb` só traz itens abertos, e fica vazio também num pedaço de
  lista dividida: para saber se há volta, olhe `ITEM_BACK` nas regiões.
- Ids fixos para `UiAction.SelectItem`: `TalkSession.ITEM_*` e `DirectionNavigator.ITEM_BACK`.

## Quem faz o quê (interno)
| Arquivo | Regra |
| :--- | :--- |
| `KeyboardDesk` | rascunho do teclado (sobrevive a toda troca de tela; quem o guarda em disco é `:app`) e o que a fala dele ensina: só a que terminou, uma vez por texto. Fala que falhou ou foi parada também fecha o texto |
| `PhraseEditor` | editor de frases, só por toque: o que pode ser mudado, e quem muda de lugar para a pessoa. O texto digitado fica na tela |
| `SelectionArbiter` | toque > campainha > olhar; tempo dos quadros, piscada, câmera parada |
| `DwellMachine` | armar no centro (300 ms), permanência com decaimento, 250 ms fora zeram |
| `GazeStrength` | olhar forte: média ≥ 0,75 do extremo calibrado (`confidence` do estimador de `:gaze`) |
| `GlobalCommandLayer` | cima sustentado, também nos Ajustes, na lista do editor de frases (com o formulário aberto, só a campainha) e entre repetições da campainha: Painel rápido em permanência + 1 s, campainha `bellHoldMillis` depois; na pausa, permanência + 0,7 s + `bellHoldMillis`. O olhar que já falou algo no caminho ("Sim", uma frase) precisa de mais 1,0 s |
| `YesNoMapper` | direções do Painel rápido |
| `VerticalAccess` | **tudo** o que o modo só vertical (`TWO_VERTICAL`) muda aqui: painel só com Sim e Não, que fecha em 15 s sem resposta; item "Pausa" no fim da raiz das frases (`DirectionNavigator(last = …)`, fora da árvore gravada); retomar com BAIXO duas vezes. Mudou uma dessas regras, mude só nele |

## Quem liga precisa
- Chamar `onTick` a cada 100–250 ms, também sem câmera, com o mesmo relógio de `onAction`.
- Dizer `GazeAvailability.Available` antes de o olhar valer; em "só toque", continuar mandando quadros mantém a campainha pelo olhar.
- `Cue(LOOK_AT_CENTER)` é suspeita, não fala: 4 s sem armar. `:app` o entrega à trava de `:gaze`, que para o olhar, confere o centro e pede. Nunca sai com a
  campainha a caminho, porque a pararia. Mudou a disponibilidade, o intervalo recomeça aqui: quem espaça os pedidos dali em diante é a trava.
- Devolver em `onSpeech` só a fala de `AppEffect.Speak`, nunca a voz de `Cue`.

## Modo só vertical
- **Prazo do painel:** conta só quadro com o olhar valendo e lido; para na fala e recomeça a cada resposta. Não corta CIMA a caminho da campainha, e espera a
  resposta que já enche, com limite. **Lacuna:** quem olha para cima sem atender "responde" antes do prazo, e o painel não fecha (tabela em `tools/replay/AGENTS.md`).
- **Retomar:** a segunda olhada precisa começar em 5 s; `progress` fica em 0,5 à espera dela. Toque, olhar perdido e troca de tela esquecem a primeira.
- **Pausa tem uma entrada e uma saída** em `TalkSession`: `pause()` e `resume()`. Outro gesto que pause ou retome liga ali.
- Os dois valores (15 s e 5 s) são de partida: falta medir no aparelho.

## A medir no aparelho
- **`MIN_STRENGTH` = 0,75:** quem só sustenta 0,74 do extremo calibrado nunca escolhe pelo olhar; o progresso para em 0,99, sem
  aviso. O valor saiu de repouso simulado; falta ver no aparelho a força de quem olha de propósito, principalmente com fadiga. Mudou aqui, mude `RestCenteringParams.requiredStrength` em `:gaze`.

## Regras
- Depende só de `:core`. Sem Compose, sem Android, sem corrotina própria: quem chama dá o tempo (`Clock` ou carimbo).
- Seleção falsa é o pior defeito aqui: toda regra nova passa por `RestFalseSelectionTest` e pela tabela de `:tools:replay`.
- O que está escrito no teclado nunca vai a log nem a mensagem de exceção. O teclado (`core.port.Keyboard`) é imutável: desfazer a escolha
  que CIMA fez a caminho da campainha é devolver o valor de antes. As regiões na tela são sempre as do teclado atual: quem garante é
  `TalkSession.input`, num ponto só; quem muda o teclado não precisa avisar.
- Toque vale na hora e a campainha responde em todos os estados, inclusive na Pausa.

## Como testar
`./gradlew :interaction:jvmTest` (sem SDK); `:interaction:allTests` roda também no alvo Android. Fakes em `:core:testing`.
