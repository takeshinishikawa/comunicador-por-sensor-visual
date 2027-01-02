# `:voice`

**Tipo:** KMP (`commonMain` + `androidMain` + `jvm` para testes do comum) · **Pacote:** `io.github.takeshinishikawa.comunicador.voice`

## Responsabilidade
Fala: motor embutido (Piper via ONNX Runtime, motor A do spike), TTS do sistema e saída de áudio; orquestração no comum.

## API pública
**commonMain**
- `SpeechEngine` (motor da cadeia: `speak(texto, onFirstAudio)` avisa quando a 1ª amostra ficou audível) e
  `EngineKind` (`EMBEDDED`, `SYSTEM_TTS`, `TEXT_AND_BEEP`; `code` estável para o `SafeLog`).
- `SpeechOrchestrator(engines, clock, log, watchdogMillis = 1500)` implementa `SpeechSynthesizer` de `:core`: cadeia
  **"nunca mudo"** — tenta os motores em ordem; falha ou silêncio além do watchdog (1,5 s, ADR-004) passa ao próximo;
  o último não tem watchdog. Exceção de um motor = `FAILED` e passa ao próximo (só `CancellationException` da
  própria cadeia propaga); depois de audível, tempo-limite de 10 s + 200 ms por caractere (motor travado = `FAILED`).
  `speakDetailed` devolve `ChainOutcome` (resultado, motor que falou, tentativas). Tempos
  medidos desde a chamada (incluem motores que falharam). Eventos: `SPEECH_STARTED`, `SPEECH_COMPLETED`,
  `SPEECH_ENGINE_FALLBACK`, `SPEECH_FAILED` (só códigos e números).
- `SystemVoicePolicy.choose(vozes)` (L07b) → `SystemVoiceChoice` (`Offline(voz)`, `OnlyNetworkOrNotInstalled`,
  `NoPortuguese`) sobre `SystemVoiceInfo` (nome, idioma/país como o motor informa — `pt`/`por`, `BR`/`BRA` —, precisa de
  rede, não instalada, qualidade, latência, "apelido", recurso de rede). Só aceita **pt-BR** (ou `pt` sem país)
  **instalada, sem rede e não "apelido"** (Google `pt-BR-language`/`legacySetLanguageVoice`: o motor decide a voz real);
  pt-PT fica fora. Desempate: pt-BR antes de `pt`, sem recurso de rede (`networkTimeoutMs`) antes de com, maior
  qualidade, menor latência, nome. `isUsable` é reconferido antes de cada fala.
- `speechChainOrder(systemOffline, embeddedAvailable)` → ordem da cadeia: **voz do sistema offline → embutida → texto +
  bipe**; sem voz do sistema offline ela **sai** (embutida → texto + bipe). `orderEngines(ordem, motores)` monta a lista.
- `EmbeddedVoice` / `EmbeddedVoices` (L07b): `FABER_FP32` (padrão, como publicada), `FABER_INT8`, `CADU_INT8`,
  `JEFF_INT8`; `ALL`, `DEFAULT`, `byId`. Nomes dos assets = contrato com o build do app (`pt_BR-<voz>-medium.onnx`,
  `.int8.onnx`, `.onnx.json`, `.MODEL_CARD.txt`).
- `Pcm`: float → PCM 16-bit normalizado pelo pico (como o Piper), WAV (RIFF PCM 16-bit mono) e leitura de WAV PCM
  16-bit mono (`parseWav`), duração e RTF; `activeRms` (só quadros de 20 ms com fala) e `equalizeRms` (mesmo volume
  entre amostras sem saturar, para o teste cego).
- `PiperFrontend(config, g2p)`: texto → G2P → fonemas → frases (`.`, `!`, `?`) → `PiperTensors` (`input` int64
  `[1, n]` = `^ _ f1 _ … _ $`, `input_lengths` `[1]`, `scales` `[noise_scale, length_scale, noise_w]` do `.onnx.json`)
  com o `phoneme_id_map` **real** da voz. `sentences(text, rate)`/`encode(fonemas, rate)`: `rate` (0,5–2,5; padrão 1)
  divide o `length_scale` (fala mais rápida sem mudar o timbre). `SynthesisStats`: 1ª amostra, síntese da 1ª frase, síntese total, áudio, RTF.

**androidMain**
- `SystemTtsEngine(context, enginePackage = null)`: `TextToSpeech` do motor padrão ou do pedido, **só voz pt-BR offline**: ao iniciar lista as vozes,
  escolhe por `SystemVoicePolicy` e força `setVoice` (conferida e reaplicada antes de cada fala). Sem voz offline
  (só de rede, não baixada ou nenhuma), `speak`/`synthesizeToFile` falham sem falar. `awaitReady()` = há voz offline
  aplicada; `awaitStatus()` → `SystemVoiceStatus` (pacote do motor, motores instalados, escolha, aplicada, se ele respondeu, qual é o padrão). `canSpeakNow()` = o que `speak` confere antes de falar.
  1ª amostra = `onStart` do utterance (aproximação). `synthesizeToFile` para o teste de ouvintes. `close()` no fim.
  `speechRate` (0,5–2,5; padrão 1): `setSpeechRate` antes de cada `speak` (a guia do teste guiado usa ~1,3);
  `speechPitch` (0,5–2; padrão 1), idem com `setPitch`. `synthesizeToFile` fala sempre em 1, nos dois.
- `OnnxPiperEngine.load(context, threads, log, voice = EmbeddedVoices.DEFAULT)` (**motor A**, TK-049): voz Piper medium
  pt_BR (`voice`; `engine.voice` diz qual) no ONNX Runtime 1.28.0 (CPU,
  `threads` intra-op, sem espera ativa). Lê o `.onnx.json` dos assets e cria a sessão **uma vez** direto do APK: o
  `.onnx` é asset sem compressão, mapeado só leitura (`openFd` + `FileChannel.map`) e entregue ao ORT como `ByteBuffer`
  (sem cópia de 19–63 MB no armazenamento do app; apaga a cópia de versões anteriores em `noBackupFilesDir/voice/`).
  Carga cancelada no meio fecha a sessão criada. Thread de síntese própria + escritor de áudio à parte
  (produtor/consumidor): sintetiza a 1ª frase, começa a tocar e sintetiza as próximas **enquanto** a anterior toca
  (0,2 s entre frases). `speechRate` (0,5–2,5; padrão 1) vale para `speak` (`length_scale ÷ speechRate`);
  `synthesize` (WAV do teste cego) fica sempre em 1. `speak` nunca lança (exceção de ORT, sessão fechada, `AudioTrack` ou G2P viram `Failed`, ou
  `Stopped` se houve parada). `lastStats`, `warmUp()`, `synthesize(texto)` (PCM sem tocar, para WAV), `stop()` (vale
  também durante a conversão em fonemas; para o áudio e interrompe a inferência por `RunOptions.setTerminate`),
  `close()`.
- `TextBeepEngine(show)`: texto em destaque (a UI exibe) + bipe; nunca falha.
- Interno: `PcmPlayer` (`AudioTrack` em modo stream, um por fala, buffer de ~200 ms escrito por uma thread só; 1ª
  amostra = cabeça de reprodução > 0, consultada a cada 2 ms; a latência de saída do aparelho vem depois e não entra
  na medida). Buffer curto de propósito: no modo stream a reprodução só começa com o buffer cheio, e um buffer de
  2–5 s atrasaria a 1ª sílaba (o limiar de início só é ajustável da API 31 em diante).

## Regras
- Depende de `:core` e `:g2p`. Único módulo com ONNX Runtime.
- **Nunca ficar mudo:** voz do sistema pt-BR offline (se houver) → motor embutido → texto + bipe (L07b; decisão do
  dono depois do teste no A56: a voz do Google soa melhor; a embutida fica de reserva e fala a guia em aparelho sem voz
  boa).
- **Nunca voz de rede:** o motor do sistema mandaria a frase do usuário para um servidor. Sem voz pt-BR offline, a voz
  do sistema fica fora da cadeia (mesmo que o aparelho tenha pt-BR por internet).
- Texto da fala nunca vai para log, disco ou rede (o teste de ouvintes exporta só frases-padrão).
- Sem permissão: o manifesto de `:voice` só declara `<queries>` para `TTS_SERVICE` (visibilidade de pacotes).
- Proibido: espeak-ng, `piper1-gpl`, piper-phonemize com espeak. Por isso o **motor B (sherpa-onnx, TK-050) ficou
  fora**: ele fonemiza vozes Piper com espeak-ng (GPL).
- ONNX Runtime fixado em 1.28.0: da 1.30.0 em diante o AAR traz telemetria e declara `INTERNET`; o manifesto de
  `:voice` remove permissões de rede e o provedor `ai.onnxruntime.TelemetryInitializer` por garantia.
- Modelos (L07b): faber fp32 como publicada (referência) e faber/cadu/jeff **int8** geradas no build do app (quantização
  dinâmica do ONNX Runtime, pesos uint8, ≈ 18,7 MB cada; ver `lab/f0/AGENTS.md`). As três têm `.onnx.json` idêntico
  (mesmo `phoneme_id_map` de 166 IDs): o mesmo G2P e o mesmo runner servem. A int8 roda no ORT 1.28.0 (CPU) como
  `ConvInteger` + `DynamicQuantizeLinear`; **na CI (x86) ela foi 6–9× mais lenta que a fp32** — medir o RTF no aparelho
  antes de adotar.

## Como testar
`./gradlew :voice:allTests` (cadeia, watchdog e PCM na JVM com motores falsos sobre o `FakeSpeechEngine` de
`:core:testing`; escolha da voz do sistema e ordem da cadeia em `SystemVoicePolicyTest`; nomes das vozes embutidas em
`EmbeddedVoicesTest`). `ChainWithoutOnnxTest` (`androidHostTest`, só na CI) prova que voz do sistema + texto e bipe, a cadeia
do `:app`, não toca no ONNX Runtime, cuja biblioteca nativa o `:app` não empacota. No aparelho: tela de voz do `:lab:f0`.
