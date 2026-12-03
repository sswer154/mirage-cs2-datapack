package com.sandrone.cs2ai;

import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.entity.ShootResult;
import com.tacz.guns.api.item.IGun;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

final class TrainingBot extends Zombie {
    final BotBrain brain;
    private final int magazineSize;
    private int reloadReady;
    private ShootResult lastShot;

    TrainingBot(ServerLevel level, BotProfile profile, ItemStack weapon, int magazineSize, Vec3 pos, float yaw) {
        super(EntityType.ZOMBIE, level);
        this.magazineSize = magazineSize;
        moveTo(pos.x, pos.y, pos.z, yaw, 0);
        setYHeadRot(yaw);
        brain = new BotBrain(this, profile);
        setCustomName(Component.literal("训练 Bot · " + profile.name()));
        setCustomNameVisible(true);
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

    void shootAt(float pitch, float yaw, int now) {
        if (reloadReady != 0) return;
        IGunOperator operator = IGunOperator.fromLivingEntity(this);
        lastShot = operator.shoot(() -> pitch, () -> yaw);
        if (lastShot == ShootResult.NO_AMMO) reloadReady = now + 44;
        if (lastShot == ShootResult.NEED_BOLT) operator.bolt();
    }

    String weaponStatus() {
        return reloadReady != 0 ? "补弹中" : lastShot == null ? "未开火" : lastShot.name();
    }

    @Override protected void registerGoals() {}
    @Override public boolean shouldBeSaved() { return false; }
    @Override public boolean removeWhenFarAway(double distance) { return false; }
    @Override protected boolean isSunSensitive() { return false; }
    @Override protected boolean convertsInWater() { return false; }
    @Override protected void dropAllDeathLoot(ServerLevel level, DamageSource source) {}
}
