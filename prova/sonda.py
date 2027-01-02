"""Há TalkBack na imagem? O que ele registra? Uso: sonda.py <apk>."""
import sys
sys.argv = sys.argv[:2]
exec(open("prova/base.py", encoding="utf-8").read())
print("API", API, "imagem", sh("getprop ro.product.name").strip(), sh("getprop ro.build.fingerprint").strip())
print("PACOTES", sh("pm list packages | grep -iE 'talkback|marvin|accessib|tts'"))
print("SERVICOS", sh("dumpsys accessibility | head -60")[:2500])
TB = "com.google.android.marvin.talkback/com.google.android.marvin.talkback.TalkBackService"
if "marvin.talkback" in sh("pm list packages"):
    print("VERSAO", sh("dumpsys package com.google.android.marvin.talkback | grep -m1 versionName"))
    subprocess.run(["adb", "install", "-r", "-t", "-g", sys.argv[1]], capture_output=True)
    abre_limpo(); time.sleep(6); entra(); entra()
    sh("settings put secure enabled_accessibility_services " + TB); sh("settings put secure accessibility_enabled 1"); time.sleep(12)
    print("TOPO", top()); foto("tb-ligado-%s" % API)
    sh("input keyevent BACK"); time.sleep(3); print("TOPO", top()); abre(); time.sleep(4); foto("tb-app-%s" % API)
    sh("logcat -c"); sh("input tap 200 1200"); time.sleep(1)
    print("AUDIO", [l.strip()[:200] for l in sh("dumpsys audio").splitlines() if "AudioPlaybackConfiguration" in l and "started" in l])
    time.sleep(2); foto("tb-toque-%s" % API)
    o = sh("logcat -d"); print("LOG\n" + "\n".join(l[:220] for l in o.splitlines() if re.search("(?i)talkback|speech|tts|utter", l))[:5000])
    print("ENGINE", sh("settings get secure tts_default_synth"))
