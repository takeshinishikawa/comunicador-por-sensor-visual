import re, sys
def load(p):
    d = {}
    for i, l in enumerate(open(p)):
        a = l.split(); d[(a[0], a[1], i)] = [float(x) for x in a[2:]]
    return d
b, h = load(sys.argv[1]), load(sys.argv[2])
assert b and b.keys() == h.keys(), (len(b), len(h))
def kind(k): return ('LIVE' if k[0].startswith('LIVE') else 'IMAGE', re.sub(r'\d+$', '', k[1]).split('_')[0])
m = {}
for k in b:
    dif = max(abs(x - y) for x, y in zip(b[k], h[k])); n, w, v = m.get(kind(k), (0, 0.0, 0.0))
    m[kind(k)] = (n + 1, max(w, dif), max(v, max(abs(x) for x in b[k])))
for k, (n, w, v) in sorted(m.items()): print(f'COMPARA {k[0]} {k[1]}: {n} linhas, maior diferença {w:.3g} (maior valor {v:.3g})')
print('COMPARA arquivos idênticos byte a byte:', open(sys.argv[1]).read() == open(sys.argv[2]).read())
