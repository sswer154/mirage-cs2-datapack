package com.sandrone.scorchwing;

import java.util.Comparator;
import java.util.List;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.Vec3;

import static com.sandrone.scorchwing.PortKind.*;

/** A cast holds its target through the tell. Only the hunter and hammer commit to a fixed direction. */
final class PortCombat {
    private enum State { SEEK, STRIKE, WINDUP, SKILL, RECOVER, STUN }
    private static final String IMMUNE="cs2scorchwing:winch_release";
    private static final List<EquipmentSlot> ARMOR=List.of(EquipmentSlot.HEAD,EquipmentSlot.CHEST,EquipmentSlot.LEGS,EquipmentSlot.FEET);
    private final PortMob mob;
    private final PortKind kind;
    private State state=State.SEEK;
    private ServerPlayer target;
    private Vec3 origin, mark;
    private int age, length, ready, meleeReady, flinch, rush;
    private float damage;
    private boolean latched;

    PortCombat(PortMob mob){this.mob=mob;kind=mob.kind;}
    String report(){return state+" t="+age+" cd="+Math.max(0,ready-mob.tickCount);}
    void release(){
        if(latched && target!=null && target.level()==mob.level()){
            var c=Rainport.current(target.serverLevel());
            // Quitting clears temporary combat state, including this cooldown.
            if(c==null || c.member(target))
                target.getPersistentData().putLong(IMMUNE,mob.level().getGameTime()+100);
        }
        latched=false;
        if(kind==HUNTER)mob.setNoGravity(false);
    }
    private void enter(State next,String clip,int ticks) {
        state=next;age=0;length=ticks;
        mob.getNavigation().stop();
        mob.play(clip);
    }
    private void seek(){
        release();state=State.SEEK;age=0;target=null;mob.play("idle");
    }
    void stun(int ticks){
        release();
        enter(State.STUN,"stun",ticks);
        ready=Math.max(ready,mob.tickCount+ticks+15);
    }
    void wounded(float lost,Entity source,boolean arm){
        if(state==State.WINDUP)damage+=lost;
        if(kind==WINCH && (latched||state==State.WINDUP) &&
                source instanceof ServerPlayer && (source==target || arm)){
            ready=mob.tickCount+280;stun(24);
        }else if(state==State.WINDUP && (kind==SPOTTER||kind==HUNTER) && damage>=mob.getMaxHealth()*.2f){
            ready=mob.tickCount+(kind==SPOTTER?120:90);
            stun(kind==SPOTTER ? 30 : 40);
        }else if(kind==CINDER){
            rush=mob.tickCount+24;
            if(state==State.SEEK)mob.play("skill");
        }else if(state==State.SEEK){
            flinch=mob.tickCount+6;mob.play("hit");
        }
    }
    private boolean valid(ServerPlayer p){
        return p!=null && p.level()==mob.level() && PortField.player(p) && !p.isCreative();
    }
    private ServerPlayer choose(List<ServerPlayer> players){
        return players.stream().min(Comparator.comparingDouble(p->{
            double cost=mob.distanceTo(p);
            if(kind==HUNTER && players.size()>1 && players.stream().noneMatch(q->q!=p && p.distanceToSqr(q)<=100))cost-=16;
            if(kind==WINCH && immune(p))cost+=80;
            if(kind==SPOTTER && mob.hasLineOfSight(p))cost-=12;
            return cost;
        })).orElse(null);
    }
    private boolean immune(ServerPlayer p){
        return p.getPersistentData().getLong(IMMUNE)>mob.level().getGameTime();
    }
    private void animate(String clip){
        if(!mob.clipName().equals(clip))mob.play(clip);
    }
    private boolean canCast(double d){
        if(mob.tickCount<ready)return false;
        return switch(kind){
            case BULWARK -> !mob.brokenShield() && d<=2.55;
            case BREAKER -> d<=3.6;
            case HUNTER -> d>=3 && d<=10;
            case SPOTTER -> d>=5 && d<=30;
            case WINCH -> d>=5.6 && d<=15 && !immune(target);
            default -> false;
        };
    }
    void tick(ServerLevel level){
        int now=mob.tickCount;
        if(state!=State.SEEK){
            age++;
            switch(state){
                case STRIKE -> {
                    if(age==7 && valid(target) && mob.distanceTo(target)<=2.55 && mob.hasLineOfSight(target))
                        hit(target,(float)mob.getAttributeValue(Attributes.ATTACK_DAMAGE),0);
                    if(age>=length)seek();
                }
                case STUN,RECOVER -> {if(age>=length)seek();}
                case WINDUP -> windup(level);
                case SKILL -> skill(level);
            }
            return;
        }
        if(!valid(target)||now%12==0)target=choose(PortMob.targets(level));
        if(target==null){mob.getNavigation().stop();animate("idle");return;}
        double d=mob.distanceTo(target);
        boolean seen=mob.hasLineOfSight(target);
        if(seen)mob.face(target.position());
        if(seen && canCast(d)){
            origin=mob.position();mark=target.position();damage=0;
            enter(State.WINDUP,"windup",kind.windup());
            new Signals(level).sound(origin,switch(kind){
                case BREAKER -> SoundEvents.ANVIL_PLACE;
                case WINCH -> SoundEvents.CHAIN_PLACE;
                case HUNTER -> SoundEvents.WOLF_GROWL;
                case BULWARK -> SoundEvents.SHIELD_BLOCK;
                default -> SoundEvents.SPYGLASS_USE;
            },.83f);
            return;
        }
        if(seen && d<=2.1 && now>=meleeReady && kind!=BREAKER && (kind!=BULWARK || mob.brokenShield())){
            meleeReady=now+28;enter(State.STRIKE,"attack",14);return;
        }
        boolean ranged=kind==SPOTTER||kind==WINCH;
        double standOff=kind==WINCH?5.6:5;
        if(seen && ((d<1.65) || (ranged && d>=standOff && d<=12 && now<ready))){
            mob.getNavigation().stop();
        }else if(now%8==2 || mob.getNavigation().isDone() && now%4==0){
            if(kind==HUNTER && (!seen || d>10))PortMovement.flank(level,mob,target);
            else if(kind==BULWARK && seen && !mob.brokenShield() && d>5)screen(level);
            else if(ranged && seen && d<standOff){
                Vec3 away=mob.position().add(Arena.planar(mob.position().subtract(target.position())).scale(4));
                if(PortField.inside(level,away))mob.getNavigation().moveTo(away.x,away.y,away.z,1);
            }else mob.getNavigation().moveTo(target,rush>now?1.45:1);
        }
        if(flinch<=now)animate(rush>now?"skill":mob.getNavigation().isDone()?"idle":"walk");
    }
    // Interpose on the firing line of a nearby support unit, then advance in
    // front of it. A shield never waits for a partner to catch up.
    private void screen(ServerLevel l){
        PortMob ally=l.getEntitiesOfClass(PortMob.class,mob.getBoundingBox().inflate(8),
            e->e.isAlive()&&!e.preview()&&(e.kind==SPOTTER||e.kind==WINCH||e.kind==VOLATILE))
            .stream().min(Comparator.comparingDouble(e->mob.distanceToSqr(e))).orElse(null);
        if(ally!=null){
            Vec3 line=Arena.planar(ally.position().subtract(target.position()));
            double distance=Math.min(ally.distanceTo(target)-1.6,mob.distanceTo(target)-3);
            Vec3 screen=target.position().add(line.scale(Math.max(2,distance)));
            if(PortField.inside(l,screen)&&mob.getNavigation().moveTo(screen.x,mob.getY(),screen.z,1))return;
        }
        mob.getNavigation().moveTo(target,1);
    }
    private void windup(ServerLevel l){
        Signals fx=new Signals(l);
        if(kind==SPOTTER||kind==WINCH){
            if(!valid(target)||!mob.hasLineOfSight(target)||mob.distanceTo(target)>(kind==WINCH?16:32)){
                ready=mob.tickCount+80;stun(20);return;
            }
            mob.face(target.position());
            if(age%3==0){
                fx.line(mob.position().add(0,kind==WINCH?1.12:1.74,0),target.getEyePosition(),kind==WINCH?Signals.CYAN:Signals.RED,.55);
                if(kind==WINCH&&age%9==0)fx.sound(mob.position(),SoundEvents.CHAIN_HIT,.8f);
            }
        }else if(kind==HUNTER && age%4==0 && PortHints.forLevel(l).hunterPounceRing()){
            fx.ring(mark.add(0,.08,0),1.1,Signals.CYAN,10,age*.1,false);
        }else if(kind==BREAKER && age%3==0){
            fx.ring(mob.position().add(0,.09,0),3.6,Signals.FIRE,22,age*.03,true);
        }
        if(age<length)return;
        int now=mob.tickCount;
        switch(kind){
            case SPOTTER -> {
                PortHazards.missile(l,target.position());
                ready=now+240;
            }
            case WINCH -> {
                ready=now+280;
                if(immune(target)||mob.distanceTo(target)<3){stun(20);return;}
                latched=true;
            }
            case HUNTER -> {
                origin=mob.position();
                ready=now+(PortMob.targets(l).size()<=1?280:180);
                mob.setNoGravity(true);mob.setDeltaMovement(Vec3.ZERO);
            }
            case BREAKER -> {
                fx.sound(mob.position(),SoundEvents.ANVIL_LAND,.67f);
                boolean landed=false;
                for(ServerPlayer p:PortMob.targets(l)){
                    if(!inArc(p,3.6,.05)||!hit(p,7,0))continue;
                    landed=true;
                    for(EquipmentSlot slot:ARMOR){
                        var stack=p.getItemBySlot(slot);
                        if(!stack.isDamageableItem())continue;
                        int wear=Math.min(Math.max(0,stack.getMaxDamage()-stack.getDamageValue()-1),
                                Math.round(stack.getMaxDamage()*.05f));
                        if(wear>0)stack.hurtAndBreak(wear,p,slot);
                    }
                }
                ready=now+60;
                if(!landed){stun(40);return;}
            }
            case BULWARK -> ready=now+46;
            default -> throw new IllegalStateException(kind.id);
        }
        enter(State.SKILL,"skill",kind.skill());
    }
    private boolean inArc(ServerPlayer p,double r,double arc){
        return valid(p)&&mob.distanceTo(p)<=r&&mob.hasLineOfSight(p)
            && mob.forward().dot(Arena.planar(p.position().subtract(mob.position())))>=arc;
    }
    private boolean hit(ServerPlayer p,float raw,int slow){
        if(!p.hurt(Attacks.strike(mob),raw))return false;
        if(slow>0)p.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN,slow,0,false,false,true));
        return true;
    }
    private void skill(ServerLevel l){
        if(kind==HUNTER){
            mob.setDeltaMovement(Vec3.ZERO);
            boolean moved=PortMovement.leap(l,mob,origin,mark,age);
            for(ServerPlayer p:PortMob.targets(l)){
                if(mob.distanceToSqr(p)<=1.45*1.45 && mob.hasLineOfSight(p) && hit(p,6,30)){
                    release();enter(State.RECOVER,"idle",12);return;
                }
            }
            if(!moved||age>=length){stun(40);return;}
        }else if(kind==WINCH){
            if(!valid(target)||!mob.hasLineOfSight(target)||!PortMovement.pull(l,mob,target)){
                seek();return;
            }
            if(age%2==0)new Signals(l).line(mob.position().add(0,1.1,0),target.position().add(0,1,0),Signals.WHITE,.28);
        }else if(kind==BULWARK && age==3 && inArc(target,2.8,.2)){
            if(hit(target,(float)mob.getAttributeValue(Attributes.ATTACK_DAMAGE),32)){
                Vec3 push=mob.position().subtract(target.position());
                target.knockback(.82,push.x,push.z);target.hurtMarked=true;
            }
        }
        if(age>=length)seek();
    }
}
