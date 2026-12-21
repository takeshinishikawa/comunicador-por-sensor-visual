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

## Arquivos copiados de outros projetos

| Arquivo no repositório | Origem (projeto, caminho, commit) | Licença | Modificado? |
| :--- | :--- | :--- | :--- |
| — | — | — | — |

## Dados e modelos (arquivos separados)

| Arquivo | Origem | Licença | Atribuição |
| :--- | :--- | :--- | :--- |
| Voz `pt_BR-faber-medium` (`.onnx` + `.onnx.json`) — **ainda não versionada**; alvo do G2P em `:g2p` | rhasspy/piper-voices (Hugging Face), `pt/pt_BR/faber/medium` | **A conferir no MODEL_CARD** (download bloqueado ao registrar). Levantamento: repositório de vozes MIT; dataset CC0 (NabuCasa); fine-tune da voz `en_US-lessac` — conferir a licença do lessac/dataset de origem antes de embutir | a definir após o MODEL_CARD |
| `g2p/data/lexicon_pt_br.tsv`, `g2p/testdata/regression_pt_br.tsv` | escritos à mão neste projeto (sem espeak-ng) | MIT (do projeto) | — |

## Apenas em build/teste (fora do binário)

| Componente | Versão | Licença |
| :--- | :--- | :--- |
| Gradle | 9.8.1 | Apache-2.0 |
| Android Gradle Plugin | 9.4.0 | Apache-2.0 |
| kotlin-test | 2.5.0 | Apache-2.0 |
| kotlinx-coroutines-test | 1.11.0 | Apache-2.0 |
| Mapa padrão de fonemas do Piper (`DEFAULT_PHONEME_ID_MAP`, piper-phonemize), reconstruído em `SyntheticPiperPhonemeIdMap` (só teste) | — | MIT |
