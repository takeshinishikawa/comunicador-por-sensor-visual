# `:lab:f0`: motivos, medidas e modelos

**Quando abrir:** antes de mudar um roteiro, um tempo, o modo leve, o benchmark, os modelos de voz ou o tamanho do APK. Como
fazer cada teste: [`lab_roteiro.md`](lab_roteiro.md). Guia do código: [`lab/f0/AGENTS.md`](../../lab/f0/AGENTS.md).

## Teste guiado
- **Ordem alternada** entre execuções: para o cansaço e o aprendizado não pesarem sempre na mesma orientação.
- **Alvos além da borda:** os lados não são pontos na tela; a voz pede o olhar para fora do celular, como no modo por direção
  do produto (o guia do Look to Speak diz "look all the way to the left, right and up" e que "it's not enough to just look at
  the edges of the screen"). Pontos na tela, à mesma distância do centro, ficavam a ≈ 25 mm ≈ 3,2° a 45 cm no A56: perto do
  ruído, a medida não servia. Por isso o resumo mostra "alvo: além da borda", sem distância nem ângulo: a amplitude real está na
  calibração e a distância na mediana de `headZ`.
- **Centro nas duas variantes** (regra neutra): nem BLEND nem SÓ ÍRIS decide sozinha o início do alvo. O piso de 3 MAD existe
  porque, com lado calibrado estreito, o ruído do neutro sozinho passava de 0,35 e o centro quase nunca ficava estável.
- **Refazer lado segue a variante principal:** lado fraco só na íris é limite do sinal, não do olhar.
- **3 descartes seguidos encerram a parte:** antes, 20 descartes = 40 avisos e vários minutos sem resumo.
- **Qual voz fala é indiferente para a medida.**
- **Tempos (antes → depois do ajuste de velocidade do L04).** Esperas num teste perfeito (JVM, fala instantânea): 119,9 →
  79,6 s; falas 105 → 67 (sem os 38 "volte ao centro" do teste); caracteres falados 4.731 → 1.566. Estimativa de fala (15
  caracteres/s a 1,0×): ~331 s → ~90 s a 1,3×. Total estimado ~7,5 → ~3 min (mais giro e reação reais). Por alvo: fala ~5,0 →
  ~0,6 s; descanso 1,0 → 0,5 s; espera do centro 3 → 2,5 s.
- **Iguais de propósito (validade):** tempo do alvo 3 s, acerto/erro estável 300 ms, centro estável 300 ms, permanência de
  150 ms do estimador, calibração 2 s / 1,5 s com 0,5 s descartados.
- **Teste de acerto (removido):** a tela não guiada saiu porque confundia com o Teste guiado, que já mede o acerto das duas
  variantes em retrato e paisagem com voz. `DirectionAccuracyTrial` de `:gaze` continua (o guiado usa).

## Teste do olhar (TK-228)
- Tocar em qualquer lugar pausa porque um botão cobriria um alvo. Quando a voz pede para mexer no celular o toque não pausa: segurar encosta na tela.
- **Duração simulada**, com fala a 19 caracteres/s (≈ 1,3×): ~2 min 50 s levando o celular a 8 cm/s; ~2 min 55 s a 3 cm/s; 164 s com mão perfeita
  (trava em 180). Preparação 10; 9 pontos 14; 24 alvos 33; levar 13 a 26; 12 alvos 16; setas 66 + 9 de fala (antes 37 + 8). Não conta o
  que a voz de verdade demora para começar cada fala, e nas setas são 27.
- **Pior caso** sem nenhum aviso de fim de fala: ~6 min 45 s, dentro dos 10 da gravação.
- **O celular anda depois dos 24 alvos**, não antes: sozinha, a pessoa não o devolve ao mesmo lugar, e devolvê-lo já serve de "mexer".
- **Voz em cada seta** (TK-235; antes só a seta na tela): quem olhava a tela para ler a seta era medido a caminho dela. Mede de 1,0 a 1,8 s
  depois do **fim** da fala, para o olho chegar com folga; cada alvo dura ~2,4 s em vez de 1,3. Fala sem aviso de fim conta como acabada em 5 s: são 27.
- **Posição** (TK-235): o suporte pode ceder entre a calibração e a medida. Limites em `PositionLimits`, os mesmos do app; só
  os 24 alvos dizem se a execução vale, porque depois deles o celular muda de lugar de propósito.
- **A parte do celular na mão saiu** (TK-235), pelo critério escrito antes: recentrar com um olhar ganhou da mudança 1. Está no commit `9f79fca`.
- **Molde e bipe** (TK-232): o tempo espera o encaixe em vez de correr, porque o dono achou rápido demais. Bipe do guia: 900 ms a 5
  folgas do lugar, 200 ms nele; toca na hora ou se perde, para não atrasar o bipe do alvo.
- **O toque vale pela etapa em que o dedo encostou:** um dedo esquecido na tela desde que se levou o celular pausaria os 12 alvos ao soltar. Só pausa
  ao soltar: ao encostar, o gesto de Voltar pausaria e sairia de uma vez.

Números sintéticos: [`gaze_notas.md`](gaze_notas.md).

## Modo leve (TK-039)
O dono só tem aparelhos médios/topo. O modo leve **aproxima** um aparelho de entrada, **não o substitui**: CPU, RAM, térmica,
ISP e câmera de um aparelho de entrada real continuam diferentes.
- `CameraFeatureSource.LITE_CONFIG`: análise pedida em 320×240 (a câmera entrega a menor resolução suportada ≥ isso, ou a mais
  próxima), teto de 15 fps (quadros acima do teto descartados pelo porteiro antes da inferência), delegado CPU, blendshapes
  ligados (a direção depende deles).
- `cpuThreads = 1` fica registrado, mas **não é aplicado**: o MediaPipe Tasks (Android) não expõe o número de threads. A câmera
  continua entregando no fps dela (o descarte é depois da conversão RGBA do CameraX).
- **Íris pequena:** em 320×240 a íris costuma medir **menos de 6 px** de diâmetro (`irisDiameterPx`) na distância de uso, e o
  extrator marca `IRIS_UNRELIABLE` (limite `minIrisDiameterPx = 6`). É esperado: a direção fica mais instável e o painel mostra
  `flags` com esse bit. Aparelho de entrada real a 320×240 terá o mesmo limite.

## Benchmark (TK-039)
| id | delegado | resolução | blendshapes |
| :--- | :--- | :--- | :--- |
| `cpu-640-blend` (padrão) | CPU | 640×480 | sim |
| `gpu-640-blend` | GPU (cai para CPU se não criar; marcado) | 640×480 | sim |
| `cpu-640-sem` | CPU | 640×480 | não |
| `cpu-480-blend` | CPU | 480×360 | sim |
| `cpu-480-sem` | CPU | 480×360 | não |

- Todas a 30 fps alvo. **CPU 2 × 4 threads não entra** (o MediaPipe Tasks não expõe threads). O degrau "CPU 2 threads" da escada
  (arquitetura §5) precisa de outra via (LiteRT direto) se a F0 mostrar que importa.
- O 1º resultado mede o custo de trocar de degrau. A pausa de 10 s esfria; a ordem aleatória é contra o viés térmico.
- PSS por `Debug.MemoryInfo` a cada 5 s. A pré-visualização continua ligada; o painel não recompõe (menos ruído).

## Sessão longa (TK-041)
- Colunas por minuto: janela real, 1º plano sim/não, resultados, fps sustentado, rosto %, inferência p50/p95, p95 de câmera e
  conversão, entrega p95 (quadro chegou ao app → coletado pela tela: etapas + fila), temperatura e nível da bateria e se
  carrega (`ACTION_BATTERY_CHANGED` fixo, sem receptor), status térmico atual e máximo do minuto (`addThermalStatusListener`,
  API 29+), headroom (`getThermalHeadroom(10)`, API 30+, 1×/min), PSS, configuração, resolução recebida, orientação, evento e a
  ficha do aparelho.
- Em 2º plano a câmera para e as linhas seguem com `primeiro_plano = 0` (fps 0): o registro mostra a interrupção. Se o Android
  congelar o processo, as linhas param; ao voltar, a próxima linha cobre o buraco (ver `hora` e `janela_s`), sem rajada de
  minutos vazios.
- Escrita em lote a cada 5 min porque o registro não pode aquecer o aparelho. Arquivo `files/sessoes_longas/sessao_<data>.csv`
  (interno; guarda as 10 últimas).
- Marcador aberto na próxima abertura = a sessão terminou sem encerrar; o motivo vem de `getHistoricalProcessExitReasons` (API
  30+: falha, ANR, memória baixa, forçar parada…). Tela destruída ou recriada com a sessão aberta grava na hora e marca o evento.

## Latência (TK-045)
Orçamento da arquitetura §4 (E1, p95 ≤ 150 ms): câmera (sensor → app) 40; conversão 8, junto com a fila; inferência 50; extração
+ estimador das duas variantes 5; render (mudança detectada → `drawBehind` do quadro com o marcador novo) 35. "App → tela" =
conversão + inferência + extração + fila; fila ≈ diferença das medianas. A soma das p95 é pessimista. O tempo até a tela acender
(≈ 1 quadro de exibição) não entra. O quadrado tem 150 dp, borda cinza, fica junto ao topo (perto da câmera frontal) e segue a
variante principal; só muda entre direções conhecidas (sem rosto não troca).

## Vozes
- **Modelos:** Piper pt_BR medium **faber, cadu e jeff** (TK-048, L07b), de um commit fixo do `rhasspy/piper-voices`
  (`97f21836`, URL imutável + SHA-256). Os `.onnx.json` das três são iguais fora o nome (`phoneme_type` espeak, mesmo
  `phoneme_id_map` de 166 IDs, `num_symbols` 256, 22.050 Hz, 1 locutor, `piper_version` 1.5.0): o "requires Piper 1.5" dos
  MODEL_CARDs é o mesmo da faber, que já roda no nosso runner + G2P próprio.
- **int8:** quantização dinâmica do ONNX Runtime, pesos uint8, com onnxruntime 1.28.0 (a mesma do AAR), onnx 1.24.0, numpy 2.5.5
  e dependências, todas com hash em `scripts/voice/requirements-quant.txt` (`pip --require-hashes --only-binary=:all:`). Na CPU
  x86 da CI a int8 foi 6–9× **mais lenta** que a fp32; no ARM pode ser diferente: decide o RTF no aparelho.
- **No APK:** `pt_BR-faber-medium.onnx` (fp32), `pt_BR-{faber,cadu,jeff}-medium.int8.onnx`, os três `.onnx.json` e
  `MODEL_CARD`s; o fp32 de cadu/jeff só alimenta a quantização. Nada do Python vai para o APK.
- **Créditos na tela:** atribuição das três vozes (faber: Hi-Fi TTS, CC BY 4.0, com links da licença e do SLR109 abertos por
  `Intent`; cadu/jeff: base rdh CC0; datasets CC0; aviso de que as int8 são modificadas), ONNX Runtime (copyright Microsoft e
  texto integral da licença MIT), MediaPipe e os três MODEL_CARDs empacotados.
- **WAVs do teste cego (TK-059):** mesmo RMS dos trechos com fala em todos os motores (alvo -20 dBFS, ou menos se alguma amostra
  saturaria), para o volume não enviesar o teste; WAV do sistema fora de PCM 16-bit mono sai como veio, marcado `nao_igualado`. Só
  texto fixo sintetizado: nada digitado, nada da câmera. A versão completa do TK-059 (1.000 palavras + 50 frases) depende da
  lista de frases.

## Tamanho do APK (medido no L07b)
APK arm64 de debug: **181,96 MB** (181.955.861 bytes; artefato zipado da CI ≈ 136 MB; antes ≈ 126 MB e ≈ 97 MB zipado) = faber
fp32 (63,2 MB, sem compressão) + três int8 (3 × 18,65 MB) + ONNX Runtime completo (~29 MB de `.so`) + Face Landmarker (3,7 MB).

**Proposta:** é um APK de laboratório; o fp32 da faber fica só como referência do teste fp32 × int8. Depois do teste no aparelho
(RTF) e com ouvintes (TK-060), fica **uma** forma por voz: se a int8 passar, sai a fp32 (≈ −63 MB); se não passar, saem as int8 e
fica só a voz fp32 escolhida. Fica para tarefa própria o **build reduzido do ONNX Runtime** (só os operadores do Piper/VITS,
formato ORT; corta boa parte da `.so`).
