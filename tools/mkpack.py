# Gera um mapa de viagem (web/maps/<nome>.json e <nome>.p.json) a partir de exportações do Overpass.
# Uso: python3 tools/mkpack.py web/maps/litoral S,W,N,E blocos/*.json
# Duas camadas, para pesar pouco na memória da central:
#   <nome>.json      estradas principais da região inteira + cidades: {"r":[[classe,nome,mão única,[x,y,...],id]],"p":[...],"bb":[S,W,N,E],"mb":0.15,"sb":[blocos]}
#   <nome>/<n>.json  ruas de bairro em pedaços de 0,15° (~15 km), carregados só perto do carro ou do destino
#   <nome>.p.json    só os nomes das cidades (entram na busca ao abrir o app)
import json, math, sys
out, BB, files = sys.argv[1], [float(v) for v in sys.argv[2].split(',')], sys.argv[3:]
MB = 0.15
import os
KX = 111320*math.cos(math.radians(-29.6)); KY = 110540
P = lambda lat, lon: (round((lon+50.8)*KX), round(-(lat+29.6)*KY))
CLS = {'motorway':0,'motorway_link':0,'trunk':0,'trunk_link':0,'primary':1,'primary_link':1,'secondary':2,'secondary_link':2,
       'tertiary':3,'tertiary_link':3,'residential':4,'unclassified':4,'living_street':4}
ways, places = {}, {}
for f in files:
    for e in json.load(open(f))['elements']:
        t = e.get('tags', {})
        if e['type'] == 'node':
            if t.get('name'): places[e['id']] = [t['name'], 'town' if t.get('place') == 'village' else t.get('place'), *P(e['lat'], e['lon'])]
            continue
        if e.get('geometry') and t.get('highway') in CLS: ways[e['id']] = (t, [P(g['lat'], g['lon']) for g in e['geometry']], e['geometry'][len(e['geometry'])//2])
# pontos usados por mais de uma via (cruzamentos) e as pontas ficam sempre
cnt = {}
for t, pts, _ in ways.values():
    for p in set(pts): cnt[p] = cnt.get(p, 0)+1
    cnt[pts[0]] = cnt.get(pts[0], 0)+1; cnt[pts[-1]] = cnt.get(pts[-1], 0)+1
keep = {p for p, c in cnt.items() if c > 1}
# pontos que já existem no mapa base também ficam: é por eles que a região se liga às estradas de Taquara
import os
rj = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', 'web', 'region.json')
for c_, n_, ow_, f_ in json.load(open(rj))['roads']:
    for i in range(0, len(f_), 2): keep.add((f_[i], f_[i+1]))
def rdp(a, eps):
    if len(a) < 3: return a
    (x1, y1), (x2, y2) = a[0], a[-1]; L = math.hypot(x2-x1, y2-y1) or 1; dm, im = 0, 0
    for i in range(1, len(a)-1):
        x, y = a[i]; d = abs((y2-y1)*x-(x2-x1)*y+x2*y1-y2*x1)/L
        if d > dm: dm, im = d, i
    return rdp(a[:im+1], eps)[:-1]+rdp(a[im:], eps) if dm > eps else [a[0], a[-1]]
def simp(pts, eps):
    pts = [p for i, p in enumerate(pts) if i == 0 or p != pts[i-1]]
    res, cur = [pts[0]], [pts[0]]
    for p in pts[1:]:
        cur.append(p)
        if p in keep: res += rdp(cur, eps)[1:]; cur = [p]
    if len(cur) > 1: res += rdp(cur, eps)[1:]
    return res
R, SB = [], {}
cols = math.ceil((BB[3]-BB[1])/MB-1e-9)
for wid, (t, pts, mid) in ways.items():
    c = CLS[t['highway']]; s = simp(pts, 3 if c == 4 else 6)
    if len(s) < 2: continue
    nm = t.get('name') or t.get('ref') or ''
    if t.get('ref') and t.get('name') and c <= 1: nm = t['name']+' ('+t['ref']+')'
    w = [c, nm, 1 if t.get('oneway') == 'yes' else 0, [v for p in s for v in p], wid]
    if c <= 3: R.append(w); continue
    r_ = min(max(int((mid['lat']-BB[0])//MB), 0), 99); c_ = min(max(int((mid['lon']-BB[1])//MB), 0), cols-1)
    SB.setdefault(r_*cols+c_, []).append(w)
pl = list(places.values())
os.makedirs(out, exist_ok=True)
for k, L in SB.items(): json.dump({'r': L}, open(os.path.join(out, '%d.json' % k), 'w'), separators=(',', ':'), ensure_ascii=False)
json.dump({'r': R, 'p': pl, 'bb': BB, 'mb': MB, 'sb': sorted(SB)}, open(out+'.json', 'w'), separators=(',', ':'), ensure_ascii=False)
json.dump(pl, open(out+'.p.json', 'w'), separators=(',', ':'), ensure_ascii=False)
print(len(R), 'estradas principais', sum(len(L) for L in SB.values()), 'ruas em', len(SB), 'pedaços', len(pl), 'lugares')
