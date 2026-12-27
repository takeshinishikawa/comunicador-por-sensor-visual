#!/usr/bin/env bash
# Testa scripts/check-face-points com violações plantadas numa pasta temporária (sem Gradle; nada versionado muda).
set -uo pipefail
SCRIPT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/../check-face-points"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
fails=0

plant() { mkdir -p "$TMP/$(dirname "$1")"; printf '%s\n' "$2" > "$TMP/$1"; } # arquivo, conteúdo

base() { # o que tem de passar: a ponte, o Lab, o leitor e as listas de módulos
  rm -rf "${TMP:?}"/*
  plant vision/src/commonMain/kotlin/lab/LabFacePoints.kt 'class LabFacePoints'
  plant lab/f0/src/main/kotlin/Rec.kt 'source.facePointsListener = { p: LabFacePoints -> }'
  plant lab/f0/build.gradle.kts 'kotlin.srcDir("src/recording/kotlin")'
  plant tools/replay/build.gradle.kts 'jvmMain { kotlin.srcDir(rootProject.file("lab/f0/src/recording/kotlin")) }'
  plant settings.gradle.kts 'include(":lab:f0")'
  plant gradle/module-rules.gradle.kts '":lab:f0" to setOf(":core", ":vision"),'
  plant app/build.gradle.kts '    // Um APK por ABI, como no :lab:f0 (lab/f0/build.gradle.kts).'
  plant app/src/main/kotlin/Ok.kt 'val label = collaborate("syllab/x")'
  plant app/build/generated/Copy.kt 'LabFacePoints'
}

passes() { # descrição
  local out code; out="$("$SCRIPT" "$TMP" 2>&1)"; code=$?
  if [ "$code" -eq 0 ]; then echo "ok - $1"; else echo "FALHOU - $1 (código $code): $out"; fails=1; fi
}

rejects() { # arquivo, conteúdo: sozinho sobre a base, reprova nomeando arquivo e linha
  local out code
  base; plant "$1" "$2"
  out="$("$SCRIPT" "$TMP" 2>&1)"; code=$?
  if [ "$code" -ne 0 ] && grep -qF "  $1:1:$2" <<<"$out" && [ "$(grep -c '^  ' <<<"$out")" -eq 1 ]; then echo "ok - reprova $1: $2"
  else echo "FALHOU - reprova $1: $2 (código $code): $out"; fails=1; fi
}

base; passes "a ponte, o Lab, o leitor (lab/f0/src/recording/kotlin) e as listas de módulos passam"

# 1. Nome citado fora de vision/ e lab/f0/, em cada tipo de arquivo.
rejects app/src/main/kotlin/A.kt 'import io.github.takeshinishikawa.comunicador.vision.lab.LabFacePoints'
rejects app/src/main/kotlin/A.kt '@OptIn(LabFacePointsApi::class)'
rejects app/src/main/kotlin/A.kt 'camera.facePointsListener = null'
rejects app/src/main/java/A.java 'camera.setFacePointsListener(null);'
rejects app/src/main/kotlin/build/A.kt 'val p: LabFacePoints'
rejects app/build.gradle.kts 'freeCompilerArgs.add("-opt-in=x.LabFacePointsApi")'
rejects tools/replay/src/jvmMain/kotlin/A.kt 'val p: LabFacePoints'
rejects core/vision/A.kt 'val p: LabFacePoints'
rejects lab/f1/src/A.kt 'val p: LabFacePoints'
rejects gradle/libs.versions.toml 'x = "LabFacePoints"'
rejects gradle.properties 'x=LabFacePoints'

# 2. Pasta do laboratório como fonte de outro módulo.
rejects app/build.gradle.kts 'kotlin.srcDir("../lab/f0/src/recording/kotlin")'
rejects app/build.gradle.kts 'kotlin.srcDir(rootProject.file("lab/f0/src/recording/kotlin"))'
rejects app/build.gradle.kts 'kotlin.srcDir("$rootDir/lab/f0/src/recording/kotlin")'
rejects app/build.gradle.kts 'kotlin.srcDir(rootDir.resolve("lab").resolve("f0"))'
rejects app/build.gradle.kts 'kotlin.srcDir(project(":lab:f0").file("src/recording/kotlin"))'
rejects app/build.gradle.kts '    *arrayOf("../lab/f0/src/recording/kotlin"))'
rejects app/build.gradle.kts '    * file("../lab/f0/src/recording/kotlin")'
rejects build.gradle.kts 'subprojects { file("lab/f0/src") }'
rejects gaze/build.gradle "srcDir '../lab/f0/src/recording/kotlin'"
rejects settings.gradle.kts 'project(":app").projectDir = file("lab/f0")'

rm -rf "${TMP:?}"/*
if "$SCRIPT" "$TMP" >/dev/null 2>&1; then echo "FALHOU - raiz sem código passou"; fails=1; else echo "ok - raiz sem código falha"; fi

exit "$fails"
