#!/usr/bin/env bash
set -uo pipefail
PKG=io.github.takeshinishikawa.comunicador.lab.f0
export PATH="$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$PATH"
CT="$(dirname "$(find "$ANDROID_HOME/cmdline-tools" -name avdmanager | head -1)")"
export ANDROID_AVD_HOME="$HOME/.android/avd"; mkdir -p "$ANDROID_AVD_HOME"
IMG='system-images;android-34;default;x86_64'
(yes || true) | "$CT/sdkmanager" --install emulator platform-tools "$IMG" > "/tmp/sdk.log" 2>&1; tail -2 "/tmp/sdk.log"
echo no | "$CT/avdmanager" create avd -n p -k "$IMG" -d pixel_5 --force
CFG="$(find "$HOME" -path '*p.avd/config.ini' 2>/dev/null | head -1)"
printf 'hw.camera.front=emulated\nhw.camera.back=emulated\nhw.ramSize=4096\ndisk.dataPartition.size=6G\n' >> "$CFG"
nohup emulator -avd p -no-window -no-audio -no-boot-anim -no-snapshot -gpu swiftshader_indirect -camera-front emulated -camera-back emulated > "/tmp/emu.log" 2>&1 &
for _ in $(seq 100); do [ "$(timeout 10 adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && break; sleep 3; done
[ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = 1 ] || { echo "EMU ab não subiu"; tail -40 "/tmp/emu.log"; exit 1; }
echo "EMU ab no ar: API $(adb shell getprop ro.build.version.sdk) $(adb shell getprop ro.product.cpu.abi)"
adb root; sleep 3; adb wait-for-device

one() { # rotulo apk
  adb uninstall $PKG > /dev/null 2>&1; adb install -g "$2" > /dev/null || exit 1
  adb shell am start -W -n "$PKG/.MainActivity" > /dev/null; sleep 25
  for i in 1 2 3 4 5; do sleep 8; adb shell uiautomator dump /sdcard/d.xml > /dev/null 2>&1
    adb shell cat /sdcard/d.xml | grep -oE 'text="fps [0-9][^"]*"' | head -1 | sed "s/^/AB $1 /"; done
  adb shell am force-stop $PKG; sleep 5
}
one aquece "$1"
for r in 1 2 3; do one "base r$r" "$1"; one "head r$r" "$2"; one "head r$r" "$2"; one "base r$r" "$1"; done
adb emu kill || true
