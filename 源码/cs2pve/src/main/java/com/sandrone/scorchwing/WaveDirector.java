package com.sandrone.scorchwing;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.Vec3;

import static com.sandrone.scorchwing.WavePlan.Unit;

/** Owns one wave at a time. Only the campaign can advance objectives and award the clear. */
final class WaveDirector {
    private static final class Member {
        final Mob mob;
        final Unit unit;
        Vec3 previous;
        int stuck,deathTick,lastAge=-1,recheck;
        boolean counted;
        Member(Mob mob,Unit unit){this.mob=mob;this.unit=unit;this.previous=mob.position();}
    }

    private final PortMap map;
    private final WavePlan plan;
    private final WaveQueue queue;
    private final List<Member> active=new ArrayList<>();
    private final Map<UUID,Integer> points=new HashMap<>();
    private int killed,clock,cursor,retrySpawn;
    WaveDirector(int players,int difficulty,PortBalance balance,PortMap map){
        this.map=map;
        plan=new WavePlan(players,difficulty,balance);
        queue=new WaveQueue(plan);
    }
    void start(int wave){
        if(wave<1||wave>WavePlan.WAVES)throw new IllegalArgumentException("Invalid wave "+wave);
        clear();queue.reset(wave);
    }
    void beginBoss(){clear();queue.reset(16);}
    int wave(){return queue.wave();}
    int total(){return queue.total();}
    int spawned(){return queue.spawned();}
    int kills(){return killed;}
    int remaining(){return Math.max(0,total()-killed);}
    Map<UUID,Integer> credits(){return Map.copyOf(points);}
    int alive(){return spawned()-killed;}
    // A corpse remains tracked until it despawns, including delayed fuel/pressure effects.
    boolean done(){return wave()>0 && !queue.boss() && queue.empty() && active.isEmpty() && killed==total();}
    String report(){
        return "wave="+wave()+" spawned="+spawned()+"/"+total()+" alive="+alive()+
                " kills="+kills()+" pending="+(total()-spawned())+" bodies="+active.size();
    }
    void clear(){
        for(Member member:active){
            if(member.mob instanceof PortMob mob)mob.combat.release();
            member.mob.discard();
        }
        active.clear();
        points.clear();
        killed=clock=cursor=retrySpawn=0;
        queue.reset(0);
    }
    /** Account actual red health lost after armour, invulnerability and overkill. */
    static void damaged(Mob mob,DamageSource source,float before){
        if(!(source.getEntity() instanceof ServerPlayer p) || !(mob.level() instanceof ServerLevel l)
                || !mob.getTags().contains("rainport_unit"))return;
        var c=Rainport.current(l);
        float actual=before-Math.max(0,mob.getHealth());
        if(c!=null && c.active(p) && actual>0 && Float.isFinite(actual))
            c.stats.damage(p,actual,false,false,PortGuns.shotKey(source,c.seat(p)));
    }
    void tick(ServerLevel level,List<ServerPlayer> team){
        if(wave()>0 && !queue.boss())advance(level,team);
    }
    void boss(ServerLevel level,List<ServerPlayer> team,int phase,double hpRatio,boolean allowed){
        if(!queue.boss())return;
        if(hpRatio<=.0005){clear();return;}
        queue.updateBoss(phase,hpRatio,allowed && alive()<queue.cap());
        if(queue.signal()){
            var fx=new Signals(level);
            for(Vec3 p:map.spawns(16))fx.line(p,p.add(0,2,0),Signals.FIRE,.45);
            if(queue.alarm())fx.sound(map.arena.CENTER,SoundEvents.IRON_DOOR_OPEN,.65f);
        }
        advance(level,team);
    }
    /** Hell-difficulty Scorchwing rally summon: spawns up to two specialists within a bounded roof cap. */
    int rally(ServerLevel level,List<ServerPlayer> team){
        if(!queue.boss()||team.isEmpty())return 0;
        int cap=queue.cap()+2;
        int added=0;
        for(Unit unit:List.of(Unit.HUNTER,Unit.SPOTTER)){
            if(alive()>=cap)break;
            if(spawn(level,team,unit)){
                queue.sentBonus();
                added++;
            }
        }
        return added;
    }
    private void advance(ServerLevel level,List<ServerPlayer> team){
        clock++;
        int controls=0;
        boolean winch=false;
        for(var it=active.iterator();it.hasNext();){
            Member member=it.next();
            var mob=member.mob;
            if(!mob.isAlive()){
                if(!member.counted){
                    if(mob.isRemoved() && mob.getHealth()>0 && mob.getRemovalReason()!=Entity.RemovalReason.KILLED){
                        // Unloading/discarding an active enemy never grants a kill.
                        if(queue.boss())killed++;
                        else queue.returnSlot(member.unit);
                        it.remove();
                        continue;
                    }
                    member.counted=true;
                    member.deathTick=clock;
                    killed++;
                    var source=mob.getLastDamageSource();
                    var c=Rainport.current(level);
                    if(!queue.boss() && source!=null && source.getEntity() instanceof ServerPlayer p
                            && c!=null && c.member(p)){
                        points.merge(p.getUUID(),member.unit.value(),Integer::sum);
                        c.stats.kill(p,member.unit,mob instanceof PortMob special && special.disarmed());
                    }
                }
                // A retreat can leave a dead body outside ticking distance. Its
                // longest fuse is 50 ticks. Never leave a stale body blocking a gate.
                if(!mob.isRemoved() && clock-member.deathTick>80)mob.discard();
                if(mob.isRemoved())it.remove();
                continue;
            }
            if(member.unit.control())controls++;
            if(member.unit==Unit.WINCH)winch=true;
            if(team.isEmpty())continue;
            ServerPlayer target=nearest(mob,team);
            if(mob instanceof WaveSoldier soldier)soldier.order(level,team,target);
            if(target!=null)checkPosition(level,team,target,member);
        }
        if(team.isEmpty())return;
        Unit next=queue.next(alive(),controls,winch);
        if(next!=null && clock>=retrySpawn){
            if(spawn(level,team,next))queue.sent(next);
            else retrySpawn=clock+10;
        }
    }

    private static ServerPlayer nearest(Mob mob,List<ServerPlayer> team){
        ServerPlayer found=null;
        double best=Double.MAX_VALUE;
        for(ServerPlayer p:team){
            if(p.level()!=mob.level() || !p.isAlive() || p.isSpectator())continue;
            double d=p.distanceToSqr(mob);
            if(d<best){found=p;best=d;}
        }
        return found;
    }

    private boolean spawn(ServerLevel level,List<ServerPlayer> team,Unit unit){
        int act=queue.boss()?4:WavePlan.act(wave());
        Mob mob;
        if(unit.kind==null){
            mob=new WaveSoldier(level,unit);
        }else{
            var special=new PortMob(level,unit.kind);
            special.setup(act,null);
            special.campaignScale(plan.hpScale(act));
            mob=special;
        }
        mob.addTag("rainport_unit");
        if(unit.elite())mob.addTag("rainport_elite");
        if(queue.boss())mob.addTag("rainport_reserve");
        mob.getAttribute(Attributes.MAX_HEALTH).setBaseValue(Math.round(unit.hp(act)*plan.hpScale(act)));
        mob.getAttribute(Attributes.ARMOR).setBaseValue(unit.armor(act));
        mob.getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(unit.damage(act)*plan.attackScale(act));
        mob.setHealth(mob.getMaxHealth());
        Vec3 at=pad(level,mob,team,false);
        if(at==null)return false;
        mob.moveTo(at.x,at.y,at.z,0,0);
        ServerPlayer target=nearest(mob,team);
        if(target==null)return false;
        if(mob instanceof PortMob special)special.face(target.position());
        else mob.getLookControl().setLookAt(target,180,90);
        if(!level.addFreshEntity(mob))return false;
        active.add(new Member(mob,unit));
        Signals.particles(level,ParticleTypes.POOF,at.x,at.y+.4,at.z,6,.25,.3,.25,.02);
        return true;
    }

    /** Rotate between validated pads. A loaded chunk need not be ticking entities. */
    private Vec3 pad(ServerLevel level,Mob mob,List<ServerPlayer> team,boolean rescue){
        List<Vec3> pads=map.spawns(wave());
        Vec3 pick=null;
        int chosen=0;
        double best=Double.POSITIVE_INFINITY;
        for(int i=0;i<pads.size();i++){
            int slot=(cursor+i)%pads.size();
            Vec3 p=pads.get(slot);
            double score=score(level,mob,team,rescue,p)+i;
            if(score<best){best=score;pick=p;chosen=slot;}
        }
        if(pick!=null){cursor=(chosen+1)%pads.size();return pick;}
        // A spread-out squad can cover all entrances. Search only short, flat
        // approaches contiguous with a known pad. Never bypass a closed gate.
        for(int r=1;r<=4;r++){
            for(int i=0;i<pads.size();i++){
                int slot=(cursor+i)%pads.size();
                Vec3 base=pads.get(slot);
                for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
                    if(dx==0 && dz==0)continue;
                    Vec3 p=base.add(dx*r,0,dz*r);
                    if(!Double.isFinite(score(level,mob,team,rescue,p)))continue;
                    var box=mob.getBoundingBox().move(p.subtract(mob.position()));
                    if(!level.noBlockCollision(mob,box.expandTowards(base.subtract(p))))continue;
                    boolean walkable=true;
                    for(int j=1;j<r;j++){
                        if(level.noBlockCollision(mob,box.move(-dx*j,-.12,-dz*j))){walkable=false;break;}
                    }
                    if(walkable){cursor=(slot+1)%pads.size();return p;}
                }
            }
        }
        return null;
    }

    private double score(ServerLevel level,Mob mob,List<ServerPlayer> team,boolean rescue,Vec3 p){
        if(!level.isPositionEntityTicking(BlockPos.containing(p)) || !PortField.inside(level,p)
                || PortHazards.danger(level,p) || queue.boss() && p.distanceToSqr(map.ROOF_AMMO)<36
                || rescue && p.distanceToSqr(mob.position())<4)return Double.POSITIVE_INFINITY;
        double nearest=Double.MAX_VALUE;
        boolean behind=false;
        for(ServerPlayer t:team){
            double d=t.position().subtract(p).horizontalDistanceSqr();
            if(d<64)return Double.POSITIVE_INFINITY;
            nearest=Math.min(nearest,d);
            if(d<14*14 && t.getLookAngle().dot(p.subtract(t.position()).normalize())<-.4)behind=true;
        }
        for(Member other:active){
            if(other.mob!=mob && (other.mob.distanceToSqr(p)<2.25 ||
                    other.mob instanceof PortMob special && special.fuseDanger(p)))return Double.POSITIVE_INFINITY;
        }
        var box=mob.getBoundingBox().move(p.subtract(mob.position()));
        if(!level.noCollision(mob,box) || level.noBlockCollision(mob,box.move(0,-.12,0))
                || level.containsAnyLiquid(box))return Double.POSITIVE_INFINITY;
        return (behind?1000:0)+(rescue?Math.sqrt(nearest)*3:0);
    }

    private void checkPosition(ServerLevel l,List<ServerPlayer> team,ServerPlayer target,Member member){
        var mob=member.mob;
        boolean outside=!PortField.inside(l,mob.position()) || mob.getY()<map.wave(wave()).y-2.5;
        if(clock<member.recheck || !outside && (clock+mob.getId())%20!=0)return;
        // Stationary shooters with line of sight are normally valid. Check actual
        // entity tick progress first or those same shooters can stall the whole wave.
        boolean frozen=mob.tickCount==member.lastAge || !l.isPositionEntityTicking(mob.blockPosition());
        member.lastAge=mob.tickCount;
        if(!outside && !frozen){
            boolean finalPair=!queue.boss() && remaining()<=2;
            if(finalPair)mob.setGlowingTag(true);
            double range=member.unit.ranged()?22:member.unit==Unit.SPOTTER?30:member.unit==Unit.WINCH?16:3;
            boolean effective=mob.distanceToSqr(target)<=range*range && mob.hasLineOfSight(target);
            boolean walking=member.previous.distanceToSqr(mob.position())>.45;
            member.stuck=effective || walking?0:member.stuck+1;
            member.previous=mob.position();
            if(member.stuck<(finalPair?5:10))return;
        }
        // Re-route the existing instance, preserving health, armour, shield and quota.
        member.recheck=clock+10;
        Vec3 pad=pad(l,mob,team,true);
        if(pad==null)return;
        if(mob instanceof PortMob special)special.combat.stun(15);
        else if(mob instanceof WaveSoldier soldier)soldier.redirect();
        mob.setDeltaMovement(Vec3.ZERO);
        mob.fallDistance=0;
        mob.teleportTo(pad.x,pad.y,pad.z);
        member.previous=pad;
        member.stuck=0;
        Signals.particles(l,ParticleTypes.POOF,pad.x,pad.y+.5,pad.z,7,.3,.4,.3,.01);
    }
}
