#!/usr/bin/env bash
# Testa scripts/check-permissions com fixtures (sem Gradle).
set -uo pipefail
DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
SCRIPT="$DIR/../check-permissions"
FIX="$DIR/fixtures"
fails=0

out="$("$SCRIPT" --manifest "$FIX/AndroidManifest-internet.xml" --module :lab:f0 2>&1)"; code=$?
if [ "$code" -ne 0 ] && grep -qF "android.permission.INTERNET não permitida em :lab:f0" <<<"$out"; then
  echo "ok - fixture com INTERNET falha nomeando a permissão"
else
  echo "FALHOU - fixture com INTERNET (código $code): $out"; fails=1
fi

out="$("$SCRIPT" --manifest "$FIX/AndroidManifest-ok.xml" --module :lab:f0 2>&1)"; code=$?
if [ "$code" -eq 0 ]; then
  echo "ok - fixture permitida passa"
else
  echo "FALHOU - fixture permitida (código $code): $out"; fails=1
fi

out="$("$SCRIPT" --manifest "$FIX/AndroidManifest-foreign-dynamic.xml" --module :lab:f0 2>&1)"; code=$?
if [ "$code" -ne 0 ] && grep -qF "com.example.other.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION não permitida em :lab:f0" <<<"$out"; then
  echo "ok - DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION com prefixo de outro package falha"
else
  echo "FALHOU - DYNAMIC_RECEIVER de outro package (código $code): $out"; fails=1
fi

out="$("$SCRIPT" --manifest "$FIX/AndroidManifest-ok.xml" --module :sem:lista 2>&1)"; code=$?
if [ "$code" -ne 0 ] && grep -qF "não tem lista permitida" <<<"$out"; then
  echo "ok - módulo sem lista permitida falha"
else
  echo "FALHOU - módulo sem lista (código $code): $out"; fails=1
fi

exit "$fails"
