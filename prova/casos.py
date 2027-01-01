"""Casos do app real num celular simulado. Uso: casos.py <apk>. Sai sempre com 0: quem lê decide."""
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
    return m.group(1).replace(P + "/", "") if m else "?"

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
    d = next((ts(x) for x in l if "Displayed" in x and "MainActivity" in x and ts(x) > zero), None)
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
    if not err(): return None
    t = toca("^(Open app again|Close app|Close|OK)$", 6, False); time.sleep(3); return t

def prova(caso, ok, info):
    print("RESULTADO|%s|%s|%s|%s" % (API, caso, {True: "PASSOU", False: "REPROVOU", None: "SEM PROVA"}[ok], info))

def resumo(l, n=14):
    for x in l[-n:]: print("   log " + x.strip()[:210])

def texto_escrito(t):
    a = acha("^Texto escrito: ", t)
    return a[0][15:] if a else None

def escreve(letras="cas"):
    entra(); toca("Escrever")
    for c in letras: toca("^%s$" % c)
    t = texto_escrito(tela())
    assert t, "não achei o texto escrito"
    return t

def texto_depois():
    entra(); toca("Escrever"); time.sleep(1)
    t = tela()
    return texto_escrito(t), t

# ---- casos ----
def a():
    abre_limpo()
    l = log(); i = next((ts(x) for x in l if "START" in x and "GuardActivity" in x), 0); d = next((ts(x) for x in l if "Displayed" in x and "MainActivity" in x), 0)
    h = set(re.findall(r"Hist\s+#\d+: ActivityRecord\{\S+ \S+ " + re.escape(P) + r"/\.(\w+) (t\d+)", sh("dumpsys activity activities")))
    for x in [x for x in log(True) if "START" in x and "Activity" in x][-2:]: print("   " + x[:260])
    tarefas = {x[1] for x in h}
    prova("a", {x[0] for x in h} == {"GuardActivity", "MainActivity"} and len(tarefas) == 1, "aberta em %.2f s (1ª vez, dados limpos); %s" % (d - i, sorted(h)))
    sh("am force-stop " + P); sh("input keyevent KEYCODE_HOME"); time.sleep(2); sh("logcat -b all -c"); abre(); espera_principal(); time.sleep(2); l = log()
    i = next((ts(x) for x in l if "START" in x and "GuardActivity" in x), 0); d = next((ts(x) for x in l if "Displayed" in x and "MainActivity" in x), 0)
    print("   2ª abertura: %.2f s" % (d - i)); foto("a")
    time.sleep(8)
    for g in (True, False):
        m = sh("dumpsys meminfo " + pid(g))
        prova("k-" + ("guard" if g else "principal"), True, "PSS " + " ".join((re.search(r"TOTAL.*", m) or [""])[0].split())[:90] + " (KB)")
    q = pid(); o = sh("run-as %s kill -9 %s; echo código $?" % (P, q)); time.sleep(4); print("   run-as kill -9: %s; processo %s -> %s" % (o.strip()[:200], q, pid()))

def b(como):
    p = abre_limpo(); antes = escreve(); time.sleep(1)
    if como == "botão":
        toca("^Frases$"); x = ritmo("Forçar queda"); f = lambda: sh("input tap %d %d" % x)
    else: f = sinal(11, p)
    antes_p = pilha(); n, s, l = queda(f, p); e = err(); foto("b-" + como); print("   pilha antes=%s depois=%s" % (antes_p, pilha()))
    if e:
        z = fecha_erro(); print("   janela de erro: toquei em %r; processo %s -> %s; topo=%s; pilha=%s" % (z, n, pid(), top(), pilha()))
    depois, t = texto_depois() if pid() and "Main" in top() else (None, tela())
    prova("b-" + como, bool(n and s) and depois == antes, "volta em %s s; texto antes=%r depois=%r; erro=%s; marca=%s; topo=%s" % (s, antes, depois, e, mark(), top()))
    if not n or depois != antes or e: resumo(l); print("   tela", [x for x, _ in t][:25])

def c():
    p = abre_limpo(); entra(); x = ritmo("Forçar erro")
    n, s, l = queda(lambda: sh("input tap %d %d" % x), p); e = err(); foto("c")
    caladas = any(re.search(r"Comunicador\s*: 3 ", y) for y in l)
    prova("c", bool(n and s) and not e and caladas, "volta em %s s; erro=%s; evento 3 no log=%s; marca=%s" % (s, e, caladas, mark()))
    if not n or e or not caladas: resumo(l)

def som():
    a = sh("dumpsys audio")
    pl = [x for x in a.splitlines() if "state:started" in x and re.search("USAGE_ALARM|usage=4 ", x)]
    if not pl and API < 28: print("   dumpsys audio: " + " / ".join(x.strip() for x in a.splitlines() if re.search("piid|u/pid|player", x))[-600:])
    fg = "isForeground=true" in sh("dumpsys activity services " + P)
    return pl, fg

def d():
    p = abre_limpo(); entra(); toca("^Tocar a campainha$"); time.sleep(3)
    s0, f0 = som(); b0 = acha("^Silenciar", espera=4)
    n, s, l = queda(sinal(11, p), p); time.sleep(3); e = err(); foto("d")
    if e: print("   janela de erro: toquei em %r; processo %s -> %s; topo=%s" % (fecha_erro(), n, pid(), top()))
    s1, f1 = som(); b1 = acha("^Silenciar a campainha$", espera=8)
    meu = any(("pid:%s " % n) in x or ("/%s " % (pid() or n)) in x for x in s1)
    prova("d", bool(n and b0 and b1 and s0 and s1), "antes: Silenciar=%s som=%d serviço=%s; volta em %s s; depois: Silenciar=%s som=%d (do processo novo=%s) serviço=%s; erro=%s" % (bool(b0), len(s0), f0, s, bool(b1), len(s1), meu, f1, e))
    for x in s0[:2] + s1[:2]: print("   som " + x.strip()[:200])
    if not (b1 and s1): resumo(l); print("   tela", [x for x, _ in tela()][:25])
    if b1:
        toca("^Silenciar a campainha$"); time.sleep(3); s2, _ = som(); print("   depois de Silenciar: som=%d" % len(s2))

def e(n_sinal):
    p = abre_limpo(); tempos = []; er = []
    for i in range(3):
        n, s, l = queda(sinal(n_sinal, p), p); tempos.append(s); er.append(err())
        if not n: break
        p = n
        if i == 1: dois = acha("falhou várias vezes", tela())
    foto("e-%d" % n_sinal)
    if not n: prova("e-sinal%d" % n_sinal, False, "não voltou na queda %d; tempos=%s; erro=%s; topo=%s" % (i + 1, tempos, er, top())); resumo(l); return
    if err(): print("   janela de erro: toquei em %r; processo %s -> %s; topo=%s; pilha=%s" % (fecha_erro(), n, pid(), top(), pilha()))
    faixa = acha("falhou várias vezes", espera=6); m = mark()
    if not faixa:
        prova("e-sinal%d" % n_sinal, False if not any(er) else None, "sem faixa à vista; tempos=%s; erro=%s; marca=%s; tela=%s" % (tempos, er, m, [x for x, _ in tela()][:12])); resumo(l); return
    sh("input tap %d %d" % faixa[1]); time.sleep(2)
    t = tela(); m2 = mark(); saiu = not acha("falhou várias vezes", t)
    prova("e-sinal%d" % n_sinal, not dois and saiu and falhas(m) == 3 and falhas(m2) == 0, "faixa na 2ª=%s, na 3ª=sim; tocar tira=%s; tempos=%s; erro=%s; marca %s -> %s" % (bool(dois), saiu, tempos, er, m, m2))
    if not saiu: print("   tela", [x for x, _ in t][:12])

def f():
    p = abre_limpo(); entra(); sh("logcat -b all -c")
    sh("input keyevent KEYCODE_HOME"); time.sleep(3); m0 = mark(); abre(); time.sleep(4); q = pid(); m = mark(); l = log()
    prova("f-ida-e-volta", q == p and "Main" in top() and falhas(m) == 0 and not err(), "processo %s -> %s; marca fora=%s dentro=%s; topo=%s; vigia abriu %d vez(es)" % (p, q, m0, m, top(), starts(l)))
    n, s, l = queda(sinal(11, p), p)
    prova("f-queda-depois-da-ida-e-volta", bool(n and s) and falhas(mark()) == 1, "volta em %s s; marca=%s; erro=%s" % (s, mark(), err()))
    if not n: resumo(l)
    p = abre_limpo(); sh("input keyevent KEYCODE_HOME"); time.sleep(3); sh("logcat -b all -c"); sinal(9, p)(); time.sleep(8)
    q = pid(); tp = top(); l = log(); m0 = mark(); abre(); n = espera_principal(p); time.sleep(1); m = mark()
    prova("f-morto-atrás", not q and P not in tp and "Main" not in tp and starts(l) == 0 and bool(n) and falhas(m) == 0, "8 s depois: processo=%r topo=%s aberturas=%d marca=%s; pelo ícone: %s, marca=%s" % (q, tp, starts(l), m0, "abriu" if n else "NÃO abriu", m))
    if q or not n or falhas(m): resumo(log())

def g():
    p = abre_limpo(); entra(); sh("logcat -b all -c"); sh("input keyevent KEYCODE_BACK"); time.sleep(6)
    tp = top(); q = pid(); l = log(); m0 = mark(); abre(); time.sleep(4)
    prova("g", "Main" not in tp and "Guard" not in tp and q == p and starts(l) == 0 and pid() == p and "Main" in top() and falhas(mark()) == 0, "topo=%s; processo %s -> %s; aberturas=%d; marca fora=%s; pelo ícone topo=%s marca=%s" % (tp, p, q, starts(l), m0, top(), mark()))

def tarefas(): return sh("am stack list")
def h(modo):
    p = abre_limpo(); entra(); sh("logcat -b all -c")
    if modo == "dedo":
        sh("input keyevent KEYCODE_APP_SWITCH"); time.sleep(3); foto("h-recentes")
        mr = mark(); t = tela(); print("   recentes: marca=%s topo=%s tela=%s" % (mr, top(), t[:14]))
        for ms in (250, 120, 450):
            c = acha("Comunicador", t); x, y = c[1] if c and 300 < c[1][1] < 1900 else (540, 1100)
            sh("input swipe %d %d 1075 %d %d" % (min(x, 400), y, y, ms) if API <= 27 else "input swipe %d %d %d 20 %d" % (x, y + 200, x, ms)); time.sleep(2)
            sumiu = P not in tarefas(); print("   arrasto de %d ms: saiu=%s" % (ms, sumiu))
            if sumiu: break
            if "Recents" not in top() and "auncher" not in top(): sh("input keyevent KEYCODE_APP_SWITCH"); time.sleep(3)
            t = tela()
        for _ in range(4):
            if sumiu: break
            a = acha("(?i)^clear all$", tela())
            if a: sh("input tap %d %d" % a[1]); time.sleep(3); sumiu = P not in tarefas(); print("   Clear all: saiu=%s" % sumiu); break
            sh("input swipe 200 1100 1000 1100 200"); time.sleep(1)
        foto("h-depois"); sh("input keyevent KEYCODE_HOME")
    else:
        i = None
        for x in tarefas().splitlines():
            y = re.match(r"\s*(?:Stack|RootTask) id=(\d+)", x)
            if y: i = y.group(1)
            if P in x: break
        r = sh("am stack remove %s" % i); time.sleep(3); sumiu = P not in tarefas()
        if not sumiu: r += sh("am task remove %s" % i) + sh("am help | grep -iE -A2 'remove'"); time.sleep(3); sumiu = P not in tarefas()
        if not sumiu: print("   am stack/task remove %s: %s" % (i, r.strip()[:500]))
    time.sleep(6); q = pid(); tp = top(); l = log(); m0 = mark()
    if not sumiu: prova("h-" + modo, None, "a tarefa não saiu da lista; topo=%s" % tp); print("  ", tarefas()[:900]); return
    abre(); n = espera_principal(); time.sleep(2); m = mark(); fala = acha("falhou várias|reiniciou", tela())
    prova("h-" + modo, "Main" not in tp and "Guard" not in tp and starts(l) == 0 and bool(n) and falhas(m) == 0 and not fala, "processo depois=%r topo=%s aberturas=%d marca=%s; pelo ícone: marca=%s" % (q, tp, starts(l), m0, m))
    if starts(l) or falhas(m) or not n: resumo(log())

def i():
    p = abre_limpo(); entra(); sh("logcat -b all -c")
    sh("input keyevent KEYCODE_SLEEP"); time.sleep(5); m0 = mark(); sh("input keyevent KEYCODE_WAKEUP"); time.sleep(1); sh("wm dismiss-keyguard"); time.sleep(4)
    l = log(); m = mark()
    prova("i", pid() == p and "Main" in top() and starts(l) == 0 and falhas(m) == 0, "processo %s -> %s; topo=%s; aberturas=%d; marca apagada=%s acesa=%s" % (p, pid(), top(), starts(l), m0, m))

def j(n_sinal):
    p = abre_limpo(); tempos = []; er = []
    for k in range(1, 7):
        if k < 6:
            n, s, l = queda(sinal(n_sinal, p), p); tempos.append(s); er.append(bool(err()))
            if not n: break
            p = n
        else:
            sh("logcat -b all -c"); sinal(n_sinal, p)(); time.sleep(6)
    nome = "j-sinal%d" % n_sinal; foto(nome)
    if k < 6: prova(nome, False, "não voltou na queda %d; tempos=%s; janela de erro=%s; topo=%s" % (k, tempos, er, top())); resumo(l); print("   tela", [x for x, _ in tela()][:10]); return
    ej = err()
    if ej: print("   janela de erro: toquei em %r; topo=%s" % (fecha_erro(), top()))
    x = acha("parou de funcionar", espera=6); tp = top(); q = pid(); e0 = ej or err()
    if ej:
        foto(nome + "-depois"); print("   depois da janela: pilha=%s, tela=%s" % (pilha(), [y for y, _ in tela()][:8]))
        if not x: abre(); print("   pelo ícone: abriu=%s pilha=%s marca=%s" % (bool(espera_principal()), pilha(), mark()))
    if not x: prova(nome, False if not e0 else None, "sem o texto; topo=%s processo=%r tempos=%s erro=%s tela=%s" % (tp, q, tempos, e0, [y for y, _ in tela()][:8])); resumo(log()); return
    time.sleep(5); parado = not pid()
    sh("input tap %d %d" % x[1]); n = espera_principal(); time.sleep(1)
    prova(nome, parado and bool(n), "parou na 6ª queda (topo=%s, principal morta=%s); tempos das 5 voltas=%s; janela de erro=%s/%s; tocar reabriu=%s; faixa do modo seguro=%s" % (tp, parado, tempos, er, e0, bool(n), bool(acha("falhou várias", espera=4))))

def n(como, vezes):
    """Quantas vezes a primeira falha nativa, com o app aberto do zero, encerra também a vigia."""
    linhas = []; fora = 0
    for k in range(vezes):
        p = abre_limpo(); time.sleep(0 if k % 2 else 10)
        if como == "botão":
            entra(); x = ritmo("Forçar queda"); f = lambda: sh("input tap %d %d" % x)
        else: f = sinal(como, p)
        pa = pilha(); novo, s, l = queda(f, p); pd = pilha()
        fim = any("Force finishing" in x and "GuardActivity" in x for x in l); pausa = any("Exception thrown during pause" in x for x in l); barrada = any(re.search("Abort background|Background activity (start|launch).*(block|abort)", x, re.I) for x in l)
        ok = bool(novo and s); fora += not ok
        linhas.append("   %d: voltou=%s %s s; antes=%s depois=%s; vigia encerrada=%s; exceção na pausa=%s; barrada=%s; janela=%s" % (k + 1, ok, s, pa, pd, fim, pausa, barrada, bool(err())))
        if fim and not any("Force finishing" in x for x in linhas): linhas += ["      " + x.strip()[:200] for x in l if not re.search(r"Comunicador\s*:", x)][:12]
    prova("n-%s" % como, fora == 0 and not any("encerrada=True" in x for x in linhas), "não voltou em %d de %d; vigia encerrada em %d" % (fora, vezes, sum("encerrada=True" in x for x in linhas)))
    print("\n".join(linhas))

API = int(sh("getprop ro.build.version.sdk").strip())
r = subprocess.run(["adb", "install", "-r", "-t", sys.argv[1]], capture_output=True, text=True, timeout=180); print(r.stdout.strip(), r.stderr.strip()[:300])
sh("settings put system accelerometer_rotation 0"); sh("locksettings set-disabled true"); sh("svc power stayon true")
print("##### API %d, tela %s, erros na largada: %s" % (API, sh("wm size").strip(), err()))
so = os.environ.get("SO", "").split()
for nome, fn in [("a", a), ("b-sinal", lambda: b("sinal")), ("b-botão", lambda: b("botão")), ("c", c), ("d", d), ("e-9", lambda: e(9)), ("e-11", lambda: e(11)), ("f", f), ("g", g),
                 ("h-dedo", lambda: h("dedo")), ("h-comando", lambda: h("comando")), ("i", i), ("j-9", lambda: j(9)), ("j-11", lambda: j(11)), ("n-11", lambda: n(11, 12)), ("n-9", lambda: n(9, 4)), ("n-botão", lambda: n("botão", 5))]:
    if so and nome not in so: continue
    t0 = time.time()
    try: fn()
    except Exception as x:
        prova(nome, None, "roteiro parou: %s" % str(x)[:500]); foto("parou-" + nome); resumo(log())
        if not isinstance(x, AssertionError): traceback.print_exc()
    with open("saida/%s.log" % nome, "w") as z: z.write("\n".join(log(True)[-4000:]))
    print("-- %s: %d s" % (nome, time.time() - t0))
