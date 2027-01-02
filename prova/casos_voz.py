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

def sai_do_aviso():
    for rx in ("^Entendi$", "^Agora não, usar o toque$", "^Agora não$", "^Agora não"):
        if toca(rx, 2, False): time.sleep(0.9)

def v1_ao_abrir():
    abre_limpo(); time.sleep(8); toca("^Entendi$", 5, False); time.sleep(1); t = textos(); foto("v1-abriu-%s" % API); print("  abertura:", t[:30])
    toca("^Agora não, usar o toque$", 4, False); time.sleep(2); t = textos(); print("  depois da câmera:", t[:30]); foto("v1-convite-%s" % API)
    sai_do_aviso(); toca("^Ritmo$"); v = voz(); print("  ritmo:", v); foto("v1-ritmo-%s" % API)
    prova("V1 estado ao abrir", bool(v), v[:90]); return v

def v2_baixar():
    if not toca("^Baixar a voz$", 5, False): return prova("V2 baixar", None, "sem botão: a imagem já tem a voz ou falta o motor")
    time.sleep(5); onde = top(); prova("V2 abre a lista de vozes", "VoiceDataInstall" in onde, onde)
    a = None
    for _ in range(25):
        a = acha(r"(?i)^português \(Brasil\)|^portuguese \(Brazil\)", tela(), 0)
        if a: break
        sh("input swipe 500 1500 500 600 400"); time.sleep(1)
    print("  item:", a)
    if a:
        sh("input tap %d %d" % a[1]); time.sleep(4); print("  depois do toque:", textos()[:25], top())
        b = acha(r"(?i)baixar|download|instalar|install", tela(), 0)
        if b and "MainActivity" not in top(): sh("input tap %d %d" % b[1]); print("  toquei:", b)
        foto("v2-baixando-%s" % API); time.sleep(60); print("  60 s depois:", textos()[:25]); foto("v2-60s-%s" % API)
    sh("logcat -c"); ok = volta(); v = voz(20); print("  de volta:", ok, v)
    prova("V2 voltou ao app", ok, top()); prova("V2 voz pronta sem reabrir", True if "pronta" in v else None, v[:90]); foto("v2-volta-%s" % API)

def v3_sem_motor():
    sh("pm disable-user --user 0 " + G); time.sleep(2); abre_limpo(); time.sleep(12)
    sai_do_aviso(); sai_do_aviso(); t = textos(); print("  frases:", t[:20]); foto("v3-faixa-%s" % API)
    f = acha("sem voz em português|Campainha sem som|voz sem som|não respondeu", tela(), 0); prova("V3 faixa", bool(f) and "português" in f[0], str(f))
    if f: sh("input tap %d %d" % f[1]); time.sleep(2)
    v = voz(); foto("v3-ritmo-%s" % API); prova("V3 a faixa leva ao Ritmo e oferece a loja", "loja" in v, v[-110:])
    if toca("^Abrir a loja$", 5, False): time.sleep(4); print("  loja:", top(), textos()[:12]); prova("V3 sem loja, abre outra tela", "MainActivity" not in top() and P not in top(), top()); prova("V3 volta", volta(), top())

def v4_motor_de_volta():
    antes = pid(); sh("pm enable " + G); sh("input keyevent HOME"); time.sleep(4); abre(); time.sleep(3)
    if not acha("Voz e campainha", tela(), 0): toca("^Ritmo$", 5, False)
    v = ""; fim = time.time() + 60
    while time.time() < fim:
        v = voz(5)
        if "loja" not in v and v: break
    prova("V4 motor de volta, sem reabrir o app", "loja" not in v and bool(v) and pid() == antes, v[:60] + "; mesmo processo=%s" % (pid() == antes))


def vol(): 
    m = re.search(r"- STREAM_ALARM:.*?(?=- STREAM_|\Z)", sh("dumpsys audio"), re.S); b = m.group(0) if m else ""
    a = re.search(r"streamVolume:\s*(\d+)", b) or re.search(r"Current:.*?\(speaker\): (\d+)", b); x = re.search(r"Max: (\d+)", b); return (int(a.group(1)) if a else None, int(x.group(1)) if x else None, " ".join(b.split())[:160])
def alarme(): return [l.strip()[:170] for l in sh("dumpsys audio").splitlines() if re.search(r"usage=(USAGE_ALARM|4)\b", l) and "state:started" in l]
def servico(): return "BellService" in sh("dumpsys activity services " + P)
def botao(): return acha("^Testar a campainha|^Testando a campainha|^Não ouviu|volume máximo", tela(), 0)
def c1_teste():
    for s_ in ("cmd media_session volume --stream 4 --set 2", "media volume --stream 4 --set 2"): sh(s_)
    abre_limpo(); time.sleep(6); sai_do_aviso(); sai_do_aviso(); toca("^Ritmo$"); time.sleep(1); b = botao(); print("  volume:", vol(), "botão:", b)
    sh("input tap %d %d" % b[1]); time.sleep(0.4); a = alarme(); s_ = servico(); d = botao(); print("  tocando:", a, s_, d); print("  faixas:", [l.strip()[:200] for l in sh("dumpsys audio").splitlines() if "AudioPlaybackConfiguration" in l][-3:])
    prova("C1 um toque soa no canal de alarme", bool(a), str(a)[:200]); prova("C1 sem serviço nem notificação de chamada", not s_, "BellService=%s" % s_)
    time.sleep(4); a = alarme(); d2 = botao(); prova("C1 acaba sozinho", not a, str(a)); prova("C1 oferece mais alto", bool(d2) and "Não ouviu" in d2[0], str(d2)); prova("C1 botão não mudou de lugar", bool(d2) and d2[1] == b[1], "%s %s" % (b, d2))
    v0 = vol(); sh("input tap %d %d" % b[1]); time.sleep(4.5); v1 = vol(); sh("input tap %d %d" % b[1]); time.sleep(4.5); v2 = vol(); d3 = botao()
    prova("C1 volume sobe em dois passos", None if None in (v0[0], v1[0], v2[0]) else v0[0] < v1[0] < v2[0] == v2[1], "%s > %s > %s de %s" % (v0[0], v1[0], v2[0], v2[1])); prova("C1 diz que está no máximo", bool(d3) and "máximo" in d3[0], str(d3)); foto("c1-%s" % API)
def c2_chamada_no_teste():
    time.sleep(20); b = botao(); sh("input tap %d %d" % b[1]); c = acha("^Campainha$|^Tocar a campainha$"); sh("input tap %d %d" % c[1]); time.sleep(5)
    a = alarme(); s_ = servico(); m = acha("Silenciar", tela(), 0); prova("C2 campainha durante o teste vira chamada", bool(a) and s_ and bool(m), "som=%s serviço=%s botão=%s" % (bool(a), s_, m))
    sh("input tap %d %d" % m[1]); time.sleep(2); prova("C2 silenciar cala", not alarme() and not servico(), str(alarme()))
def c3_alarme_mudo():
    for s_ in ("cmd media_session volume --stream 4 --set 0", "media volume --stream 4 --set 0"): sh(s_)
    time.sleep(4); print("  volume:", vol()); b = botao(); print("  botão:", b); sh("input tap %d %d" % b[1]); time.sleep(0.7); a = alarme(); prova("C3 mudo: sobe e toca", bool(a) and (vol()[0] or 0) > 0, "%s %s" % (vol(), botao()))

sh("settings put global window_animation_scale 0"); print(subprocess.run(["adb", "install", "-r", "-t", "-g", sys.argv[1]], capture_output=True, text=True).stdout[-60:])
print("motor:", sh("dumpsys package %s | grep -m1 versionName" % G).strip(), "idioma:", sh("getprop persist.sys.locale").strip())
for f in (c1_teste, c2_chamada_no_teste): print("\n==", f.__name__, flush=True); caso(f)
print("\n".join(l[-220:] for l in log() if re.search("FATAL|Fatal signal|Comunicador", l))[:3000])
