#!/usr/bin/env bash
# Prova que as regras de build reprovam: planta violações por init script do Gradle (-I),
# em pasta temporária (nada versionado muda), e exige a mensagem certa de cada uma, não só o código de saída.
# Uso: build-rules-test.sh modulos
set -uo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
fails=0

run() { out="$(cd "$ROOT" && ./gradlew --console=plain "$@" 2>&1)"; code=$?; }
expect() { # descrição, trecho exato da mensagem
  if [ "$code" -ne 0 ] && grep -qF -- "$2" <<<"$out"; then echo "ok - $1"; grep -m1 -F -- "$2" <<<"$out"
  else echo "FALHOU - $1 (código $code): faltou \"$2\""; fails=1; fi
}
reject() { # descrição, trecho que não pode aparecer entre os erros
  if ! grep -qF -- "  - " <<<"$out" || grep -qF -- "  - $2" <<<"$out"; then echo "FALHOU - $1"; fails=1; else echo "ok - $1"; fi
}
pass() { if [ "$code" -eq 0 ]; then echo "ok - $1"; else echo "FALHOU - $1 (código $code): $(tail -n 40 <<<"$out")"; fails=1; fi; }

test_modules() {
  run help
  pass "módulos como estão no repositório passam"

  mkdir -p "$TMP/novo"; echo > "$TMP/novo/build.gradle"
  cat > "$TMP/modulos.gradle" <<EOF
settingsEvaluated { s -> s.include(':novo'); s.project(':novo').projectDir = new File('$TMP/novo') }
beforeProject { p ->
  if (p.path == ':tools:replay' && gradle.ext['comunicador.hasAndroidSdk'])
    p.pluginManager.withPlugin('org.jetbrains.kotlin.multiplatform') { p.pluginManager.apply('com.android.kotlin.multiplatform.library') }
}
afterProject { p ->
  def lib = { conf, dep -> p.dependencies.add(conf, dep) }
  def mod = { conf, path -> p.dependencies.add(conf, p.dependencies.project(path: path)) }
  if (p.path == ':core') { mod('commonMainImplementation', ':gaze'); lib('commonMainImplementation', 'androidx.room:room-runtime:2.8.0') }
  if (p.path == ':gaze') {
    mod('commonMainImplementation', ':core:testing')
    mod('commonTestImplementation', ':tools:replay')
    lib('commonMainImplementation', 'androidx.camera:camera-core:1.7.0')
    lib('commonMainImplementation', 'com.microsoft.onnxruntime:onnxruntime-android:1.28.0')
    if (p.rootProject.findProject(':lab:f0')) mod('commonMainImplementation', ':lab:f0')
  }
  if (p.path == ':vision') lib('androidMainApi', 'com.google.mediapipe:tasks-vision:0.10.35')
}
EOF
  run -I "$TMP/modulos.gradle" help
  expect "módulo fora da lista" ":core: 'commonMainImplementation' depende de :gaze: fora da lista permitida (permitidos: nenhum)"
  expect "módulo novo sem linha na lista" ":novo: módulo sem linha na lista permitida"
  expect ":core:testing em configuração que não é de teste" ":gaze: 'commonMainImplementation' depende de :core:testing: fixtures de teste só em"
  expect "dependência de :tools:*" ":gaze: 'commonTestImplementation' depende de :tools:replay: ferramentas (:tools:*) ficam fora"
  expect "CameraX fora de :vision" ":gaze: 'commonMainImplementation' depende de androidx.camera:camera-core: só :vision pode usar"
  expect "ONNX Runtime fora de :voice" ":gaze: 'commonMainImplementation' depende de com.microsoft.onnxruntime:onnxruntime-android: só :voice pode usar"
  expect "Room fora de :data" ":core: 'commonMainImplementation' depende de androidx.room:room-runtime: só :data pode usar"
  reject ":core:testing em configuração de teste continua permitido" ":gaze: 'commonTestImplementation' depende de :core:testing"
  if grep -qF "Android SDK não encontrado" <<<"$out"; then
    echo "pulado (sem Android SDK) - :lab:*, MediaPipe como api e plugin Android em :tools:*"; return
  fi
  expect "dependência de :lab:*" ":gaze: 'commonMainImplementation' depende de :lab:f0: nenhum módulo pode depender de :lab:*"
  expect "MediaPipe como api" ":vision: 'androidMainApi' depende de com.google.mediapipe:tasks-vision: com.google.mediapipe não pode ser 'api'"
  expect "plugin Android em :tools:*" ":tools:replay: ferramentas (:tools:*) não podem aplicar o plugin Android 'com.android.kotlin.multiplatform.library'"
}

test_modules
exit "$fails"
