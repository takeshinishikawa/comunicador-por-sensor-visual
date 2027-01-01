"""Casos do app FIXADO na tela num celular simulado. Uso: SO="f1 f2" casos.py <apk> [<apk de controle>]. Sai sempre com 0: quem lê decide."""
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
    for k in range(28):
        a = acha("^%s$" % botao, tela())
        if a: break
        sh("input swipe 500 1500 500 500 250" if k < 12 else "input swipe 500 900 500 1400 600"); time.sleep(0.7)
    assert a, "não achei o botão " + botao + "; tela=%s" % [s for s, _ in tela()][-14:]
    time.sleep(0.5); a = acha("^%s$" % botao, tela())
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

def sinal(n, p):
    """O 11 vem do próprio app; o 9, do root da imagem: no Android 11 o SELinux não deixa o run-as mandá-lo."""
    return lambda: print(end=(lambda o: "   kill: %s\n" % o if o else "")(sh(("run-as %s kill -%d %s" % (P, n, p)) if n != 9 else "su 0 kill -9 %s" % p).strip()[:200]))

def pilha():
    """O estado de cada tela do app, de cima para baixo."""
    a = sh("dumpsys activity activities"); r = []
    for h in re.finditer(r"Hist\s+#\d+: ActivityRecord\{\S+ \S+ " + re.escape(P) + r"/\.(\w+)", a):
        m = re.search(r"\bstate=(\w+)", a[h.end():])
        r.append("%s:%s" % (h.group(1)[:5], m.group(1) if m else "?"))
    return r

def fecha_erro():
    """Toca no botão da janela de erro do sistema, como faria quem cuida. Devolve o que tocou."""
    t = None
    for _ in range(8):
        if not err(): break
        t = toca("^(Open app again|Close app|Close|OK)$", 6, False) or t; time.sleep(1.5)
    time.sleep(1.5); return t

def prova(caso, ok, info):
    print("RESULTADO|%s|%s|%s|%s" % (API, caso, {True: "PASSOU", False: "REPROVOU", None: "SEM PROVA"}[ok], info))

def resumo(l, n=14):
    for x in l[-n:]: print("   log " + x.strip()[:210])
def vig():
    """As aberturas guardadas pelo freio, do arquivo `vigia`: '1;hora,hora#'."""
    return [x for x in sh("run-as %s cat no_backup/vigia" % P).strip().rstrip("#").split(";")[-1].split(",") if x.strip().isdigit()]

def guardas(l): return sum(1 for x in l if "START" in x and "GuardActivity" in x and "LAUNCHER" not in x)
def tarefas_do_app(): return len(set(re.findall(r"Hist\s+#\d+: ActivityRecord\{\S+ \S+ " + re.escape(P) + r"/\.\w+\}? (t\d+)", sh("dumpsys activity activities"))))
def apaga(x): return sh("run-as %s rm -f %s" % (P, " ".join("no_backup/" + y for y in x)))

# ---------- fixado ----------
_foto = foto
def foto(nome):
    """Quem lê não alcança os artefatos: o registro leva as 3 cores mais comuns da tela, que dizem se ela está vazia."""
    _foto(nome)
    try:
        import collections
        d = subprocess.run(["adb", "exec-out", "screencap"], capture_output=True).stdout[16:]; c = collections.Counter(d[i:i + 3].hex() for i in range(0, len(d) - 3, 4 * 97)); n = sum(c.values())
        print("   TELA %s: %d cores; %s" % (nome, len(c), ", ".join("#%s %.1f%%" % (x, 100 * y / n) for x, y in c.most_common(3))))
    except Exception as x: print("   TELA %s: %r" % (nome, x))

def fix():
    m = re.search(r"mLockTaskModeState=(\w+)", sh("dumpsys activity activities")) or re.search(r"mLockTaskModeState=(\w+)", sh("dumpsys activity"))
    return m.group(1) if m else "?"

def pedido(): return "ScreenPinning" in sh("dumpsys window windows")

def trancada():
    return bool(re.search(r"[kK]eyguardShowing=true", sh("dumpsys activity activities")) or re.search(r"(isStatusBarKeyguard|mShowingLockscreen|isKeyguardShowing\w*)=true", sh("dumpsys window")))

def solta_sys(): sh("am task lock stop")

_limpo = limpo
def limpo():
    solta_sys(); _limpo()

def util(espera=10):
    """A tela desenhou e serve: os textos do app estão lá."""
    a = acha("campainha|^Ritmo$|^Frases$|^Entendi$", None, espera)
    return bool(a)

def estado(espera=10):
    j = bool(err())   # a janela de erro do Android fica na frente e esconde os textos do app: fecha, como quem cuida, e só então lê
    if j and espera: fecha_erro()
    u = util(espera); tp = top()
    parou = not u and bool(acha("parou de funcionar", tela()))
    return dict(fix=fix(), util=u, topo=tp, pilha=pilha(), parou=parou, janela=j)

def classe(e):
    if e["parou"]: return "texto parou"
    if not e["util"]: return "EM BRANCO" if re.search("Guard|Main", e["topo"]) else "NÃO VOLTOU"
    return "voltou fixado" if e["fix"] == "PINNED" else "voltou solto"

def vai(botao):
    entra(); toca("^(Frases|Voltar às frases)$", 2, False); return ritmo(botao)

def janelas():
    """Textos de todas as janelas (Android novo); [] onde não dá."""
    sh("rm -f /sdcard/w.xml"); sh("uiautomator dump --windows /sdcard/w.xml"); x = sh("cat /sdcard/w.xml"); r = []
    for n in re.finditer(r"<node [^>]*>", x):
        t = re.search(r' text="([^"]+)"', n.group(0)); b = re.search(r'bounds="\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]"', n.group(0)); i = re.search(r'resource-id="([^"]*)"', n.group(0))
        if b: q = list(map(int, b.groups())); r.append((t.group(1) if t else "", i.group(1) if i else "", ((q[0] + q[2]) // 2, (q[1] + q[3]) // 2)))
    return r

OK = {}
def responde(sim):
    """Responde ao pedido do sistema. Diz como achou o botão."""
    fim = time.time() + 8
    while not pedido() and time.time() < fim: time.sleep(0.4)
    if not pedido(): return "sem pedido"
    time.sleep(1.2); w, hgt = map(int, re.findall(r"(\d+)x(\d+)", sh("wm size"))[-1])
    feito = (lambda: fix() == "PINNED") if sim else (lambda: not pedido())
    if sim not in OK:
        j = janelas(); alvo = [x for x in j if x[1].endswith("screen_pinning_ok_button" if sim else "screen_pinning_cancel_button")] or [x for x in j if re.match("(?i)^(got it|ok)$" if sim else "(?i)^no,? thanks$", x[0])]
        if alvo:
            print("   pedido, como aparece: " + " | ".join(x[0] for x in j if "pinning" in x[1] and x[0])); OK[sim] = ("árvore", alvo[0][2])
        else:
            foto("pedido-%s" % sim)
            for y in range(96, 40, -2):   # só cresce para o botão: o resto do pedido não responde ao toque
                for xx in ([85] if sim else [60, 50, 40, 30]):
                    pt = (w * xx // 100, hgt * y // 100); sh("input tap %d %d" % pt); time.sleep(0.5)
                    if feito(): OK[sim] = ("varredura", pt); time.sleep(1.5); return "varredura %s" % (pt,)
                    if not pedido(): return "varredura: o pedido sumiu em %s" % (pt,)
            return "não achei o botão"
    sh("input tap %d %d" % OK[sim][1]); fim = time.time() + 5
    while not feito() and time.time() < fim: time.sleep(0.4)
    time.sleep(1); return "%s %s" % OK[sim]

def fixa():
    x = vai("Fixar o app na tela"); sh("input tap %d %d" % x); r = responde(True)
    assert fix() == "PINNED", "não fixou: " + r
    return r

def textos_sistema():
    """Do pacote do próprio sistema, em pt-BR e em inglês."""
    try:
        import glob
        cam = sh("pm path com.android.systemui").strip().splitlines()[0].replace("package:", ""); subprocess.run(["adb", "pull", cam, "sysui.apk"], capture_output=True, timeout=120)
        a = sorted(glob.glob(os.environ["ANDROID_HOME"] + "/build-tools/*/aapt2"))[-1]
        o = subprocess.run([a, "dump", "resources", "sysui.apk"], capture_output=True, timeout=180).stdout.decode("utf-8", "replace"); nome = None
        for l in o.splitlines():
            m = re.match(r"\s*resource \S+ (\S+)", l)
            if m: nome = m.group(1); continue
            if nome and nome.startswith("string/screen_pinning") and re.match(r"\s*\((pt-rBR|pt|)\)", l): print("   SISTEMA %s %s" % (nome[7:], re.sub(r"\s+", " ", l).strip()[:400]))
    except Exception as x: print("   textos do sistema: não deu: %r" % x)

def f1():
    textos_sistema(); print("   navegação por gestos? navigation_mode=" + sh("settings get secure navigation_mode").strip())
    p = abre_limpo(); x = vai("Fixar o app na tela"); sh("input tap %d %d" % x); r = responde(False); time.sleep(1); e_ = estado(); a = acha("^Fixar o app na tela$", None, 4)
    prova("F1-recusar", e_["fix"] == "NONE" and bool(a) and pid() == p and not pedido(), "%s; %s; Ritmo ainda oferece fixar=%s; mesmo processo=%s" % (r, e_, bool(a), pid() == p))
    solta_sys(); sh("am force-stop " + P); abre(); espera_principal(); time.sleep(2)
    r = fixa(); a = acha("^O app está fixado", None, 6); s = acha("^Soltar o app$", None, 4); e_ = estado()
    prova("F1-confirmar", e_["fix"] == "PINNED" and bool(a and s), "%s; %s; Ritmo diz=%r; botão Soltar=%s" % (r, e_, a and a[0], bool(s)))

def f2():
    p = abre_limpo(); fixa()
    for nome, k in (("Voltar", 4), ("Início", 3), ("Recentes", 187)):
        for _ in range(2): sh("input keyevent %d" % k); time.sleep(1.5)
        e_ = estado(); ok = e_["fix"] == "PINNED" and e_["util"] and "Main" in e_["topo"] and pid() == p
        prova("F2-" + nome, ok, e_)
        if not ok: foto("F2-" + nome); abre(); time.sleep(2)

def conta_de(r):
    d = {}
    for x in r: d[x] = d.get(x, 0) + 1
    return d

def f3():
    p = abre_limpo(); fixa(); r = []; ts_ = []
    for k in range(5):
        apaga(["falhas"]); x = vai("Forçar erro"); n, s, l = queda(lambda: sh("input tap %d %d" % x), p); e_ = estado(); c = classe(e_); r.append(c); ts_.append(s)
        if c != "voltou fixado" or e_["janela"] or k == 0: print("   F3.%d %s %s s %s" % (k, c, s, e_))
        if c != "voltou fixado": foto("F3-%d" % k); resumo(l); p = abre_limpo(); fixa(); continue
        if err(): fecha_erro()
        p = pid()
    prova("F3", conta_de(r) == {"voltou fixado": 5}, "%s; tempos=%s" % (conta_de(r), ts_))

def f4():
    total = {26: 16, 30: 16, 31: 16}.get(API, 8); r = []; ts_ = []; rep = rep_ok = 0; p = ""
    for k in range(total):
        if k % 4 == 0 or not p:
            sh("settings put global hide_error_dialogs %d" % (k // 4 % 2)); p = abre_limpo(); fixa()
        if k % 4 == 2: apaga(["falhas"])
        time.sleep(4); n, s, l = queda(sinal(11, p), p); e_ = estado(); c = classe(e_); g_ = guardas(l); fim = any("Force finishing" in x and "GuardActivity" in x for x in l); r.append(c); ts_.append(s)
        certo = [x[:5] for x in e_["pilha"]] == ["MainA", "Guard"]
        if g_: rep += 1; rep_ok += c == "voltou fixado" and certo
        if g_ or fim or c != "voltou fixado" or not certo: print("   F4.%d %s %s s; vigia reposta=%d; vigia encerrada=%s; %s" % (k, c, s, g_, fim, e_))
        if c != "voltou fixado" or g_:
            if c != "voltou fixado": foto("F4-%d" % k)
            resumo(l, 16)
        if c == "voltou fixado" or c == "voltou solto":
            if err(): fecha_erro()
            p = pid() if c == "voltou fixado" else ""
        else: p = ""
    sh("settings put global hide_error_dialogs 0"); b_ = [x for x in ts_ if x]
    prova("F4", conta_de(r) == {"voltou fixado": total}, "%s; reposição da vigia fixado: %d, certas %d; tempo mediano %s máx %s" % (conta_de(r), rep, rep_ok, sorted(b_)[len(b_) // 2] if b_ else None, max(b_ or [0])))

def f4c():
    """Fixado e solto, um de cada vez, no mesmo celular: a primeira queda nativa do app aberto do zero. Diz se fixar muda a chance de fechar."""
    r = {True: [], False: []}
    for k in range(24):
        sim = k % 2 == 0; p = abre_limpo(); x = vai("Fixar o app na tela")
        if sim: sh("input tap %d %d" % x); responde(True)
        if (fix() == "PINNED") != sim: r[sim].append("preparo falhou"); continue
        time.sleep(4); n, s, l = queda(sinal(11, p), p); c = classe(estado(6)); fim = any("Force finishing" in y and "GuardActivity" in y for y in l)
        r[sim].append(c + (" (vigia encerrada)" if fim else "") + (" (vigia reposta)" if guardas(l) else ""))
    prova("F4-comparação", None, "fixado: %s; solto: %s" % (conta_de(r[True]), conta_de(r[False])))

def sozinha(nome, vezes):
    """Principal raiz da tarefa, sem vigia, fixada, com estado salvo (tela apagada) e processo morto: ao acender, o Android a recria sozinha."""
    so_main = lambda f: sh("su 0 am start -f %s -n %s/.MainActivity" % (f, P)); r = []
    for k in range(vezes):
        for _ in range(4):
            p = abre_limpo(); time.sleep(3); so_main("0x10008000"); time.sleep(5); so_main("0x10008000"); time.sleep(4); pa = pilha()
            if len(pa) == 1: break
        if len(pa) != 1: r.append("preparo falhou"); print("   %s.%d preparo: pilha=%s" % (nome, k, pa)); continue
        fixa(); p = pid(); sh("input keyevent 223"); time.sleep(5); pb = pilha(); sh("logcat -b all -c"); sinal(9, p)(); time.sleep(3); pc = pilha(); fx = fix(); morto = pid() != p
        sh("input keyevent 224"); time.sleep(1); sh("wm dismiss-keyguard"); n = espera_principal(p, 15); time.sleep(4); l = log(); e_ = estado(8); c = classe(e_); r.append("%s, vigia reposta=%d" % (c, guardas(l)))
        print("   %s.%d %s; antes=%s apagada=%s morta=%s(%s, %s); vigia aberta=%d principal=%d; %s; processo principal=%r vigia=%r" % (nome, k, c, pa, pb, pc, morto, fx, guardas(l), starts(l), e_, pid(), pid(True)))
        if k == 0 or c != "voltou fixado": resumo(log(), 14)
        if c != "voltou fixado":
            foto("%s-%d" % (nome, k))
            print("   recusas: " + " / ".join(x.strip()[:200] for x in sh("logcat -d -v brief -b main,system").splitlines() if re.search(r"(?i)lock ?task|not finishing|cmp=" + re.escape(P), x))[:900])
            sh("input keyevent 4"); time.sleep(2); print("   depois de Voltar: %s" % estado(4))
        else:
            n2, s, l = queda(sinal(11, pid()), pid()); e2 = estado(); print("   %s.%d queda nativa depois: %s em %s s; vigia reposta=%d; %s" % (nome, k, classe(e2), s, guardas(l), e2)); r.append("depois: " + classe(e2))
            if err(): fecha_erro()
    d = conta_de(r); prova(nome, None if "preparo falhou" in d else all(x.startswith("voltou fixado") or x == "depois: voltou fixado" for x in d), d)

def f5(): sozinha("F5-sozinha", 2)

def f5b():
    for nome, sig in (("F5-os-dois-9", 9), ("F5-os-dois-11", 11)):
        r = []
        for k in range(3):
            p = abre_limpo(); fixa(); g_ = pid(True); time.sleep(3); par = "%s %s" % ((p, g_) if k % 2 else (g_, p)); n, s, l = queda(sinal(sig, par), p); e_ = estado(); c = classe(e_); r.append(c)
            if c != "voltou fixado" or guardas(l): print("   %s.%d %s em %s s; vigia reposta=%d; %s" % (nome, k, c, s, guardas(l), e_)); resumo(l, 12)
            if c == "EM BRANCO": foto("%s-%d" % (nome, k))
        prova(nome, conta_de(r) == {"voltou fixado": 3}, conta_de(r))

def f6():
    o = subprocess.run(["adb", "install", "-r", "-t", sys.argv[2]], capture_output=True, text=True, timeout=180); print("   controle:", o.stdout.strip(), o.stderr.strip()[:200])
    try: sozinha("F6-controle", 1)
    finally: solta_sys(); subprocess.run(["adb", "install", "-r", "-t", sys.argv[1]], capture_output=True, timeout=180)

def solta(nome, tranca=False):
    x = vai("Soltar o app"); sh("logcat -b all -c"); sh("input tap %d %d" % x); time.sleep(3); f = fix(); tr = trancada(); o = acha("^Fixar o app na tela$", None, 1 if tr else 8)
    if not o and not tr: print("   tela depois de soltar: %s" % [y for y, _ in tela()][-10:])
    exc = [y.strip()[:220] for y in sh("logcat -d -v brief -b main,system,crash").splitlines() if re.search(r"SecurityException|(?i:lock ?task)", y)][:4]
    prova(nome, f == "NONE" and tr == tranca and (tranca or bool(o)), "estado=%s; celular trancado=%s; Ritmo volta a oferecer fixar=%s; topo=%s; registro=%s" % (f, tr, bool(o), top(), exc))
    return tr

def abre_tranca():
    sh("input keyevent 224"); sh("input keyevent 82"); time.sleep(1); sh("input swipe 500 1800 500 500 200"); time.sleep(1.5)
    sh("input text 1234"); sh("input keyevent 66"); time.sleep(3); return not trancada()

def f7p():
    """Com senha no celular: o que acontece nas quedas em que o Android encerra a vigia junto e, com ela, a fixação."""
    sh("locksettings set-disabled false; locksettings set-pin 1234"); r = []
    try:
        for k in range(10):
            if trancada(): abre_tranca()
            p = abre_limpo()
            if trancada(): abre_tranca(); abre(); p = espera_principal()
            fixa(); time.sleep(3); n, s, l = queda(sinal(11, p), p); tr = trancada(); tp = top(); fim = any("Force finishing" in x and "GuardActivity" in x for x in l); pl = pilha(); f = fix()
            c = "vigia encerrada=%s, estado=%s, principal à frente=%s, celular trancado=%s" % (fim, f, "Main" in tp, tr); r.append(c)
            if tr and r.count(c) == 1: foto("f7p-%d" % k); print("   %s; topo=%s pilha=%s; destranca com a senha=%s e então %s" % (c, tp, pl, abre_tranca(), estado(5)))
            if err(): fecha_erro()
    finally:
        print("   senha fora: " + sh("locksettings clear --old 1234; locksettings set-disabled true").strip()[:200]); sh("input keyevent 224"); sh("wm dismiss-keyguard"); sh("input keyevent 82")
    prova("F7-senha-várias", not any("trancado=True" in x for x in r), conta_de(r))

def f7():
    abre_limpo(); fixa(); solta("F7-logo")
    p = abre_limpo(); fixa(); n, s, l = queda(sinal(11, p), p); e_ = estado()
    if err(): fecha_erro()
    if classe(e_) != "voltou fixado": prova("F7-depois-da-queda", None, "a queda não voltou fixada: %s" % e_)
    else: solta("F7-depois-da-queda")
    print("   senha: " + sh("locksettings set-disabled false; locksettings set-pin 1234").strip()[:200])
    try:
        p = abre_limpo(); print("   trancado antes de fixar=%s" % trancada()); fixa(); n, s, l = queda(sinal(11, p), p); e_ = estado(); tr = trancada()
        prova("F7-senha-queda", classe(e_) == "voltou fixado" and not tr, "trancado depois da queda=%s; %s" % (tr, e_))
        if err(): fecha_erro()
        if tr: foto("F7-senha-queda")
        if classe(e_) == "voltou fixado":
            if solta("F7-senha-soltar (trancar é o esperado)", True): ok = abre_tranca(); print("   destrancar com a senha: %s; %s" % (ok, estado(5)))
    finally:
        print("   senha fora: " + sh("locksettings clear --old 1234; locksettings set-disabled true").strip()[:200]); sh("input keyevent 224"); sh("wm dismiss-keyguard"); time.sleep(1); sh("input keyevent 82")

def f8(vez=1):
    p = abre_limpo(); fixa(); r = []; x = None
    for k in range(1, 9):
        sh("logcat -b all -c"); sinal(11, p)(); n = espera_principal(p, 10); time.sleep(1); e_ = estado(4); c = classe(e_); r.append(c)
        if err(): fecha_erro()
        x = acha("parou de funcionar", tela())
        if x: break
        if c != "voltou fixado": print("   F8 queda %d: %s" % (k, e_)); break
        p = pid()
    if not x and vez < 6: print("   F8 tentativa %d parou antes da 6ª queda: %s" % (vez, r)); return f8(vez + 1)
    if not x: foto("F8"); prova("F8", False, "sem o texto; %s; vigia=%d" % (r, len(vig()))); return
    time.sleep(3); f = fix(); tp = top(); sh("input keyevent 4"); time.sleep(1.5); sh("input keyevent 3"); time.sleep(1.5); firme = bool(acha("parou de funcionar", tela())); x = acha("parou de funcionar", None, 5) or x
    sh("input tap %d %d" % x[1]); n = espera_principal(); e_ = estado()
    prova("F8", k == 6 and f == "PINNED" and firme and classe(e_) == "voltou fixado", "texto na %dª queda, estado=%s topo=%s; resiste a Voltar e Início=%s; toque reabriu=%s: %s" % (k, f, tp, firme, bool(n), e_))

def f8r():
    """O toque no texto "parou de funcionar" reabre sempre? Fixado com Voltar e Início antes, fixado sem, e solto."""
    r = {}; ruim = 0
    for k in range(12):
        v = ("fixado+teclas", "fixado", "solto")[k % 3]; p = abre_limpo()
        if v != "solto": fixa()
        x = None
        for q in range(1, 8):
            sinal(11, p)(); n = espera_principal(p, 7); time.sleep(1.5)
            if err(): fecha_erro()
            if not n: x = acha("parou de funcionar", None, 5); break
            p = pid()
        if not x: r.setdefault(v, []).append("fechou antes do texto"); continue
        if v == "fixado+teclas": sh("input keyevent 4"); time.sleep(1.5); sh("input keyevent 3"); time.sleep(1.5)
        sh("logcat -b all -c"); sh("input tap %d %d" % x[1]); t0 = time.time(); n = espera_principal(t=30); c = "reabriu" if n and util(6) else "NÃO reabriu em 30 s"; r.setdefault(v, []).append(c)
        if c != "reabriu":
            ruim += 1; print("   F8r.%d %s %s: fix=%s topo=%s pilha=%s principal=%r vigia=%r janela=%s" % (k, v, c, fix(), top(), pilha(), pid(), pid(True), err())); foto("f8r-%d" % k)
            if ruim <= 2:
                for y in [y for y in sh("logcat -d -v epoch -b main,system,crash").splitlines() if (P in y or "omunicador" in y or re.search(r"ActivityT?a?s?k?Manager", y))][:40]: print("      " + y.strip()[:260])
                print("      processos: " + " / ".join(y for y in sh("ps -A -o PID,STAT,WCHAN,NAME").splitlines() if P in y))
            time.sleep(30); print("   +30 s: pilha=%s" % pilha()); sh("input tap %d %d" % x[1]); time.sleep(4); print("   outro toque: pilha=%s" % pilha())
            sh("input keyevent 223"); time.sleep(3); sh("input keyevent 224"); time.sleep(1); sh("wm dismiss-keyguard"); n = espera_principal(t=12); print("   apagar e acender a tela: voltou=%s pilha=%s" % (bool(n), pilha()))
    prova("F8-toque", all("NÃO" not in y for z in r.values() for y in z), {a: conta_de(b) for a, b in r.items()})

API = int(sh("getprop ro.build.version.sdk").strip())
r = subprocess.run(["adb", "install", "-r", "-t", sys.argv[1]], capture_output=True, text=True, timeout=180); print(r.stdout.strip(), r.stderr.strip()[:300])
sh("settings put system accelerometer_rotation 0"); sh("locksettings set-disabled true"); sh("svc power stayon true")
print("##### API %d, tela %s, erros na largada: %s" % (API, sh("wm size").strip(), err()))
for nome in os.environ["SO"].split():
    t0 = time.time(); print("== %s" % nome)
    try: globals()[nome]()
    except Exception as x:
        prova(nome, None, "o roteiro parou: %r" % x); traceback.print_exc(limit=3, file=sys.stdout); foto("erro-" + nome); print("   fixado=%s topo=%s pilha=%s trancado=%s" % (fix(), top(), pilha(), trancada())); resumo(log())
    print("   (%d s)" % (time.time() - t0))
