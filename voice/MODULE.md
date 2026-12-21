# `:voice`

**Tipo:** KMP (`commonMain` + `androidMain` + `jvm` para testes do comum) · **Pacote:** `io.github.takeshinishikawa.comunicador.voice`

## Responsabilidade
Fala: motor embutido (Piper int8 via ONNX Runtime ou sherpa-onnx, decidido no spike), TTS do sistema e saída de áudio; orquestração e cache no comum.

## API pública prevista
- Implementa `SpeechSynthesizer` de `:core`.
- Em `commonMain`: `SpeechOrchestrator`, watchdog, cache.
- Em `androidMain`: runner ONNX, `SystemTtsEngine`, `AudioTrack`.

## Regras
- Depende de `:core` e `:g2p`. Único módulo com ONNX Runtime.
- **Nunca ficar mudo:** motor embutido → voz do sistema → texto + bipe.
- Proibido: espeak-ng, `piper1-gpl`, piper-phonemize com espeak.

## Como testar
`./gradlew :voice:allTests` (orquestração com `FakeSpeechEngine` na JVM).
