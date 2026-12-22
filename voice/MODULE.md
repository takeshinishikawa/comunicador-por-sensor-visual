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
  o último não tem watchdog. `speakDetailed` devolve `ChainOutcome` (resultado, motor que falou, tentativas). Tempos
  medidos desde a chamada (incluem motores que falharam). Eventos: `SPEECH_STARTED`, `SPEECH_COMPLETED`,
  `SPEECH_ENGINE_FALLBACK`, `SPEECH_FAILED` (só códigos e números).
- `Pcm`: float → PCM 16-bit normalizado pelo pico (como o Piper), duração e RTF.

**androidMain**
- `SystemTtsEngine(context)`: `TextToSpeech` PT-BR; 1ª amostra = `onStart` do utterance (aproximação).
  `synthesizeToFile` para o teste de ouvintes. `close()` no fim.
- `TextBeepEngine(show)`: texto em destaque (a UI exibe) + bipe; nunca falha.
- Interno: `PcmPlayer` (`AudioTrack` em modo stream, um por fala; 1ª amostra = cabeça de reprodução > 0, consultada
  a cada 2 ms; a latência de saída do aparelho vem depois e não entra na medida).

## Regras
- Depende de `:core` e `:g2p`. Único módulo com ONNX Runtime.
- **Nunca ficar mudo:** motor embutido → voz do sistema → texto + bipe.
- Texto da fala nunca vai para log, disco ou rede (o teste de ouvintes exporta só frases-padrão).
- Sem permissão: o manifesto de `:voice` só declara `<queries>` para `TTS_SERVICE` (visibilidade de pacotes).
- Proibido: espeak-ng, `piper1-gpl`, piper-phonemize com espeak.

## Como testar
`./gradlew :voice:allTests` (cadeia, watchdog e PCM na JVM com motores falsos sobre o `FakeSpeechEngine` de
`:core:testing`). No aparelho: tela de voz do `:lab:f0`.
