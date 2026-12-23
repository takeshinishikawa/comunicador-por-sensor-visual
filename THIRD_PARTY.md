# Componentes de terceiros

Registre aqui **toda** dependência que entra em um binário ou arquivo copiado de outro projeto
(regra de AGENTS.md §3). Itens proibidos estão em AGENTS.md §3.

## Dependências em binário

| Componente | Versão | Licença | Onde é usado | NOTICE copiado? |
| :--- | :--- | :--- | :--- | :--- |
| Kotlin stdlib | 2.5.0 | Apache-2.0 | todos os módulos | n/a |
| kotlinx-io | 0.9.3 | Apache-2.0 | `:core` | n/a |
| kotlinx-datetime | 0.9.0 | Apache-2.0 | `:core` | n/a |
| kotlinx-coroutines-core | 1.11.0 | Apache-2.0 | `:core` (portas: `Flow`, `CoroutineDispatcher`) e dependentes | n/a |
| AndroidX Compose (BOM) | 2026.12.00 | Apache-2.0 | `:lab:f0` | n/a |
| AndroidX Activity Compose | 1.13.1 | Apache-2.0 | `:lab:f0` | n/a |
| AndroidX CameraX (`camera-core`, `camera-camera2`, `camera-lifecycle`, `camera-view`) | 1.7.0 | Apache-2.0 | `:vision` (androidMain): câmera frontal, análise e pré-visualização | n/a |
| ONNX Runtime Android (`com.microsoft.onnxruntime:onnxruntime-android`) | 1.28.0 | MIT | `:voice` (androidMain): motor A da voz (Piper/VITS em CPU). A 1.30.0+ traz telemetria e permissões de rede no AAR: não subir sem revisar (o manifesto de `:voice` remove por garantia) | MIT: aviso de copyright (Microsoft Corporation) e texto integral da licença na tela de créditos do lab (TK-051). O AAR traz componentes de terceiros listados no `ThirdPartyNotices.txt` do ONNX Runtime: incluir esse arquivo nos créditos/`NOTICE` antes de distribuir o app (tarefa futura) |
| MediaPipe Tasks Vision (`com.google.mediapipe:tasks-vision`) | 0.10.35 (a 1.x exige minSdk 28) | Apache-2.0 | `:vision` (androidMain): Face Landmarker | conferir no AAR ao fechar a F0 (sem NOTICE conhecido) |

## Arquivos copiados de outros projetos

| Arquivo no repositório | Origem (projeto, caminho, commit) | Licença | Modificado? |
| :--- | :--- | :--- | :--- |
| — (o L03 não copiou código do Project Gameface; `:vision` usa só a dependência MediaPipe) | — | — | — |

## Dados e modelos (arquivos separados)

| Arquivo | Origem | Licença | Atribuição |
| :--- | :--- | :--- | :--- |
| Voz `pt_BR-faber-medium` (`.onnx` + `.onnx.json` + `MODEL_CARD`) — **não versionada**: baixada no build do `:lab:f0` (commit fixo, SHA-256 conferido) e embutida no APK como asset (TK-048) | rhasspy/piper-voices (Hugging Face), `pt/pt_BR/faber/medium` | Repositório de vozes MIT; dataset de fala **CC0** (OHF-Voice, `voice-datasets`); modelo é *fine-tune* da base `hifi_tts_92`, treinada no **Hi-Fi TTS** (OpenSLR SLR109, **CC BY 4.0 — exige atribuição**). **Não** é derivada do `en_US-lessac`. MODEL_CARD conferido (commit `97f21836` do repositório): "Dataset … License: CC0" e "Finetuned from the U.S. English hifi_tts_92 base model (… the voice of Cori Samuel, Hi-Fi TTS reader 92)"; exige Piper ≥ 1.5. SHA-256 do `.onnx` (fp32, 63.221.984 bytes) `75e913eb463db0b6ac7ddf68d3e4c9ac19ace36dc3b710a81039b448352b8ffc` | "Voz derivada do Hi-Fi TTS (Bakhturina et al., OpenSLR SLR109), CC BY 4.0" + dataset faber CC0, na tela de créditos do lab (com o MODEL_CARD e os links da licença CC BY 4.0, https://creativecommons.org/licenses/by/4.0/, e da página do SLR109) e no `NOTICE` quando a voz entrar no app |
| Modelo `face_landmarker.task` (MediaPipe Face Landmarker, float16 v1; SHA-256 `64184e229b263107bc2b804c6625db1341ff2bb731874b0bcc2fe6544e0bc9ff`) — **não versionado**: baixado no build do `:lab:f0` e embutido no APK como asset | Google, `storage.googleapis.com/mediapipe-models/face_landmarker/face_landmarker/float16/1/face_landmarker.task` | Apache-2.0 (model card do MediaPipe Face Mesh V2 / Blendshape V2) | "MediaPipe Face Landmarker, Google (Apache-2.0)" na tela de créditos |
| `g2p/data/lexicon_pt_br.tsv`, `g2p/testdata/regression_pt_br.tsv` | escritos à mão neste projeto (sem espeak-ng) | MIT (do projeto) | — |

## Apenas em build/teste (fora do binário)

| Componente | Versão | Licença |
| :--- | :--- | :--- |
| Gradle | 9.8.1 | Apache-2.0 |
| Android Gradle Plugin | 9.4.0 | Apache-2.0 |
| kotlin-test | 2.5.0 | Apache-2.0 |
| kotlinx-coroutines-test | 1.11.0 | Apache-2.0 |
| Mapa padrão de fonemas do Piper (`DEFAULT_PHONEME_ID_MAP`, piper-phonemize), reconstruído em `SyntheticPiperPhonemeIdMap` (só teste) | — | MIT |
