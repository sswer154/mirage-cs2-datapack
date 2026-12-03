package com.sandrone.cs2ai;

import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.entity.ShootResult;
import com.tacz.guns.api.item.IGun;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.Vindicator;
import net.minecraft.world.entity.ai.goal.OpenDoorGoal;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

final class TrainingBot extends Vindicator {
    final BotBrain brain;
    private final int magazineSize;
    private final ServerLevel serverLevel;
    private int reloadReady;
    private ShootResult lastShot;

    TrainingBot(ServerLevel level, BotProfile profile, ItemStack weapon, int magazineSize, Vec3 pos, float yaw) {
        super(EntityType.VINDICATOR, level);
        ((GroundPathNavigation) getNavigation()).setCanOpenDoors(true);
        this.magazineSize = magazineSize;
        this.serverLevel = level;
        moveTo(pos.x, pos.y, pos.z, yaw, 0);
        setYHeadRot(yaw);
        brain = new BotBrain(this, profile);
        setCustomName(Component.literal("训练 Bot · " + profile.name()));
        setCustomNameVisible(true);
        setAggressive(true);
        addTag("cs2_training_bot");
        setCanPickUpLoot(false);
        setItemSlot(EquipmentSlot.MAINHAND, weapon);
        setDropChance(EquipmentSlot.MAINHAND, 0);
    }

    void draw() {
        IGunOperator operator = IGunOperator.fromLivingEntity(this);
        operator.initialData();
        operator.draw(this::getMainHandItem);
    }

    void updateMagazine(int now) {
        if (reloadReady == 0 || now < reloadReady) return;
        ItemStack gun = getMainHandItem();
        IGun weapon = IGun.getIGunOrNull(gun);
        if (weapon != null) {
            weapon.setCurrentAmmoCount(gun, magazineSize);
            weapon.setBulletInBarrel(gun, true);
        }
        reloadReady = 0;
    }

    boolean shootAt(float pitch, float yaw, int now) {
        if (reloadReady != 0) return false;
        IGunOperator operator = IGunOperator.fromLivingEntity(this);
        lastShot = operator.shoot(() -> pitch, () -> yaw);
        if (lastShot == ShootResult.NO_AMMO) reloadReady = now + 44;
        if (lastShot == ShootResult.NEED_BOLT) operator.bolt();
        if (lastShot == ShootResult.SUCCESS) Cs2Ai.audit(serverLevel, getId(), "shot");
        return lastShot == ShootResult.SUCCESS;
    }

    String weaponStatus() {
        return reloadReady != 0 ? "补弹中" : lastShot == null ? "未开火" : lastShot.name();
    }

    @Override public boolean isAlliedTo(net.minecraft.world.entity.Entity other) {
        if (other instanceof TrainingBot && getTeam() == null && other.getTeam() == null) return other == this;
        return super.isAlliedTo(other);
    }

    @Override protected void registerGoals() { goalSelector.addGoal(0, new OpenDoorGoal(this, false)); }
    @Override public boolean shouldBeSaved() { return false; }
    @Override public boolean removeWhenFarAway(double distance) { return false; }
    @Override protected boolean shouldDespawnInPeaceful() { return false; }
    @Override protected void dropAllDeathLoot(ServerLevel level, DamageSource source) {}
}
