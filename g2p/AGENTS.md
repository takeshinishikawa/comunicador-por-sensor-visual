# `:g2p`

**Tipo:** KMP, só `commonMain` (alvos `jvm()` e Android — este só com SDK, ver AGENTS.md da raiz §5) · **Pacote:** `io.github.takeshinishikawa.comunicador.g2p`

## Responsabilidade
G2P PT-BR próprio para a voz Piper pt_BR (ADR-004): texto → fonemas no estilo IPA do inventário do modelo → IDs.
Sem espeak-ng e **sem dependências externas** (só `:core`).

## API pública
- `TextNormalizer.normalize(texto)` → `List<Token>` (`Word(texto, spell)`, `Punct(, . ? ! ; :)`): minúsculas, números
  0–999 por extenso (maiores: algarismo a algarismo), abreviações (sr., dra., etc.), siglas de 2–4 maiúsculas.
- `RuleTranscriber.transcribe(palavra)` — regras (tonicidade, nasais, dígrafos, s/z, r forte/fraco, l→[w], t/d→[tʃ dʒ]).
- `Lexicon` — TSV `palavra<TAB>fonemas`; `Lexicon.DEFAULT` = `g2p/data/lexicon_pt_br.tsv`.
- `G2p(lexicon, sayAs)` — `phonemize(texto)`: ordem `sayAs` ("como se fala") → léxico → sigla soletrada → regras.
- `PiperVoiceConfig.fromOnnxJson(json)`: `sampleRate`, escalas de inferência (`noise_scale`, `length_scale`, `noise_w`;
  padrões do Piper se faltarem), `numSpeakers` e o `phonemeIdMap` — usado por `:voice` para montar a entrada do modelo.
- `PiperPhonemeIdMap.fromOnnxJson(json)` + `PhonemeIdEncoder(map, log).encode(fonemas)` → `^ _ f1 _ … fn _ $`
  (`LongArray`), casando **a chave mais longa primeiro** (clusters de 2 símbolos do Piper 1.5 antes do code point
  sozinho); símbolo fora do mapa = `EventCode.G2P_UNKNOWN_PHONEME` no `SafeLog`, nunca exceção.
- `PiperDiphthongs.toVoiceClusters(fonemas, map)`: ditongos orais em coda do G2P (`aj aw ɔj ej ow`) → clusters da voz
  (`aɪ aʊ ɔɪ eɪ oʊ`), só os que o mapa tiver; semivogal antes de vogal, ditongo nasal e ditongo sem cluster ficam.
  Usado por `:voice` (`PiperFrontend`) antes do encoder.

## Convenções de transcrição (sotaque-alvo: PT-BR geral/Sudeste)
`ˈ` antes da vogal tônica; nasal = vogal + U+0303 (decomposta, como o Piper); finais átonas `ɐ ɪ ʊ`; `-em` → `ẽj̃`,
`-am` átono → `ɐ̃ʊ̃`; semivogais `j w`; `ou` → `ow`; `r` forte `x`, `r` fraco/coda `ɾ`; `s` em coda `s`/`z` (sonoriza antes de
consoante sonora); `ɡ` = U+0261. `e`/`o` tônicos abertos sem acento gráfico só pelo léxico (principal fonte de erro).

## Dados
- `data/*.tsv` e `testdata/*` viram constantes Kotlin geradas no build (`embedG2pData`/`embedG2pTestData`); commonMain
  não lê arquivos. Escritos à mão; **proibido** gerar com espeak-ng (GPL) ou copiar dele.
- `testdata/regression_pt_br.tsv` (~1.200 palavras) + `regression_threshold.txt` (limiar de divergência, %, comparado com a
  porcentagem exata). O relatório (`-Pg2p.report`) traz também a divergência só das regras (palavras fora do léxico).
- Chaves do léxico e do "como se fala" são recompostas para NFC; o `PhonemeIdEncoder` aceita fonemas em NFC ou NFD.
- O mapa de IDs real vem do `.onnx.json` da voz (`:voice` lê o arquivo). `SyntheticPiperPhonemeIdMap` (teste) é um mapa
  **sintético**; conferido no L07 com o `.onnx.json` oficial (commit `97f21836`): as 154 entradas são iguais. O real
  tem mais 12 (166): `g ʦ X ̝ ̊ ɝ ʷ` e os *clusters* de vogais do Piper 1.5 `aɪ aʊ ɔɪ eɪ oʊ` (IDs 161–165, chaves de
  2 símbolos). O G2P continua escrevendo ditongos com `j`/`w` (notação da regressão, que por isso **não muda**); o
  formato da voz é aplicado depois, por `PiperDiphthongs`, e o encoder casa o cluster como um ID, como no treino.
  Quais ditongos o treino realmente viu como cluster depende da saída do espeak-ng usada no treino (não conferível
  aqui sem ele): o teste cego com ouvintes (TK-060) decide; sem clusters no mapa, nada muda.

## Regras
- Depende só de `:core` — `G2pDependencyGuardTest` (jvmTest) falha se ganhar outra dependência.
- A regressão mede regressão, não verdade: o aceite da pronúncia é o teste com ouvintes (TK-060).

## Como testar
`./gradlew :g2p:allTests` (relatório da regressão: `-Pg2p.report`).
