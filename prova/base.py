"""Casos do app real num celular simulado. Uso: casos_voz.py <apk>. Sai sempre com 0: quem lê decide."""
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

def ritmo(botao):
    toca("^Ritmo$"); time.sleep(1)
    for _ in range(12):
        a = acha("^%s$" % botao, tela())
        if a: break
        sh("input swipe 500 1500 500 500 250"); time.sleep(0.7)
    assert a, "não achei o botão " + botao
    a = acha("^%s$" % botao, tela())
    return a[1]

def queda(como, antes):
    """Derruba o processo `antes` e mede até a principal desenhada. Devolve (pid novo, segundos ou None, linhas do log)."""
    sh("logcat -b all -c"); sh("log -t MARCA queda"); como()
    novo = espera_principal(antes)
    time.sleep(2)
    l = log()
    zero = next((ts(x) for x in l if "Fatal signal" in x or re.search(r"Comunicador\s*: 3 ", x)), None) or next((ts(x) for x in l if "MARCA" in x), 0)
    d = max([ts(x) for x in l if "Displayed" in x and "MainActivity" in x and ts(x) > zero] or [0]) or None
    return novo, (round(d - zero, 2) if d else None), l

API = sh("getprop ro.build.version.sdk").strip(); G = "com.google.android.tts"
def prova(caso, ok, info): print("RESULTADO|%s|%s|%s|%s" % (API, caso, {True: "PASSOU", False: "REPROVOU", None: "SEM PROVA"}[ok], info), flush=True)
def textos(): return [s for s, _ in tela()]
def voz(espera=25):
    """A linha da voz no Ritmo, quando deixa de ser 'conferindo'."""
    fim = time.time() + espera; a = None
    while time.time() < fim:
        a = acha("Voz em português: pronta|não tem a voz em português|não respondeu", tela(), 0)
        if a: return a[0]
        time.sleep(1)
    return ""
def volta():
    for _ in range(5):
        if "MainActivity" in top(): return True
        sh("input keyevent BACK"); time.sleep(1.5)
    return "MainActivity" in top()
def caso(f):
    try: f()
    except Exception: prova(f.__name__, False, traceback.format_exc()[-700:].replace("\n", " / "))

