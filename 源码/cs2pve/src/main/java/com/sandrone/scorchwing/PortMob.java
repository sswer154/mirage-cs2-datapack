package com.sandrone.scorchwing;

import java.util.List;
import java.util.Locale;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/** One type per silhouette. Only the server can decide hits, locks and life-cycle transitions. */
public final class PortMob extends PortActor {
    static final List<String> CLIPS=List.of("idle","walk","attack","hit","stun","windup","skill","death");
    private static final EntityDataAccessor<String> CLIP=SynchedEntityData.defineId(PortMob.class,EntityDataSerializers.STRING);
    private static final EntityDataAccessor<Long> START=SynchedEntityData.defineId(PortMob.class,EntityDataSerializers.LONG);
    private static final EntityDataAccessor<Boolean> BROKEN=SynchedEntityData.defineId(PortMob.class,EntityDataSerializers.BOOLEAN);
    final PortKind kind;
    final PortCombat combat;
    private boolean showcase, disarmed, chained;
    private int fuse;
    private long fuseStart;
    private float shield;

    PortMob(Level level, PortKind kind) {
        super(level, kind.id, kind==PortKind.HUNTER ? 1.12f : kind.heavy() ? 1.02f : .94f,
                kind==PortKind.HUNTER ? 1.15f : 2.0f);
        this.kind=kind;
        getAttribute(Attributes.MAX_HEALTH).setBaseValue(kind.hp(1));
        getAttribute(Attributes.ARMOR).setBaseValue(kind.armor(1));
        getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(kind.movement());
        getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(PortKind.melee(1));
        getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(kind.heavy() ? .8 : .25);
        getAttribute(Attributes.FOLLOW_RANGE).setBaseValue(80);
        setHealth(getMaxHealth());
        combat=new PortCombat(this);
        setPersistenceRequired();
    }

    void setup(int act, String clip) {
        getAttribute(Attributes.MAX_HEALTH).setBaseValue(kind.hp(act));
        getAttribute(Attributes.ARMOR).setBaseValue(kind.armor(act));
        getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(PortKind.melee(act));
        setHealth(getMaxHealth());
        shield=kind==PortKind.BULWARK ? PortKind.base(act)*1.5f : 0;
        showcase=clip!=null;
        if(showcase)setNoAi(true);
        play(showcase ? clip : "idle");
    }
    @Override protected void defineSynchedData(SynchedEntityData.Builder b) {
        super.defineSynchedData(b);
        b.define(CLIP,"idle"); b.define(START,0L); b.define(BROKEN,false);
    }
    public String kindId(){return kind.id;}
    public boolean brokenShield(){return entityData.get(BROKEN);}
    public String clipName(){return entityData.get(CLIP);}
    public float clipSeconds(float partialTick){
        return Math.max(0,level().getGameTime()-entityData.get(START)+partialTick)*.05f;
    }
    boolean preview(){return showcase;}
    boolean disarmed(){return disarmed;}
    void campaignScale(double factor){
        shield*=(float)factor;
        addTag("rainport_unit");
    }
    void play(String name){
        entityData.set(CLIP,name);entityData.set(START,level().getGameTime());
    }
    void face(Vec3 point){
        Vec3 diff=point.subtract(position());
        if(diff.horizontalDistanceSqr()<1e-6)return;
        float a=(float)Math.toDegrees(Math.atan2(-diff.x,diff.z));
        setYRot(a);setYBodyRot(a);setYHeadRot(a);
    }
    Vec3 forward(){return Vec3.directionFromRotation(0,getYRot());}
    static List<ServerPlayer> targets(ServerLevel l) {
        Campaign session=Rainport.current(l);
        if(session!=null)return session.fighters();
        return l.players().stream().filter(p->Arena.participant(p)&&!p.isCreative()).toList();
    }

    @Override public void tick(){
        super.tick();
        if(!(level() instanceof ServerLevel l)||isRemoved())return;
        if(!PortField.inside(l,position())){
            combat.release();getNavigation().stop();
            if(!getTags().contains("rainport_unit")||Rainport.current(l)==null)discard();
            return;
        }
        if(!isAlive())return;
        if(showcase){
            if(tickCount%kind.ticks(clipName())==0)play(clipName());
        }else if(tickCount>=10)combat.tick(l);
    }

    private record Shot(boolean projectile, double front, double height, double arm) {}
    private Shot shot(DamageSource source){
        var direct=source.getDirectEntity();
        boolean projectile=direct instanceof Projectile || source.is(DamageTypeTags.IS_PROJECTILE)
                || (direct!=null && direct!=source.getEntity());
        Vec3 from=source.getSourcePosition();
        if(from==null && source.getEntity()!=null)from=source.getEntity().position();
        Vec3 toward=from==null ? Vec3.ZERO : from.subtract(position());
        double h=.55,side=0;
        if(projectile && direct!=null){
            Vec3 dir=direct.getDeltaMovement().normalize();
            Vec3 offset=direct.position().subtract(position());
            if(dir.horizontalDistanceSqr()>1e-6){
                // TaCZ may report the beginning of the shot's travel segment, vanilla
                // arrows the impact. Sample the ray at the center of the target.
                double along=-(offset.x*dir.x+offset.z*dir.z)/dir.horizontalDistanceSqr();
                offset=offset.add(dir.scale(along));
                toward=dir.reverse();
            }
            h=offset.y/getBbHeight();
            Vec3 f=forward();
            side=(-f.z*offset.x+f.x*offset.z)/getBbWidth();
        }
        return new Shot(projectile,Arena.planar(toward).dot(forward()),h,side);
    }
    private void shieldHit(float amount,boolean blast){
        shield=Math.max(0,shield-amount*(blast?2:1));
        if(level() instanceof ServerLevel l){
            var fx=new Signals(l);
            fx.sound(position(),shield==0?SoundEvents.SHIELD_BREAK:SoundEvents.SHIELD_BLOCK,1);
            fx.line(position().add(0,1,0),position().add(0,1.6,0),Signals.CYAN,.12);
        }
        if(shield==0){
            entityData.set(BROKEN,true);
            combat.stun(30);
        }
    }
    @Override public boolean hurt(DamageSource src,float amount){
        if(!(level() instanceof ServerLevel)||showcase||!(amount>0)||!Float.isFinite(amount)||!isAlive())return false;
        if(src.getEntity() instanceof ServerPlayer p && (!PortField.player(p)||p.level()!=level()))return false;
        amount=PortActions.damage((ServerLevel)level(),src,amount);
        Shot hit=shot(src);
        boolean blast=src.is(DamageTypeTags.IS_EXPLOSION);
        if(shield>0 && hit.front>.48 && (blast || hit.height>=.27 && hit.height<.925)){
            shieldHit(amount,blast);return true;
        }
        boolean back=hit.projectile && !blast && hit.front<-.42 && hit.height>=.36 && hit.height<=.77;
        if(back && kind==PortKind.BREAKER)amount*=1.5f;
        if(back && kind==PortKind.VOLATILE) {
            chained=true;amount=Math.max(amount,4*getMaxHealth());
        }
        disarmed=kind==PortKind.VOLATILE && hit.projectile && hit.height>=.78 && !blast;
        float before=getHealth();
        boolean ok=super.hurt(src,amount);
        if(ok)WaveDirector.damaged(this,src,before);
        if(ok && isAlive() && before>getHealth()){
            boolean arm=hit.projectile && hit.height>=.37 && hit.height<.75 && hit.arm>.18;
            combat.wounded(before-getHealth(),src.getEntity(),arm);
        }
        if(isAlive()){disarmed=false;chained=false;}
        return ok;
    }
    void hazardHit(float amount,boolean blast){
        if(showcase||isRemoved()||amount<=0)return;
        if(!isAlive()){
            if(blast && kind==PortKind.VOLATILE && fuse>16){
                fuseStart=level().getGameTime();fuse=16;play("skill");
            }
            return;
        }
        if(blast && shield>0){shieldHit(amount,true);return;}
        if(blast && kind==PortKind.VOLATILE){
            chained=true;
            amount=Math.max(amount,4*getMaxHealth());
        }
        hurt(damageSources().generic(),amount);
    }
    @Override public void die(DamageSource src){
        if(dead)return;
        super.die(src);
        if(!dead||!(level() instanceof ServerLevel l))return;
        combat.release();getNavigation().stop();setDeltaMovement(Vec3.ZERO);
        fuse=switch(kind){
            case VOLATILE -> disarmed ? 0 : chained ? 16 : 50;
            case CINDER -> 30;
            default -> 0;
        };
        fuseStart=l.getGameTime();
        play(fuse==0?"death":chained?"skill":"windup");
        if(disarmed)new Signals(l).sound(position(),SoundEvents.FIRE_EXTINGUISH,1.4f);
    }
    @Override protected void tickDeath(){
        if(!(level() instanceof ServerLevel l))return;
        if(fuse<=0){if(++deathTime>=16)discard();return;}
        if(fuseStart==l.getGameTime())return;
        Signals fx=new Signals(l);
        boolean explosive=kind==PortKind.VOLATILE;
        if(fuse%4==0)fx.ring(position().add(0,.12,0),explosive?5:3,explosive?Signals.RED:Signals.FIRE,26,0,false);
        if(explosive && fuse%(fuse<=16 ? 4 : 9)==0){
            fx.sound(position(),SoundEvents.TRIPWIRE_CLICK_ON,1.45f);
            Signals.particles(l,ParticleTypes.ELECTRIC_SPARK,getX(),getY()+1,getZ(),12,.28,.22,.28,.06);
        }
        if(!explosive&&fuse%3==0)Signals.particles(l,ParticleTypes.DRIPPING_LAVA,getX(),getY()+.9,getZ(),8,.4,.1,.4,.02);
        if(--fuse==0){
            Vec3 at=position();
            discard();
            if(explosive)PortHazards.blast(l,at);else PortHazards.ignite(l,at);
        }
    }
    boolean fuseDanger(Vec3 p){
        return fuse>0 && position().distanceToSqr(p)<(kind==PortKind.VOLATILE?30:12);
    }
    String status(){
        return String.format(Locale.ROOT,"%s %.1f/%.1f %s%s shield=%.1f fuse=%d %s",kind.id,getHealth(),getMaxHealth(),
                clipName(),showcase?" [预览]":"",shield,fuse,combat.report());
    }
}
