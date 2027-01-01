"""Que telas de voz o Android abre, e quais motores existem. Sem o app."""
import re, subprocess, time
def sh(c, t=60):
    r = subprocess.run(["adb", "shell", c], capture_output=True, timeout=t); return (r.stdout + r.stderr).decode("utf-8", "replace").replace("\r", "")
def textos():
    for _ in range(4):
        sh("rm -f /sdcard/u.xml"); sh("uiautomator dump /sdcard/u.xml"); x = sh("cat /sdcard/u.xml")
        if "<hierarchy" in x:
            return [t for p in re.findall(r'text="([^"]*)"[^>]*content-desc="([^"]*)"', x) for t in p if t][:45]
        time.sleep(1)
    return ["<sem dump>"]
def top():
    m = re.search(r"(?:topResumedActivity|mResumedActivity|ResumedActivity)\S*\s*ActivityRecord\{\S+ \S+ (\S+)", sh("dumpsys activity activities")); return m.group(1) if m else "?"
def abre(nome, cmd, espera=8):
    sh("input keyevent HOME"); time.sleep(2)
    print("\n==", nome, "\n$", cmd, "\n", sh(cmd).strip()[-400:]); time.sleep(espera); print("topo:", top()); print("textos:", textos(), flush=True)
print("sdk", sh("getprop ro.build.version.sdk").strip(), "locale", sh("getprop persist.sys.locale").strip(), sh("getprop ro.product.locale").strip())
print("motores:", sh("cmd package query-services -a android.intent.action.TTS_SERVICE | grep -E 'packageName|name=' | sort -u"))
print("padrao:", sh("settings get secure tts_default_synth"))
print(sh("dumpsys package com.google.android.tts | grep -m2 -E 'versionName'"))
print(sh("dumpsys package com.google.android.tts | grep -A3 -E 'INSTALL_TTS_DATA|CHECK_TTS'"))
T = "android.speech.tts.engine."
abre("baixar voz", "am start -a %sINSTALL_TTS_DATA -p com.google.android.tts" % T, 12)
abre("ajustes de voz", "am start -a com.android.settings.TTS_SETTINGS")
abre("loja", "am start -a android.intent.action.VIEW -d 'market://details?id=com.google.android.tts'")
sh("pm disable-user --user 0 com.google.android.tts")
print("motores sem o Google:", sh("cmd package query-services -a android.intent.action.TTS_SERVICE | grep -E 'packageName' | sort -u"))
abre("baixar voz, Google desligado", "am start -a %sINSTALL_TTS_DATA -p com.google.android.tts" % T)
abre("ajustes de voz, sem motor", "am start -a com.android.settings.TTS_SETTINGS")
