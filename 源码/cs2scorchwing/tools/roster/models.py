"""Procedural Blockbench geometry and per-face diffuse/emissive atlas authoring.
Run python -B models.py [--pose] for the seven asset directories."""
from pathlib import Path
import json, math, uuid, base64, sys, os
import numpy as np
from PIL import Image
import gltf, hunter
P=Path(os.environ.get('RAINPORT_OUT',Path(__file__).resolve().parent.parent))
OUT=P/'models'
KINDS={
 'volatile':('殉爆者','VOLATILE','E67026','F9AD3D','BCF8FF','加压背罐','击破背罐可提前引爆，爆头击杀可拆除引信。'),
 'bulwark':('盾卫','BULWARK','355A7F','19334E','58E2FF','复合防暴盾','正面有独立盾耐久，腿部和背侧不受保护。'),
 'hunter':('捕猎者','HUNTER','324959','D3D4B8','8BFF86','折叠弹射足','低姿态接近落单目标，蓄力时可用火力打断。'),
 'cinder':('引火者','CINDER','403E39','D6B34C','FFA32B','泄漏燃料管','受击后短暂加速，死亡后避开即将燃烧的地面。'),
 'spotter':('标记者','SPOTTER','436762','8AABA2','FF304B','指示激光','切断视线或集中火力，阻止小型导弹锁定。'),
 'winch':('牵引者','WINCH','D08C25','295D63','51F3DF','绞盘与吊钩','钢索绷紧时，反击施术者或让队友打机械臂。'),
 'breaker':('装甲破坏者','BREAKER','923D35','4D3836','FF6350','液压破拆锤','重击会磨损护甲。绕到背后瞄准液压装置。')}
BASE={'dark':'22303F','cloth':'354046','rubber':'151D25','iron':'778391','edge':'B8C5CC','brass':'C99442','white':'E6E0CE','hazard':'EDAC30','red':'C33638','orange':'EE6B25','visor':'112B36','hot':'FF512A','cyan':'57EAFC','strap':'694A3A','vent':'354350','bolt':'8999A1'}
class Model:
 def __init__(self,kind):
    self.kind=kind;self.joints={};self.parts=[];self.owner={};self.names=[];self.ids=set()
    self.joint('root',None,0,0,0);self.joint('pelvis','root',0,12,0)
    self.joint('torso','pelvis',0,14,0);self.joint('head','torso',0,24,0)
    for k,s in [('r',1),('l',-1)]:
        self.joint('arm_'+k,'torso',6*s,22,0);self.joint('fore_'+k,'arm_'+k,6*s,17,0)
        self.joint('thigh_'+k,'pelvis',2.35*s,12,0);self.joint('shin_'+k,'thigh_'+k,2.35*s,6,0)
 def id(self,key):return str(uuid.uuid5(uuid.NAMESPACE_DNS,'mirage.rainport.'+self.kind+'.'+key))
 def pivot(self,n,x,y,z):self.joints[n]['origin']=[x,y,z]
 def joint(self,n,parent,x,y,z):
    assert n not in self.joints,n
    d=dict(name=n,uuid=self.id('joint'+n),origin=[x,y,z],rotation=[0,0,0],children=[],export=True,visibility=True,isOpen=False,color=0)
    if parent:self.joints[parent]['children'].append(d)
    self.joints[n]=d
 def box(self,bone,name,x,y,z,w,h,d,material,rot=(0,0,0)):
    assert min(w,h,d)>0 and bone in self.joints,(bone,name,w,h,d)
    j=len(self.parts);key=self.id('box'+str(j));p=np.array([x,y,z]);r=np.array([w,h,d])*.5
    data={'name':f'{j:03} {name}','type':'cube','uuid':key,'box_uv':False,'origin':p.tolist(),'rotation':list(rot),'from':(p-r).round(5).tolist(),'to':(p+r).round(5).tolist(),'faces':{},'visibility':True,'color':j%8,'locked':False,'export':True,'rescale':False,'autouv':0}
    self.parts.append(data);self.names.append(material);self.joints[bone]['children'].append(key);self.owner[key]=bone
def layout(m,scale=4):
 tiles=[]
 for j,e in enumerate(m.parts):
    dim=np.array(e['to'])-e['from']
    for side,(_,u,v) in gltf.ORIENTATIONS.items():
        w,h=(max(2,math.ceil(dim[abs(t)-1]*scale)) for t in (u,v))
        tiles.append((h,w,j,side))
 x=y=row=0;packed=[]
 for h,w,j,side in sorted(tiles,reverse=True):
    if x+w+2>512:x=0;y+=row;row=0
    row=max(row,h+2);packed.append((x+1,y+1,w,h,j,side));x+=w+2
 if y+row>512:return layout(m,scale-.25)
 return packed,scale
def paint(m,path):
 k=m.kind;pal=dict(BASE,**dict(zip(['shell','panel','light'],KINDS[k][2:5])))
 pal={a:np.array(list(bytes.fromhex(b)),dtype=float) for a,b in pal.items()}
 arr=np.zeros((512,512,3),np.uint8);arr[:]=[23,30,39];hot=np.zeros_like(arr)
 tiles,scale=layout(m)
 for x,y,w,h,j,side in tiles:
    mat=m.names[j];e=m.parts[j]
    e['faces'][side]={'uv':[x,y,x+w,y+h],'texture':0}
    v,u=np.mgrid[:h,:w];seed=3019*j+list(gltf.ORIENTATIONS).index(side)+134*list(KINDS).index(k)
    rand=np.random.default_rng(seed)
    edge=np.minimum(np.minimum(u,w-1-u),np.minimum(v,h-1-v))
    base=np.ones((h,w,3))*pal[mat]
    if mat=='hazard':base[((u+v)//max(3,int(scale)))%2==0]=[30,34,40]
    if mat=='vent':base[v%3==1]=[11,16,21];base[v%3==0]=[80,93,100]
    if mat=='visor':
        base+=(np.cos(v/h*3.6)*12+13)[:,:,None]*[.35,1,1.36]
        base[(u+v//2)%21<2]+=[15,23,26]
    if mat=='cloth':base+=(((u+v)%2)*8-4)[:,:,None]
    # Every face receives its own machining marks, corner wear and edge light.
    bright=rand.normal(0,4.6,(h,w)) + 3.5*np.sin(u*.41+j) + 5*(.5-v/max(1,h-1))
    if min(h,w)>3:
        bright[(v==0)|(u==0)]+=24;bright[(v==h-1)|(u==w-1)]-=29
        bright[edge==1]-=7
        if min(h,w)>10 and mat in ('panel','shell','dark','iron','red','orange','edge'):
            if j%3==0:bright[(u==w-4)&(v>2)&(v<h-3)]-=24
            for a in (2,w-3):
                for b in (2,h-3):
                    bright[b,a]=-44
                    bright[b-1,a]=34
        if mat not in ('visor','rubber','cloth','light','hot','cyan'):
            base[(edge==0)&(rand.random((h,w))<.094)]=[162,154,135]
            if min(h,w)>8:
                bright[((u+2*v+seed)%29<1)&(rand.random((h,w))<.4)]+=27
    if k=='cinder' and mat in ('shell','panel','white','cloth','red','orange'):
        bright-=np.maximum(0,11+18*np.sin(u*.4+v*.23+seed)+rand.normal(0,8,(h,w)))
    lit=mat in ('light','hot','cyan')
    if lit:bright=10-24*(edge==0)+10*np.sin(v*.65)
    rgb=np.clip(base+bright[:,:,None],4,255).astype(np.uint8)
    arr[y-1:y+h+1,x-1:x+w+1]=np.pad(rgb,((1,1),(1,1),(0,0)),mode='edge')
    if lit:hot[y-1:y+h+1,x-1:x+w+1]=arr[y-1:y+h+1,x-1:x+w+1]
 for dest,px in [(k,arr),(k+'_emissive',hot)]:Image.fromarray(px).save(path/(dest+'.png'),compress_level=9)
 return scale
def generate(k,pose):
 if k=='hunter':module=hunter
 else:module=__import__('heavy' if k in ('bulwark','breaker','winch') else 'light')
 m=Model(k);module.gear(m,k)
 path=OUT/k;path.mkdir(parents=True,exist_ok=True)
 density=paint(m,path)
 png=(path/(k+'.png')).read_bytes()
 tex={'name':k+'.png','path':'','folder':'entity','namespace':'cs2scorchwing','id':'0','uuid':m.id('atlas'),'width':512,'height':512,'uv_width':512,'uv_height':512,'particle':False,'mode':'bitmap','saved':False,'visible':True,'source':'data:image/png;base64,'+base64.b64encode(png).decode()}
 motion=[] if pose else __import__('actions').make(m)
 doc=dict(meta=dict(format_version='4.10',model_format='free',box_uv=False),name=KINDS[k][0],model_identifier=k,visible_box=[4,4,1],resolution=dict(width=512,height=512),elements=m.parts,outliner=[m.joints['root']],textures=[tex],animations=motion)
 (path/(k+'.bbmodel')).write_text(json.dumps(doc,separators=(',',':'),ensure_ascii=False),'utf8')
 g=gltf.GLB();g.materials(path,[512,512],k)
 bones=gltf.build_skin(g,doc,[512,512])
 gltf.build_clips(g,doc,bones)
 for item in g.doc['meshes']+g.doc['skins']+g.doc['scenes']+g.doc['nodes']:item['name']=item['name'].replace('Scorchwing',k)
 (path/(k+'.glb')).write_bytes(g.encode())
 pts=np.concatenate([p for e in m.parts for p,n,uv in gltf.face_geometry(e,np.array([512]*2))])
 rec={'id':k,'labels':KINDS[k],'boxes':len(m.parts),'joints':len(m.joints),'density':density,'min':pts.min(0).round(4).tolist(),'max':pts.max(0).round(4).tolist(),'actions':[(a['name'].split('.')[-1],a['length']) for a in motion]}
 print(k,rec['boxes'],rec['joints'],density,rec['min'],rec['max'],len(motion))
 return rec
if __name__=='__main__':
 keys=[s for s in sys.argv if s in KINDS] or list(KINDS)
 results=[generate(k,'--pose' in sys.argv) for k in keys]
 (OUT/'index.json').write_text(json.dumps(results,ensure_ascii=False,indent=1),'utf8')
