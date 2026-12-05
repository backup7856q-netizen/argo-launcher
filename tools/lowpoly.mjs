import {NodeIO} from '@gltf-transform/core';
import {MeshoptSimplifier} from 'meshoptimizer';
const [,,inp,out,total]=process.argv;
await MeshoptSimplifier.ready;
const io=new NodeIO();const doc=await io.read(inp);
const W={Carro_Pintura:0.42,Carro_Plastico:0.12,Carro_Pneu:0.07,Carro_Roda:0.09,Carro_Cromado:0.04,Carro_Vidros:0.05,'Carro_Vidro_Ré':0.035,Carro_Vidros_Vermelhos:0.035,
 Carro_Metal_Vermelho:0.02,Carro_Metal_Preto:0.02,Carro_Refletor_Farol:0.025,Carro_Vidro_Laranja:0.01,Carro_Espelhos:0.015,Carro_Metal_Lanterna_Traseira:0.015};
let sum=0;
for(const m of doc.getRoot().listMeshes())for(const p of m.listPrimitives()){
 const name=p.getMaterial()?.getName()||'';const pos=p.getAttribute('POSITION');const idx=p.getIndices();
 const tri=idx.getCount()/3;const tgt=Math.max(12,Math.round((W[name]??0.004)*total));
 if(tri>tgt){const P=new Float32Array(pos.getArray());const I=new Uint32Array(idx.getArray());
  const [ni]=MeshoptSimplifier.simplifySloppy(I,P,3,null,tgt*3,0.02);idx.setArray(new Uint32Array(ni));}
 p.setAttribute('NORMAL',null);
 {const I=idx.getArray(),map=new Map(),order=[];const NI=new Uint32Array(I.length);
  for(let k=0;k<I.length;k++){let v=map.get(I[k]);if(v===undefined){v=order.length;map.set(I[k],v);order.push(I[k])}NI[k]=v}
  for(const sem of p.listSemantics()){const a=p.getAttribute(sem);const n=a.getElementSize(),src=a.getArray(),dst=new src.constructor(order.length*n);
   order.forEach((o,j)=>{for(let c=0;c<n;c++)dst[j*n+c]=src[o*n+c]});a.setArray(dst)}
  idx.setArray(NI)}
 sum+=idx.getCount()/3;console.log(name,tri,'->',idx.getCount()/3);}
// Faces planas viradas para fora (a partir do eixo do carro): visual low poly limpo, sem manchas pretas.
for(const m of doc.getRoot().listMeshes())for(const p of m.listPrimitives()){
 const pos=p.getAttribute('POSITION'),idx=p.getIndices();const P=pos.getArray(),I=idx.getArray();const nt=I.length/3;
 const OP=new Float32Array(nt*9),ON=new Float32Array(nt*9);
 for(let t=0;t<nt;t++){let a=I[t*3],b=I[t*3+1],c=I[t*3+2];
  const ax=P[a*3],ay=P[a*3+1],az=P[a*3+2],bx=P[b*3],by=P[b*3+1],bz=P[b*3+2],cx=P[c*3],cy=P[c*3+1],cz=P[c*3+2];
  let nx=(by-ay)*(cz-az)-(bz-az)*(cy-ay),ny=(bz-az)*(cx-ax)-(bx-ax)*(cz-az),nz=(bx-ax)*(cy-ay)-(by-ay)*(cx-ax);const L=Math.hypot(nx,ny,nz)||1;nx/=L;ny/=L;nz/=L;
  const gx=(ax+bx+cx)/3,gy=(ay+by+cy)/3,gz=(az+bz+cz)/3;const kz=Math.max(-1.3,Math.min(1.3,gz));
  const ox=gx,oy=gy-0.62,oz=gz-kz;if(nx*ox+ny*oy+nz*oz<0){nx=-nx;ny=-ny;nz=-nz;const tmp=b;b=c;c=tmp}
  const V=[a,b,c];for(let k=0;k<3;k++){const v=V[k];OP[t*9+k*3]=P[v*3];OP[t*9+k*3+1]=P[v*3+1];OP[t*9+k*3+2]=P[v*3+2];ON[t*9+k*3]=nx;ON[t*9+k*3+1]=ny;ON[t*9+k*3+2]=nz}}
 for(const sem of p.listSemantics())if(sem!=='POSITION')p.setAttribute(sem,null);
 pos.setArray(OP);const na=doc.createAccessor().setType('VEC3').setArray(ON).setBuffer(pos.getBuffer());p.setAttribute('NORMAL',na);p.setIndices(null)}
await io.write(out,doc);console.log('total',sum);
