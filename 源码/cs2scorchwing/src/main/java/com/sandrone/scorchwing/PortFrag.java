package com.sandrone.scorchwing;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Transient simulated grenades: collide with terrain, never break it or push players. */
final class PortFrag {
    private static final int FUSE_TICKS=30;
    // A visual only. The server's Flight is authoritative even if spawning displays is blocked.
    private static final class Marker extends Display.ItemDisplay {
        Marker(ServerLevel level,Vec3 origin){
            super(EntityType.ITEM_DISPLAY,level);
            var options=new CompoundTag();
            options.putString("billboard","center");
            options.putString("item_display","ground");
            options.putInt("teleport_duration",1);
            readAdditionalSaveData(options);
            getSlot(0).set(PortKit.grenade(1));
            addTag("rainport_frag");
            setInvulnerable(true);
            setPos(origin);
        }
        @Override public boolean broadcastToPlayer(ServerPlayer player){
            return ShopWire.supported(player) && super.broadcastToPlayer(player);
        }
        @Override public boolean shouldBeSaved(){return false;}
        @Override public boolean saveAsPassenger(CompoundTag tag){return false;}
        @Override public void tick(){
            super.tick();
            // Also expire if a campaign is interrupted without another flight tick.
            if(tickCount>FUSE_TICKS+1)discard();
        }
    }
    private static class Flight {
        final UUID owner;
        final Marker marker;
        Vec3 at,velocity;
        int age;
        Flight(ServerPlayer p){
            owner=p.getUUID();at=p.getEyePosition();
            velocity=p.getLookAngle().scale(.93).add(0,.18,0);
            marker=new Marker(p.serverLevel(),at);
            if(!p.serverLevel().addFreshEntity(marker))marker.discard();
        }
        void discard(){if(!marker.isRemoved())marker.discard();}
    }
    private final List<Flight> flights=new ArrayList<>();
    boolean toss(Campaign c,ServerPlayer p){
        if(!c.active(p)||!(c.state==Campaign.Step.FIGHT||c.onRoof()))return false;
        var s=c.seat(p);
        if(s.grenades<=0||s.throwReady>c.now())return false;
        if(c.onRoof()&&ArenaCommands.current(c.level)==null)return false;
        s.grenades--;s.throwReady=c.now()+8;
        PortKit.consumables(p,s);
        flights.add(new Flight(p));
        new Signals(c.level).sound(p.position(),SoundEvents.SNOWBALL_THROW,.74f);
        return true;
    }
    void cancel(ServerPlayer p){
        flights.removeIf(f->{
            if(!f.owner.equals(p.getUUID()))return false;
            f.discard();
            return true;
        });
    }
    void clear(){
        flights.forEach(Flight::discard);
        flights.clear();
    }
    void tick(Campaign c){
        var l=c.level;
        for(var it=flights.iterator();it.hasNext();){
            Flight f=it.next();var p=l.getServer().getPlayerList().getPlayer(f.owner);
            if(p==null||p.serverLevel()!=l||!c.member(p)){f.discard();it.remove();continue;}
            Vec3 to=f.at.add(f.velocity);
            var hit=l.clip(new ClipContext(f.at,to,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p));
            if(hit.getType()==HitResult.Type.BLOCK){
                var n=Vec3.atLowerCornerOf(hit.getDirection().getNormal());
                f.at=hit.getLocation().add(n.scale(.04));
                f.velocity=f.velocity.subtract(n.scale(f.velocity.dot(n)*1.45)).scale(.58);
            }else f.at=to;
            f.velocity=f.velocity.scale(.98).add(0,-.049,0);
            if(!f.marker.isRemoved())f.marker.setPos(f.at);
            l.sendParticles(ParticleTypes.CRIT,f.at.x,f.at.y,f.at.z,3,.035,.035,.035,.01);
            if(++f.age>=FUSE_TICKS){f.discard();it.remove();detonate(l,p,f.at);}
            else if(f.age>=20 && f.age%4==0)new Signals(l).ring(f.at,1.3,Signals.FIRE,10,0,false);
        }
    }
    static void detonate(ServerLevel l,ServerPlayer owner,Vec3 at){
        new Signals(l).burst(at);
        var damage=l.damageSources().explosion(owner,owner);
        for(var m:l.getEntitiesOfClass(Mob.class,new AABB(at,at).inflate(5),
                v->v.isAlive() && (v.getTags().contains("rainport_unit")||v instanceof ScorchwingEntity))){
            Vec3 nearest=m.getBoundingBox().getCenter();
            if(m instanceof ScorchwingEntity boss){
                if(boss.flyby||boss.encounter.executing())continue;
                for(var part:boss.getParts()){
                    var center=part.getBoundingBox().getCenter();
                    if(center.distanceToSqr(at)<nearest.distanceToSqr(at))nearest=center;
                }
            }
            float amount=PortPrices.frag(at.distanceTo(nearest));
            if(amount<=0||l.clip(new ClipContext(at,nearest,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,owner))
                .getType()!=HitResult.Type.MISS)continue;
            if(m instanceof ScorchwingEntity boss)boss.hitPart("body",damage,amount);
            else m.hurt(damage,amount);
        }
    }
}
