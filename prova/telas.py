"""Que telas de voz o Android abre. Sem o app."""
import re, subprocess, time
def sh(c, t=60):
    r = subprocess.run(["adb", "shell", c], capture_output=True, timeout=t); return (r.stdout + r.stderr).decode("utf-8", "replace").replace("\r", "")
def dump():
    for _ in range(4):
        sh("rm -f /sdcard/u.xml"); sh("uiautomator dump /sdcard/u.xml"); x = sh("cat /sdcard/u.xml")
        if "<hierarchy" in x: return x
        time.sleep(1)
    return ""
def textos(x=None): return [t for p in re.findall(r'text="([^"]*)"[^>]*content-desc="([^"]*)"', x or dump()) for t in p if t][:60]
def top():
    m = re.search(r"(?:topResumedActivity|mResumedActivity|ResumedActivity)\S*\s*ActivityRecord\{\S+ \S+ (\S+)", sh("dumpsys activity activities")); return m.group(1) if m else "?"
def toca(rotulo):
    for n in re.findall(r"<node[^>]*>", dump()):
        if 'text="%s' % rotulo in n or 'content-desc="%s' % rotulo in n:
            a, b, c, d = map(int, re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', n).groups()); sh("input tap %d %d" % ((a + c) // 2, (b + d) // 2)); time.sleep(5); return True
    return False
def abre(nome, cmd):
    sh("am force-stop com.android.settings"); sh("input keyevent HOME"); time.sleep(2); sh("logcat -c")
    print("\n==", nome, "|", sh(cmd).strip()[-300:])
    for s in (1, 2, 5): time.sleep(s); print("  topo:", top())
    print("  textos:", textos(), flush=True)
    print("  log:", [l[-200:] for l in sh("logcat -d -b main,system,crash").splitlines() if re.search(r"ActivityTaskManager: (START|Displayed|Force)|ActivityManager: (START|Displayed)|FATAL|tts.*(Exception|ERROR)", l)][:8])
fim = time.time() + 120; seguidos = 0  # a troca de idioma reinicia o Android: espera assentar
while time.time() < fim and seguidos < 8:
    seguidos = seguidos + 1 if "Error" not in sh("service check activity") and "found" in sh("service check package") and "not found" not in sh("service check package") and sh("getprop sys.boot_completed").strip() == "1" else 0
    time.sleep(3)
print("sdk", sh("getprop ro.build.version.sdk").strip(), "locale", sh("getprop persist.sys.locale").strip())
I = "am start -a android.speech.tts.engine.INSTALL_TTS_DATA -p com.google.android.tts"; S = "am start -a com.android.settings.TTS_SETTINGS"
abre("baixar voz", I); abre("baixar voz, de novo", I)
abre("ajustes de voz", S)
if toca("Configurações") or toca("Settings"):
    print("  engrenagem:", top(), textos())
    if toca("Instalar dados de voz") or toca("Install voice data"): print("  instalar:", top(), textos())
sh("pm disable-user --user 0 com.google.android.tts"); time.sleep(3)
abre("ajustes de voz, sem motor", S)
sh("pm enable com.google.android.tts")
