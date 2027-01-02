#!/usr/bin/env bash
# Testa scripts/check-apk-size com arquivos esparsos numa pasta temporária (sem Gradle; não ocupam disco).
set -uo pipefail
SCRIPT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/../check-apk-size"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
fails=0

check() { # descrição, código esperado, trecho exigido, depois pares arquivo tamanho
  local what="$1" want="$2" text="$3" out code; shift 3
  rm -rf "$TMP/apk dir"; mkdir -p "$TMP/apk dir/debug"
  while [ $# -gt 0 ]; do truncate -s "$2" "$TMP/apk dir/debug/$1"; shift 2; done
  out="$("$SCRIPT" "$TMP/apk dir" 2>&1)"; code=$?
  if [ "$code" -eq "$want" ] && grep -qF -- "$text" <<<"$out"; then echo "ok - $what"
  else echo "FALHOU - $what (código $code): $out"; fails=1; fi
}

V8=app-arm64-v8a-debug.apk V7=app-armeabi-v7a-debug.apk
check "as duas ABIs no limite passam" 0 "OK: " $V8 50000000 $V7 50000000
check "o tamanho vira anotação" 0 "::notice title=Tamanho do APK::$V8: 35300000 bytes" $V8 35300000 $V7 1
check "1 byte acima em arm64 reprova" 1 "ERRO: $V8 tem 50000001 bytes" $V8 50000001 $V7 1
check "1 byte acima em armeabi reprova" 1 "ERRO: $V7 tem 50000001 bytes" $V8 1 $V7 50000001
check "o que passa do limite também é anotado" 1 "::notice title=Tamanho do APK::$V8: 50000001 bytes" $V8 50000001 $V7 1
check "APK de outro tipo acima do limite reprova" 1 "ERRO: app-universal.apk tem 50000001 bytes" $V8 1 $V7 1 app-universal.apk 50000001
check "falta arm64" 1 "nenhum APK arm64-v8a" $V7 1
check "falta armeabi" 1 "nenhum APK armeabi-v7a" $V8 1
check "nenhum APK" 1 "nenhum APK arm64-v8a"
if "$SCRIPT" "$TMP/nao-existe" >/dev/null 2>&1; then echo "FALHOU - pasta que não existe passou"; fails=1; else echo "ok - pasta que não existe reprova"; fi

exit "$fails"
