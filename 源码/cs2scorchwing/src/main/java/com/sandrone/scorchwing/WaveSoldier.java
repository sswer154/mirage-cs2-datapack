package com.sandrone.scorchwing;

import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Husk;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

/**
 * Use the vanilla husk's appearance, navigation and immunity to daylight.
 * The campaign director supplies all targets. No village AI, infection, drops,
 * saved zombies, lingering projectiles or extra reinforcements.
 */
final class WaveSoldier extends Husk {
    private final WavePlan.Unit role;
    private ServerPlayer aim;
    private Vec3 mark;
    private int releaseAt, nextAttack;

    WaveSoldier(ServerLevel level, WavePlan.Unit role) {
        super(EntityType.HUSK,level);
        this.role=role;
        setCanPickUpLoot(false);
        setPersistenceRequired();
        getAttribute(Attributes.SPAWN_REINFORCEMENTS_CHANCE).setBaseValue(0);
        getAttribute(Attributes.FOLLOW_RANGE).setBaseValue(72);
        getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(switch(role){
            case RUNNER -> .3465;
            case HEAVY, LEADER -> .2625;
            case ELITE -> .315;
            default -> .3045;
        });
        if(role==WavePlan.Unit.HEAVY || role==WavePlan.Unit.LEADER)
            getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(.65);
        ItemStack hand=switch(role){
            case RUNNER -> new ItemStack(Items.STONE_SWORD);
            case SHOOTER -> new ItemStack(Items.BOW);
            case GUNNER -> new ItemStack(Items.CROSSBOW);
            case ELITE -> new ItemStack(Items.IRON_SWORD);
            case LEADER -> new ItemStack(Items.GOLDEN_AXE);
            case HEAVY -> new ItemStack(Items.IRON_AXE);
            default -> ItemStack.EMPTY;
        };
        setItemSlot(EquipmentSlot.MAINHAND,hand);
        if(role.elite())setItemSlot(EquipmentSlot.OFFHAND,new ItemStack(Items.RED_BANNER));
    }

    @Override protected void registerGoals(){}
    @Override protected boolean shouldDespawnInPeaceful(){return false;}
    @Override protected boolean convertsInWater(){return false;}
    @Override protected SoundEvent getAmbientSound(){return null;}
    @Override public boolean shouldBeSaved(){return false;}
    @Override public boolean saveAsPassenger(CompoundTag tag){return false;}
    @Override protected void dropAllDeathLoot(ServerLevel l, DamageSource src){}
    @Override public boolean shouldDropExperience(){return false;}
    @Override public boolean hurt(DamageSource src,float amount){
        if(src.getEntity() instanceof ServerPlayer p && (p.level()!=level()||!PortField.player(p)))return false;
        if(!(level() instanceof ServerLevel l))return false;
        float before=getHealth();
        boolean ok=super.hurt(src,PortActions.damage(l,src,amount));
        if(ok)WaveDirector.damaged(this,src,before);
        return ok;
    }

    void hazardHit(float amount,boolean blast){
        if(amount>0 && isAlive())hurt(blast?damageSources().generic():damageSources().inFire(),amount);
    }

    void redirect(){
        getNavigation().stop();
        mark=null;
        aim=null;
        setAggressive(false);
        nextAttack=tickCount+12;
    }

    private int stunnedUntil;
    void flash(int ticks){redirect();stunnedUntil=tickCount+ticks;}
    void order(ServerLevel l, List<ServerPlayer> team, ServerPlayer nearest){
        if(tickCount<stunnedUntil)return;
        if(aim!=null && !team.contains(aim))redirect();
        if(nearest==null || tickCount<10)return;
        ServerPlayer target=aim==null?nearest:aim;
        double d=distanceToSqr(target);
        getLookControl().setLookAt(target,30,35);
        boolean visible=d<=22*22 && hasLineOfSight(target);
        boolean shot=role.ranged() && d>3*3;
        if(visible && (shot || d<=2.05*2.05)){
            getNavigation().stop();
            setAggressive(true);
            if(aim==null && tickCount>=nextAttack){
                aim=target;
                mark=shot ? target.position().add(0,1,0):null;
                releaseAt=tickCount+(shot?18:6);
                if(!shot)swing(InteractionHand.MAIN_HAND);
            }
        }else if(aim==null){
            setAggressive(false);
            if(tickCount%12==10 || getNavigation().isDone() && tickCount%8==0)
                getNavigation().moveTo(target,1);
        }
        if(aim==null)return;
        if(mark!=null && visible && tickCount<releaseAt && (releaseAt-tickCount)%6==0)
            new Signals(l).line(getEyePosition(),mark,role.elite()?Signals.RED:Signals.FIRE,2);
        if(tickCount<releaseAt)return;
        // A telegraphed shot only hits its assigned participant. Sidestepping
        // the fixed mark or breaking sight before release is sufficient.
        if(mark!=null){
            if(visible){
                var fx=new Signals(l);
                fx.line(getEyePosition(),mark,Signals.WHITE,.65);
                fx.sound(position(),SoundEvents.ARROW_SHOOT,1.15f);
                swing(InteractionHand.MAIN_HAND);
                if(target.position().add(0,1,0).distanceToSqr(mark)<1.2*1.2)strike(target,.80f);
            }
            nextAttack=tickCount+(role.elite()?37:51);
        }else{
            if(visible && d<=2.35*2.35)strike(target,1);
            nextAttack=tickCount+(role==WavePlan.Unit.RUNNER?18:24);
        }
        aim=null;
        mark=null;
    }

    private void strike(ServerPlayer p,float scale){
        float power=(float)getAttribute(Attributes.ATTACK_DAMAGE).getBaseValue()*scale;
        p.hurt(Attacks.strike(this),power);
    }
}
