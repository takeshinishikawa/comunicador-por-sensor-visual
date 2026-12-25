#!/usr/bin/env bash
# estatico.sh <árvore>: o que há de datatransport/firebase em cada APK
set -uo pipefail
BT="$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)"
AA="$(find "$ANDROID_HOME/cmdline-tools" -name apkanalyzer | head -1)"
P='com/google/android/datatransport|com/google/firebase'
for apk in "$1"/lab/f0/build/outputs/apk/debug/*.apk; do
  t="$(mktemp -d)"; unzip -qo "$apk" 'classes*.dex' 'lib/*' -d "$t"
  "$BT/dexdump" "$t"/classes*.dex | sed -nE "s/.*Class descriptor *: '(L[^']+)'.*/\1/p" | sort -u > "$t/def"
  "$BT/dexdump" -d "$t"/classes*.dex | grep -aoE "L($P)[^;<]*;" | sort -u > "$t/ref"
  grep -E "^L($P)" "$t/def" > "$t/deft"
  "$AA" manifest print "$apk" > "$t/manifest.xml"
  echo "ESTATICO $(basename "$apk") bytes=$(stat -c %s "$apk") dex=$(ls "$t"/classes*.dex | wc -l) classes=$(wc -l < "$t/def") definidas_telemetria=$(wc -l < "$t/deft") definidas_firebase=$(grep -c 'com/google/firebase' "$t/deft") referencias=$(wc -l < "$t/ref") referencias_sem_definicao=$(comm -13 "$t/def" "$t/ref" | wc -l) manifesto_datatransport=$(grep -c datatransport "$t/manifest.xml") manifesto_rede=$(grep -cE 'INTERNET|NETWORK_STATE' "$t/manifest.xml")"
  [ "$(wc -l < "$t/deft")" -lt 40 ] && sed 's/^/  DEF /' "$t/deft"
  comm -13 "$t/def" "$t/ref" | sed 's/^/  SEM_DEF /'
  grep datatransport "$t/manifest.xml" | sed 's/^ */  MANIFESTO /'
  echo "  NOMES_APK $(unzip -Z1 "$apk" | grep -iE 'datatransport|firebase|transport' | tr '\n' ' ')"
  for so in "$t"/lib/*/libmediapipe_tasks_jni.so; do echo "  NATIVO $(strings "$so" | grep -icE 'datatransport|firebaselogging|clearcut|play\.googleapis') ocorrências"; done
  scripts/check-licenses --apk "$apk" 2>&1 | cut -c1-120 | sed 's/^/  CHECK_APK_DO_HEAD /'
  cp "$t/def" "$OUT/def-$(basename "$apk" .apk).txt"
done
