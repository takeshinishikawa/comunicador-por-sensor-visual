"""Casos do app real num celular simulado. Uso: casos_posicao.py <apk>. Sai sempre com 0: quem lê decide."""
import os, re, subprocess, sys, time, traceback
import xml.etree.ElementTree as ET

P = "io.github.takeshinishikawa.comunicador"
os.makedirs("saida", exist_ok=True)

def sh(cmd, t=40):
    try:
        r = subprocess.run(["adb", "shell", cmd], capture_output=True, timeout=t)
        return (r.stdout + r.stderr).decode("utf-8", "replace").replace("\r", "")
    except subprocess.TimeoutExpired:
        return "<<tempo esgotado: %s>>" % cmd

def pid(guard=False):
    out = sh("ps -A -o PID,NAME")
    want = P + (":guard" if guard else "")
    return next((l.split()[0] for l in out.splitlines() if l.split()[1:] == [want]), "")

def top():
    m = re.search(r"(?:topResumedActivity|mResumedActivity|ResumedActivity)\S*\s*ActivityRecord\{\S+ \S+ (\S+)", sh("dumpsys activity activities"))
    return m.group(1).rstrip("}").replace(P + "/", "") if m else "?"

def err():
    return sorted(set(re.findall(r"Window\{\S+ \S+ ((?:Application Error|Application Not Responding)[^}]*)\}", sh("dumpsys window windows"))))

def mark():
    """Fim da marca: '1;na tela;horas#'."""
    return sh("run-as %s cat no_backup/falhas" % P).strip()

def falhas(m):
    return len([x for x in m.rstrip("#").split(";")[-1].split(",") if x.strip().isdigit()])

def log(all=False):
    out = sh("logcat -d -v epoch -b main,system,crash")
    out = "\n".join(x for x in out.splitlines() if not re.search(r"[WE] Activity\w*Manager: \s*(at |\.\.\.)", x) or all)
    keep = re.compile(r"MARCA|Exception thrown|Duplicate finish|DeadObject|background activity|Displayed " + P + r"|Fatal signal|START\b.*" + P + r"|Process " + P + r".*died|ActivityT?a?s?k?Manager.*(crash|Force|Background activity|bad process)|Comunicador\s*:|AndroidRuntime.*(FATAL|Exception|Error)", re.I)
    return [l for l in out.splitlines() if all or keep.search(l)]

def ts(l):
    m = re.match(r"\s*(\d+\.\d+)", l)
    return float(m.group(1)) if m else 0.0

def starts(lines):
    return sum(1 for l in lines if "START" in l and "MainActivity" in l and "Displayed" not in l)

def tela():
    """Lista de (texto, (x, y)) da janela em foco."""
    for _ in range(6):
        sh("rm -f /sdcard/u.xml")
        o = sh("uiautomator dump /sdcard/u.xml")
        x = sh("cat /sdcard/u.xml")
        if "<hierarchy" in x:
            try:
                root = ET.fromstring(x[x.index("<?xml"):] if "<?xml" in x else x[x.index("<hierarchy"):])
            except ET.ParseError:
                time.sleep(1); continue
            r = []
            for n in root.iter("node"):
                a = list(map(int, re.findall(r"-?\d+", n.get("bounds", "")))) or [0, 0, 0, 0]
                for k in ("text", "content-desc"):
                    s = re.sub(r"[\u00ad\u200b\u2060]", "", n.get(k, "")).replace("-\n", "").replace("\n", "").strip()
                    if s and a[3] > a[1]: r.append((s, ((a[0] + a[2]) // 2, (a[1] + a[3]) // 2)))
            return r
        time.sleep(1)
    print("   (tela ilegível: %s)" % o.strip()[:150])
    return []

def acha(rx, t=None, espera=12):
    fim = time.time() + espera
    while True:
        for s, p in (t if t is not None else tela()):
            if re.search(rx, s): return s, p
        if t is not None or time.time() > fim: return None

def toca(rx, espera=12, obrig=True):
    a = acha(rx, None, espera)
    if not a:
        if obrig: raise AssertionError("não achei na tela: %s; tela=%s" % (rx, [s for s, _ in tela()][:25]))
        return False
    sh("input tap %d %d" % a[1]); time.sleep(0.8)
    return a[0]

def foto(nome):
    with open("saida/%s.png" % nome, "wb") as f: f.write(subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True).stdout)

def abre():
    sh("am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f 0x10200000 -n %s/.GuardActivity" % P)

def espera_principal(antes="", t=30):
    """Espera a principal à frente, de outro processo que não `antes`, e já desenhada."""
    fim = time.time() + t
    while time.time() < fim:
        p = pid()
        if p and p != antes and "MainActivity" in top():
            time.sleep(1); return p
        time.sleep(0.3)
    return ""

def limpo():
    sh("am force-stop " + P); sh("pm clear " + P); sh("input keyevent KEYCODE_HOME"); time.sleep(2); sh("logcat -b all -c")

def abre_limpo():
    limpo(); abre()
    p = espera_principal()
    assert p, "a principal não abriu"
    time.sleep(2)
    return p

def entra():
    """Fecha o aviso e o convite, e fica nas frases."""
    for _ in range(3):
        t = tela()
        for rx in ("^Entendi$", "^Agora não, usar o toque$"):
            a = acha(rx, t)
            if a: sh("input tap %d %d" % a[1]); time.sleep(1); break
        else: return


API = sh("getprop ro.build.version.sdk").strip()
LINHA = "^Ponha o celular de frente|^Está escuro|^Não vejo o rosto|^Longe demais|^Perto demais|^Ponha o celular na frente|^O celular está|^Posição boa"
def prova(caso, ok, info): print("RESULTADO|%s|%s|%s|%s" % (API, caso, {True: "PASSOU", False: "REPROVOU", None: "SEM PROVA"}[ok], info), flush=True)
def textos(): return [s for s, _ in tela()]
def luz(v): return subprocess.run(["adb", "emu", "sensor", "set", "light", str(v)], capture_output=True, text=True).stdout.strip()
def linha(rx=LINHA, espera=15):
    a = acha(rx, None, espera); return a[0] if a else None
def sensor():
    """O app está com o sensor de luz ligado? Linhas do serviço de sensores que citam o pacote, só as de conexão ativa."""
    o = sh("dumpsys sensorservice"); m = re.search(r"(\d+) active connections.*", o, re.S); b = m.group(0) if m else o
    b = b.split("Previous Registrations")[0]
    return [l.strip()[:120] for l in b.splitlines() if P in l]
def caso(f):
    try: f()
    except Exception as e: prova(f.__name__, None, "roteiro: " + repr(e)[:400]); traceback.print_exc(); foto("erro-%s-%s" % (f.__name__, API))

def p1_convite():
    print("  luz:", luz(300)); abre_limpo(); foto("p1-aviso-%s" % API)
    toca("^Entendi$"); toca("^Permitir a câmera$"); time.sleep(1.5)
    if not toca("(?i)durante o uso|^permitir$|while using|^allow$", 8, False): print("  sem pergunta do Android:", textos()[:12])
    l = linha("^Não vejo o rosto", 40); prova("P1 sem rosto, claro: diz que não vê o rosto", bool(l), l or textos()[:15]); foto("p1-convite-%s" % API)
    t = textos(); prova("P1 texto de fixação e os dois botões à vista", all(any(re.search(rx, x) for x in t) for rx in ("cordão de segurança", "^Calibrar$", "^Agora não, usar o toque$", "^Campainha$|Tocar a campainha")), t)
    s_ = sensor(); prova("P1 sensor de luz ligado com o convite à mostra", bool(s_), s_)
def p2_luz():
    b0 = acha("^Calibrar$"); luz(10); l = linha("^Está escuro", 10); prova("P2 no escuro: pede luz", bool(l), l or textos()[:12])
    b1 = acha("^Calibrar$"); prova("P2 botão não mudou de lugar", b0 and b1 and b0[1] == b1[1], "%s %s" % (b0, b1)); foto("p2-escuro-%s" % API)
    luz(60); time.sleep(3); l = linha(); prova("P2 60 lux ainda é escuro (folga)", bool(l) and "escuro" in l, l)
    luz(300); l = linha("^Não vejo o rosto", 10); prova("P2 clareou: o aviso some", bool(l), l or textos()[:12])
def p3_deitado():
    sh("settings put system accelerometer_rotation 0"); sh("settings put system user_rotation 1"); time.sleep(4); t = textos(); foto("p3-deitado-%s" % API)
    prova("P3 deitado: linha e botões à vista", all(any(re.search(rx, x) for x in t) for rx in (LINHA, "^Calibrar$", "^Agora não, usar o toque$")), t)
    sh("settings put system user_rotation 0"); time.sleep(4)
def p4_segundo_plano():
    sh("input keyevent KEYCODE_HOME"); time.sleep(3); s_ = sensor(); prova("P4 fora da tela o sensor desliga", not s_, s_)
    abre(); time.sleep(3); l = linha("^Não vejo o rosto", 15); prova("P4 de volta, a linha volta", bool(l), l or textos()[:12])
def p5_falha():
    toca("^Calibrar$"); a = acha("^Não deu certo$", None, 45); t = textos(); foto("p5-falha-%s" % API)
    prova("P5 falhou sem rosto: a linha aparece na tela de falha", bool(a) and any(re.search(LINHA, x) for x in t), t)
def p6_toque():
    luz(300); abre_limpo(); t0 = time.time(); toca("^Entendi$"); toca("^Agora não, usar o toque$"); print("  frases:", textos()[:30])
    sh("logcat -b all -c"); toca("^(Quero|Preciso de ajuda|Banheiro|Dor|Abrir Banheiro|Pessoas|Necessidades).*", 6, False); time.sleep(1); t = textos(); print("  depois do 1º:", t[:30]); foto("p6-frases-%s" % API)
    print("  tempo até aqui: %.0f s (o roteiro lê a tela devagar)" % (time.time() - t0)); print("  sensor:", sensor()); prova("P6 nas frases o sensor está desligado", not sensor(), sensor())

r = subprocess.run(["adb", "install", "-r", "-t", sys.argv[1]], capture_output=True, text=True); o = (r.stdout + r.stderr).strip()[-300:]
if int(API) < 28:
    prova("V1 o Android recusa instalar", "INSTALL_FAILED_OLDER_SDK" in o and P not in sh("pm list packages"), o); sys.exit(0)
prova("V1 instala", "Success" in o, o); sh("settings put global window_animation_scale 0")
def v3_leitor():
    """O leitor do rosto de verdade, com quadros em branco no lugar da câmera (que derruba o simulador do 9)."""
    sh("logcat -b all -c"); sh("am start -W -n %s/%s.vision.landmarker.ProbeActivity" % (P, P), 60)
    fim = time.time() + 60; o = ""
    while time.time() < fim and "fim quadros" not in o and "falhou" not in o: time.sleep(2); o = sh("logcat -d -s SONDA")
    m = re.search(r"respondidos=(\d+) avisos=(\d+) erros=(\d+)", o)
    prova("V3 o leitor do rosto abre e responde aos quadros", bool(m) and int(m[1]) > 0 and m[2] == m[3] == "0", o.strip().splitlines()[-3:])
    maps = sh("run-as %s cat /proc/%s/maps" % (P, pid())); print("  mapas:", sorted({x.split()[-1] for x in maps.splitlines() if "mediapipe" in x})[:3])
    print(sh("logcat -d | grep -iE 'UnsatisfiedLink|cannot locate|FATAL|mediapipe|tflite' | tail -12"))
def v4_toque():
    luz(300); abre_limpo(); toca("^Entendi$"); toca("^Agora não, usar o toque$"); t = textos(); prova("V4 abre e chega às frases por toque", any("Ajustes" in x for x in t), t[:20]); foto("v4-%s" % API)
for f in (v3_leitor, v4_toque): print("\n==", f.__name__, flush=True); caso(f)
