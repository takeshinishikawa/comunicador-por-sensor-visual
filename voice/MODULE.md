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
- `Pcm`: float → PCM 16-bit normalizado pelo pico (como o Piper), WAV (RIFF PCM 16-bit mono) e leitura de WAV PCM
  16-bit mono (`parseWav`), duração e RTF; `activeRms` (só quadros de 20 ms com fala) e `equalizeRms` (mesmo volume
  entre amostras sem saturar, para o teste cego).
- `PiperFrontend(config, g2p)`: texto → G2P → fonemas → frases (`.`, `!`, `?`) → `PiperTensors` (`input` int64
  `[1, n]` = `^ _ f1 _ … _ $`, `input_lengths` `[1]`, `scales` `[noise_scale, length_scale, noise_w]` do `.onnx.json`)
  com o `phoneme_id_map` **real** da voz. `SynthesisStats`: 1ª amostra, síntese da 1ª frase, síntese total, áudio, RTF.

**androidMain**
- `SystemTtsEngine(context)`: `TextToSpeech` PT-BR; 1ª amostra = `onStart` do utterance (aproximação).
  `synthesizeToFile` para o teste de ouvintes. `close()` no fim.
- `OnnxPiperEngine.load(context, threads)` (**motor A**, TK-049): voz `pt_BR-faber-medium` no ONNX Runtime 1.28.0 (CPU,
  `threads` intra-op, sem espera ativa). Lê o `.onnx.json` dos assets e cria a sessão **uma vez** direto do APK: o
  `.onnx` é asset sem compressão, mapeado só leitura (`openFd` + `FileChannel.map`) e entregue ao ORT como `ByteBuffer`
  (sem cópia de 63 MB no armazenamento do app; apaga a cópia de versões anteriores em `noBackupFilesDir/voice/`).
  Carga cancelada no meio fecha a sessão criada. Thread de síntese própria + escritor de áudio à parte
  (produtor/consumidor): sintetiza a 1ª frase, começa a tocar e sintetiza as próximas **enquanto** a anterior toca
  (0,2 s entre frases). `speak` nunca lança (exceção de ORT, sessão fechada, `AudioTrack` ou G2P viram `Failed`, ou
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
- **Nunca ficar mudo:** motor embutido → voz do sistema → texto + bipe.
- Texto da fala nunca vai para log, disco ou rede (o teste de ouvintes exporta só frases-padrão).
- Sem permissão: o manifesto de `:voice` só declara `<queries>` para `TTS_SERVICE` (visibilidade de pacotes).
- Proibido: espeak-ng, `piper1-gpl`, piper-phonemize com espeak. Por isso o **motor B (sherpa-onnx, TK-050) ficou
  fora**: ele fonemiza vozes Piper com espeak-ng (GPL).
- ONNX Runtime fixado em 1.28.0: da 1.30.0 em diante o AAR traz telemetria e declara `INTERNET`; o manifesto de
  `:voice` remove permissões de rede e o provedor `ai.onnxruntime.TelemetryInitializer` por garantia.
- Modelo: a F0 usa a medium oficial (fp32, como publicada); int8 fica para tarefa posterior.

## Como testar
`./gradlew :voice:allTests` (cadeia, watchdog e PCM na JVM com motores falsos sobre o `FakeSpeechEngine` de
`:core:testing`). No aparelho: tela de voz do `:lab:f0`.
