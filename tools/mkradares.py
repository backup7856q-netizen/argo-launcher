"""Gera web/radares.json com os radares fixos de velocidade do RS (OpenStreetMap).

Uso:  python3 tools/mkradares.py rio-grande-do-sul-latest.osm.pbf web/radares.json

Fonte: nós highway=speed_camera do OpenStreetMap (parte deles importada do Inmetro).
Dados © colaboradores do OpenStreetMap (ODbL).

Saída: {"v": "AAAAMMDD", "r": [[x, y, limite_kmh_ou_0, direção_graus_ou_-1], ...]}
Coordenadas na mesma projeção do mapa (metros, origem -29.6/-50.8).
Fica dentro do APK (é pequeno), então dá para atualizar sem reinstalar o mapa.
"""
import osmium, json, math, sys, time

LAT0, LON0 = -29.60, -50.80
KX = 111320 * math.cos(math.radians(LAT0)); KY = 110540
CARD = {'N': 0, 'NE': 45, 'E': 90, 'L': 90, 'SE': 135, 'S': 180, 'SW': 225, 'SO': 225, 'W': 270, 'O': 270, 'NW': 315, 'NO': 315}

def num(v):
    try: return int(str(v).split()[0].split(';')[0])
    except Exception: return 0

def direction(v):
    if not v: return -1
    v = v.strip().upper()
    if v in CARD: return CARD[v]
    try: return int(float(v)) % 360
    except Exception: return -1   # forward/backward e outros: sem direção

out = []
class H(osmium.SimpleHandler):
    def node(s, n):
        t = n.tags
        if t.get('highway') != 'speed_camera': return
        ms = num(t.get('maxspeed', ''))
        if ms and not 10 <= ms <= 130: ms = 0
        x = round((n.location.lon - LON0) * KX); y = round(-(n.location.lat - LAT0) * KY)
        out.append([x, y, ms, direction(t.get('direction', '') or t.get('camera:direction', ''))])

H().apply_file(sys.argv[1])
# junta radares duplicados (mesmo ponto, mesma direção)
seen = set(); res = []
for r in out:
    k = (r[0] // 15, r[1] // 15, r[3])
    if k in seen: continue
    seen.add(k); res.append(r)
json.dump({'v': time.strftime('%Y%m%d'), 'attr': '© colaboradores do OpenStreetMap (ODbL)', 'r': res},
          open(sys.argv[2], 'w'), separators=(',', ':'))
print(len(res), 'radares;', sum(1 for r in res if r[2]), 'com limite;', sum(1 for r in res if r[3] >= 0), 'com direção')
