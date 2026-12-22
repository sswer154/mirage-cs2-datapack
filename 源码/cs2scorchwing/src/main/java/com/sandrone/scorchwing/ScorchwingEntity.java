package com.sandrone.scorchwing;

import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.Locale;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.BossEvent;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/** The root is a pose origin. Only the animated child boxes are pickable. */
public final class ScorchwingEntity extends PortActor {
    private static final EntityDataAccessor<String> CLIP = SynchedEntityData.defineId(ScorchwingEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<Long> START = SynchedEntityData.defineId(ScorchwingEntity.class, EntityDataSerializers.LONG);
    private static final EntityDataAccessor<Boolean> REVERSE = SynchedEntityData.defineId(ScorchwingEntity.class, EntityDataSerializers.BOOLEAN);
    static final List<String> CLIPS = List.of("hover","cruise","bank_l","bank_r","dive","roar",
        "charge","rush","impact","stun","takeoff","breath","blackflash","salvo","flinch","phase",
        "overheat","falter","rage","crash","execute","death");
    static final int[] DURATIONS = {80,72,48,48,60,51,36,24,25,80,42,94,50,68,17,60,90,48,60,45,72,53};
    private final ServerBossEvent bar = new ServerBossEvent(Component.literal("灼翼"),
        BossEvent.BossBarColor.RED, BossEvent.BossBarOverlay.NOTCHED_10);
    private final ScorchwingParts parts;
    private final Set<Projectile> weakShots=Collections.newSetFromMap(new WeakHashMap<>());
    final Encounter encounter;
    private PartObserver observer = PartObserver.DISABLED;
    boolean flyby;
    private int capacity = 3000;
    private float remaining = capacity;
    private String lastHit = "none";
    private long blastWindow;
    private float blastSpent;

    ScorchwingEntity(Level level) {
        super(level, "scorchwing", 3.0F, 4.5F);
        getAttribute(Attributes.MAX_HEALTH).setBaseValue(1000);
        getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0);
        getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        getAttribute(Attributes.FOLLOW_RANGE).setBaseValue(96);
        setHealth(getMaxHealth());
        setNoGravity(true);
        setNoAi(true);
        noPhysics = true;
        setPersistenceRequired();
        noCulling = true;
        parts = new ScorchwingParts(this);
        setId(ENTITY_COUNTER.getAndAdd(parts.all().length+1)+1);
        encounter = new Encounter(this);
    }

    @Override protected void defineSynchedData(SynchedEntityData.Builder b) {
        super.defineSynchedData(b);
        b.define(CLIP,"hover"); b.define(START,0L); b.define(REVERSE,false);
    }
    @Override public void setId(int id) {super.setId(id); if(parts!=null) parts.setIds(id);}
    @Override public boolean isMultipartEntity(){return true;}
    @Override public ScorchwingPart[] getParts(){return parts==null ? new ScorchwingPart[0] : parts.all();}
    @Override public boolean fireImmune(){return true;}
    @Override public boolean isPickable(){return false;}
    @Override public boolean canBeHitByProjectile(){return false;}
    @Override public boolean isPushable(){return false;}
    @Override public void onAddedToLevel(){super.onAddedToLevel();parts.update();}
    @Override public void onRemovedFromLevel(){bar.removeAllPlayers();super.onRemovedFromLevel();}
    @Override public boolean removeWhenFarAway(double distance){return false;}
    @Override public void stopSeenByPlayer(ServerPlayer p){super.stopSeenByPlayer(p);bar.removePlayer(p);}
    public String clip(){return entityData.get(CLIP);}
    public float clipSeconds(float partialTick){
        float t=Math.max(0,level().getGameTime()-entityData.get(START)+partialTick)*.05f;
        return entityData.get(REVERSE) ? Math.max(0,2.1f-t) : t;
    }
    void animate(String name,boolean reverse) {
        if(!CLIPS.contains(name))throw new IllegalArgumentException(name);
        entityData.set(CLIP,name);entityData.set(START,level().getGameTime());entityData.set(REVERSE,reverse);
    }
    void place(Vec3 xyz,Vec3 direction){
        setPos(xyz);
        if(direction.horizontalDistanceSqr()>1e-7){
            float yaw=(float)Math.toDegrees(Math.atan2(-direction.x,direction.z));
            setYRot(yaw);setYBodyRot(yaw);setYHeadRot(yaw);
        }
        parts.update();
    }
    Vec3 part(String name){return parts.center(name);}
    @Override public void tick(){
        super.tick();
        setDeltaMovement(Vec3.ZERO);
        if(level() instanceof ServerLevel l){
            if(flyby){parts.update();return;}
            encounter.tick(l);
            if(isRemoved()) return;
            if(tickCount%5==1) {
                var campaign=Rainport.current(l);
                for(ServerPlayer p:l.players()) {
                    boolean showBar=Arena.participant(p)
                            ||(campaign!=null&&campaign.onRoof()&&campaign.member(p))
                            ||(p.isSpectator()&&p.getCamera() instanceof ServerPlayer watched&&Arena.participant(watched));
                    if(showBar)bar.addPlayer(p);else bar.removePlayer(p);
                }
                bar.setProgress(Math.clamp(remaining/capacity,0f,1f));
                var hints=PortHints.forLevel(l);
                StringBuilder title=new StringBuilder("灼翼");
                if(hints.phaseText()||hints.attackText())title.append("  ·");
                if(hints.phaseText())title.append("  P").append(encounter.phase);
                if(hints.attackText())title.append("  ").append(encounter.label());
                title.append("  |  ").append((int)Math.ceil(remaining)).append(" / ").append(capacity);
                bar.setName(Component.literal(title.toString()));
                bar.setColor(hints.phaseText()&&encounter.phase==3 ? BossEvent.BossBarColor.PURPLE : BossEvent.BossBarColor.RED);
            }
        }
        parts.update();
    }

    int capacity(){return capacity;}
    float remaining(){return remaining;}
    void setPool(int players,float ratio){
        var c=level() instanceof ServerLevel l ? Rainport.current(l) : null;
        capacity=c==null ? BossRules.maxHp(players) : c.bossHealth();
        blastWindow=0;
        blastSpent=0;
        weakShots.clear();
        setPoolValue(capacity*ratio);
        lastHit="none";
    }
    void setPoolValue(float hp){
        remaining=Math.clamp(hp,1f,capacity);
        // Vanilla generic.max_health has a low upper limit. Keep its HUD fraction in sync.
        setHealth(getMaxHealth()*remaining/capacity);
    }
    @Override public boolean hurt(DamageSource source,float amount){
        return hitPart("body",source,amount);
    }
    public boolean hitPart(String part,DamageSource src,float amount){
        if(flyby || !(level() instanceof ServerLevel) || !isAlive() || !(amount>0) || !Float.isFinite(amount)
                || !(src.getEntity() instanceof ServerPlayer player) || !Arena.participant(player)
                || player.level()!=level() || !encounter.canReceiveDamage()) return false;
        return acceptDamage(part,PortActions.damage((ServerLevel)level(),src,amount),src.is(DamageTypeTags.IS_EXPLOSION),player,src);
    }
    boolean acceptDamage(String part,float amount,boolean blast,ServerPlayer player){
        return acceptDamage(part,amount,blast,player,null);
    }
    private void recordHit(ServerPlayer player,DamageSource source,float actual,boolean weak){
        if(source==null || !(level() instanceof ServerLevel l))return;
        var c=Rainport.current(l);
        if(c==null || !c.onRoof() || !c.active(player))return;
        // TaCZ can split one projectile across an ordinary and an armour-piercing channel.
        // Both may deal real damage, but they are one weak-point contact.
        if(weak && source.getDirectEntity() instanceof Projectile shot)weak=weakShots.add(shot);
        c.stats.damage(player,actual,true,weak,PortGuns.shotKey(source,c.seat(player)));
    }
    private boolean acceptDamage(String part,float amount,boolean blast,ServerPlayer player,DamageSource source){
        if(!encounter.canReceiveDamage()|| !Float.isFinite(amount) || amount<=0)return false;
        if(encounter.executing()){
            if(player==null||blast)return false;
            // Execution consumes the final reserved HP once. No credit for excess weapon damage.
            recordHit(player,source,1,switch(part){
                case "head","core","engine_l","engine_r" -> true;
                default -> false;
            });
            encounter.finish();return true;
        }
        boolean rage=remaining<=capacity*.15f;
        // Hoist and AA give a stationary target, not the collision damage bonus.
        String window=encounter.taskStun()?"support":encounter.label();
        float scale=BossRules.multiplier(part,window,rage,blast);
        if(blast){
            long now=level().getGameTime();
            if(now>=blastWindow){blastWindow=now+20;blastSpent=0;}
            amount=Math.min(amount,PortArsenal.blastLimit(capacity,blastSpent,source instanceof PortFrag.DirectRocket));
            if(amount<=0)return false;
            blastSpent+=amount;
        }
        float before=remaining;
        float threshold=BossRules.floor(encounter.phase,capacity);
        setPoolValue(Math.max(threshold,remaining-amount*scale));
        float applied=before-remaining;
        lastHit=String.format(Locale.ROOT,"%s x%.2f (-%.2f)",part,scale,applied);
        if(player!=null && applied>0) {
            // A whole-body stun bonus alone is not a weak point hit.
            recordHit(player,source,applied,scale>BossRules.multiplier("body",window,rage,blast));
            observer.onImpact(this,part,player,applied);
            if(encounter.debug)player.displayClientMessage(Component.literal("§b灼翼  "+lastHit),true);
        }
        if(applied>0)encounter.onDamage(part,applied);
        if(remaining<=threshold)encounter.crossThreshold();
        return applied>0;
    }

    /** Optional observer for future part stress. It does not apply damage a second time. */
    @FunctionalInterface public interface PartObserver {
        PartObserver DISABLED=(boss,id,attacker,damage)->{};
        void onImpact(ScorchwingEntity boss,String part,ServerPlayer attacker,float applied);
    }
    public void setPartObserver(PartObserver hook){observer=hook==null ? PartObserver.DISABLED : hook;}
    String report(){
        return String.format(Locale.ROOT,"P%d %.1f/%d %s t=%d clip=%s parts=%d pos=%.1f,%.1f,%.1f last=%s debug=%s",
            encounter.phase,remaining,capacity,encounter.label(),encounter.age,clip(),getParts().length,
            getX(),getY(),getZ(),lastHit,encounter.debug)+" safe="+encounter.safe+" auto="+encounter.automatic+" "+encounter.attacks.stats();
    }
}
