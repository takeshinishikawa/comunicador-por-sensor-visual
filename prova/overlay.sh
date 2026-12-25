#!/usr/bin/env bash
# overlay.sh <árvore> <dir prova>: x86_64 no split + ProvaActivity
set -euo pipefail
cd "$1"
sed -i 's/include("arm64-v8a", "armeabi-v7a")/include("arm64-v8a", "armeabi-v7a", "x86_64")/' lab/f0/build.gradle.kts
grep -q x86_64 lab/f0/build.gradle.kts
mkdir -p vision/src/androidMain/kotlin/io/github/takeshinishikawa/comunicador/vision/prova
cp "$2/ProvaActivity.kt" vision/src/androidMain/kotlin/io/github/takeshinishikawa/comunicador/vision/prova/
sed -i 's#</manifest>#<application><activity android:name="io.github.takeshinishikawa.comunicador.vision.prova.ProvaActivity" android:exported="true"/></application></manifest>#' vision/src/androidMain/AndroidManifest.xml
