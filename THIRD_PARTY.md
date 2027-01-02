# Componentes de terceiros

Registre aqui **toda** dependência que entra em um binário ou arquivo copiado de outro projeto
(regra de AGENTS.md §3). Itens proibidos estão em AGENTS.md §3.

## Dependências em binário

As diretas, de todos os apps. A lista completa do `:app` está em [Créditos do app](#créditos-do-app).

| Componente | Versão | Licença | Onde é usado | NOTICE copiado? |
| :--- | :--- | :--- | :--- | :--- |
| Kotlin stdlib | 2.5.0 | Apache-2.0 | todos os módulos | n/a |
| kotlinx-io | 0.9.3 | Apache-2.0 | `:core` | n/a |
| kotlinx-datetime | 0.9.0 | Apache-2.0 | `:core` | n/a |
| kotlinx-coroutines-core | 1.11.0 | Apache-2.0 | `:core` (portas: `Flow`, `CoroutineDispatcher`) e dependentes | n/a |
| AndroidX Compose (BOM) | 2026.12.00 | Apache-2.0 | `:lab:f0`, `:app` | n/a |
| Compose Multiplatform (`org.jetbrains.compose`: `ui`, `foundation`, `material3`) | 1.13.0 | Apache-2.0 | `:ui:*` e, por eles, `:app`. No Android traz o AndroidX Compose 1.13 e o material3 1.5 | n/a |
| AndroidX Core (`androidx.core:core`) | 1.19.0 | Apache-2.0 | `:lab:f0` (exportação por `FileProvider`, `ContextCompat`); em `:vision` vem pelo CameraX | n/a |
| AndroidX Activity Compose | 1.13.1 | Apache-2.0 | `:lab:f0`, `:app` | n/a |
| AndroidX DataStore (`androidx.datastore:datastore-preferences`) | 1.3.0 | Apache-2.0 | `:data` (androidMain): ajustes, calibração e início da campainha. Traz okio 3.17.0 (Apache-2.0), protobuf-javalite 4.26.1 e `datastore-preferences-external-protobuf` (BSD-3-Clause) | BSD: aviso e texto nos créditos do app |
| AndroidX CameraX (`camera-core`, `camera-camera2`, `camera-lifecycle`, `camera-view`) | 1.7.0 | Apache-2.0 | `:vision` (androidMain): câmera frontal, análise e pré-visualização | n/a |
| ONNX Runtime Android (`com.microsoft.onnxruntime:onnxruntime-android`) | 1.28.0 | MIT | `:voice` (androidMain): motor A da voz (Piper/VITS em CPU). A 1.30.0+ traz telemetria e permissões de rede no AAR: não subir sem revisar (o manifesto de `:voice` remove por garantia) | MIT: aviso de copyright (Microsoft Corporation) e texto integral da licença na tela de créditos do lab (TK-051). O AAR traz componentes de terceiros listados no `ThirdPartyNotices.txt` do ONNX Runtime: incluir esse arquivo nos créditos/`NOTICE` antes de distribuir um app com o `.so`. No `:app` vão só as classes Java, com aviso e texto nos créditos |
| MediaPipe Tasks Vision (`com.google.mediapipe:tasks-vision`) | 0.10.35 (a 1.x exige minSdk 28) | Apache-2.0 | `:vision` (androidMain): Face Landmarker. Sem a telemetria que ele traz (`com.google.android.datatransport`, `com.google.firebase`): excluída, com substitutos vazios próprios no lugar | o AAR não traz licença nem NOTICE (conferido em 01/01/2027); o que vem dentro do `.so` está em "Créditos do app" |

## Créditos do app

O que vai no APK do `:app`: o mesmo que a tela **Créditos e licenças** (Ajustes → App e celular) mostra, com copyright e texto integral em
`app/src/main/assets/creditos/`. Um teste (`CreditsTest`) compara esta tabela com a lista da tela, e a CI compara a lista com todas as
dependências, diretas e transitivas, e com os `.so` do APK (`scripts/check-licenses`).

| Componente | Licença | O que cobre |
| :--- | :--- | :--- |
| Comunicador por Sensor Visual | MIT | escrito ou gerado aqui |
| MediaPipe | Apache-2.0 | com.google.mediapipe:tasks-core:0.10.35, com.google.mediapipe:tasks-vision:0.10.35, libmediapipe_tasks_jni.so |
| MediaPipe Face Landmarker | Apache-2.0 | assets/face_landmarker.task |
| TensorFlow Lite | Apache-2.0 | dentro de com.google.mediapipe:tasks-core:0.10.35 |
| XNNPACK | BSD-3-Clause | dentro de com.google.mediapipe:tasks-core:0.10.35 |
| OpenCV | Apache-2.0 | dentro de com.google.mediapipe:tasks-core:0.10.35 |
| Abseil | Apache-2.0 | dentro de com.google.mediapipe:tasks-core:0.10.35 |
| ruy | Apache-2.0 | dentro de com.google.mediapipe:tasks-core:0.10.35 |
| FlatBuffers | Apache-2.0 | dentro de com.google.mediapipe:tasks-core:0.10.35 |
| RE2 | BSD-3-Clause | dentro de com.google.mediapipe:tasks-core:0.10.35 |
| SentencePiece | Apache-2.0 | dentro de com.google.mediapipe:tasks-core:0.10.35 |
| TCMalloc | Apache-2.0 | dentro de com.google.mediapipe:tasks-core:0.10.35 |
| Multichannel Audio Tools | Apache-2.0 | dentro de com.google.mediapipe:tasks-core:0.10.35 |
| Eigen | MPL-2.0 | dentro de com.google.mediapipe:tasks-core:0.10.35 |
| Darts-clone | BSD-2-Clause | dentro de com.google.mediapipe:tasks-core:0.10.35 |
| cpuinfo | BSD-2-Clause | dentro de com.google.mediapipe:tasks-core:0.10.35 |
| pthreadpool | BSD-2-Clause | dentro de com.google.mediapipe:tasks-core:0.10.35 |
| FFT de Takuya Ooura | LicenseRef-Ooura | dentro de com.google.mediapipe:tasks-core:0.10.35 |
| gemmlowp | Apache-2.0 | dentro de com.google.mediapipe:tasks-core:0.10.35 |
| FarmHash | MIT | dentro de com.google.mediapipe:tasks-core:0.10.35 |
| FP16 | MIT | dentro de com.google.mediapipe:tasks-core:0.10.35 |
| FXdiv | MIT | dentro de com.google.mediapipe:tasks-core:0.10.35 |
| utf8_range | MIT | dentro de com.google.mediapipe:tasks-core:0.10.35 |
| TensorFlow Text | Apache-2.0 | dentro de com.google.mediapipe:tasks-core:0.10.35 |
| glog | BSD-3-Clause | dentro de com.google.mediapipe:tasks-core:0.10.35 |
| Berkeley SoftFloat | BSD-3-Clause | dentro de com.google.mediapipe:tasks-core:0.10.35 |
| PFFFT | LicenseRef-FFTPACKv5 | dentro de com.google.mediapipe:tasks-core:0.10.35 |
| ICU | Unicode-DFS-2016 | dentro de com.google.mediapipe:tasks-core:0.10.35 |
| cpufeatures (Android NDK) | BSD-2-Clause | dentro de com.google.mediapipe:tasks-core:0.10.35 |
| utf (Rob Pike e Ken Thompson) | LicenseRef-Lucent | dentro de com.google.mediapipe:tasks-core:0.10.35 |
| fdlibm | LicenseRef-Sun | dentro de com.google.mediapipe:tasks-core:0.10.35 |
| libc++, libc++abi e libunwind (LLVM) | Apache-2.0 WITH LLVM-exception | dentro de com.google.mediapipe:tasks-core:0.10.35 |
| Protocol Buffers | BSD-3-Clause | com.google.protobuf:protobuf-javalite, dentro de com.google.mediapipe:tasks-core:0.10.35 |
| AndroidX (Compose, CameraX, Media3 e outras) | Apache-2.0 | androidx, libandroidx.graphics.path.so, libdatastore_shared_counter.so, libimage_processing_util_jni.so, libsurface_util_jni.so |
| AndroidX DataStore: cópia do Protocol Buffers | BSD-3-Clause | androidx.datastore:datastore-preferences-external-protobuf |
| libyuv | BSD-3-Clause | dentro de androidx.camera:camera-core:1.7.0 |
| Compose Multiplatform | Apache-2.0 | org.jetbrains.compose, org.jetbrains.androidx |
| Kotlin | Apache-2.0 | org.jetbrains.kotlin |
| kotlinx-coroutines | Apache-2.0 | org.jetbrains.kotlinx:kotlinx-coroutines-android, org.jetbrains.kotlinx:kotlinx-coroutines-bom, org.jetbrains.kotlinx:kotlinx-coroutines-core, org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm |
| kotlinx-io | Apache-2.0 | org.jetbrains.kotlinx:kotlinx-io-core, org.jetbrains.kotlinx:kotlinx-io-core-jvm, org.jetbrains.kotlinx:kotlinx-io-bytestring, org.jetbrains.kotlinx:kotlinx-io-bytestring-jvm |
| kotlinx-datetime | Apache-2.0 | org.jetbrains.kotlinx:kotlinx-datetime, org.jetbrains.kotlinx:kotlinx-datetime-jvm |
| ThreeTen backport | BSD-3-Clause | dentro de org.jetbrains.kotlin:kotlin-stdlib, dentro de org.jetbrains.kotlinx:kotlinx-datetime-jvm |
| Boost (funções matemáticas) | BSL-1.0 | dentro de org.jetbrains.kotlin:kotlin-stdlib |
| kotlinx-serialization | Apache-2.0 | org.jetbrains.kotlinx:kotlinx-serialization-bom, org.jetbrains.kotlinx:kotlinx-serialization-core, org.jetbrains.kotlinx:kotlinx-serialization-core-jvm |
| kotlinx-atomicfu | Apache-2.0 | org.jetbrains.kotlinx:atomicfu, org.jetbrains.kotlinx:atomicfu-jvm |
| JetBrains Java Annotations | Apache-2.0 | org.jetbrains:annotations |
| Okio | Apache-2.0 | com.squareup.okio |
| ONNX Runtime | MIT | com.microsoft.onnxruntime:onnxruntime-android |
| Guava | Apache-2.0 | com.google.guava |
| Flogger | Apache-2.0 | com.google.flogger |
| Dagger | Apache-2.0 | com.google.dagger |
| AutoValue | Apache-2.0 | com.google.auto.value |
| Error Prone | Apache-2.0 | com.google.errorprone |
| J2ObjC | Apache-2.0 | com.google.j2objc |
| JSR-305 (FindBugs) | Apache-2.0 | com.google.code.findbugs:jsr305 |
| Checker Framework | MIT | org.checkerframework |
| javax.inject | Apache-2.0 | javax.inject |
| Jakarta Dependency Injection | Apache-2.0 | jakarta.inject |
| JSpecify | Apache-2.0 | org.jspecify |
| Common Voice | CC0-1.0 | escrito ou gerado aqui |

### Aceitas pelo dono, por biblioteca

**Decisão de Takeshi, 01/01/2027, 20:15 UTC:** aceita, só para estas bibliotecas, já embutidas no MediaPipe e no Kotlin, licenças que não
estão na lista permitida. Outra biblioteca com a mesma licença, estas com outra licença ou uma dependência Maven continuam reprovadas
(`scripts/licenses-exceptions.txt`, conferido pelo `checkLicenses`). Todas estão nos créditos, com o texto copiado da fonte da tabela.

| Biblioteca | Como sabemos que está lá | Licença | Fonte do texto e do copyright |
| :--- | :--- | :--- | :--- |
| Eigen | tipos `Eigen::Matrix` do MediaPipe e `Eigen::DefaultDevice` | MPL-2.0 | `COPYING.README`, `COPYING.MPL2` e `Eigen/Core`, gitlab.com/libeigen/eigen, commit `4c38131a16803130b66266a912029504f2cf23cd` |
| Darts-clone | `third_party/darts_clone/include/darts.h` | BSD-2-Clause | `COPYING.md`, github.com/s-yata/darts-clone, commit `e40ce4627526985a7767444b6ed6893ab6ff8983` |
| cpuinfo | caminhos `/sys/.../cpu%u/cpufreq/cpuinfo_max_freq`, iguais aos do código dela | BSD-2-Clause | `LICENSE`, github.com/pytorch/cpuinfo, commit `8a9210069b5a37dd89ed118a783945502a30a4ae` |
| pthreadpool | **provável, não confirmada**: nenhum texto próprio; o XNNPACK, que está lá, depende dela | BSD-2-Clause | `LICENSE`, github.com/google/pthreadpool, commit `995229919303dd98c0f1b3b585b54527067ef893` |
| FFT de Takuya Ooura | `fft2d memory allocation error`, igual ao do código dela | texto próprio (`LicenseRef-Ooura`): "You may use, copy, modify this code for any purpose and without fee. You may distribute this ORIGINAL package." | `readme2d.txt` e `readme.txt`, github.com/petewarden/OouraFFT, `v1.0` (a que o TensorFlow do MediaPipe fixa) |
| libc++, libc++abi e libunwind (LLVM) | `out/llvm-project/libcxxabi/...`, `libunwind: ...` | Apache-2.0 WITH LLVM-exception | `libcxx/LICENSE.TXT`, github.com/llvm/llvm-project, ramo principal, commit `dea50c82223f174d06a6fd61bae7810783e37ec7` (o MediaPipe não fixa versão; o texto das outras duas só muda o nome da biblioteca) |
| Boost (funções matemáticas) | trecho do `MathJVM.kt`, no Kotlin (`license/README.md`) | BSL-1.0 | `license/third_party/boost_LICENSE.txt` e `MathJVM.kt`, github.com/JetBrains/kotlin, `v2.5.0` |
| PFFFT | **provável, não confirmada**: `audio_classifier_graph`, `audio_to_tensor_calculator.cc` | LicenseRef-FFTPACKv5 | `pffft.h`, bitbucket.org/jpommier/pffft, commit `7c3b5a7dc510` |
| ICU | **provável, não confirmada**: TensorFlow Text, `wordpiece_tokenizer.cc`, pelo cabeçalho `utf8.h` | Unicode-DFS-2016 | `icu4c/LICENSE`, github.com/unicode-org/icu, `release-69-1` |
| cpufeatures (Android NDK) | **provável, não confirmada**: `mediapipe/util:cpu_util` | BSD-2-Clause | `3rdparty/cpufeatures/cpu-features.c`, github.com/opencv/opencv, `4.13.0`: a cópia que o OpenCV traz. O original, em android.googlesource.com, não abriu |
| utf (Rob Pike e Ken Thompson) | **provável, não confirmada**: RE2, `util/rune.cc` | LicenseRef-Lucent | `util/rune.cc`, github.com/google/re2, commit `03da4fc0857c285e3a26782f6bc8931c4c950df4` |
| fdlibm | **provável, não confirmada**: OpenCV, `core/src/softfloat.cpp` | LicenseRef-Sun | `modules/core/src/softfloat.cpp`, github.com/opencv/opencv, `4.13.0` |

As cinco últimas (PFFFT, ICU, cpufeatures, utf e fdlibm): aceitas por ele em 01/01/2027, 22:20 UTC, com o mesmo alcance.

O código-fonte da Eigen, que a MPL-2.0 manda indicar, é o do endereço acima, mostrado também na tela.

### Como foi feito o inventário do `libmediapipe_tasks_jni.so`

O AAR do MediaPipe 0.10.35 não traz lista nem licença do que foi ligado dentro do `.so`, e o POM declara só Apache-2.0. Por isso o
inventário de 01/01/2027 cruzou duas coisas:

1. **Os textos que restam no binário** (arm64). Provam o que aparece, não que não haja mais nada, e não dizem a versão.
2. **O que os `BUILD` públicos ligam**, na etiqueta `v0.10.35` e nas versões que o `WORKSPACE` dela fixa: todas as dependências do alvo
   `mediapipe_tasks_jni` (`mediapipe/tasks/java/com/google/mediapipe/tasks/core/BUILD`), no caminho do Android arm64 e armv7, e as do
   TensorFlow Lite, do XNNPACK e do Protocol Buffers. O binário publicado é uma compilação interna do Google, que pode não ser igual a essa:
   o que só aparece aqui é **provável**.

Versão nova do MediaPipe: a CI reprova até a versão mudar também em `componentes.txt`. Refaça os dois passos antes de mudá-la.

Achadas pelos `BUILD`, com a licença lida na versão fixada:

| Biblioteca | Presença | Caminho, do `.so` até ela | Licença | Fonte do texto e do copyright |
| :--- | :--- | :--- | :--- | :--- |
| gemmlowp | **provável, não confirmada** | TensorFlow Lite, `cpu_backend_context` e `fixedpoint.h` das contas | Apache-2.0 | `LICENSE` e `public/gemmlowp.h`, github.com/google/gemmlowp, commit `16e8662c34917be0065110bfcd9cc27d30f52fdf` |
| FarmHash | **provável, não confirmada** | TensorFlow Lite, operações padrão, `lsh_projection.cc` | MIT | `COPYING`, github.com/google/farmhash, commit `0d859a811870d10f53a594927d0d0b97573ad06d` |
| FP16 | **provável, não confirmada** | TensorFlow Lite, `embedding_lookup.cc` e conversões da placa de vídeo | MIT | `LICENSE`, github.com/Maratyszcza/FP16, commit `4dfe081cf6bcd15db339cf2680b9281b8451eeb3` |
| FXdiv | **provável, não confirmada** | XNNPACK, pthreadpool, `threadpool-object.h` | MIT | `LICENSE`, github.com/Maratyszcza/FXdiv, commit `63058eff77e11aa15bf531df5dd34395ec3017c8` |
| utf8_range | **provável, não confirmada** | Protocol Buffers, `parse_context.cc` | MIT | `third_party/utf8_range/LICENSE`, github.com/protocolbuffers/protobuf, `v5.28.3` |
| TensorFlow Text | **provável, não confirmada** | `text_classifier_graph`, `bert_tokenizer` | Apache-2.0 | `LICENSE` e `wordpiece_tokenizer.cc`, github.com/tensorflow/text, `v2.2.0` |
| glog | **provável, não confirmada** | `mediapipe/framework/port:logging` | BSD-3-Clause | `COPYING`, github.com/google/glog, `v0.6.0` |
| Berkeley SoftFloat | no binário: `color_lab.cpp`, do OpenCV, que faz as contas com ela | OpenCV, `core/src/softfloat.cpp` | BSD-3-Clause | `modules/core/3rdparty/SoftFloat/COPYING.txt`, github.com/opencv/opencv, `4.13.0` (a versão que o binário diz ter) |

No XNNPACK, as contas `vprelu` usadas no ARM são da Intel, com a mesma licença e outro copyright: o cabeçalho de
`src/qu8-vprelu/qu8-vprelu.inc` (commit `68167d1fefa50296f0588ec280f48c58357ca898`) entrou na linha dele.

Procuradas e **fora**, com o motivo:

- **libyuv, easyexif, nlohmann/json, Halide, Ceres, Skia:** nenhum alvo que as usa é alcançado a partir do `.so`. Halide só entra com
  `MEDIAPIPE_ENABLE_HALIDE=1`, desligado por padrão. A frase "Halide/vImage" do binário é uma mensagem do próprio MediaPipe.
- **zlib e minizip:** os `BUILD` ligam, mas o binário não tem nenhuma das mensagens que o código dela sempre leva ("incorrect header check").
- **stb_image:** ligada por `image_utils.cc`, mas só `DecodeImageFromFile` a usa e nada no `.so` chama essa função; a ligação descarta código sem uso
  (`--gc-sections`), e o binário não tem sinal dela.
- **KleidiAI:** o XNNPACK só a liga com `xnn_enable_arm_i8mm`, que o `.bazelrc` do MediaPipe desliga no Android.
- **NEON_2_SSE:** só em processador x86. **psimd:** nenhum `BUILD` a traz. **gflags:** no Android entra a versão da glog sem ela.
- **Cabeçalhos do OpenCL e do Vulkan:** só declarações, sem código que vá para o binário.

### Falta conferir

- **libyuv**, dentro do `libimage_processing_util_jni.so` (`androidx.camera:camera-core` 1.7.0): BSD-3-Clause, pelo POM e pelo `build.gradle` do
  `camera-core`. Falta ler o aviso de copyright na fonte (chromium.googlesource.com). Até lá, a tela diz que ele falta e mostra o modelo geral
  da licença (`text/BSD-3-Clause.txt`, github.com/spdx/license-list-data, commit `67703f3a37fea2bb626dd88c4ac8adb7f8113209`). Nada mostra que
  ela esteja também no MediaPipe (acima): a linha dela vale só para o CameraX.
- **Trechos de outros autores dentro das bibliotecas creditadas:** procurados pelas palavras de licença nos arquivos do código, não lidos um a
  um. Os achados que pedem aviso em cópia binária estão nas tabelas acima. Não têm linha os que não pedem (`Half.h`, da Eigen, e
  `intrin_math.hpp`, do OpenCV) nem a `solveCubic` do OpenCV, que o MediaPipe não chama.

## Arquivos copiados de outros projetos

| Arquivo no repositório | Origem (projeto, caminho, commit) | Licença | Modificado? |
| :--- | :--- | :--- | :--- |
| — (o L03 não copiou código do Project Gameface; `:vision` usa só a dependência MediaPipe) | — | — | — |

## Dados e modelos (arquivos separados)

| Arquivo | Origem | Licença | Atribuição |
| :--- | :--- | :--- | :--- |
| Voz `pt_BR-faber-medium` (`.onnx` fp32 + `.int8.onnx` + `.onnx.json` + `MODEL_CARD`) — **não versionada**: baixada no build do `:lab:f0` (commit fixo, SHA-256 conferido) e embutida no APK como asset (TK-048); a **int8** é gerada no build (L07b, quantização dinâmica, ver abaixo) = obra **modificada** | rhasspy/piper-voices (Hugging Face), `pt/pt_BR/faber/medium` | Repositório de vozes MIT; dataset de fala **CC0** (OHF-Voice, `voice-datasets`); modelo é *fine-tune* da base `hifi_tts_92`, treinada no **Hi-Fi TTS** (OpenSLR SLR109, **CC BY 4.0 — exige atribuição**). **Não** é derivada do `en_US-lessac`. MODEL_CARD conferido (commit `97f21836` do repositório): "Dataset … License: CC0" e "Finetuned from the U.S. English hifi_tts_92 base model (… the voice of Cori Samuel, Hi-Fi TTS reader 92)"; exige Piper ≥ 1.5. SHA-256 do `.onnx` (fp32, 63.221.984 bytes) `75e913eb463db0b6ac7ddf68d3e4c9ac19ace36dc3b710a81039b448352b8ffc` | "Voz derivada do Hi-Fi TTS (Bakhturina et al., OpenSLR SLR109), CC BY 4.0" + dataset faber CC0 + aviso de modificação (int8), na tela de créditos do lab (com o MODEL_CARD e os links da licença CC BY 4.0, https://creativecommons.org/licenses/by/4.0/, e da página do SLR109) e no `NOTICE` |
| Vozes `pt_BR-cadu-medium` e `pt_BR-jeff-medium` (só `.int8.onnx` + `.onnx.json` + `MODEL_CARD`; o `.onnx` fp32 é baixado só como entrada da quantização e não vai para o APK) — **não versionadas** (L07b) | rhasspy/piper-voices (Hugging Face), `pt/pt_BR/cadu/medium` e `pt/pt_BR/jeff/medium`, mesmo commit `97f21836` | Repositório de vozes MIT; datasets **CC0** (OHF-Voice, `voice-datasets`); *fine-tune* da base `rdh` (nl_BE, um locutor flamengo, **CC0**, segundo o MODEL_CARD). MODEL_CARD: "Requires Piper 1.5 or higher" — `.onnx.json` conferido: `phoneme_type` espeak, `phoneme_id_map` **idêntico** ao da faber (166 entradas), `num_symbols` 256, 22.050 Hz, 1 locutor, `piper_version` 1.5.0: mesmo runner e mesmo G2P. SHA-256 fp32 (63.221.984 bytes): cadu `d5a662e3f606d5a49dd29ba9ce90c304ae45dd9543f8b0c773bcb0de282499de`, jeff `82ddcdb01a0342f078bd89ce2815eda27185818d15e15f06fb9a72ac3bce94e1` | Sem exigência (CC0); créditos na tela do lab e no `NOTICE` por cortesia, com aviso de modificação (int8) |
| Vozes **int8** (faber, cadu, jeff; 18.652.628/628/632 bytes) — geradas **no build** do `:lab:f0` por `scripts/voice/quantize_piper_int8.py` (quantização dinâmica do ONNX Runtime, pesos uint8) a partir do fp32 conferido; SHA-256 da saída conferido no build (faber `e2be5985…350a`, cadu `73049f90…addb`, jeff `5843075a…ef04`, completos em `lab/f0/build.gradle.kts`) | derivadas das vozes acima | mesma licença da voz de origem (faber: CC BY 4.0 da base Hi-Fi TTS; cadu/jeff: CC0) | como a voz de origem + "modificada: quantização int8" |
| Modelo `face_landmarker.task` (MediaPipe Face Landmarker, float16 v1; SHA-256 `64184e229b263107bc2b804c6625db1341ff2bb731874b0bcc2fe6544e0bc9ff`) — **não versionado**: baixado no build do `:lab:f0` e do `:app` e embutido nos dois APKs como asset | Google, `storage.googleapis.com/mediapipe-models/face_landmarker/face_landmarker/float16/1/face_landmarker.task` | Apache-2.0 (model card do MediaPipe Face Mesh V2 / Blendshape V2) | "MediaPipe Face Landmarker, Google (Apache-2.0)" na tela de créditos dos dois apps |
| `communication/data/palavras_pt_br.tsv` e `pares_pt_br.tsv` (contagens de palavras e de pares; as frases não são versionadas) — gerados por `scripts/dictionary/build_dictionary.py`, que confere o SHA-256 da entrada `bdabc8258ab0955aada07f75f31fae9fad8b1ca5d40899b92074610bb5aed13d` | Common Voice (Mozilla), `server/data/pt/sentence-collector.txt`, [commit `fc0a33a1`](https://raw.githubusercontent.com/common-voice/common-voice/fc0a33a13a06138ba1b2e065160968364551a465/server/data/pt/sentence-collector.txt); palavras e frases complementares escritas neste projeto (MIT) | **CC0-1.0** | não exigida; crédito por cortesia: "Frases do Common Voice, da Mozilla e colaboradores" |
| `g2p/data/lexicon_pt_br.tsv`, `g2p/testdata/regression_pt_br.tsv` | escritos à mão neste projeto (sem espeak-ng) | MIT (do projeto) | — |

## Apenas em build/teste (fora do binário)

| Componente | Versão | Licença |
| :--- | :--- | :--- |
| Gradle | 9.8.1 | Apache-2.0 |
| Android Gradle Plugin | 9.4.0 | Apache-2.0 |
| kotlin-test | 2.5.0 | Apache-2.0 |
| kotlin-test-junit (com JUnit 4, EPL-1.0) | 2.5.0 | Apache-2.0 |
| Compose ui-test (`org.jetbrains.compose.ui:ui-test` 1.13.0; `androidx.compose.ui:ui-test` pelo BOM) | ver nome | Apache-2.0 |
| Robolectric (com os JARs `android-all` que ele baixa no teste, Apache-2.0) | 4.18.1 | MIT |
| kotlinx-coroutines-test | 1.11.0 | Apache-2.0 |
| Ferramentas da quantização int8 das vozes (venv no build do `:lab:f0`, versões fixadas com hash em `scripts/voice/requirements-quant.txt`): onnxruntime (Python) 1.28.0, onnx 1.24.0, numpy 2.5.5, ml_dtypes 0.7.0, protobuf 7.37.1, flatbuffers 26.12.11, packaging 26.4 | ver arquivo | MIT; Apache-2.0; BSD-3-Clause (+ partes 0BSD/MIT/Zlib/CC0); Apache-2.0; BSD-3-Clause; Apache-2.0; Apache-2.0 OR BSD-2-Clause |
| Mapa padrão de fonemas do Piper (`DEFAULT_PHONEME_ID_MAP`, piper-phonemize), reconstruído em `SyntheticPiperPhonemeIdMap` (só teste) | — | MIT |
