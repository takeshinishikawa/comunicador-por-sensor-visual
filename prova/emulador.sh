#!/usr/bin/env bash
# emulador.sh <variante> <apk> <saida>
set -uo pipefail
V="$1"; APK="$2"; O="$3"; PKG=io.github.takeshinishikawa.comunicador.lab.f0
export PATH="$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$PATH"
CT="$(dirname "$(find "$ANDROID_HOME/cmdline-tools" -name avdmanager | head -1)")"
export ANDROID_AVD_HOME="$HOME/.android/avd"; mkdir -p "$ANDROID_AVD_HOME"
IMG='system-images;android-34;default;x86_64'
(yes || true) | "$CT/sdkmanager" --install emulator platform-tools "$IMG" > "$O/sdk.log" 2>&1; tail -2 "$O/sdk.log"
echo no | "$CT/avdmanager" create avd -n p -k "$IMG" -d pixel_5 --force
CFG="$(find "$HOME" -path '*p.avd/config.ini' 2>/dev/null | head -1)"
printf 'hw.camera.front=emulated\nhw.camera.back=emulated\nhw.ramSize=4096\ndisk.dataPartition.size=6G\n' >> "$CFG"
nohup emulator -avd p -no-window -no-audio -no-boot-anim -no-snapshot -gpu swiftshader_indirect -camera-front emulated -camera-back emulated > "$O/emu.log" 2>&1 &
for _ in $(seq 100); do [ "$(timeout 10 adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && break; sleep 3; done
[ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = 1 ] || { echo "EMU $V não subiu"; tail -40 "$O/emu.log"; exit 1; }
echo "EMU $V no ar: API $(adb shell getprop ro.build.version.sdk) $(adb shell getprop ro.product.cpu.abi)"
adb root; sleep 3; adb wait-for-device
adb install -g "$APK" || exit 1
db() { # rótulo
  echo "DISCO $V $1"; adb shell "ls -la /data/data/$PKG /data/data/$PKG/databases /data/data/$PKG/no_backup 2>&1" | sed 's/^/  /'
  adb shell "for f in /data/data/$PKG/databases/*.events; do [ -f \$f ] && sqlite3 \$f 'select count(*) from events; select c.transport_name, e.num_attempts, length(e.payload), e.timestamp_ms from events e left join events e2 on 0 left join (select _id, backend_name as transport_name from transport_contexts) c on c._id=e.context_id limit 5; select transport_name, count(*) from events group by 1;' 2>&1; done" | sed 's/^/  SQL /'
}
echo "== $V app do lab"
adb logcat -c
adb shell am start -W -n "$PKG/.MainActivity" | sed 's/^/  /'
for i in 1 2 3 4 5 6; do
  sleep 12
  adb shell uiautomator dump /sdcard/d.xml > /dev/null 2>&1
  adb shell cat /sdcard/d.xml | grep -oE 'text="[^"]*(fps |em voo|erros|câmera:|ROSTO|falh|Falh|erro)[^"]*"' | sed "s/^/  PAINEL $V $i /"
  echo "  PID $V $i $(adb shell pidof $PKG)"
done
adb logcat -d > "$O/logcat-app.txt"
grep -aE 'FATAL|NoClassDefFound|AndroidRuntime|TransportRuntime|datatransport' "$O/logcat-app.txt" | cut -c1-260 | head -25 | sed "s/^/  LOG $V /"
db depois-do-app
adb shell input keyevent HOME; sleep 5; adb shell am force-stop $PKG
echo "== $V imagem fixa"
curl -fsS -o /tmp/portrait.jpg https://storage.googleapis.com/mediapipe-assets/portrait.jpg; sha256sum /tmp/portrait.jpg
adb push /tmp/portrait.jpg /data/local/tmp/portrait.jpg > /dev/null; adb shell chmod 644 /data/local/tmp/portrait.jpg
adb shell "run-as $PKG sh -c 'mkdir -p files; cat /data/local/tmp/portrait.jpg > files/portrait.jpg; ls -l files'"
adb logcat -c
adb shell am start -W -n "$PKG/io.github.takeshinishikawa.comunicador.vision.prova.ProvaActivity" | sed 's/^/  /'
for _ in $(seq 40); do sleep 3; adb logcat -d | grep -qaE 'PROVA *: FIM|FATAL EXCEPTION' && break; done
adb logcat -d > "$O/logcat-img.txt"
grep -aE 'PROVA|FATAL|NoClassDefFound|AndroidRuntime' "$O/logcat-img.txt" | cut -c1-260 | head -30 | sed "s/^/  LOG $V /"
adb exec-out run-as $PKG cat files/prova.txt > "$O/prova.txt" 2>/dev/null; wc -l "$O/prova.txt"
db depois-da-imagem
adb emu kill || true
