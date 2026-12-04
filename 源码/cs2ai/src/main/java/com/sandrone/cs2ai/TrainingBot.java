package com.sandrone.cs2ai;

import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.entity.ShootResult;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.network.NetworkHandler;
import com.tacz.guns.network.message.event.ServerMessageGunReload;
import com.tacz.guns.resource.pojo.data.gun.Bolt;
import net.minecraft.network.chat.Component;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.world.level.block.state.BlockState;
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
    String expeditionGroup = "";
    private final int magazineSize;
    private final Bolt bolt;
    private final int emptyReloadTicks;
    private final int tacticalReloadTicks;
    private final ServerLevel serverLevel;
    private final java.util.function.Consumer<TrainingBot> reportReload;
    private int reloadReady;
    private ShootResult lastShot;

    TrainingBot(ServerLevel level, BotProfile profile, ItemStack weapon, int magazineSize, Bolt bolt,
                int emptyReloadTicks, int tacticalReloadTicks,
                Vec3 pos, float yaw, double weaponSight,
                java.util.function.BiConsumer<TrainingBot, Vec3> reportContact,
                java.util.function.Consumer<TrainingBot> reportReload, BotWork work, BotDebug debug) {
        super(EntityType.VINDICATOR, level);
        ((GroundPathNavigation) getNavigation()).setCanOpenDoors(true);
        this.magazineSize = magazineSize;
        this.bolt = bolt;
        this.emptyReloadTicks = emptyReloadTicks;
        this.tacticalReloadTicks = tacticalReloadTicks;
        this.reportReload = reportReload;
        this.serverLevel = level;
        moveTo(pos.x, pos.y, pos.z, yaw, 0);
        setYHeadRot(yaw);
        brain = new BotBrain(this, profile, weaponSight, reportContact, work, debug);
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
            boolean chambered = bolt != Bolt.OPEN_BOLT;
            weapon.setCurrentAmmoCount(gun, Math.max(0, magazineSize - (chambered ? 1 : 0)));
            weapon.setBulletInBarrel(gun, chambered);
        }
        reloadReady = 0;
    }

    boolean shootAt(float pitch, float yaw, int now) {
        if (reloadReady != 0) return false;
        ItemStack stack = getMainHandItem();
        IGun gun = IGun.getIGunOrNull(stack);
        if (gun == null) return false;
        if (roundsLeft(gun, stack) == 0) {
            beginReload(now, gun, stack, true);
            return false;
        }
        IGunOperator operator = IGunOperator.fromLivingEntity(this);
        lastShot = operator.shoot(() -> pitch, () -> yaw);
        if (lastShot == ShootResult.NEED_BOLT) operator.bolt();
        if (lastShot != ShootResult.SUCCESS) return false;
        return true;
    }

    boolean lowAmmo() {
        var stack = getMainHandItem();
        var gun = IGun.getIGunOrNull(stack);
        return gun != null && magazineSize > 1 && roundsLeft(gun, stack) <= Math.max(1, magazineSize / 4);
    }

    boolean reloadIfNeeded(int now, boolean safe) {
        if (reloadReady != 0) return true;
        var stack = getMainHandItem();
        var gun = IGun.getIGunOrNull(stack);
        if (gun == null) return false;
        int rounds = roundsLeft(gun, stack);
        if (rounds > 0 && (!safe || !lowAmmo())) return false;
        beginReload(now, gun, stack, rounds == 0);
        return true;
    }

    private int roundsLeft(IGun gun, ItemStack stack) {
        return Math.max(0, gun.getCurrentAmmoCount(stack)) + (bolt != Bolt.OPEN_BOLT && gun.hasBulletInBarrel(stack) ? 1 : 0);
    }

    private void beginReload(int now, IGun gun, ItemStack stack, boolean empty) {
        reloadReady = now + (empty ? emptyReloadTicks : tacticalReloadTicks);
        swing(net.minecraft.world.InteractionHand.MAIN_HAND, true);
        NetworkHandler.sendToTrackingEntity(new ServerMessageGunReload(getId(), stack), this);
        var sound = empty ? com.tacz.guns.sound.SoundManager.RELOAD_EMPTY_SOUND
                : com.tacz.guns.sound.SoundManager.RELOAD_TACTICAL_SOUND;
        com.tacz.guns.sound.SoundManager.sendSoundToNearby(this, 16, gun.getGunId(stack), gun.getGunDisplayId(stack), sound, .8f, 1f);
        reportReload.accept(this);
    }

    String weaponStatus() {
        return reloadReady != 0 ? "补弹中" : lastShot == null ? "未开火" : lastShot.name();
    }

    @Override public boolean isAlliedTo(net.minecraft.world.entity.Entity other) {
        if (other instanceof TrainingBot && getTeam() == null && other.getTeam() == null) return other == this;
        return super.isAlliedTo(other);
    }

    @Override
    protected void playStepSound(BlockPos pos, BlockState state) {
        if (isSilent()) return;
        var sound = state.getSoundType(serverLevel, pos, this);
        // The vanilla packet carries the source entity so the client can replace just this bot's step.
        serverLevel.playSeededSound(null, this, Holder.direct(sound.getStepSound()),
                getSoundSource(), sound.getVolume() * .15f, sound.getPitch(), getRandom().nextLong());
    }

    void configureEditorPreview() {
        ((GroundPathNavigation) getNavigation()).setCanOpenDoors(false);
        goalSelector.removeAllGoals(goal -> true);
        setNoAi(true);
        setInvulnerable(true);
    }

    @Override protected void registerGoals() { goalSelector.addGoal(0, new OpenDoorGoal(this, false)); }
    @Override public boolean shouldBeSaved() { return false; }
    @Override public boolean removeWhenFarAway(double distance) { return false; }
    @Override protected boolean shouldDespawnInPeaceful() { return false; }
    @Override protected void dropAllDeathLoot(ServerLevel level, DamageSource source) {}
}
