#!/usr/bin/env bash
# Testa scripts/check-source-rules com violações plantadas numa pasta temporária (sem Gradle; nada versionado muda).
set -uo pipefail
SCRIPT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/../check-source-rules"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
POINT=app/src/main/kotlin/io/github/takeshinishikawa/comunicador/AppGraph.kt
IMPORT='import android.util.Log'
CALL='        Log.i("Comunicador", "${code.code} $v1 $v2 $v3")'
LOG='log fora do SafeLog'
API='com declaração pública'
ENGINE=vision/src/androidMain/kotlin/Engine.kt
fails=0

plant() { mkdir -p "$TMP/$(dirname "$1")"; printf '%s\n' "$2" > "$TMP/$1"; } # arquivo, conteúdo

plant_base() { # o que tem de passar
  plant "$POINT" "$IMPORT"$'\n'"$CALL"
  plant app/src/test/kotlin/A.kt 'println("x")'
  plant app/src/testDebug/kotlin/A.kt 'println("x")'
  plant gaze/src/commonTest/kotlin/A.kt 'println("x")'
  plant safety/src/androidHostTest/kotlin/A.kt 'e.printStackTrace()'
  plant lab/f0/src/main/kotlin/A.kt 'Log.d("lab", "x")'
  plant tools/replay/src/jvmMain/kotlin/A.kt 'println("x")'
  plant core/testing/src/commonMain/kotlin/A.kt 'println("x")'
  plant app/build/generated/A.kt 'println("x")'
  plant 'app/src/main/kotlin/Com espaço.kt' $'/* println("x")\n Log.d("x") */ // System.out\nval a = footprint(1) + listOf(1).map(::printed) + sprint(2) + viewLog.size + Login.open()'
  plant "$ENGINE" $'import androidx.camera.core.ImageProxy\n/** Um quadro.\n * class Publica */\n@OptIn(X::class) internal class Engine(\n    val a: Int,\n) {\n    fun submit(image: ImageProxy) {\n        val s = "}"\n        val c = \'}\'\n    }\n}\nprivate fun ImageProxy.width() = 1\ninternal enum class E { A }'
  plant vision/src/androidMain/kotlin/com/google/android/datatransport/T.kt $'// chamado por com.google.mediapipe.x\n/* ImageProxy */\nclass Publica'
  plant vision/src/androidHostTest/kotlin/T.kt $'import com.google.mediapipe.x\nclass T'
  plant vision/src/commonMain/kotlin/Pub.kt $'import android.media.ImageReader\nclass CameraFeatureSource'
}

plant_base; BASE="$(mktemp -d)"; trap 'rm -rf "$TMP" "$BASE"' EXIT
cp -r "$TMP/." "$BASE"
base() { rm -rf "${TMP:?}"/*; cp -r "$BASE/." "$TMP"; }

passes() { # descrição
  local out code; out="$("$SCRIPT" "$TMP" 2>&1)"; code=$?
  if [ "$code" -eq 0 ]; then echo "ok - $1"; else echo "FALHOU - $1 (código $code): $out"; fails=1; fi
}

rejects() { # mensagem, arquivo, linha acusada (última do conteúdo), linhas antes dela: reprova só essa linha
  local out code n=1 content="$3"
  base
  if [ -n "${4:-}" ]; then content="$4"$'\n'"$3"; n="$(wc -l <<<"$content")"; fi
  plant "$2" "$content"
  out="$("$SCRIPT" "$TMP" 2>&1)"; code=$?
  if [ "$code" -ne 0 ] && grep -qF "$1" <<<"$out" && grep -qxF "  $2:$n:$3" <<<"$out" && [ "$(grep -c '^  ' <<<"$out")" -eq 1 ]
  then echo "ok - reprova $2: $3"
  else echo "FALHOU - reprova $2: $3 (código $code): $out"; fails=1; fi
}

passes "ponto único, testes, lab, ferramentas, gerado, comentários e arquivos internos de :vision passam"

# 1. Cada forma de escrever no log, e cada tipo de lugar.
A=app/src/main/kotlin/A.kt
rejects "$LOG" $A 'import android.util.Log as L'
rejects "$LOG" $A 'Log.d("x", frase)'
rejects "$LOG" $A 'frases.forEach(Log::d)'
rejects "$LOG" $A '    Log'
rejects "$LOG" $A 'android.util.Log.wtf("x", frase)'
rejects "$LOG" $A 'print(frase)'
rejects "$LOG" $A '    println(frase)'
rejects "$LOG" $A 'frases.forEach(::println)'
rejects "$LOG" $A 'e.printStackTrace()'
rejects "$LOG" $A 'System.out.write(1)'
rejects "$LOG" $A 'System.err.write(1)'
rejects "$LOG" $A 'import java.util.logging.Logger'
rejects "$LOG" app/src/main/java/A.java 'System.out.println(x);'
rejects "$LOG" app/src/debug/kotlin/A.kt 'println(x)'
rejects "$LOG" app/src/main/kotlin/build/A.kt 'println(x)'
rejects "$LOG" app/src/main/kotlin/test/A.kt 'println(x)'
rejects "$LOG" data/src/commonMain/kotlin/A.kt 'println(x)'
rejects "$LOG" ui/screens/src/androidMain/kotlin/A.kt 'println(x)'
rejects "$LOG" novo/src/main/kotlin/A.kt 'println(x)'
# O que parece comentário dentro de aspas não esconde o resto.
rejects "$LOG" $A 'open("https://x"); println(x)'
rejects "$LOG" $A 'println(x)' 'val tipo = "image/*"'
rejects "$LOG" $A 'println(x)' $'val t = """\n/* "\n"""'

# A linha permitida: só no AppGraph.kt, só como está e só uma vez.
rejects "$LOG" $A "$IMPORT"
rejects "$LOG" $A "$CALL"
rejects "$LOG" outro/"$POINT" "$CALL"
rejects "$LOG" "$POINT" '        Log.i("Comunicador", "${code.code} $v1 $v2 $v3 $frase")' "$IMPORT"
rejects "$LOG" "$POINT" '        Log.d("Comunicador", "${code.code} $v1 $v2 $v3")' "$IMPORT"
rejects "$LOG" "$POINT" "$CALL; println(frase)" "$IMPORT"
rejects "$LOG" "$POINT" "$CALL" "$IMPORT"$'\n'"$CALL"

# 2. Declaração pública em arquivo de :vision que usa o quadro ou o MediaPipe.
MP='import com.google.mediapipe.framework.image.MPImage'
for d in 'class P' 'public class P' 'data class P(val a: MPImage)' 'interface P' 'fun interface P' 'object P' 'enum class P { A }' \
  'fun p(a: MPImage) = 1' 'fun <T> p() = 1' 'suspend fun p() = 1' 'val p: MPImage? = null' 'lateinit var p: MPImage' \
  'typealias P = MPImage' '@Keep class P' '@OptIn(X::class) class P' 'class P { internal val a = 1 }'; do
  rejects "$API" "$ENGINE" "$d" "$MP"
done
rejects "$API" "$ENGINE" 'fun p(a: ImageProxy) = 1' 'import androidx.camera.core.*'
rejects "$API" "$ENGINE" 'var onFrame: ((Bitmap) -> Unit)? = null' 'import android.graphics.Bitmap'
rejects "$API" "$ENGINE" 'fun p(a: Image) = 1' 'import android.media.Image'
rejects "$API" "$ENGINE" 'class P' "$MP"$'\ninternal class A {\n    val s = "{"\n}\n'
rejects "$API" vision/src/jvmMain/kotlin/A.kt 'class P' "$MP"
rejects "$API" vision/src/androidMain/java/A.java 'public final class P {}' "$MP;"

rm -rf "${TMP:?}"/*
empty() { # descrição, trecho
  local out; if out="$("$SCRIPT" "$TMP" 2>&1)" || ! grep -qF "$2" <<<"$out"; then echo "FALHOU - $1: $out"; fails=1; else echo "ok - $1"; fi
}
empty "raiz sem código falha" "nenhum arquivo de código em $TMP/vision"
plant app/src/main/kotlin/A.kt 'val a = 1'
empty "raiz sem vision/ falha" "nenhum arquivo de código em $TMP/vision"

exit "$fails"
