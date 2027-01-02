# AGENTS.md — regras para agentes (e pessoas) que codificam aqui

App open source (MIT) de comunicação alternativa operado pelo olhar pela câmera frontal, offline, em PT-BR.
Kotlin Multiplatform, Android primeiro. Leia **este arquivo + o `AGENTS.md` de cada módulo que você toca + os contratos
de `:core`**; não leia a arquitetura inteira para uma tarefa. "AGENTS.md §N" em código e scripts = este arquivo.

O Claude Code só carrega sozinho o `AGENTS.md` de um módulo com a pasta do repositório como pasta de trabalho e ao abrir
um arquivo do módulo com a ferramenta Read (`cat` e `git diff` não contam): abra o guia você mesmo. **Nunca crie
`CLAUDE.md` nem `CLAUDE.local.md`** no repositório: eles desligam os `AGENTS.md`.

## Mapa dos módulos
"Depende de" resume `gradle/module-rules.gradle.kts`, que vale em caso de diferença. Além disso, qualquer módulo pode usar
`:core:testing` em configuração de **teste**. **P** = módulo puro (compila e testa sem Android SDK).

| Módulo | O que faz | Comece por | Depende de |
| :--- | :--- | :--- | :--- |
| `:core` P | tipos do domínio e contratos (portas) | `FaceFeatures`, pacotes `core.port` e `core.ui` | nenhum |
| `:core:testing` P | só para teste: relógio, câmera e voz falsos, formato `.ffs`, séries sintéticas | `SyntheticSeries`, `Ffs` | `:core` |
| `:gaze` P | `FaceFeatures` → direção, ponto na grade, piscada longa; calibração e roteiros de teste | `CalibratedDirectionEstimator` | `:core` |
| `:g2p` P | texto em português → fonemas → IDs da voz Piper | `G2p` | `:core` |
| `:interaction` P | máquina do app: olhar, toque e tempo → `AppUiState` e `AppEffect` | `interaction/AGENTS.md` | `:core` |
| `:safety` P | campainha e sua retomada; reabrir depois de falha; avisos de bateria, carregador, calor, campainha e voz sem som | `safety/AGENTS.md` | `:core` |
| `:data` P | frases padrão, ajustes, calibração, palavras aprendidas e texto não falado gravados | `data/AGENTS.md` | `:core` |
| `:communication` P | teclado pelo olhar, sugestão de palavras e dicionário | `communication/AGENTS.md` | `:core` |
| `:vision` | câmera frontal + MediaPipe → `FaceFeatures`; único que vê quadros | `CameraFeatureSource` | `:core` |
| `:voice` | fala offline em cadeia, "nunca mudo" | `SpeechOrchestrator` | `:core`, `:g2p` |
| `:ui:designsystem` | tema e peças das telas (Compose Multiplatform) | `ComunicadorTheme` | `:core` |
| `:ui:screens` | telas: `AppUiState` → desenho, toque → `UiAction` | `ui/screens/AGENTS.md` | `:core`, `:ui:designsystem` |
| `:app` | o app: manifesto, `MainActivity`, ligação dos módulos | `app/AGENTS.md` | todos os do app (menos `:core:testing`, `:lab:*` e `:tools:*`) |
| `:lab:f0` | app Android de medição da Fase 0 (nunca publicado) | `LiveScreen`, `VoiceScreen` | `:core`, `:vision`, `:gaze`, `:g2p`, `:voice` |
| `:tools:replay` | linha de comando JVM: passa um `.ffs` pelos componentes de `:gaze` | `Replay.kt` | `:core`, `:core:testing`, `:gaze`, `:g2p`, `:interaction` |

## 1. Privacidade (inegociável)
- Quadros da câmera e landmarks **só em RAM**. Nunca gravar em disco, log, banco, backup, cache ou rede (exceção única abaixo).
- Landmarks nunca saem de `:vision`; o resto do app só vê `FaceFeatures` (escalares). Tipos `MPImage`, `ImageProxy`,
  `NormalizedLandmark` nunca aparecem em API pública (`scripts/check-source-rules` barra).
- **Exceção única, aprovada pelo dono em 27/12/2026: a gravação do Teste do olhar, só no `:lab:f0`.** Vale com tudo isto junto:
  só durante esse teste e só com escolha explícita na tela; só o dono testando em si mesmo (outra pessoa exige consentimento
  escrito e nova decisão dele); só 44 pontos dos olhos, íris e narinas + posição da cabeça e os números de `FaceFeatures` que
  o teste usa (sem `eyeLook*`), nunca foto nem os 478 pontos; fica na área privada do Lab, sai só quando ele toca em Compartilhar e pode ser apagada na tela;
  arquivo recebido para análise, e o que sair dele, é apagado depois da comparação, no máximo em 30 dias;
  gravação ou trecho dela nunca entra no repositório, em teste, issue, PR ou log. Única porta: `LabFacePoints`, de `:vision`,
  que `scripts/check-face-points` barra fora de `vision/` e `lab/f0/`. Ampliar é decisão do dono, não da tarefa.
- `:data` e `:safety` não dependem de `:vision`.
- Sem telemetria, análise, anúncios ou SDK de rede. Logs só com `EventCode` + números (`SafeLog`); `Log`, `println` e afins,
  `scripts/check-source-rules` barra fora do `LogcatLog`.

## 2. Permissões Android (lista permitida, checada na CI por `scripts/check-permissions`)
| Módulo | Permitidas |
| :--- | :--- |
| `:lab:f0` | `CAMERA`, `VIBRATE` |
| `:app` | `CAMERA`, `VIBRATE`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PLAYBACK` |

**Nunca `INTERNET`.** Links externos só por `Intent`. A lista fica em `scripts/permissions-allowlist.txt`; mudar a lista
é decisão do dono, não da tarefa. A checagem lê o manifesto **mesclado** (debug e release).

## 3. Licenças
- App: MIT. Ao entrar o 1º arquivo com outra licença, acrescentar ao `LICENSE` a nota "exceto arquivos marcados com outra licença". Arquivo copiado de projeto Apache-2.0 (ex.: Project Gameface)
  mantém o cabeçalho original + linha "modificado por", e entra em `THIRD_PARTY.md` e `NOTICE`.
- Toda dependência nova: registrar em `THIRD_PARTY.md` (nome, versão, licença, uso) e, se entra no `:app`, nos créditos (`app/AGENTS.md`).
- **Proibido em qualquer binário (APK, IPA, Windows):** espeak-ng; `piper1-gpl`; piper-phonemize com espeak; qualquer
  GPL/AGPL; modelos de olhar treinados em GazeCapture ou Gaze360 (ou outro modelo só para pesquisa/não comercial);
  SDKs de análise, anúncio ou rede. espeak-ng só como oráculo fora do repositório.
- **Exceção do dono (01/01/2027), por biblioteca:** as de `scripts/licenses-exceptions.txt`, já embutidas no MediaPipe e no Kotlin. A licença delas não fica liberada para mais nada; linha nova é decisão dele.
- Dados CC-BY-SA/LGPL/MPL (FrequencyWords, VERO, pictogramas) ficam como arquivos separados com atribuição.

## 4. Código
- Domínio em `commonMain`: nada de `java.*` nem `android.*`. Use `kotlinx-io` e `kotlinx-datetime`/`kotlin.time`.
- Código de plataforma só em `androidMain` (e `jvmMain` quando preciso para testes/ferramentas).
- Só `:vision` usa CameraX/MediaPipe; só `:voice` usa ONNX Runtime; só `:data` usa Room/DataStore.
- Dependência entre módulos (mapa) e a regra acima: o build falha fora de `gradle/module-rules.gradle.kts`, e módulo novo sem linha também falha; mudar a lista é decisão do dono.
- DI manual; ligação de contratos a implementações só em `:app`. Sem ciclos entre módulos.
- Testes em `commonTest` com `kotlin.test`; replay de séries de características, **nunca de quadros**.

## 5. Comandos
```bash
./gradlew allTests                  # testes JVM de todos os módulos incluídos
./gradlew :app:testDebugUnitTest :app:assembleDebug   # testes e APK do app (precisa do SDK)
./gradlew :lab:f0:assembleDebug     # APK do laboratório (precisa do Android SDK e de python3 ≥ 3.12 com venv: gera as vozes int8)
scripts/test/check-permissions-test.sh   # teste do próprio script (fixtures)
scripts/check-face-points           # pontos do rosto só em vision/ e lab/f0/ (§1); teste: scripts/test/check-face-points-test.sh
scripts/check-source-rules          # log só pelo SafeLog; quadro e MediaPipe fora da API de :vision (§1); teste: scripts/test/check-source-rules-test.sh
scripts/check-licenses              # licença (POM) de tudo que vai para o binário + nomes proibidos no APK + créditos do `:app` (precisa do SDK e do APK gerado)
scripts/test/build-rules-test.sh    # prova que as regras entre módulos e de licença reprovam (violações plantadas; `modulos` roda sem SDK)
scripts/check-apk-size              # APK do app até 50 MB por ABI, com as duas ABIs (precisa do APK gerado); teste: scripts/test/check-apk-size-test.sh
scripts/check-permissions           # manifesto mesclado x lista permitida (debug e release; precisa do SDK)
./gradlew :tools:replay:run --args="serie.ffs"   # replay de .ffs pelos componentes de :gaze (ferramenta JVM)
```
**Com e sem Android SDK.** `settings.gradle.kts` procura o SDK (`ANDROID_HOME`, `ANDROID_SDK_ROOT` ou `sdk.dir` em
`local.properties`; a pasta precisa ter `platforms/<plataforma>/android.jar`).
- **Com SDK** (CI, Android Studio): entram todos os módulos; os puros ganham o alvo Android
  (`com.android.kotlin.multiplatform.library`, convenção em `build.gradle.kts` da raiz) além de `jvm()`.
- **Sem SDK**: entram só os puros, só com `jvm()`, e `:tools:replay` (só JVM, entra sempre); a raiz usa
  `build.jvm.gradle.kts` (o Android Gradle Plugin nem é baixado). Rode `./gradlew allTests` ou `./gradlew :core:jvmTest`.
  Código comum que compila na JVM pode ainda falhar no alvo Android: a CI é quem confirma.

A CI (`.github/workflows/ci.yml`) roda tudo isso em todo PR e push na `main`. Pronto = PR com CI verde.

## 6. Fluxo de trabalho
- **1 tarefa = 1 commit**, mensagem `TK-xxx: <resumo>`. Correção da mesma tarefa: `TK-xxx: fix <resumo>`.
- 1 tarefa = 1 módulo sempre que possível. Atualize o `AGENTS.md` do módulo quando a API pública mudar.
- Não faça merge; o PR é revisado.
- Não escreva nada além do que a tarefa pede.

## 7. Versões fixadas (`gradle/libs.versions.toml`)
| Item | Versão |
| :--- | :--- |
| Gradle (wrapper) | 9.8.1 |
| Kotlin (KMP, Compose Compiler) | 2.5.0 |
| Android Gradle Plugin | 9.4.0 (Kotlin embutido; KMP Android via `com.android.kotlin.multiplatform.library`) |
| compileSdk / targetSdk / minSdk | 37 (37.1 em `:app`, `:lab:f0` e `:ui:*`, exigido pelo Compose) / 36 / 28 (Android 9; o MediaPipe não abre no 8) |
| ABIs | `arm64-v8a`, `armeabi-v7a` |
| JDK (CI) / bytecode | 17 / 17 |
| kotlinx-io / kotlinx-datetime / kotlinx-coroutines | 0.9.3 / 0.9.0 / 1.11.0 |
| Compose BOM / activity-compose | 2026.12.00 / 1.13.1 |
| Compose Multiplatform (`:ui:*`) | 1.13.0 |
| DataStore (só `:data`) | 1.3.0 |
| Robolectric (só teste; simula a API 35) | 4.18.1 |

Mudar versão é tarefa própria, com CI verde. Compatibilidade conferida na tabela oficial do Kotlin Multiplatform
(Kotlin 2.5.0: Gradle 8.14–9.8.1, AGP 8.8.2–9.4.1) e nas notas do AGP 9.4 (Gradle ≥ 9.6.0, JDK 17).
