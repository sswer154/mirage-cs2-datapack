package com.sandrone.scorchwing;

import java.util.List;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Telegraphs are tied to the encounter tick. No timers survive a cancel or a checkpoint. */
final class CampaignScene {
    private final PortMap map;
    private final ServerLevel l;
    private final Signals fx;
    private ScorchwingEntity flight;
    private Vec3 impact;
    private boolean tracking;
    private int cursor;
    CampaignScene(ServerLevel level,PortMap map){l=level;this.map=map;fx=new Signals(level);}
    void clear(){
        if(flight!=null)flight.discard();
        flight=null;impact=null;cursor=0;
    }
    private void fly(Vec3 at,Vec3 face,String clip){
        if(flight==null||flight.isRemoved()){
            flight=ScorchwingMod.TYPE.get().create(l);
            if(flight==null)return;
            flight.flyby=true;
            flight.place(at,face);
            if(!l.addFreshEntity(flight)){flight=null;return;}
        }
        if(!flight.clip().equals(clip))flight.animate(clip,false);
        flight.place(at,face);
    }
    void skim(int age){
        if(age>=135){if(flight!=null)clear();return;}
        double t=age*.05;
        fly(map.at(61+t*10.25,76.9+.4*(t-4.7)*(t-4.7),275-5.75*t),new Vec3(10.25,0,-5.75),"cruise");
        if(age==26)fx.sound(flight==null?map.YARD:flight.position(),SoundEvents.ENDER_DRAGON_FLAP,.8f);
    }
    private boolean exposed(Vec3 from,ServerPlayer p){
        return l.clip(new ClipContext(from,p.getEyePosition(),ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE,p)).getType()==HitResult.Type.MISS;
    }
    void breath(int age,List<ServerPlayer> players){
        if(age==1)fx.sound(map.GANTRY,SoundEvents.ENDER_DRAGON_GROWL,.7f);
        if(age<140 && age%5==0)for(var p:players){
            Vec3 pad=map.refuge(p.position());
            fx.ring(pad.add(0,.14,0),1.05,Signals.CYAN,10,age*.01,false);
        }
        if(age<108)return;
        double t=(age-108)/20d;
        double lift=Math.max(0,Math.max(1.45-t,t-5.9));
        Vec3 at=map.at(168+t*8.8,71.65+2.8*lift*lift,244.5);
        if(age<=256)fly(at,new Vec3(1,0,0),age<112?"cruise":"breath");
        else if(flight!=null)clear();
        if(age==140)fx.sound(map.GANTRY,SoundEvents.ENDER_DRAGON_SHOOT,.75f);
        if(age<140||age>=300)return;
        // North and south arcs sweep successively. Keep a three second trailing heat strip.
        for(int half=0;half<2;half++){
            int elapsed=age-140-50*half;
            if(elapsed<0||elapsed>=110)continue;
            boolean fire=elapsed<50;
            double x=half==0?189:210;
            Vec3 muzzle=fire?at.add(4,1,0):map.at(x,72,244.5);
            int sign=half==0?-1:1;
            if(age%3==0){
                for(int i=-3;i<=3;i++){
                    double a=i*.155;
                    Vec3 end=map.at(x+Math.sin(a)*23,65.2,244.5+sign*Math.cos(a)*19);
                    if(fire)fx.line(muzzle,end,Signals.FIRE,1.15);
                    Vec3 patch=map.at(x+i*3,65.2,244.5+sign*(1+l.random.nextInt(12)));
                    if(!map.shelter(patch))l.sendParticles(ParticleTypes.FLAME,patch.x,patch.y,patch.z,6,1,.2,1,.035);
                }
            }
            if(elapsed%(fire?10:20)!=0)continue;
            for(var p:players){
                Vec3 pos=p.position();
                if(map.shelter(pos))continue;
                Vec3 local=map.local(pos);
                if(Math.abs(local.x-x)>24 || (local.z-244.5)*sign< -1)continue;
                if(exposed(muzzle,p))p.hurt(l.damageSources().inFire(),fire?3:1);
            }
        }
    }
    void hunt(int age,List<ServerPlayer> players){
        double a=age*(Math.PI/120);
        fly(map.at(240+20*Math.sin(a),90+Math.sin(2*a),199+20*Math.cos(a)),
            new Vec3(Math.cos(a),0,-Math.sin(a)),"cruise");
        if(players.isEmpty())return;
        int t=(age-1)%90;
        if(t==0){
            tracking=cursor>0 && cursor%2==1;
            impact=PortField.floor(l,players.get(cursor%players.size()).position());
            fx.sound(impact,SoundEvents.FIREWORK_ROCKET_LAUNCH,.78f);
        }
        if(impact==null)return;
        int length=tracking?54:50;
        if(tracking && t<24)impact=PortField.floor(l,players.get(cursor%players.size()).position());
        if(tracking && t==24)fx.sound(impact,SoundEvents.ANVIL_LAND,1.7f);
        if(t%3==0){
            boolean moving=tracking&&t<24;
            fx.ring(impact.add(0,.14,0),4,moving?Signals.FIRE:Signals.RED,28,.1*t,moving);
            if(!moving)fx.ring(impact.add(0,.18,0),4d*(length-t)/(tracking?30:50),Signals.WHITE,12,0,false);
            if(length-t<20)l.sendParticles(ParticleTypes.FLAME,impact.x,impact.y+length-t,impact.z,8,.1,.3,.1,.03);
        }
        if(t>=length){
            double damage=tracking?6:8;
            fx.burst(impact);
            for(var p:players){
                double d=impact.distanceTo(p.position());
                if(d<4&&exposed(impact.add(0,.6,0),p))p.hurt(l.damageSources().generic(),(float)(damage*(1-d/4)));
            }
            impact=null;cursor++;
        }
    }
    void barrage(int t,List<ServerPlayer> players){
        Vec3 target=map.BEACON;
        if(t==1)fx.sound(target,SoundEvents.ENDER_DRAGON_GROWL,1.05f);
        if(t%3==0){
            fx.ring(target.add(0,.14,0),9,Signals.RED,55,0,false);
            fx.ring(target.add(0,.16,0),9*(80-t)/80.,Signals.WHITE,24,0,false);
        }
        if(t>=50)l.sendParticles(ParticleTypes.FLAME,target.x,target.y+80-t,target.z,15,.2,.4,.2,.08);
        if(t==80){
            fx.burst(target);
            for(var p:players)if(p.distanceToSqr(target)<81)p.hurt(l.damageSources().generic(),18);
        }
    }
}
