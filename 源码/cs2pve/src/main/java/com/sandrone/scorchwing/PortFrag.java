package com.sandrone.scorchwing;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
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
    // TaCZ supplies the launch direction and muzzle velocity. Sweep the entire tick segment
    // up to the first solid block, considering only campaign enemies and the boss hitboxes.
    private static final class Round {
        final UUID owner;
        final PortArsenal.Weapon gun;
        Vec3 at,velocity;
        int age;
        Round(UUID owner,PortArsenal.Weapon gun,Vec3 at,Vec3 velocity){
            this.owner=owner;this.gun=gun;this.at=at;this.velocity=velocity;
        }
        boolean step(Campaign c){
            var l=c.level;
            var p=l.getServer().getPlayerList().getPlayer(owner);
            if(p==null||p.serverLevel()!=l||!c.member(p))return true;
            boolean rocket=gun==PortArsenal.Weapon.RPG;
            var hit=l.clip(new ClipContext(at,at.add(velocity),ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p));
            Vec3 end=hit.getLocation();
            Mob direct=null;
            for(var mob:targets(l,new AABB(at,end),0)){
                if(mob instanceof ScorchwingEntity boss&&boss.getParts().length>0){
                    for(var part:boss.getParts()){
                        var touch=contact(at,end,part.getBoundingBox());
                        if(touch!=null){direct=boss;end=touch;}
                    }
                }else{
                    var touch=contact(at,end,mob.getBoundingBox());
                    if(touch!=null){direct=mob;end=touch;}
                }
            }
            Signals.particles(l,ParticleTypes.SMOKE,end.x,end.y,end.z,3,.04,.04,.04,.005);
            if(direct!=null||hit.getType()==HitResult.Type.BLOCK){
                if(direct==null)end=end.add(Vec3.atLowerCornerOf(hit.getDirection().getNormal()).scale(.04));
                detonate(l,p,end,gun,direct);
                return true;
            }
            at=end;velocity=velocity.scale(rocket?.995:.95).add(0,rocket?-.015:-.15,0);
            return ++age>=(rocket?60:100);
        }
        private static Vec3 contact(Vec3 from,Vec3 to,AABB box){
            return box.contains(from)?from:box.clip(from,to).orElse(null);
        }
    }
    static final class DirectRocket extends DamageSource {
        private final Vec3 at;
        DirectRocket(ServerLevel l,ServerPlayer owner,Vec3 at){
            super(l.registryAccess().registryOrThrow(Registries.DAMAGE_TYPE)
                    .getHolderOrThrow(DamageTypes.PLAYER_EXPLOSION),null,owner);
            this.at=at;
        }
        @Override public Vec3 getSourcePosition(){return at;}
    }
    private final List<Round> rounds=new ArrayList<>();
    void launch(ServerPlayer p,PortArsenal.Weapon gun,Vec3 at,Vec3 velocity){
        rounds.add(new Round(p.getUUID(),gun,at,velocity));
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
        rounds.removeIf(r->r.owner.equals(p.getUUID()));
        flights.removeIf(f->{
            if(!f.owner.equals(p.getUUID()))return false;
            f.discard();
            return true;
        });
    }
    void clear(){
        flights.forEach(Flight::discard);
        rounds.clear();flights.clear();
    }
    void tick(Campaign c){
        var l=c.level;
        rounds.removeIf(r->r.step(c));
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
            Signals.particles(l,ParticleTypes.CRIT,f.at.x,f.at.y,f.at.z,3,.035,.035,.035,.01);
            if(++f.age>=FUSE_TICKS){f.discard();it.remove();detonate(l,p,f.at);}
            else if(f.age>=20 && f.age%4==0)new Signals(l).ring(f.at,1.3,Signals.FIRE,10,0,false);
        }
    }
    private static DamageSource blastSource(ServerLevel l,ServerPlayer owner,Vec3 at){
        var type=l.registryAccess().registryOrThrow(Registries.DAMAGE_TYPE)
                .getHolderOrThrow(DamageTypes.PLAYER_EXPLOSION);
        return new DamageSource(type,null,owner){
            @Override public Vec3 getSourcePosition(){return at;}
        };
    }
    static Vec3 blastOrigin(ServerLevel l,ServerPlayer owner,Vec3 at){
        Vec3 raised=at.add(0,.35,0);
        var hit=l.clip(new ClipContext(at,raised,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,owner));
        return hit.getType()==HitResult.Type.MISS ? raised : at.lerp(hit.getLocation(),.5);
    }
    static double boxDistance(Vec3 at,AABB box){
        double x=Math.clamp(at.x,box.minX,box.maxX);
        double y=Math.clamp(at.y,box.minY,box.maxY);
        double z=Math.clamp(at.z,box.minZ,box.maxZ);
        double dx=at.x-x,dy=at.y-y,dz=at.z-z;
        return Math.sqrt(dx*dx+dy*dy+dz*dz);
    }
    private static boolean hasLineOfSight(ServerLevel l,ServerPlayer owner,Vec3 origin,AABB box){
        double cx=(box.minX+box.maxX)*.5;
        double cz=(box.minZ+box.maxZ)*.5;
        double h=box.maxY-box.minY;
        for(double f:new double[]{.20,.50,.85}){
            Vec3 target=new Vec3(cx,box.minY+h*f,cz);
            if(l.clip(new ClipContext(origin,target,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,owner))
                    .getType()==HitResult.Type.MISS)return true;
        }
        return false;
    }
    private static LinkedHashSet<Mob> targets(ServerLevel l,AABB area,double radius){
        var found=new LinkedHashSet<Mob>();
        found.addAll(l.getEntitiesOfClass(Mob.class,area.inflate(radius+.5),
                v->v.isAlive() && v.getTags().contains("rainport_unit")));
        found.addAll(l.getEntitiesOfClass(ScorchwingEntity.class,area.inflate(radius+14),
                v->v.isAlive() && !v.flyby && !v.encounter.executing()));
        return found;
    }
    static void detonate(ServerLevel l,ServerPlayer owner,Vec3 at){
        detonate(l,owner,at,null,null);
    }
    private static void detonate(ServerLevel l,ServerPlayer owner,Vec3 at,PortArsenal.Weapon gun,Mob direct){
        new Signals(l).burst(at);
        Vec3 origin=blastOrigin(l,owner,at);
        DamageSource damage=gun==PortArsenal.Weapon.RPG&&direct instanceof ScorchwingEntity
                ?new DirectRocket(l,owner,at):blastSource(l,owner,at);
        var candidates=targets(l,new AABB(at,at),gun==null?5:6);
        if(direct!=null)candidates.add(direct);
        int hits=0;
        for(var m:candidates){
            if(m instanceof ScorchwingEntity boss){
                var parts=boss.getParts();
                double bestDist=Double.POSITIVE_INFINITY;
                if(parts.length==0){
                    var box=boss.getBoundingBox();
                    if(hasLineOfSight(l,owner,origin,box))bestDist=boxDistance(at,box);
                }else{
                    for(var part:parts){
                        var box=part.getBoundingBox();
                        double dist=boxDistance(at,box);
                        if(dist<bestDist && hasLineOfSight(l,owner,origin,box))bestDist=dist;
                    }
                }
                if(boss==direct)bestDist=0;
                if(!Double.isFinite(bestDist))continue;
                float amount=gun==null?PortPrices.frag(bestDist):gun.damage(bestDist);
                if(amount>0 && boss.hitPart("body",damage,amount))hits++;
                continue;
            }
            var box=m.getBoundingBox();
            double distance=m==direct?0:boxDistance(at,box);
            float amount=gun==null?PortPrices.frag(distance):gun.damage(distance);
            if(amount<=0 || m!=direct&&!hasLineOfSight(l,owner,origin,box))continue;
            m.invulnerableTime=0;
            if(m.hurt(damage,amount))hits++;
        }
        if(hits>0)owner.playNotifySound(SoundEvents.ARROW_HIT_PLAYER,SoundSource.PLAYERS,.45f,1.15f);
    }
}
