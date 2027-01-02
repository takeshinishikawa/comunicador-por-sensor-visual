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
def liga2():
    liga(); time.sleep(10); sh("input tap 540 1000"); time.sleep(5)
FR = re.compile(r'(\d\d:\d\d\.\d+).*Speaking fragment text[= ]"(.*?)"(?:,| with)')
def seg(t): m, s_ = t.split(":"); return int(m) * 60 + float(s_)
def ouve(nome, acao, dur=6):
    sh("logcat -c"); acao(); pares = []; fim = time.time() + dur
    while time.time() < fim:
        u = set(re.findall(r"usage=USAGE_(\w+)", "\n".join(l for l in sh("dumpsys audio").splitlines() if "AudioPlaybackConfiguration" in l and "state:started" in l)))
        pares.append("+".join(sorted(x[:9] for x in u)) or "-")
    o = sh("logcat -d").splitlines(); tb = []
    for l in o:
        m = FR.search(l)
        if m:
            sub = re.search(r"subtype:(\w+)", l); tb.append((seg(m.group(1)), m.group(2), sub.group(1) if sub else ""))
    mot = [seg(x.split()[1][3:]) for x in o if "Synthesis request" in x]
    app = [t for t in mot if not any(-0.1 <= t - b[0] < 0.35 for b in tb)]
    print("\n@@ %s | sons: %s" % (nome, " > ".join(k for i, k in enumerate(pares) if i == 0 or k != pares[i - 1])))
    tudo = [(t, "TALKBACK", x + "  (" + e + ")") for t, x, e in tb] + [(t, "VOZ DO APP", "") for t in app]
    z = min([t for t, _, _ in tudo] or [0])
    for t, q, x in sorted(tudo): print("   %5.1f s  %s  %s" % (t - z, q, x))
    if CRU[0]: CRU[0] -= 1; print("\n".join("   CRU " + l[:200] for l in o if "FailoverText" in l or "Synthesis" in l)[:1500])
CRU = [1]
def toque(p): return lambda: sh("input tap %d %d" % p)
def duplo(p): return lambda: sh("input tap %d %d; input tap %d %d" % (p + p))
def onde(rx, t):
    a = acha(rx, t, 0); return a[1] if a else None
def frases_():
    for _ in range(7):
        t = tela()
        if acha("^Pausa$", t, 0): return t
        b = acha("^Voltar às frases$", t, 0) or acha("^Voltar$", t, 0) or acha("^Silenciar$", t, 0)
        if b: sh("input tap %d %d" % b[1]); time.sleep(1.2)
    return tela()
def rola(rx):
    for _ in range(12):
        t = tela()
        a = acha(rx, t, 0)
        if a and a[1][1] < 1900: return a[1]
        sh("input swipe 540 1500 540 1000 300"); time.sleep(0.8)
abre_limpo(); time.sleep(6); entra(); entra(); time.sleep(1)
f0 = frases_(); alvo = onde("^Sim$", f0); camp = onde("^Campainha$", f0); rit = onde("^Ritmo$", f0); print("PONTOS", alvo, camp, rit)
def s1():
    liga2(); ouve("frases: foco em Sim", toque(alvo)); ouve("frases: escolher Sim", duplo(alvo), 7)
    ouve("campainha: foco", toque(camp)); ouve("campainha: tocar", duplo(camp), 12); ouve("campainha: silenciar", duplo(camp), 6)
    ouve("Ritmo: foco", toque(rit)); ouve("Ritmo: abrir", duplo(rit), 12)
def s2():
    frases_(); toca("^Ritmo$"); m = rola("^Voz mais rápida$"); print("MAIS", m); liga2(); ouve("voz mais rápida: foco", toque(m)); ouve("voz mais rápida: tocar", duplo(m), 7)
def s3():
    frases_(); toca("^Ritmo$"); m = rola("^Médio: 1,5 s$"); liga2(); ouve("médio: foco", toque(m)); ouve("médio: tocar", duplo(m), 7)
def s4():
    frases_(); toca("^Ritmo$"); toca("^Editar frases$"); toca("^Abrir Sentimentos$"); time.sleep(1); g = tela(); ne = onde("^Editar Te amo$", g); oc = onde("^Ocultar Te amo$", g); liga2()
    ouve("editor: ocultar, foco", toque(oc)); ouve("editor: ocultar, tocar", duplo(oc), 7); ouve("editor: mostrar, tocar", duplo(oc), 7)
    ouve("editor: editar, foco", toque(ne)); ouve("editor: abrir o formulário", duplo(ne), 9)
def s5():
    frases_(); toca("^Ritmo$"); toca("^Editar frases$"); toca("^Abrir Sentimentos$"); time.sleep(1); toca("^Editar Te amo$"); time.sleep(2); t = tela()
    c = [p for s_, p in t if s_ == "O que aparece na tela"][-1]; v = [p for s_, p in t if s_ == "O que a voz fala"][-1]; liga2()
    ouve("campo da voz: foco", toque(v), 8); ouve("campo da tela: foco", toque(c), 8)
for f in (s1, s2, s3, s4, s5):
    try: f()
    except Exception: print("ERRO", f.__name__, traceback.format_exc()[-500:])
    sh("input keyevent BACK") if f is s5 else None; desliga()
