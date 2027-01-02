"""Toda função do sistema que cada .so do APK exige (UND, não fraca) existe nas bibliotecas do NDK daquele nível? Uso: simbolos.py <sysroot/usr/lib> <apk>..."""
import glob, os, re, subprocess, sys, tempfile, zipfile
T = {"arm64-v8a": "aarch64-linux-android", "armeabi-v7a": "arm-linux-androideabi", "x86_64": "x86_64-linux-android"}
def dyn(f): return subprocess.run(["readelf", "-W", "--dyn-syms", f], capture_output=True, text=True).stdout.splitlines()
def needed(f): return re.findall(r"\(NEEDED\).*\[(.*)\]", subprocess.run(["readelf", "-W", "-d", f], capture_output=True, text=True).stdout)
root = sys.argv[1]
for apk in sys.argv[2:]:
    d = tempfile.mkdtemp(); z = zipfile.ZipFile(apk); [z.extract(n, d) for n in z.namelist() if n.startswith("lib/")]
    for so in sorted(glob.glob(d + "/lib/*/*.so")):
        abi = so.split("/")[-2]; und = set()
        for l in dyn(so):
            c = l.split()
            if len(c) >= 8 and c[6] == "UND" and c[4] == "GLOBAL": und.add(c[7].split("@")[0])
        for api in (26, 27, 28):
            have, miss = set(), []
            for n in needed(so):
                p = "%s/%s/%d/%s" % (root, T[abi], api, n)
                if not os.path.exists(p):
                    q = os.path.dirname(so) + "/" + n; p = q if os.path.exists(q) else None
                if not p: miss.append(n); continue
                for l in dyn(p):
                    c = l.split()
                    if len(c) >= 8 and c[6] != "UND": have.add(c[7].split("@")[0])
            print("SIMBOLOS|%s|%s|API %d|exige %d|faltam %s|bibliotecas ausentes %s" % (abi, os.path.basename(so), api, len(und), sorted(und - have), miss), flush=True)
