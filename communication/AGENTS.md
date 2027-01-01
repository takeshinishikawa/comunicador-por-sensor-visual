# `:communication`

**Tipo:** KMP, só `commonMain` (alvos `jvm()` e Android, este só com SDK, ver AGENTS.md da raiz §5) · **Pacote:** `io.github.takeshinishikawa.comunicador.communication`

## Responsabilidade
O teclado pelo olhar e a sugestão de palavras em português do Brasil (TK-164, 167, 168, 169). Lógica pura: não desenha, não fala, não grava.

## API pública
- `GroupedKeyboard(predictor)`: implementa `core.port.Keyboard`. Posições, árvore das letras e por que a sugestão fica na DIREITA: KDoc
  da classe e de `Letters`. Ids: `tecla:<letra>`, `@palavra:<palavra>` e os comandos do companion.
- `unspoken`/`resumed`: o texto ainda não falado, como `palavra palavra meia`, para o app guardar e refazer.
- `WordPredictor`: um por processo, uma thread por vez. Quem liga (`:app`):
  1. `load(Dispatchers.Default)` ao abrir; até lá o teclado digita e oferece a palavra digitada;
  2. `restore(...)` do que `repositório.load()` devolver (`null` = não deu para ler: não grave, tente de novo na próxima fala); soma ao que já foi aprendido, em qualquer ordem com o passo 1;
  3. a cada `AppEffect.LearnPhrase`, `repositório.save(learn(texto))`; em `AppEffect.ForgetWords`, `forget()` e `clear()`;
  4. depois de cada um, a sessão troca o teclado por `keyboard.refreshed()`: os que já existem não mudam sozinhos.

## Regras
- **O que a pessoa escreve nunca vai a log, mensagem de exceção ou `println`.** Do que ela falou ficam contagens, nunca a frase.
- Medida que decide mudanças: `EffortTest`, seleções por palavra em `testdata/frases_teste.txt`, com o código de verdade
  (26/12/2026: 7,96 com sugestão e 15,19 sem, contando Falar; 3,09 por letra), e `everydayWordsShowUpWithTwoLetters`, palavras de
  cuidado entre as 4 sugestões com 2 letras (39 de 56 na frase, 37 como 1ª palavra). Piorou? Ache a causa; não suba o teto.
- Com o texto já falado, "Falar e mais" troca Outras palavras por Voltar às frases (2 seleções). Custo na 1ª palavra do texto seguinte, medido no
  mesmo teste: 8,20 com o teclado vazio, 8,26 depois da fala (teto: +0,3).
- As frases de teste **não** entram no dicionário nem no complemento: o gerador recusa.
- Palavra sensível (`s` no TSV) só é sugerida depois do 1º uso falado; digitar sempre pode.
- Pesos do aprendizado: KDoc de `Model`.

## Dados
`data/*.tsv` são **gerados** por `scripts/dictionary/build_dictionary.py` (corpus CC0 do Common Voice, conferido por SHA-256, mais as listas de
`scripts/dictionary/*.txt`). Não edite à mão: mude a lista, rode o script e, com `--check`, confira que o versionado é o que ele gera. Viram
constantes Kotlin no build (`embedKeyboardData`), porque `commonMain` não lê arquivos.
- `palavras_pt_br.tsv`: palavra, contagem e `s` se sensível. `pares_pt_br.tsv`: palavra anterior (`^` = começo), total e `próxima:contagem`.

## Como testar
`./gradlew :communication:jvmTest` (sem SDK; com `-i` imprime as medidas); `:communication:allTests` roda também no alvo Android.
