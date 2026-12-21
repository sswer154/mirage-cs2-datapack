package com.sandrone.scorchwing;

import java.util.*;
import net.minecraft.network.chat.Component;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Mob;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import static com.sandrone.scorchwing.Signals.*;

/** Server-owned warnings, trajectories, occlusion and simultaneous impact snapshots. */
final class Attacks {
    private static final ResourceKey<DamageType> ATTACK = ResourceKey.create(Registries.DAMAGE_TYPE,
        ResourceLocation.fromNamespaceAndPath(ScorchwingMod.MOD_ID,"attack"));
    private final ScorchwingEntity boss;
    private final Encounter fight;
    private Vec3 facing=new Vec3(0,0,1), flameOrigin=Vec3.ZERO;
    private UUID focus;
    private final Map<UUID,Vec3> tracks=new LinkedHashMap<>();
    private final Set<UUID> rammed=new HashSet<>();
    private final List<Patch> patches=new ArrayList<>();
    private record Patch(Vec3 origin,Vec3 direction,long expiry) {}
    private record Impact(ServerPlayer target, float amount){}
    private long lastDirect=-1;
    private final Set<UUID> direct=new HashSet<>();
    int impacts, locks, volleys, flashes, strikes, crashes;
    String collision="none";

    Attacks(ScorchwingEntity boss,Encounter fight){this.boss=boss;this.fight=fight;}
    void cancel(){
        focus=null;tracks.clear();rammed.clear();patches.clear();direct.clear();
    }
    void reset(){
        cancel(); impacts=locks=volleys=flashes=strikes=crashes=0;collision="none";
    }
    void endCast(){focus=null;tracks.clear();rammed.clear();}
    private Vec3 onDeck(Vec3 p){return new Vec3(p.x,fight.arena.Y+.12,p.z);}
    private ServerPlayer resolve(ServerLevel l, UUID id){
        if(id==null)return null;
        for(ServerPlayer p:l.players())if(p.getUUID().equals(id)&&Arena.participant(p))return p;
        return null;
    }
    Vec3 diveAim(ServerLevel l){
        ServerPlayer p=resolve(l,focus);
        return p==null ? fight.arena.CENTER.add(0,0,1) : p.position();
    }
    private Vec3 aim(ServerLevel l){
        ServerPlayer p=resolve(l,focus);
        // In an empty lab a deliberate command can still exercise the pillar and dodge windows.
        return p==null ? fight.arena.PILLARS.get(0).feet() : p.position();
    }
    private boolean visible(ServerLevel l,Vec3 from,Vec3 to) {
        return l.clip(new ClipContext(from,to,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,boss)).getType()==HitResult.Type.MISS;
    }
    private boolean hittable(ServerPlayer p){return !fight.safe && !p.isCreative() && Arena.participant(p);}
    /** WavePlan already sets attack power. Keep the attacker and armour rules but
     * do not multiply damage by the world's separate vanilla difficulty setting. */
    static DamageSource strike(Mob attacker){
        if(!(attacker instanceof ScorchwingEntity) && !attacker.getTags().contains("rainport_unit"))
            return attacker.damageSources().mobAttack(attacker);
        var damage=attacker.registryAccess().registryOrThrow(Registries.DAMAGE_TYPE).getHolderOrThrow(ATTACK);
        return new DamageSource(damage,attacker);
    }
    private boolean harm(ServerPlayer p,float amount){
        if(!hittable(p)||amount<=0)return false;
        return p.hurt(strike(boss),amount);
    }
    private List<ServerPlayer> targets(ServerLevel l,boolean salvo) {
        var eligible=new ArrayList<>(Arena.players(l));
        if(eligible.stream().anyMatch(p->!p.isCreative()))eligible.removeIf(ServerPlayer::isCreative);
        var c=Rainport.current(l);
        // Only for new markers. A locked circle is an independent world position.
        if(salvo && c!=null)eligible.removeIf(c::protectedNow);
        for(int i=eligible.size()-1;i>0;i--)Collections.swap(eligible,i,l.random.nextInt(i+1));
        if(!salvo && c!=null && fight.phase==3 && eligible.size()>1){
            // Single-target P3 focus. Rescuers retain a nonzero chance, 1:3 per candidate.
            int total=0;
            for(var p:eligible)total+=c.seat(p).helping==null?3:1;
            int roll=l.random.nextInt(total);
            for(int i=0;i<eligible.size();i++){
                roll-=c.seat(eligible.get(i)).helping==null?3:1;
                if(roll<0){Collections.swap(eligible,0,i);break;}
            }
        }
        return eligible;
    }
    void prepare(ServerLevel l,Signals fx,String action){
        endCast();
        var available=targets(l,action.equals("salvo"));
        if(!available.isEmpty())focus=available.getFirst().getUUID();
        facing=Arena.planar(aim(l).subtract(boss.position()));
        var hints=PortHints.forLevel(l);
        switch(action){
            case "charge" -> {
                collision="none";
                fx.sound(boss.position(),SoundEvents.ENDER_DRAGON_GROWL,.83f);
                if(hints.attackText())fx.announce("冲撞蓄力 · 将直线引向黑黄粗柱");
            }
            case "dive" -> {
                facing=Arena.planar(diveAim(l).subtract(fight.arena.CENTER));
                fx.sound(boss.position(),SoundEvents.BLAZE_SHOOT,.7f);
                if(hints.attackText())fx.announce("俯冲喷吐 · 横移离开扇区或躲到柱后，低空时瞄准头部");
            }
            case "breath" -> {
                fx.sound(boss.position(),SoundEvents.BLAZE_SHOOT,.55f);
                if(hints.attackText())fx.announce("龙息 · 退至粗柱背面");
            }
            case "blackflash" -> {
                fx.sound(boss.position(),SoundEvents.RESPAWN_ANCHOR_CHARGE,1.6f);
                if(hints.attackText())fx.announce("黑闪 · 背向灼翼或寻找遮挡");
            }
            case "salvo" -> {
                int count=fight.phase>=3?available.size():Math.min(2,available.size());
                for(int i=0;i<count;i++){
                    ServerPlayer p=available.get(i);tracks.put(p.getUUID(),onDeck(p.position()));
                    if(hints.attackText())
                        p.displayClientMessage(Component.literal("§6猎火齐射  §f虚线跟随，锁定后离圈！"),true);
                }
                if(available.isEmpty() && Rainport.current(l)==null)
                    tracks.put(new UUID(0,0),onDeck(fight.arena.CENTER.add(0,0,17)));
                if(!tracks.isEmpty())fx.sound(boss.position(),SoundEvents.FIREWORK_ROCKET_LAUNCH,.8f);
            }
        }
    }

    private List<Mob> reinforcements(ServerLevel l){
        if(Rainport.current(l)==null)return List.of();
        return l.getEntitiesOfClass(Mob.class,fight.arena.SEARCH,
                m->m.isAlive() && m.getTags().contains("rainport_reserve"));
    }
    private void friendly(Mob m,float amount,boolean blast){
        if(m instanceof PortMob unit)unit.hazardHit(amount,blast);
        if(m instanceof WaveSoldier soldier)soldier.hazardHit(amount,blast);
    }
    private static boolean inCone(Vec3 from,Vec3 axis,Vec3 feet) {
        Vec3 v=feet.subtract(from);
        return v.horizontalDistanceSqr()<=24*24 && (v.horizontalDistanceSqr()<.01 ||
            Arena.planar(v).dot(axis)>=Math.cos(Math.toRadians(27.5)));
    }
    private Vec3 edge(ServerLevel l,Vec3 from,Vec3 axis){
        Vec3 end=onDeck(from.add(axis.scale(24)));
        HitResult hit=l.clip(new ClipContext(from,end,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,boss));
        return hit.getLocation();
    }
    void breath(ServerLevel l,Signals fx,int age,Vec3 origin){
        if(age<=28){
            facing=Arena.planar(aim(l).subtract(origin));
            boss.place(origin.lerp(new Vec3(origin.x,fight.arena.Y+2.3,origin.z),age/28d),facing);
        }
        spray(l,fx,age,false);
    }
    // A dive follows the already marked flight axis. Never steer into a sidestepping player.
    void dive(ServerLevel l,Signals fx,int age){
        spray(l,fx,age,true);
    }
    private void spray(ServerLevel l,Signals fx,int age,boolean diving){
        int endTick=diving?58:78;
        Vec3 mouth=boss.part("head");
        boolean active=age>=28 && age<endTick;
        if(age<=28 && age%4==0 && PortHints.forLevel(l).otherAttackRings()){
            for(int sign:new int[]{-1,1}){
                Vec3 dir=facing.yRot((float)Math.toRadians(27.5*sign));
                fx.line(onDeck(mouth),onDeck(edge(l,mouth,dir)),FIRE,.9);
            }
        }
        if(age==28)fx.sound(mouth,SoundEvents.ENDER_DRAGON_SHOOT,.65f);
        if(!active)return;
        // Anchor the burn at the low pass, not the high-altitude exit pose.
        if(age==28 || !diving)flameOrigin=mouth;
        if((age-28)%3==0){
            for(int i=0;i<5;i++){
                double theta=-27.5+((age-28)*.7+i*13.75)%55;
                Vec3 d=facing.yRot((float)Math.toRadians(theta));
                Vec3 end=edge(l,mouth,d);
                fx.line(mouth,end,i==2?RED:FIRE,1.08);
                l.sendParticles(ParticleTypes.FLAME,end.x,end.y,end.z,5,.4,.21,.4,.025);
            }
        }
        if((age-28)%10==0){
            lastDirect=l.getGameTime();direct.clear();
            for(var m:reinforcements(l))if(inCone(mouth,facing,m.position())&&visible(l,mouth,m.getEyePosition())){
                friendly(m,6,false);m.igniteForSeconds(2);
            }
            for(ServerPlayer p:Arena.players(l)){
                if(inCone(mouth,facing,p.position()) && visible(l,mouth,p.getEyePosition())){
                    harm(p,2f);direct.add(p.getUUID());
                }
            }
        }
        if(age==endTick-1)patches.add(new Patch(flameOrigin,facing,l.getGameTime()+60));
    }
    void residue(ServerLevel l,Signals fx){
        long now=l.getGameTime();patches.removeIf(p->p.expiry<now);
        if(patches.isEmpty())return;
        Set<UUID> touched=new HashSet<>();
        for(Patch f:patches){
            if((f.expiry-now)%5==0){
                for(int i=0;i<28;i++){
                    Vec3 at=onDeck(f.origin.add(f.direction.yRot((l.random.nextFloat()-.5F)*.95F)
                        .scale(2+l.random.nextDouble()*22)));
                    if(fight.arena.inside(at)&&visible(l,f.origin,at))
                        l.sendParticles(ParticleTypes.FLAME,at.x,at.y,at.z,2,.21,.12,.21,.012);
                }
            }
            if((f.expiry-now)%20!=0 || f.expiry-now==60)continue;
            for(ServerPlayer p:Arena.players(l)){
                if(now==lastDirect&&direct.contains(p.getUUID()))continue;
                if(p.getY()<=fight.arena.Y+1.3 && inCone(f.origin,f.direction,p.position())
                    &&visible(l,f.origin,onDeck(p.position()))&&touched.add(p.getUUID()))harm(p,1f);
            }
        }
    }
    void flash(ServerLevel l,Signals fx,int age){
        Vec3 at=boss.part("core");
        if(age<20&&age%4==0&&PortHints.forLevel(l).otherAttackRings())fx.ring(onDeck(at),22,VIOLET,54,age*.03,true);
        if(age!=20)return;
        flashes++;
        fx.sound(at,SoundEvents.WARDEN_SONIC_BOOM,1.55f);
        l.sendParticles(ParticleTypes.FLASH,at.x,at.y,at.z,1,0,0,0,0);
        for(ServerPlayer p:Arena.players(l)){
            Vec3 to=at.subtract(p.getEyePosition());
            if(hittable(p)&&to.lengthSqr()<=22*22 && p.getLookAngle().dot(to.normalize())>0 &&
               visible(l,at,p.getEyePosition()))
                p.addEffect(new MobEffectInstance(MobEffects.BLINDNESS,BossRules.FLASH,0,false,false,true));
        }
        for(var m:reinforcements(l)){
            if(m.distanceToSqr(at)>22*22 || !visible(l,at,m.getEyePosition()))continue;
            if(m instanceof PortMob unit)unit.combat.stun(BossRules.FLASH);
            if(m instanceof WaveSoldier soldier)soldier.flash(BossRules.FLASH);
        }
        fight.protectedUntil=l.getGameTime()+BossRules.FLASH+BossRules.PROTECTION;
    }
    void salvo(ServerLevel l,Signals fx,int age){
        if(age>BossRules.IMPACT)return;
        if(age<=BossRules.LOCK){
            var c=Rainport.current(l);
            tracks.replaceAll((id,old)->{
                ServerPlayer p=resolve(l,id);
                return p==null || c!=null && c.protectedNow(p) ? old : onDeck(p.position());
            });
            if(age==BossRules.LOCK && !tracks.isEmpty()){
                locks++;
                for(Vec3 p:tracks.values())fx.sound(p,SoundEvents.ANVIL_LAND,1.8f);
                if(PortHints.forLevel(l).attackText())fx.announce("落点已固定 · 立刻离开实线圈");
            }
        }
        if(age%3==0&&age<BossRules.IMPACT){
            boolean moving=age<BossRules.LOCK;
            boolean showRings=PortHints.forLevel(l).missileRings();
            for(Vec3 p:tracks.values()){
                if(showRings){
                    fx.ring(p,BossRules.RADIUS,moving?FIRE:RED,42,moving?age*.09:0,moving);
                    fx.line(p,p.add(0,1,0),moving?FIRE:WHITE,.35);
                }
                if(!moving){
                    double u=(age-BossRules.LOCK)/30d;
                    Vec3 tracer=boss.part("engine_l").lerp(p,u).add(0,11*4*u*(1-u),0);
                    l.sendParticles(ParticleTypes.FLAME,tracer.x,tracer.y,tracer.z,8,.13,.13,.13,.05);
                    l.sendParticles(ParticleTypes.SMOKE,tracer.x,tracer.y,tracer.z,4,.18,.18,.18,.025);
                }
            }
        }
        if(age==BossRules.IMPACT){
            // Snapshot the whole wave first. Overlap is intentional; never sum it.
            List<Impact> batch=new ArrayList<>();
            for(ServerPlayer p:Arena.players(l)){
                float strongest=0;
                for(Vec3 mark:tracks.values()){
                    strongest=Math.max(strongest,BossRules.missile(mark.subtract(p.position()).horizontalDistance()));
                }
                if(strongest>0)batch.add(new Impact(p,strongest));
            }
            for(var m:reinforcements(l)){
                float strongest=0;
                for(Vec3 mark:tracks.values())strongest=Math.max(strongest,
                    BossRules.missile(mark.subtract(m.position()).horizontalDistance()));
                if(strongest>0)friendly(m,strongest,true);
            }
            for(Vec3 p:tracks.values()){fx.burst(p);impacts++;}
            for(Impact h:batch)harm(h.target,h.amount);
            volleys++;
        }
    }
    void charge(ServerLevel l,Signals fx,int age,Vec3 origin){
        if(age<=BossRules.WINDUP){
            facing=Arena.planar(aim(l).subtract(origin));
            boss.place(origin.lerp(new Vec3(origin.x,fight.arena.Y+1.6,origin.z),age/(double)BossRules.WINDUP),facing);
            if(age%3==0 && PortHints.forLevel(l).chargeGuides()){
                Vec3 start=onDeck(boss.position());
                Vec3 end=fight.arena.limit(start.add(facing.scale(80)),Arena.RADIUS);
                fx.line(start,end,RED,.6);
                ServerPlayer p=resolve(l,focus);
                if(p!=null)fx.ring(onDeck(p.position()),1.25,RED,16,0,false);
                for(Arena.Pillar pillar:fight.arena.PILLARS)fx.ring(pillar.feet().add(0,.2,0),pillar.radius()+.16,CYAN,16,0,false);
            }
        }
        if(age==BossRules.WINDUP){
            // A missing target falls back to a lab pillar and cannot earn a lure.
            if(resolve(l,focus)==null)focus=null;
            fx.sound(boss.position(),SoundEvents.ENDER_DRAGON_FLAP,1.75F);
            fight.enter("rush","rush",32,false);
        }
    }
    void rush(ServerLevel l,Signals fx){
        // Ten quarter-block substeps prevent crossing the thinnest pillar in one tick.
        var players=Arena.players(l);
        var reserves=reinforcements(l);
        for(int i=0;i<10;i++){
            Vec3 next=boss.position().add(facing.scale(.25));
            Vec3 tip=next.add(facing.scale(5.25));
            boolean pillarHit=false;
            for(Arena.Pillar p:fight.arena.PILLARS)if(p.intersects(tip,.95)){pillarHit=true;break;}
            if(pillarHit||fight.arena.distance(tip)>=Arena.RADIUS-1){
                collision=pillarHit?"pillar":"rim";
                crashes++;
                if(pillarHit){
                    var c=Rainport.current(l);
                    var target=resolve(l,focus);
                    if(c!=null && c.onRoof() && target!=null)c.stats.lure(target);
                }
                fx.burst(tip);
                fight.enter(pillarHit?"impact":"wall","impact",pillarHit?13:25,false);
                return;
            }
            boss.place(next,facing);
            for(var m:reserves){
                if(m.position().subtract(tip).horizontalDistance()>2.4||!rammed.add(m.getUUID()))continue;
                friendly(m,m.getMaxHealth()*.7f,false);
                m.push(facing.x*1.2,.55,facing.z*1.2);
            }
            for(ServerPlayer p:players){
                if(rammed.contains(p.getUUID())||p.getY()>fight.arena.Y+5.6)continue;
                if(p.position().subtract(tip).horizontalDistance()>2.4)continue;
                rammed.add(p.getUUID());strikes++;
                if(harm(p,Math.min(14f,p.getMaxHealth()*.8f))){
                    p.push(facing.x*.95,.48,facing.z*.95);p.hurtMarked=true;
                    // A successful ram ends the pass. It must never also earn a pillar stun.
                    collision="player";fight.afterAttack();return;
                }
            }
        }
    }
    String stats(){
        return "marks="+tracks.size()+" locks="+locks+" volleys="+volleys+" blasts="+impacts+
            " flashes="+flashes+" ram="+collision+" collisions="+crashes+" ramHits="+strikes;
    }
}
