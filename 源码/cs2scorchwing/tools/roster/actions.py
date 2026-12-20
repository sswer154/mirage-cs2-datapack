"""Hand-keyed poses in world axes. Convert signs only at the Blockbench boundary."""
import math, numpy as np
from gltf import rotation_matrix
Z=(0,0,0)
def x(a):return (a,0,0)
def y(a):return (0,a,0)
def v(a,b=0):return (0,a,b)
def blend(a,b,t):
 return {k:tuple(round(j+t*(i-j),5) for j,i in zip(a.get(k,Z),b.get(k,Z))) for k in a.keys()|b.keys()}
def ground(m):
 # Skin the eight outer corners of every rotated cube to prevent planted feet,
 # shields or the hammer passing through the floor at a contact pose.
 geom={name:[] for name in m.joints}
 for e in m.parts:
    pts=np.array([[a,b,c] for a in (e['from'][0],e['to'][0]) for b in (e['from'][1],e['to'][1]) for c in (e['from'][2],e['to'][2])])
    o=np.array(e['origin'])
    geom[m.owner[e['uuid']]].extend((pts-o)@rotation_matrix(e['rotation']).T+o)
 for n,p in geom.items():geom[n]=np.array(p)
 def height(pose):
    low=1e6
    def visit(j,r,t):
        nonlocal low
        n=j['name'];o=np.array(j['origin']);rot=r@rotation_matrix(pose.get(n,Z))
        pos=t+r@(o+pose.get(n+'@',Z))-rot@o
        if len(geom[n]):low=min(low,np.min(geom[n]@rot[1,:])+pos[1])
        for c in j['children']:
            if isinstance(c,dict):visit(c,rot,pos)
    visit(m.joints['root'],np.eye(3),np.zeros(3));return low
 return height


def heavy(cl,k):
 rest={'torso':x(-4),'head':x(4),'arm_r':x(3)}
 if k=='bulwark':
    brace={'torso':(-9,-5,0),'head':x(8),'arm_l':x(-2),'shield':x(12),'thigh_l':x(25),'shin_l':x(-36),'thigh_r':x(-14),'arm_r':(-10,-2,12)}
    impact={'torso':(-20,-9,0),'head':x(21),'arm_l':x(51),'fore_l':x(-33),'shield':x(7),'thigh_l':x(41),'shin_l':x(-47),'thigh_r':x(-19),'arm_r':(-16,0,6)}
    cl('windup',.6,{0:rest,.25:brace,.49:{**brace,'head':x(2),'shield':x(9)},.6:brace})
    cl('skill',.6,{0:brace,.13:impact,.24:{**impact,'shield':x(16)},.44:brace,.6:rest})
 if k=='winch':
    aim={'torso':(-5,9,-4),'head':(7,-9,4),'arm_r':(21,3,7),'winch_arm':(-13,-5,-3),'arm_l':(29,8,0),'fore_l':(44,-25,10),'thigh_l':x(17),'shin_l':x(-19),'thigh_r':x(-10)}
    cl('windup',1.5,{0:rest,.38:{**aim,'hook':(0,0,-20)},.63:{**aim,'hook':(0,0,21)},1.1:{**aim,'hook':(0,0,-30)},1.32:{**aim,'hook@':v(0,1.6)},1.5:aim})
    tug={**aim,'torso':(11,-13,-6),'head':(-14,11,6),'arm_r':(-12,12,11),'winch_arm':(4,-7,17),'arm_l':(43,15,-19),'thigh_l':x(32),'shin_l':x(-48)}
    cl('skill',1.,{0:aim,.08:{**aim,'hook@':v(0,-12)},.17:{**aim,'hook@':v(0,-18)},.51:{**tug,'hook@':v(0,-8)},.77:{**tug,'hook@':v(0,-2)},1.:rest})
 if k=='breaker':
    lift={'torso':(7,-18,7),'head':(-5,14,-5),'arm_r':(101,0,23),'fore_r':x(41),'hammer':(-88,-12,-1),'arm_l':(55,0,-14),'fore_l':x(14),'thigh_l':x(17),'shin_l':x(-27),'thigh_r':x(-13),'pump@':v(1.25,0)}
    crest={**lift,'arm_r':(135,-4,16),'fore_r':x(33),'hammer':x(-120),'head':(-11,17,-8)}
    down={'torso':(-32,24,-6),'head':x(24),'arm_r':(51,0,7),'fore_r':x(9),'arm_l':(-22,0,-16),'hammer':(-154,-13,12),'thigh_r':x(37),'shin_r':x(-60),'thigh_l':x(-10)}
    cl('windup',1.5,{0:rest,.42:{**lift,'arm_r':(48,-5,21),'hammer':x(-37)},.84:lift,1.26:crest,1.4:{**crest,'pump@':v(-.45)},1.5:down})
    cl('skill',.85,{0:down,.08:{**down,'hammer':x(-145)},.19:down,.5:{**down,'torso':(-17,11,1),'arm_r':(42,0,13),'hammer':x(-111)},.85:rest})
 fall={'pelvis':x(87),'pelvis@':v(-7,5),'torso':(4,-9,-1),'arm_r':(-23,-1,29),'arm_l':(32,0,-21),'thigh_l':x(31),'shin_l':x(-63),'thigh_r':x(7),'head':x(4)}
 if k=='breaker':fall.update(hammer=x(-77),arm_r=(12,4,54))
 if k=='winch':fall.update(winch_arm=x(-47))
 cl('death',.8,{0:rest,.2:{'torso':x(14),'thigh_l':x(34),'shin_l':x(-68)},.48:blend(rest,fall,.66),.63:fall,.7:{**fall,'pelvis':x(83)},.8:fall})

def hound(cl):
 rest={'tail':x(-5),'jaw':x(-6)}
 cl('idle',2.4,{0:rest,.53:{'head':(4,11,5),'jaw':x(-14),'tail':(-8,23,0),'tip':y(14)},1.15:{'head':(6,14,2),'tail':(-11,0,0)},1.84:{'head':(-2,-16,-4),'jaw':x(-12),'tail':(5,-26,0),'tip':y(-12)},2.4:rest},True)
 walk={}
 for i in range(9):
    a=i*math.pi/4
    p={'tail':(-4,13*math.sin(a),0),'head':(3*math.sin(2*a),-6*math.cos(a),0),'jaw':x(-17),'torso':(3*math.sin(2*a),5*math.cos(a),0)}
    for side,s in [('r',1),('l',-1)]:
        c=math.cos(a)*s;u=max(0,-s*math.sin(a))
        p['arm_'+side]=x(23*c-13*u)
        p['fore_'+side]=x(-19*c+23*u)
        p['sickle_'+side]=x(-4*c+14*u)
        p['thigh_'+side]=x(-31*c+19*max(0,math.sin(a)*s))
        p['shin_'+side]=x(31*c-35*max(0,math.sin(a)*s))
    walk[round(.55*i/8,5)]=p
 cl('walk',.55,walk,True)
 curl={'torso':x(-17),'head':x(15),'jaw':x(-21),'tail':x(-22),'tip':x(-24)}
 extend={'torso':x(9),'head':x(-4),'jaw':x(-34),'tail':x(5),'tip':x(9)}
 for s,d in [('r',1),('l',-1)]:
    curl.update({'arm_'+s:(-19,0,13*d),'fore_'+s:x(42),'sickle_'+s:x(-6),'thigh_'+s:x(33),'shin_'+s:x(-57)})
    extend.update({'arm_'+s:(42,0,9*d),'fore_'+s:x(-19),'sickle_'+s:x(14),'thigh_'+s:x(-51),'shin_'+s:x(23)})
 bite={**extend,'head':x(-22),'jaw':x(-2),'torso':x(-9),'sickle_l':x(-23),'sickle_r':x(-24)}
 cl('attack',.7,{0:rest,.21:curl,.29:blend(curl,extend,.69),.35:bite,.44:{**bite,'jaw':x(-11)},.7:rest})
 cl('windup',1.,{0:rest,.37:{**curl,'head':x(26)},.64:{**curl,'tip':y(19)},.89:{**curl,'tip':y(-9),'jaw':x(-28)},1.:curl})
 cl('skill',.55,{0:curl,.11:extend,.29:{**extend,'jaw':x(-39),'tip':x(-11)},.4:bite,.49:curl,.55:rest})
 cl('hit',.3,{0:rest,.07:{'head':(13,20,5),'torso':(5,6,11),'jaw':x(-24),'tail':x(17)},.3:rest})
 cl('stun',1.,{0:curl,.27:{**curl,'head':(-10,21,8)},.61:{**curl,'head':(-6,-19,-8)},1.:curl},True)
 fall={**curl,'pelvis':(1,-8,93),'head':(2,14,-5),'tail':(7,-6,14),'jaw':x(-16),'arm_l':x(-21)}
 cl('death',.8,{0:rest,.18:{**curl,'torso':(8,0,28)},.47:fall,.61:{**fall,'pelvis':(0,0,81),'tip':x(-15)},.8:fall})

def make(m):
 out=[];k=m.kind;floor=ground(m)
 def cl(name,duration,poses,loop=False):
    item='animation.'+k+'.'+name
    anim={}
    times=sorted(poses)
    keys=sorted(set().union(*poses.values())|{'root@'})
    assert times[0]==0 and times[-1]==duration,(k,name,times)
    track={}
    for bone in keys:
        points={t:poses[t][bone] for t in times if bone in poses[t]}
        points.setdefault(0,Z);points.setdefault(duration,Z)
        def sample(t):
            if t in points:return points[t]
            a=max(i for i in points if i<t);b=min(i for i in points if i>t)
            return tuple(u+(w-u)*(t-a)/(b-a) for u,w in zip(points[a],points[b]))
        track[bone]=[sample(t) for t in times]
    # Counter vertical sinking at the authored contact poses. The server handles
    # actual ballistic translation on the pounce.
    for j,t in enumerate(times):
        a={key:arr[j] for key,arr in track.items()}
        xl,yl,zl=a['root@']
        track['root@'][j]=(xl,yl-floor(a),zl)
    for key in keys:
        bone=key.rstrip('@');uid=m.joints[bone]['uuid']
        channel='position' if key.endswith('@') else 'rotation'
        signs=(-1,1,1) if channel=='position' else (-1,-1,1)
        if not np.any(np.abs(track[key])>1e-5):continue
        if loop:assert np.allclose(track[key][0],track[key][-1]),(k,name,key)
        dest=anim.setdefault(uid,dict(name=bone,type='bone',keyframes=[]))['keyframes']
        for j,t in enumerate(times):
            value=track[key][j]
            data={axis:str(round(float(z*s),4)) for axis,z,s in zip('xyz',value,signs)}
            dest.append(dict(channel=channel,time=t,color=-1,uuid=m.id(item+key+str(j)),interpolation='linear',data_points=[data]))
    if k=='winch' and name=='skill':
        dest=[]
        for j,t in enumerate(times):
            point={'x':'1','y':'1','z':str(1-track['hook@'][j][2])}
            dest.append(dict(channel='scale',time=t,color=-1,uuid=m.id(item+'line'+str(j)),interpolation='linear',data_points=[point]))
        anim[m.joints['cable']['uuid']]=dict(name='cable',type='bone',keyframes=dest)
    out.append(dict(uuid=m.id(item),name=item,length=duration,loop='loop' if loop else 'once',snapping=20,override=False,selected=False,anim_time_update='',blend_weight='',start_delay='',loop_delay='',animators=anim))
 if k=='hunter':hound(cl)
 else:
    common(cl,k)
    if k in ('volatile','cinder','spotter'):__import__('light_actions').special(cl,k)
    else:heavy(cl,k)
 assert len({a['name'] for a in out})==8
 return out

def common(cl,k):
 heavy=k in ('bulwark','winch','breaker')
 shield=k=='bulwark'
 depth={'volatile':-7,'spotter':-3,'cinder':-9,'bulwark':-4,'breaker':-6,'winch':-2}[k]
 rest={'torso':x(depth),'head':x(-depth),'arm_l':x(0 if shield else 9),'fore_l':x(0 if shield else 17),'fore_r':x(0 if heavy else 20),'arm_r':x(4 if heavy else 12)}
 def p(**kw):return {**rest,**kw}
 breath=p(torso=(depth+2,2,0),head=(-depth-4,-9,2),arm_r=x(6 if heavy else 16))
 if k=='spotter':breath['aerial']=x(4)
 if k=='winch':breath['hook']=(0,0,7)
 cl('idle',3.2,{0:rest,.9:breath,1.6:p(head=(-depth,6,0)),2.45:p(torso=x(depth+2),head=(-depth+3,10,-2)),3.2:rest},True)
 walk={};d=.95 if heavy else .7
 for i in range(9):
    rad=i*math.pi/4;step=math.cos(rad)
    q=p(torso=(depth-3,(-3 if shield else -6)*step,1.7*step),head=(-depth+2,4*step,-step))
    for s,side in [(1,'r'),(-1,'l')]:
        f=s*step;lift=max(0,-math.sin(rad)*s)
        q['thigh_'+side]=x((21 if heavy else 31)*f+24*lift+3)
        q['shin_'+side]=x(-5-46*lift)
        q['arm_'+side]=x((2 if heavy else 9)-f*(2 if shield and s<0 else 7 if heavy else 23))
        if k=='winch':q['winch_arm']=x(7*step)
        if k=='spotter':q['aerial']=x(5*math.sin(rad*2))
    walk[round(i*d/8,5)]=q
 cl('walk',d,walk,True)
 cock=p(torso=(4,-21,3),head=(-3,18,-3),arm_r=(-22,0,21),fore_r=x(28 if not heavy else 5))
 strike=p(torso=(-15,23,-5),head=(12,-15,4),arm_r=(85,0,7),fore_r=x(7),thigh_r=x(23),shin_r=x(-14),thigh_l=x(-13))
 if k=='winch':strike.update(arm_r=x(16),winch_arm=x(-5))
 if k=='bulwark':strike.update(arm_r=(48,-4,13),fore_r=x(-28))
 if k=='breaker':strike.update(arm_r=(13,0,12),fore_r=x(12),hammer=x(-91))
 cl('attack',.7,{0:rest,.19:cock,.29:blend(cock,strike,.36),.35:strike,.45:blend(strike,rest,.19),.7:rest})
 cl('hit',.3,{0:rest,.08:p(torso=(11,-8,5),head=(15,10,-5),thigh_l=x(17),shin_l=x(-32)),.19:p(head=x(-10)),.3:rest})
 stagger=p(torso=(-20,8,6),head=x(-19),thigh_r=x(31),shin_r=x(-55),thigh_l=x(14),shin_l=x(-41),arm_l=x(-3))
 cl('stun',1.,{0:stagger,.28:{**stagger,'head':(-13,10,8),'torso':(-19,3,1)},.63:{**stagger,'head':(-19,-10,0),'torso':(-22,-5,-4)},1.:stagger},True)
