"""Gera o carro 3D low poly do Kia Cerato 2012 SX3 sedã (2ª geração, TD) para a Cerato OS.

Uso:  python3 tools/mkcerato.py web/cerato-model.json

Feito em código a partir das medidas oficiais do sedã 2012:
comprimento 4530 mm, largura 1775 mm, altura 1460 mm, entre-eixos 2650 mm, rodas 17" (215/45 R17).
Desenho da 2ª geração: frente baixa com faróis puxados para trás, grade estreita com moldura
cromada, linha de cintura subindo para trás, teto arqueado, porta-malas alto com lanternas largas.

Convenções (iguais às do modelo do Argo): metros, y para cima, chão em y=0, frente para -z.
Os nomes de material são os que a página troca pelos materiais dela (Carro_Pintura etc.).
Saída: {"data": base64 do .glb, "plates": [[x,y,z,rotX,rotY], ...], "scale": 1}
"""
import numpy as np, trimesh, json, base64, sys, math

L, W, H, WB = 4.53, 1.775, 1.46, 2.65
ZF, ZR = -L / 2, L / 2                    # frente / traseira
WF, WR = -1.36, 1.29                      # centro das rodas (z)
RT, TW = 0.312, 0.215                      # raio e largura do pneu
TRACK = 1.545 / 2

def lerp_tab(tab, z):
    zs = [t[0] for t in tab]; vs = [t[1] for t in tab]
    return float(np.interp(z, zs, vs))

# ---- perfis ao longo do carro (z) ----
HALFW = [(ZF - 0.02, 0.56), (ZF + 0.08, 0.74), (-2.0, 0.85), (-1.6, 0.885), (1.75, 0.885), (2.05, 0.85), (ZR - 0.06, 0.76), (ZR + 0.02, 0.62)]
BELT = [(ZF - 0.02, 0.55), (ZF + 0.10, 0.66), (-1.95, 0.75), (-1.30, 0.83), (-0.88, 0.905), (0.0, 0.935), (1.0, 0.975), (1.45, 1.005), (2.05, 1.025), (ZR - 0.07, 1.0), (ZR + 0.02, 0.86)]
BOTTOM = [(ZF - 0.02, 0.30), (ZF + 0.12, 0.20), (-1.9, 0.17), (1.95, 0.18), (ZR - 0.05, 0.27), (ZR + 0.02, 0.36)]
ROOF = [(-0.90, 0.0), (-0.86, 0.95), (-0.55, 1.22), (-0.18, 1.43), (0.15, 1.46), (0.55, 1.455), (0.90, 1.39), (1.15, 1.22), (1.42, 1.04), (1.46, 0.0)]
ROOFW = [(-0.90, 0.80), (-0.18, 0.645), (0.55, 0.645), (1.0, 0.70), (1.46, 0.80)]

def arch(z, yb):
    """Sobe a borda de baixo nas caixas de roda."""
    for wz in (WF, WR):
        dz = abs(z - wz); R = RT + 0.06
        if dz < R:
            yb = max(yb, RT + math.sqrt(R * R - dz * dz) * 0.98)
    return yb

def section(z):
    w = lerp_tab(HALFW, z); yb = arch(z, lerp_tab(BOTTOM, z)); belt = lerp_tab(BELT, z)
    yr = lerp_tab(ROOF, z) if -0.90 < z < 1.46 else 0.0
    cabin = yr > belt + 0.05
    pts = [(0.0, yb), (w * 0.86, yb), (w * 0.985, yb + 0.07), (w, (yb + belt) * 0.5 - 0.02), (w * 0.985, belt - 0.07), (w * 0.95, belt)]
    if cabin:
        wr = lerp_tab(ROOFW, z)
        pts += [(w * 0.88, belt + 0.035), (wr, yr - 0.06), (wr - 0.075, yr - 0.03), (wr * 0.5, yr - 0.006), (0.0, yr)]
    else:
        top = belt + 0.035 * (1 if ZF + 0.3 < z < ZR - 0.3 else 0.4)
        pts += [(w * 0.80, belt + 0.02), (w * 0.70, top - 0.007), (w * 0.60, top - 0.004), (w * 0.30, top), (0.0, top + 0.005)]
    return pts, cabin

ZS = np.concatenate([np.linspace(ZF - 0.02, ZF + 0.30, 6), np.linspace(ZF + 0.36, ZR - 0.36, 40), np.linspace(ZR - 0.30, ZR + 0.02, 6)])
# estações extras nas caixas de roda para o arco ficar redondo
for wz in (WF, WR):
    ZS = np.concatenate([ZS, np.linspace(wz - RT - 0.06, wz + RT + 0.06, 13)])
ZS = np.unique(np.round(ZS, 4))

# segmentos do anel: 0 fundo,1 saia,2-3 lateral,4 ombro,5 friso,6 vidro lateral,7 coluna A/C,8-9 teto/para-brisa
SEG_MAT_BODY = ['Carro_Plastico', 'Carro_Plastico'] + ['Carro_Pintura'] * 8
parts = {}
def add(mat, verts, faces):
    p = parts.setdefault(mat, ([], []))
    base = sum(len(v) for v in p[0])
    p[0].append(np.asarray(verts, float)); p[1].append(np.asarray(faces, int) + base)

secs = [section(z) for z in ZS]
NP = len(secs[0][0])
for side in (1, -1):
    for i in range(len(ZS) - 1):
        (a, ca), (b, cb) = secs[i], secs[i + 1]
        z0, z1 = ZS[i], ZS[i + 1]; zm = (z0 + z1) / 2
        cabin = ca and cb
        for k in range(NP - 1):
            mat = SEG_MAT_BODY[k]
            if cabin and k == 5 and zm < 1.0: mat = 'Carro_Cromado'      # friso cromado das janelas (SX3)
            if cabin and k == 6 and -0.80 < zm < 0.98:
                mat = 'Carro_Vidros'                                      # vidros laterais (atrás: coluna C larga)
            if cabin and k in (8, 9):
                yr = lerp_tab(ROOF, zm)
                if yr <= 1.40 and (zm < 0.3 or k == 9 or zm < 1.0): mat = 'Carro_Vidros'   # para-brisa / vigia
            v = [(side * a[k][0], a[k][1], z0), (side * a[k + 1][0], a[k + 1][1], z0),
                 (side * b[k + 1][0], b[k + 1][1], z1), (side * b[k][0], b[k][1], z1)]
            f = [[0, 1, 2], [0, 2, 3]] if side > 0 else [[0, 2, 1], [0, 3, 2]]
            add(mat, v, f)
# tampas da frente e de trás
for i, sgn in ((0, -1), (len(ZS) - 1, 1)):
    pts, _ = secs[i]; z = ZS[i]
    ring = [(x, y) for x, y in pts] + [(-x, y) for x, y in reversed(pts)]
    c = (0.0, sum(y for _, y in ring) / len(ring))
    v = [(c[0], c[1], z)] + [(x, y, z) for x, y in ring]
    f = [[0, j, j + 1] if sgn > 0 else [0, j + 1, j] for j in range(1, len(ring))]
    add('Carro_Pintura', v, f)

def box(mat, cx, cy, cz, sx, sy, sz, ry=0.0, rx=0.0):
    m = trimesh.creation.box((sx, sy, sz))
    T = trimesh.transformations
    M = T.translation_matrix((cx, cy, cz)) @ T.rotation_matrix(ry, (0, 1, 0)) @ T.rotation_matrix(rx, (1, 0, 0))
    m.apply_transform(M); add(mat, m.vertices, m.faces)

def quad_on(mat, pts3, th=0.012, n=(0, 0, -1)):
    """Placa fina (luz, grade) a partir de 4 cantos, extrudada um pouco para fora."""
    p = np.asarray(pts3, float); d = np.asarray(n, float) * th
    v = np.vstack([p, p + d])
    f = [[4, 5, 6], [4, 6, 7], [0, 2, 1], [0, 3, 2], [0, 1, 5], [0, 5, 4], [1, 2, 6], [1, 6, 5], [2, 3, 7], [2, 7, 6], [3, 0, 4], [3, 4, 7]]
    add(mat, v, f)

def covers(z, x, y):
    pts, _ = section(z); poly = pts + [(0.0, pts[0][1])]
    x = abs(x); inside = False
    for i in range(len(poly) - 1):
        (x1, y1), (x2, y2) = poly[i], poly[i + 1]
        if (y1 > y) != (y2 > y) and x < x1 + (y - y1) * (x2 - x1) / (y2 - y1): inside = not inside
    return inside or x < 1e-6 and pts[0][1] <= y <= pts[-1][1]
def surf(x, y, zdir):
    """z da superfície da frente (zdir=-1) ou da traseira (+1) na altura y e posição x (um pouco para fora)."""
    a = ZF - 0.02 if zdir < 0 else ZR + 0.02; b = -1.0 if zdir < 0 else 1.2
    if covers(a, x, y): return a + zdir * 0.006
    for _ in range(30):
        m = (a + b) / 2
        if covers(m, x, y): b = m
        else: a = m
    return b + zdir * 0.006

# ---- frente ----
for s in (1, -1):
    # faróis grandes puxados para trás, acompanhando o canto do para-choque
    xs = [0.40, 0.58, 0.72, 0.80]; ys_top = [0.70, 0.715, 0.735, 0.76]; ys_bot = [0.615, 0.62, 0.64, 0.68]
    for j in range(3):
        xa, xb = xs[j], xs[j + 1]
        za_t, zb_t = surf(xa, ys_top[j], -1), surf(xb, ys_top[j + 1], -1)
        za_b, zb_b = surf(xa, ys_bot[j], -1), surf(xb, ys_bot[j + 1], -1)
        pts = [(s * xa, ys_bot[j], za_b), (s * xb, ys_bot[j + 1], zb_b), (s * xb, ys_top[j + 1], zb_t), (s * xa, ys_top[j], za_t)]
        if s < 0: pts = [pts[1], pts[0], pts[3], pts[2]]
        ang = math.atan2(zb_t - za_t, xb - xa) * s
        quad_on('Carro_Emissive' if j < 2 else 'Carro_Vidro_Laranja', pts, 0.012, (s * 0.25, 0, -1))
    # farol de neblina
    box('Carro_Plastico', s * 0.66, 0.36, surf(0.66, 0.36, -1) - 0.01, 0.20, 0.10, 0.04, ry=s * 0.25)
    box('Carro_Vidro_Ré', s * 0.66, 0.36, surf(0.66, 0.36, -1) - 0.03, 0.09, 0.06, 0.02, ry=s * 0.25)
    # espelhos (cor do carro) e piscas
    box('Carro_Pintura', s * 0.97, 0.985, -0.70, 0.15, 0.10, 0.20, ry=s * 0.12)
    box('Carro_Plastico', s * 0.885, 0.955, -0.68, 0.06, 0.05, 0.12)
    # maçanetas cromadas
    for z in (-0.25, 0.75):
        box('Carro_Cromado', s * 0.889, 0.86, z, 0.015, 0.026, 0.14)
    # coluna B preta
    yb_ = lerp_tab(BELT, 0.22) + 0.04; yt_ = lerp_tab(ROOF, 0.22) - 0.06; xb_ = lerp_tab(HALFW, 0.22) * 0.88; xt_ = lerp_tab(ROOFW, 0.22)
    quad_on('Carro_Plastico', [(s * (xb_ + 0.004), yb_, 0.18), (s * (xb_ + 0.004), yb_, 0.26), (s * (xt_ + 0.004), yt_, 0.26), (s * (xt_ + 0.004), yt_, 0.18)][::(1 if s > 0 else -1)], 0.008, (s, 0.3, 0))
# grade estreita com moldura cromada e logo
zg = surf(0, 0.66, -1)
quad_on('Carro_Cromado', [(-0.40, 0.60, zg + 0.012), (0.40, 0.60, zg + 0.012), (0.36, 0.725, zg), (-0.36, 0.725, zg)], 0.012)
quad_on('Carro_Plastico', [(-0.37, 0.612, zg), (0.37, 0.612, zg), (0.335, 0.712, zg - 0.006), (-0.335, 0.712, zg - 0.006)], 0.014)
box('Carro_Cromado', 0, 0.665, zg - 0.03, 0.13, 0.055, 0.01)
# entrada de ar inferior
zi = surf(0, 0.36, -1)
quad_on('Carro_Plastico', [(-0.48, 0.25, zi + 0.01), (0.48, 0.25, zi + 0.01), (0.42, 0.44, zi), (-0.42, 0.44, zi)], 0.014)

# ---- traseira ----
for s in (1, -1):
    xs = [0.36, 0.56, 0.72, 0.80]; yt = [0.985, 0.98, 0.965, 0.93]; ybm = [0.88, 0.865, 0.84, 0.80]
    for j in range(3):
        xa, xb = xs[j], xs[j + 1]
        pts = [(s * xa, ybm[j], surf(xa, ybm[j], 1)), (s * xb, ybm[j + 1], surf(xb, ybm[j + 1], 1)),
               (s * xb, yt[j + 1], surf(xb, yt[j + 1], 1)), (s * xa, yt[j], surf(xa, yt[j], 1))]
        if s > 0: pts = [pts[1], pts[0], pts[3], pts[2]]
        quad_on('Carro_Vidros_Vermelhos' if j != 0 else 'Carro_Vidro_Ré', pts, 0.012, (s * 0.25, 0, 1))
    box('Carro_Vidros_Vermelhos', s * 0.70, 0.43, surf(0.70, 0.43, 1) + 0.01, 0.12, 0.03, 0.02)   # refletor
zt = surf(0, 0.80, 1)
quad_on('Carro_Plastico', [(0.34, 0.70, zt), (-0.34, 0.70, zt), (-0.34, 0.90, zt - 0.03), (0.34, 0.90, zt - 0.03)], 0.006, (0, 0, 1))  # nicho da placa
box('Carro_Cromado', 0, 0.925, zt - 0.03, 0.62, 0.025, 0.02)                                       # friso cromado do porta-malas
box('Carro_Plastico', 0, 0.30, surf(0, 0.30, 1) - 0.005, 0.95, 0.09, 0.02)                       # difusor
box('Carro_Cromado', 0.40, 0.24, surf(0.4, 0.24, 1) + 0.01, 0.09, 0.06, 0.06)                     # ponteira

# ---- rodas 17" de liga, 5 raios ----
def wheel(cx, cz, s):
    tire = trimesh.creation.cylinder(radius=RT, height=TW, sections=20)
    tire.apply_transform(trimesh.transformations.rotation_matrix(math.pi / 2, (0, 1, 0)))
    tire.apply_translation((cx, RT, cz)); add('Carro_Pneu', tire.vertices, tire.faces)
    face = cx + s * (TW / 2 + 0.003)
    rim = trimesh.creation.annulus(r_min=0.19, r_max=0.225, height=0.02, sections=20)
    rim.apply_transform(trimesh.transformations.rotation_matrix(math.pi / 2, (0, 1, 0)))
    rim.apply_translation((face, RT, cz)); add('Carro_Cromado', rim.vertices, rim.faces)
    disc = trimesh.creation.cylinder(radius=0.19, height=0.01, sections=20)
    disc.apply_transform(trimesh.transformations.rotation_matrix(math.pi / 2, (0, 1, 0)))
    disc.apply_translation((face - s * 0.03, RT, cz)); add('Carro_Roda', disc.vertices, disc.faces)
    for k in range(5):
        a = k * 2 * math.pi / 5
        sp = trimesh.creation.box((0.018, 0.05, 0.19))
        T = trimesh.transformations
        sp.apply_transform(T.translation_matrix((face, RT, cz)) @ T.rotation_matrix(a, (1, 0, 0)) @ T.translation_matrix((0, 0, 0.105)))
        add('Carro_Cromado', sp.vertices, sp.faces)
    hub = trimesh.creation.cylinder(radius=0.05, height=0.02, sections=10)
    hub.apply_transform(trimesh.transformations.rotation_matrix(math.pi / 2, (0, 1, 0)))
    hub.apply_translation((face + s * 0.005, RT, cz)); add('Carro_Cromado', hub.vertices, hub.faces)
for s in (1, -1):
    for wz in (WF, WR): wheel(s * TRACK, wz, s)

# ---- monta o glb ----
COLORS = {'Carro_Pintura': (0.05, 0.05, 0.06, 1), 'Carro_Plastico': (0.03, 0.03, 0.03, 1), 'Carro_Vidros': (0.05, 0.07, 0.09, 1),
          'Carro_Cromado': (0.8, 0.8, 0.82, 1), 'Carro_Pneu': (0.06, 0.06, 0.06, 1), 'Carro_Roda': (0.2, 0.2, 0.22, 1),
          'Carro_Emissive': (0.9, 0.92, 0.95, 1), 'Carro_Vidro_Laranja': (0.8, 0.4, 0, 1), 'Carro_Vidros_Vermelhos': (0.5, 0, 0, 1),
          'Carro_Vidro_Ré': (0.85, 0.85, 0.88, 1)}
sc = trimesh.Scene(); tris = 0
for mat, (vs, fs) in parts.items():
    m = trimesh.Trimesh(np.vstack(vs), np.vstack(fs), process=True)
    if mat != 'Carro_Pintura' and mat != 'Carro_Vidros': m.merge_vertices()
    m.visual = trimesh.visual.TextureVisuals(material=trimesh.visual.material.PBRMaterial(name=mat, baseColorFactor=COLORS[mat]))
    sc.add_geometry(m, node_name=mat, geom_name=mat); tris += len(m.faces)
glb = sc.export(file_type='glb')
yp = 0.80; zp = surf(0, yp, 1)
out = {'data': base64.b64encode(glb).decode(), 'scale': 0.9,
       'plates': [[0, 0.40, round(surf(0, 0.40, -1) - 0.02, 3), 0, math.pi], [0, yp, round(zp + 0.008, 3), -0.10, 0]],
       'credit': 'Modelo low poly feito em código para a Cerato OS (tools/mkcerato.py)'}
json.dump(out, open(sys.argv[1], 'w'))
print(tris, 'triângulos', len(glb) // 1024, 'KB', 'placas', out['plates'])
