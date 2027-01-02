"""O que o TalkBack de verdade fala nas telas do cuidador. Uso: ouvir.py <apk>. Precisa de imagem com root (google_apis)."""
import sys
exec(open("prova/base.py", encoding="utf-8").read())
TBP = "com.google.android.marvin.talkback"; TB = TBP + "/" + TBP + ".TalkBackService"
def adb(*a): return subprocess.run(["adb", *a], capture_output=True, text=True, timeout=60).stdout.strip()
print("ROOT", adb("root")); time.sleep(4); adb("wait-for-device"); print(sh("id")[:60], API)
print(adb("install", "-r", "-t", "-g", sys.argv[1])[-40:])
sh("settings put global window_animation_scale 0")
def liga():
    sh("settings put secure enabled_accessibility_services " + TB); sh("settings put secure accessibility_enabled 1"); time.sleep(7)
    if "MainActivity" not in top(): sh("input keyevent BACK"); time.sleep(2)
    if "MainActivity" not in top(): abre(); time.sleep(3)
def desliga(): sh("settings put secure accessibility_enabled 0"); sh("settings delete secure enabled_accessibility_services"); time.sleep(2)
# Uma vez, para criar as preferências e sumir o tutorial; depois, registro completo.
sh("am force-stop " + P); liga(); desliga()
d = "/data/user_de/0/%s/shared_prefs" % TBP; print("PREFS", sh("ls %s" % d))
f = d + "/" + TBP + "_preferences.xml"; x = sh("cat " + f); print(x[:700])
novo = '<string name="pref_log_level">2</string><string name="pref_log_level_key">2</string><boolean name="pref_tts_overlay" value="true" /><boolean name="pref_tts_overlay_key" value="true" />'
sh("am force-stop " + TBP)
open("p.xml", "w").write(x.replace("</map>", novo + "</map>") if "</map>" in x else "<map>" + novo + "</map>")
adb("push", "p.xml", "/data/local/tmp/p.xml"); sh("cat /data/local/tmp/p.xml > " + f); sh("setprop log.tag.talkback VERBOSE")
CRU = [3]
def ouve(nome, acao, seg=5):
    sh("logcat -G 8M"); sh("logcat -c"); acao(); juntos = []; fim = time.time() + seg
    while time.time() < fim:
        u = set(re.findall(r"usage=USAGE_(\w+)", "\n".join(l for l in sh("dumpsys audio").splitlines() if "AudioPlaybackConfiguration" in l and "state:started" in l)))
        juntos.append("+".join(sorted(u)) or "-")
    pt = sh("pidof " + TBP).split(); o = sh("logcat -d").splitlines()
    l = [x for x in o if pt and len(x.split()) > 2 and x.split()[2] in pt]
    fala = [re.sub(r"^\S+ (\S+) +\d+ +\d+ ", r"\1 ", x)[:260] for x in l if re.search(r"(?i)speak|outputting|text=|utteranc|announce", x)]
    print("\n@@ %s | sons: %s" % (nome, " > ".join(k for i, k in enumerate(juntos) if i == 0 or k != juntos[i - 1])))
    print("   motor:", [x.split()[1] for x in o if "Synthesis request" in x], "| linhas do TalkBack:", len(l))
    if CRU[0] > 0: CRU[0] -= 1; print("\n".join("   CRU " + x[:260] for x in l[:60]))
    for x in fala[:25]: print("   ", x)
def toque(p): return lambda: sh("input tap %d %d" % p)
def duplo(p): return lambda: sh("input tap %d %d; input tap %d %d" % (p + p))
def onde(rx, t): 
    a = acha(rx, t, 0); return a[1] if a else None
abre_limpo(); time.sleep(6); entra(); entra(); time.sleep(1)
frases = tela(); print("FRASES", frases)
toca("^Ritmo$"); time.sleep(1.5); ritmo_ = tela(); print("RITMO", ritmo_)
toca("^Editar frases$"); time.sleep(1.5); ed = tela(); print("EDITOR", ed)
abrir = acha("^Abrir ", ed, 0); sh("input tap %d %d" % abrir[1]); time.sleep(1.5); grupo = tela(); print("GRUPO", grupo)
ne = acha("^Editar ", grupo, 0); sh("input tap %d %d" % ne[1]); time.sleep(2); form = tela(); print("FORM", form)
ouve_form = acha("^O que aparece na tela$", form, 0); campos = [t for t in form]
liga(); ouve("formulário: toque no primeiro campo", toque(campos[[s for s, _ in campos].index("O que aparece na tela")][1]))
c = [p for s, p in form if s == "O que aparece na tela"]; v = [p for s, p in form if s == "O que a voz fala"]
for p in c[-1:] + v[-1:]: ouve("formulário: campo em %s" % (p,), toque(p), 6)
desliga(); sh("input keyevent BACK"); time.sleep(1)
for _ in range(6):
    t = tela()
    if acha("^Pausa$", t, 0): break
    b = acha("^Voltar às frases$", t, 0) or acha("^Voltar$", t, 0)
    if b: sh("input tap %d %d" % b[1]); time.sleep(1.2)
frases = tela(); print("FRASES2", [s for s, _ in frases]); liga()
alvo = acha("^(Sim|Água|Dor|Não)$", frases, 0) or frases[6]; print("ALVO", alvo)
ouve("frases: foco em " + alvo[0], toque(alvo[1])); ouve("frases: duplo toque em " + alvo[0], duplo(alvo[1]), 6)
b = onde("^Campainha$|Tocar a campainha", frases); ouve("campainha: foco", toque(b), 4); ouve("campainha: tocar", duplo(b), 9); ouve("campainha: silenciar", duplo(b), 4)
r = onde("^Ritmo$", frases); ouve("ritmo: foco", toque(r), 3); ouve("ritmo: abrir", duplo(r), 10)
desliga(); sh("input swipe 500 1500 500 500 300"); time.sleep(1)
for _ in range(8):
    t = tela()
    if acha("^Voz mais rápida$", t, 0): break
    sh("input swipe 500 1400 500 800 300"); time.sleep(0.8)
m = onde("^Voz mais rápida$", t); print("MAIS", m); liga()
if m: ouve("voz mais rápida: foco", toque(m), 3); ouve("voz mais rápida: tocar", duplo(m), 7)
