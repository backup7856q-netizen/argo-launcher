"""Gera o pacote de mapa do Rio Grande do Sul inteiro para a Cerato OS.

Uso:  python3 tools/mkstate.py rio-grande-do-sul-latest.osm.pbf saida/ [lat1,lon1,lat2,lon2]
Fonte do .pbf: https://download.openstreetmap.fr/extracts/south-america/brazil/south/
(dados © colaboradores do OpenStreetMap, ODbL)

Saída (pasta que vira o pacote `mapa-rs.zip`):
  meta.json            origem da projeção, tamanhos de tile, lista de tiles existentes
  names.json           nomes de ruas/estradas (índices usados nos tiles e no grafo)
  places.json          cidades, vilas, bairros... para a busca de destino
  streets.json         ruas com nome (um ponto por rua e cidade) para a busca
  t0.json              estado inteiro: rodovias principais e grandes lagoas
  t1/X_Y.json          tiles de 64 km: rodovias e estradas (classes 0-3)
  t2/X_Y.json          tiles de 8 km: todas as ruas
  (nos tiles, cada linha é [x0,y0, dx1,dy1, ...]: o primeiro ponto e depois as diferenças)
  graph.bin            grafo de rotas (veja GRAPH_FORMAT abaixo)

Coordenadas: metros numa projeção equirretangular local com origem em (-29.6, -50.8),
a mesma do region.json antigo (x para leste, y para o sul).
"""
import osmium, math, json, sys, os, struct, collections, time
import numpy as np

LAT0, LON0 = -29.60, -50.80
KX = 111320 * math.cos(math.radians(LAT0)); KY = 110540
def P(lon, lat): return (round((lon - LON0) * KX), round(-(lat - LAT0) * KY))

CLS = {'motorway':0,'motorway_link':0,'trunk':0,'trunk_link':0,'primary':1,'primary_link':1,
       'secondary':2,'secondary_link':2,'tertiary':3,'tertiary_link':3,
       'residential':4,'unclassified':4,'living_street':4,'road':4}
SPEED = [90, 70, 60, 50, 30]          # km/h por classe quando não há maxspeed
PLACE_T = {'city':0,'town':1,'village':2,'suburb':3,'hamlet':4,'neighbourhood':5,'quarter':5,'locality':6,'island':6}
T1, T2 = 64000, 8000                  # tamanho dos tiles (m)

src, out = sys.argv[1], sys.argv[2]
# opcional: recorte "lat1,lon1,lat2,lon2" (usado para o mapa pequeno embutido no APK)
BB = None
if len(sys.argv) > 3:
    a1, o1, a2, o2 = map(float, sys.argv[3].split(','))
    (x1, y1), (x2, y2) = P(min(o1, o2), max(a1, a2)), P(max(o1, o2), min(a1, a2))
    BB = (x1, y1, x2, y2)
def inside(xy): return BB is None or (BB[0] <= xy[0] <= BB[2] and BB[1] <= xy[1] <= BB[3])
os.makedirs(out + '/t1', exist_ok=True); os.makedirs(out + '/t2', exist_ok=True)

names = ['']; nidx = {'': 0}
def nid(n):
    if n not in nidx: nidx[n] = len(names); names.append(n)
    return nidx[n]

def speed_of(t, c):
    v = t.get('maxspeed', '')
    try:
        v = int(v.split()[0])
        if 5 <= v <= 130: return v
    except Exception: pass
    return 0

class H(osmium.SimpleHandler):
    def __init__(s):
        super().__init__(); s.ways = []; s.places = []; s.rivers = []; s.water = []
    def node(s, n):
        t = n.tags; p = t.get('place')
        if p in PLACE_T and t.get('name') and inside(P(n.location.lon, n.location.lat)):
            s.places.append((t['name'], PLACE_T[p], P(n.location.lon, n.location.lat), int(t.get('population', '0') or 0) if t.get('population', '').isdigit() else 0))
    def way(s, w):
        t = w.tags; h = t.get('highway')
        if h in CLS:
            if t.get('access') in ('no', 'private') or t.get('motor_vehicle') in ('no', 'private') or t.get('area') == 'yes': return
            try: pts = [(nd.ref, P(nd.lon, nd.lat)) for nd in w.nodes]
            except osmium.InvalidLocationError: return
            if len(pts) < 2: return
            if BB and not any(inside(q) for _, q in pts): return
            c = CLS[h]
            ow = t.get('oneway', '')
            o = 1 if ow in ('yes', '1', 'true') else -1 if ow == '-1' else 0
            if o == 0 and (t.get('junction') in ('roundabout', 'circular') or h in ('motorway', 'motorway_link')) and ow != 'no': o = 1
            nm = t.get('name') or t.get('ref') or ''
            if t.get('ref') and t.get('name') and c <= 1: nm = t['name'] + ' (' + t['ref'] + ')'
            s.ways.append((c, nid(nm), o, speed_of(t, c), pts, h.endswith('_link')))
        elif t.get('waterway') == 'river':
            try:
                pts = [P(nd.lon, nd.lat) for nd in w.nodes]
                if any(inside(q) for q in pts): s.rivers.append((t.get('name', ''), pts))
            except osmium.InvalidLocationError: pass
    def area(s, a):
        t = a.tags
        if t.get('natural') == 'water' or t.get('landuse') == 'reservoir':
            for ring in a.outer_rings():
                try: pts = [P(n.lon, n.lat) for n in ring]
                except osmium.InvalidLocationError: continue
                xs = [p[0] for p in pts]; ys = [p[1] for p in pts]
                ar = abs(sum(pts[i][0] * pts[i - 1][1] - pts[i - 1][0] * pts[i][1] for i in range(len(pts)))) / 2
                if ar > 20000 and any(inside(q) for q in pts): s.water.append((ar, pts))

t0 = time.time()
h = H(); h.apply_file(src, locations=True, idx='flex_mem')
print('lido', len(h.ways), 'vias', len(h.places), 'lugares', len(h.rivers), 'rios', len(h.water), 'águas', round(time.time() - t0), 's')

# ---------- simplificação ----------
def rdp(pts, eps):
    if len(pts) < 3: return list(pts)
    a = np.asarray(pts, dtype=np.float64); keep = np.zeros(len(a), bool); keep[0] = keep[-1] = True
    st = [(0, len(a) - 1)]
    while st:
        i, j = st.pop()
        if j <= i + 1: continue
        x1, y1 = a[i]; x2, y2 = a[j]; L = math.hypot(x2 - x1, y2 - y1)
        seg = a[i + 1:j]
        d = (np.abs((y2 - y1) * seg[:, 0] - (x2 - x1) * seg[:, 1] + x2 * y1 - y2 * x1) / L) if L > 0 else np.hypot(seg[:, 0] - x1, seg[:, 1] - y1)
        k = int(np.argmax(d))
        if d[k] > eps: m = i + 1 + k; keep[m] = True; st.append((i, m)); st.append((m, j))
    return [tuple(map(int, p)) for p in a[keep]]

def flat(pts): return [v for p in pts for v in p]
def dflat(pts):
    """[x0,y0, dx1,dy1, ...]: diferenças deixam o JSON bem menor."""
    o = [pts[0][0], pts[0][1]]
    for i in range(1, len(pts)): o += [pts[i][0] - pts[i - 1][0], pts[i][1] - pts[i - 1][1]]
    return o

# ---------- grafo ----------
use = collections.Counter()
for c, n, o, sp, pts, lk in h.ways:
    for r, _ in pts: use[r] += 1
    use[pts[0][0]] += 1; use[pts[-1][0]] += 1
nodes = {}; NXY = []
def gnode(r, xy):
    i = nodes.get(r)
    if i is None: i = nodes[r] = len(NXY); NXY.append(xy)
    return i
edges = []   # (a, b, len, name, cls, oneway, speed, geom[])
for c, n, o, sp, pts, lk in h.ways:
    if o == -1: pts = pts[::-1]; o = 1
    start = 0
    for k in range(1, len(pts)):
        if k == len(pts) - 1 or use[pts[k][0]] > 1:
            seg = [p for _, p in pts[start:k + 1]]
            L = sum(math.hypot(seg[i][0] - seg[i - 1][0], seg[i][1] - seg[i - 1][1]) for i in range(1, len(seg)))
            a = gnode(pts[start][0], pts[start][1]); b = gnode(pts[k][0], pts[k][1])
            if a != b or L > 0:
                g = rdp(seg, 3)[1:-1]
                edges.append([a, b, L, n, c, o, sp, g])
            start = k
print('grafo bruto', len(NXY), 'nós', len(edges), 'arestas')

# maior componente conexa (ignorando sentido): evita "grudar" a rota numa rua isolada
par = list(range(len(NXY)))
def find(x):
    while par[x] != x: par[x] = par[par[x]]; x = par[x]
    return x
for e in edges:
    ra, rb = find(e[0]), find(e[1])
    if ra != rb: par[ra] = rb
comp = collections.Counter(find(i) for i in range(len(NXY)))
big = comp.most_common(1)[0][0]
edges = [e for e in edges if find(e[0]) == big]
print('maior componente', comp[big], 'nós de', len(NXY))

# renumera os nós ordenados por célula de 1 km (índice espacial para achar o nó mais próximo)
used = sorted({e[0] for e in edges} | {e[1] for e in edges})
xs = np.array([NXY[i][0] for i in used]); ys = np.array([NXY[i][1] for i in used])
CELL = 1000
gx0, gy0 = int(xs.min() // CELL), int(ys.min() // CELL)
GW, GH = int(xs.max() // CELL) - gx0 + 1, int(ys.max() // CELL) - gy0 + 1
cell = ((ys // CELL).astype(np.int64) - gy0) * GW + ((xs // CELL).astype(np.int64) - gx0)
order = np.argsort(cell, kind='stable')
newid = {used[o]: i for i, o in enumerate(order)}
N = len(used)
nx = xs[order].astype(np.int32); ny = ys[order].astype(np.int32)
cellOff = np.searchsorted(cell[order], np.arange(GW * GH + 1)).astype(np.uint32)
E = len(edges)
ea = np.zeros(E, np.uint32); eb = np.zeros(E, np.uint32); el = np.zeros(E, np.float32)
en = np.zeros(E, np.uint32); ef = np.zeros(E, np.uint8); es = np.zeros(E, np.uint8)
goff = np.zeros(E + 1, np.uint32); geo = []
for i, (a, b, L, n, c, o, sp, g) in enumerate(edges):
    ea[i] = newid[a]; eb[i] = newid[b]; el[i] = L; en[i] = n; ef[i] = c | (o << 3); es[i] = sp
    geo.extend(flat(g)); goff[i + 1] = len(geo) // 2
geo = np.array(geo, np.int32)
# adjacência: para cada nó, as arestas que saem dele (id*2 = sentido a->b, id*2+1 = b->a)
adj = [[] for _ in range(N)]
for i in range(E):
    adj[ea[i]].append(i * 2)
    if not (ef[i] >> 3) & 1: adj[eb[i]].append(i * 2 + 1)
adjOff = np.zeros(N + 1, np.uint32); flatadj = []
for i in range(N): flatadj.extend(adj[i]); adjOff[i + 1] = len(flatadj)
flatadj = np.array(flatadj, np.uint32)

GRAPH_FORMAT = """graph.bin, little endian:
  cabeçalho 16 x uint32: 'CGR1', N, E, G(pontos de geometria), A(entradas de adjacência),
     GW, GH, gx0, gy0, CELL, 0...
  depois, alinhados em 4 bytes, nesta ordem:
  nx int32[N], ny int32[N], cellOff uint32[GW*GH+1], adjOff uint32[N+1], adj uint32[A],
  ea uint32[E], eb uint32[E], len float32[E], name uint32[E], goff uint32[E+1],
  geo int32[2G], flags uint8[E] (classe | mão única<<3), speed uint8[E] (km/h, 0 = sem placa)"""
with open(out + '/graph.bin', 'wb') as f:
    hdr = [0x31524743, N, E, len(geo) // 2, len(flatadj), GW, GH, gx0 & 0xffffffff, gy0 & 0xffffffff, CELL] + [0] * 6
    f.write(struct.pack('<16I', *hdr))
    for arr in (nx, ny, cellOff, adjOff, flatadj, ea, eb, el, en, goff, geo, ef, es):
        f.write(arr.tobytes())
print('graph.bin', os.path.getsize(out + '/graph.bin') // 1024, 'KB', N, 'nós', E, 'arestas', len(geo) // 2, 'pontos')

# ---------- tiles de desenho ----------
def tiles_of(pts, T):
    s = set()
    for x, y in pts: s.add((x // T, y // T))
    return s

def build_level(T, eps_by_cls, maxc, river_eps, water_min, water_eps, river_min):
    tl = collections.defaultdict(lambda: {'r': [], 'v': [], 'w': []})
    for c, n, o, sp, pts, lk in h.ways:
        if c > maxc: continue
        p = rdp([q for _, q in pts], eps_by_cls[c])
        if len(p) < 2: continue
        for k in tiles_of(p, T): tl[k]['r'].append([c, n, dflat(p)])
    for nm, pts in h.rivers:
        L = sum(math.hypot(pts[i][0] - pts[i - 1][0], pts[i][1] - pts[i - 1][1]) for i in range(1, len(pts)))
        if L < river_min: continue
        p = rdp(pts, river_eps)
        for k in tiles_of(p, T): tl[k]['v'].append(dflat(p))
    for ar, pts in h.water:
        if ar < water_min: continue
        p = rdp(pts, water_eps)
        if len(p) < 3: continue
        xs_ = [q[0] for q in p]; ys_ = [q[1] for q in p]
        for tx in range(min(xs_) // T, max(xs_) // T + 1):
            for ty in range(min(ys_) // T, max(ys_) // T + 1):
                tl[(tx, ty)]['w'].append(dflat(p))
    return tl

def dump(tl, d):
    keys = []
    for (tx, ty), v in tl.items():
        v['r'].sort(key=lambda r: -r[0])
        json.dump(v, open(f'{out}/{d}/{tx}_{ty}.json', 'w'), separators=(',', ':'), ensure_ascii=False)
        keys.append([tx, ty])
    return keys

l2 = build_level(T2, [4, 4, 4, 4, 3], 4, 8, 20000, 4, 0)
k2 = dump(l2, 't2'); del l2
l1 = build_level(T1, [25, 25, 30, 35, 0], 3, 40, 300000, 30, 3000)
k1 = dump(l1, 't1'); del l1
l0 = build_level(10 ** 9, [150, 150, 0, 0, 0], 1, 200, 20000000, 150, 30000)
json.dump(next(iter(l0.values())), open(out + '/t0.json', 'w'), separators=(',', ':'), ensure_ascii=False)

# ---------- lugares (busca) ----------
pl = sorted(h.places, key=lambda p: (p[1], -p[3], p[0]))
# para cada bairro/vila, a cidade mais próxima (para mostrar "Centro · Três Coroas")
cities = [p for p in pl if p[1] <= 1]
cx = np.array([p[2][0] for p in cities]); cy = np.array([p[2][1] for p in cities])
places = []
for nm, ty, (x, y), pop in pl:
    near = ''
    if ty >= 2 and len(cities):
        i = int(np.argmin((cx - x) ** 2 + (cy - y) ** 2)); near = cities[i][0]
    places.append([nm, ty, x, y, near])
# ruas com nome: um ponto por (nome, cidade mais próxima), para buscar "Rua X, Cidade"
towns = [p for p in pl if p[1] <= 2]
tx_ = np.array([p[2][0] for p in towns]); ty_ = np.array([p[2][1] for p in towns])
best = {}
for c, n, o, sp, pts, lk in h.ways:
    if not n or lk: continue
    xy = pts[len(pts) // 2][1]
    L = abs(pts[-1][1][0] - pts[0][1][0]) + abs(pts[-1][1][1] - pts[0][1][1])
    i = int(np.argmin((tx_ - xy[0]) ** 2 + (ty_ - xy[1]) ** 2)) if len(towns) else -1
    k = (n, i)
    if k not in best or L > best[k][0]: best[k] = (L, xy, c)
tnames = [t[0] for t in towns]
streets = [[names[n], i, xy[0], xy[1], c] for (n, i), (L, xy, c) in best.items() if names[n]]
json.dump({'towns': tnames, 's': streets}, open(out + '/streets.json', 'w'), separators=(',', ':'), ensure_ascii=False)
print('ruas para busca', len(streets))
json.dump(places, open(out + '/places.json', 'w'), separators=(',', ':'), ensure_ascii=False)
json.dump(names, open(out + '/names.json', 'w'), separators=(',', ':'), ensure_ascii=False)
meta = {'v': time.strftime('%Y%m%d'), 'o': [LAT0, LON0], 'T1': T1, 'T2': T2, 't1': k1, 't2': k2,
        'speed': SPEED, 'src': os.path.basename(src), 'attr': '© colaboradores do OpenStreetMap (ODbL)'}
json.dump(meta, open(out + '/meta.json', 'w'), separators=(',', ':'))
print('tiles t2', len(k2), 't1', len(k1), 'lugares', len(places), 'nomes', len(names), round(time.time() - t0), 's')
