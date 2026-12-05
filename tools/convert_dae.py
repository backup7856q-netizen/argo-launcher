import pickle,numpy as np,trimesh,fast_simplification,sys
from PIL import Image
out,mats=pickle.load(open('groups.pkl','rb'))
# fração de triângulos mantida por material (None = descarta)
KEEP={'Carro_Pintura':0.7,'Carro_Plastico':0.4,'Carro_Pneu':0.45,'Carro_Roda':0.6,'Carro_Cromado':0.5,'Carro_Disco_Freio_1':0.25,
 'Carro_Freio1':0.3,'Carro_Disco_Freio':1,'Carro_Interno':0.15,'Carro_Vidros':1,'Carro_Vidro_Ré':1,'Carro_Vidros_Vermelhos':1,
 'Carro_Metal_Vermelho':1,'Carro_Metal_Preto':1,'Carro_Refletor_Farol':1,'Carro_Vidro_Laranja':1,'Carro_Espelhos':1,'Carro_Emissive':1,
 'Carro_Metal_Lanterna_Traseira':1,'material':1}
TEXKEEP={'Carro_Pintura':0.7,'Carro_Plastico':0.4,'Carro_Pneu':0.45,'Carro_Roda':0.6,'Carro_Cromado':0.5,'Carro_Disco_Freio_1':0.25,
 'Carro_Freio1':0.3,'Carro_Disco_Freio':1,'Carro_Interno':0.15,'Carro_Vidros':1,'Carro_Vidro_Ré':1,'Carro_Vidros_Vermelhos':1,
 'Carro_Metal_Vermelho':1,'Carro_Metal_Preto':1,'Carro_Refletor_Farol':1,'Carro_Vidro_Laranja':1,'Carro_Espelhos':1,'Carro_Emissive':1,
 'Carro_Metal_Lanterna_Traseira':1,'material':1}
allv=np.concatenate([o['v'] for o in out.values()]);mn,mx=allv.min(0),allv.max(0)
S=0.0254;ctr=(mn+mx)/2
def tf(v):  # polegadas Z-up -> metros Y-up, centrado, chão em y=0
  v=(v-[ctr[0],ctr[1],mn[2]])*S
  return np.stack([v[:,0],v[:,2],-v[:,1]],1)
sc=trimesh.Scene();tot=0
for name,g in out.items():
  frac=KEEP.get(name,1.0)
  v=tf(g['v'].astype(np.float64));n=len(v)//3;faces=np.arange(n*3).reshape(-1,3)
  info=mats.get(name,{});tex=info.get('tex') if name in TEXKEEP else None
  col=info.get('color') or [0.6,0.6,0.6,1]
  if name=='Carro_Freio1':col=[0.55,0.05,0.05,1]
  if name=='Carro_Disco_Freio':col=[0.35,0.35,0.37,1]
  if tex:
    m=trimesh.Trimesh(v,faces,process=False);uv=g['uv'].astype(np.float64)
    img=Image.open('src/'+tex).convert('RGB');img.thumbnail((512,512))
    m.visual=trimesh.visual.TextureVisuals(uv=uv,material=trimesh.visual.material.PBRMaterial(name=name,baseColorTexture=img,metallicFactor=0,roughnessFactor=0.6))
    m.merge_vertices()
  else:
    m=trimesh.Trimesh(v,faces,process=True)
    if frac<1 and len(m.faces)>400:
      pv,pf=fast_simplification.simplify(m.vertices.astype(np.float32),m.faces.astype(np.int32),target_reduction=1-frac,agg=2)
      m=trimesh.Trimesh(pv,pf,process=True)
    m=trimesh.graph.smooth_shade(m,angle=np.radians(55 if name in ('Carro_Pintura','Carro_Vidros','Carro_Vidro_Ré','Carro_Vidros_Vermelhos') else 40))
    m.visual=trimesh.visual.TextureVisuals(material=trimesh.visual.material.PBRMaterial(name=name,baseColorFactor=[int(c*255) for c in col[:3]]+[int(col[3]*255)],metallicFactor=0.1,roughnessFactor=0.5))
  tot+=len(m.faces);sc.add_geometry(m,node_name=name,geom_name=name)
  print(name,len(m.faces))
print('total',tot,'size m',(mx-mn)*S)
sc.export('argo.glb',include_normals=True)
