import json,math,sys,collections
files=sys.argv[1:]
lat0,lon0=-29.60,-50.80
kx=111320*math.cos(math.radians(lat0));ky=110540
P=lambda g:(round((g['lon']-lon0)*kx),round(-(g['lat']-lat0)*ky))
CLS={'motorway':0,'motorway_link':0,'trunk':0,'trunk_link':0,'primary':1,'primary_link':1,'secondary':2,'secondary_link':2,'tertiary':3,'tertiary_link':3,'residential':4,'unclassified':4,'living_street':4}
ways={};places={};rivers={};parks={}
for f in files:
  for e in json.load(open(f))['elements']:
    t=e.get('tags',{})
    if e['type']=='node':
      if t.get('name') and t.get('place') in ('town','city','suburb'):places[e['id']]=(t['name'],t['place'],P(e))
      continue
    g=e.get('geometry')
    if not g:continue
    pts=[P(p) for p in g]
    if 'highway' in t and t['highway'] in CLS:ways[e['id']]=(t,pts)
    elif t.get('waterway'):rivers[e['id']]=(t.get('name',''),pts)
    elif t.get('leisure'):parks[e['id']]=pts
cnt=collections.Counter()
for t,pts in ways.values():
  for p in set(pts):cnt[p]+=1
  cnt[pts[0]]+=1;cnt[pts[-1]]+=1
def rdp(pts,eps,keep):
  if len(pts)<3:return pts
  out=[pts[0]];seg=[pts[0]]
  # split at keep points then RDP each part
  parts=[];cur=[pts[0]]
  for p in pts[1:]:
    cur.append(p)
    if p in keep:parts.append(cur);cur=[p]
  if len(cur)>1:parts.append(cur)
  res=[pts[0]]
  def r(a):
    if len(a)<3:return a
    (x1,y1),(x2,y2)=a[0],a[-1];L=math.hypot(x2-x1,y2-y1) or 1
    dm,im=0,0
    for i in range(1,len(a)-1):
      x,y=a[i];dd=abs((y2-y1)*x-(x2-x1)*y+x2*y1-y2*x1)/L
      if dd>dm:dm,im=dd,i
    if dm>eps:return r(a[:im+1])[:-1]+r(a[im:])
    return [a[0],a[-1]]
  for part in parts:res+=r(part)[1:]
  return res
keep={p for p,c in cnt.items() if c>1}
names=[];ni={}
def nid(n):
  if n not in ni:ni[n]=len(names);names.append(n)
  return ni[n]
# cidades: raio de 3,2 km; bairros: 1,8 km
anc=[(xy,3200**2 if ty in('town','city') else 1800**2) for n,ty,xy in places.values()]
def nearTown(pts):
  return any((x-a)**2+(y-b)**2<r2 for x,y in pts[::3]+[pts[-1]] for (a,b),r2 in anc)
roads=[]
for t,pts in ways.values():
  c=CLS[t['highway']]
  # ruas pequenas só perto das cidades (onde estão os endereços); estradinhas rurais longe de tudo ficam de fora
  if c==4 and not nearTown(pts):continue
  n=t.get('name') or t.get('ref') or ''
  ref=t.get('ref','')
  if ref and t.get('name') and c<=1:n=t['name']+' ('+ref+')'
  s=rdp(pts,3 if c==4 else 7,keep)
  roads.append([c,nid(n),1 if t.get('oneway')=='yes' else 0,[v for p in s for v in p]])
riv=[[nid(n),[v for p in rdp(pts,6,set()) for v in p]] for n,pts in rivers.values()]
pk=[[v for p in rdp(pts,5,set()) for v in p] for pts in parks.values()]
pl=[[n,ty,x,y] for n,ty,(x,y) in places.values()]
out={'o':[lat0,lon0],'names':names,'roads':roads,'rivers':riv,'parks':pk,'places':pl}
s=json.dumps(out,separators=(',',':'),ensure_ascii=False)
open('region.json','w').write(s)
print(len(roads),'roads',len(names),'names',len(pl),'places',len(s),'bytes')
print(sorted([p for p in pl if p[1] in('city','town')]))
