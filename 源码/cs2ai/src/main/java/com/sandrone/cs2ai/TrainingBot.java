package com.sandrone.cs2ai;

import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.entity.ShootResult;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.network.NetworkHandler;
import com.tacz.guns.network.message.event.ServerMessageGunReload;
import com.tacz.guns.resource.pojo.data.gun.Bolt;
import net.minecraft.network.chat.Component;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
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
    byte[] skinPng = new byte[0];
    boolean slimSkin;
    private int magazineSize;
    private Bolt bolt;
    private int emptyReloadTicks;
    private int tacticalReloadTicks;
    private final ServerLevel serverLevel;
    private final java.util.function.Consumer<TrainingBot> reportReload;
    private int reloadReady;
    private ShootResult lastShot;
    private ItemStack spareGun = ItemStack.EMPTY;
    private java.util.List<ItemStack> utilities = java.util.List.of();
    private boolean configuredUtilities;
    private MedicalUse treatment;
    private BackpackUse backpackAction;
    private int medicalReady;

    private record MedicalUse(ItemStack stack, com.sandrone.cs2grenade.SurgeryKit.Profile profile,
                              int startAt, int finishAt) {}

    private record BackpackUse(int slot, int finishAt) {}

    void secondary(ItemStack stack) {
        spareGun = stack;
    }

    void utilities(java.util.List<ItemStack> items) {
        utilities = new java.util.ArrayList<>(items);
        configuredUtilities = true;
    }

    boolean configuredUtilities() { return configuredUtilities; }

    ItemStack grenade(String preferred) {
        ItemStack fallback = ItemStack.EMPTY;
        for (ItemStack item : utilities) {
            var id = com.sandrone.cs2grenade.GrenadeManager.utilityGrenadeId(item);
            if (item.isEmpty() || id == null) continue;
            if (id.getPath().equals(preferred)) return item;
            if (fallback.isEmpty()) fallback = item;
        }
        return fallback;
    }

    boolean tryMedical(int now, boolean safe) {
        var active = treatment;
        if (!safe) {
            cancelMedical(now);
            return false;
        }
        if (active == null) {
            if (now < medicalReady || getHealth() >= getMaxHealth() * .72f) return false;
            for (var stack : utilities) {
                var profile = com.sandrone.cs2grenade.SurgeryKit.profileOf(stack);
                if (profile != null && com.sandrone.cs2grenade.SurgeryKit.remainingUses(stack) > 0) {
                    treatment = new MedicalUse(stack, profile, now + com.sandrone.cs2grenade.SurgeryKit.CANCEL_TICKS, 0);
                    return true;
                }
            }
            return false;
        }
        if (active.finishAt() == 0 && now >= active.startAt()) {
            if (com.sandrone.cs2grenade.SurgeryKit.consumeCharge(active.stack(), active.profile()) < 0) {
                cancelMedical(now);
                return false;
            }
            treatment = new MedicalUse(active.stack(), active.profile(), active.startAt(), now + active.profile().channelTicks());
            swing(net.minecraft.world.InteractionHand.MAIN_HAND, true);
        } else if (active.finishAt() != 0 && now >= active.finishAt()) {
            com.sandrone.cs2grenade.SurgeryKit.applyTreatment(this, active.profile());
            finishMedical(active, now);
        }
        return true;
    }

    boolean tryBackpackConsumable(int now, boolean safe) {
        if (!safe) {
            backpackAction = null;
            return false;
        }
        if (backpackAction == null) {
            if (now < medicalReady) return false;
            for (int slot = 0; slot < utilities.size(); slot++) {
                var item = utilities.get(slot);
                if (!canUseBackpackItem(item)) continue;
                backpackAction = new BackpackUse(slot, now + Math.max(1, item.getUseDuration(this)));
                swing(net.minecraft.world.InteractionHand.MAIN_HAND, true);
                return true;
            }
            return false;
        }
        if (now >= backpackAction.finishAt()) {
            int slot = backpackAction.slot();
            var item = utilities.get(slot);
            backpackAction = null;
            if (!canUseBackpackItem(item)) return false;
            var food = item.get(DataComponents.FOOD);
            var original = item.getItem();
            var used = item.copyWithCount(1);
            var remainder = used.finishUsingItem(level(), this);
            item.shrink(1);
            if (item.isEmpty() && !remainder.isEmpty() && !remainder.is(original)) utilities.set(slot, remainder);
            if (food != null) heal(food.nutrition());
            medicalReady = now + 20;
        }
        return true;
    }

    void cancelBackpackUse() {
        backpackAction = null;
    }

    private boolean canUseBackpackItem(ItemStack item) {
        if (item.isEmpty()) return false;
        boolean injured = getHealth() < getMaxHealth() * .72f;
        var food = item.get(DataComponents.FOOD);
        if (food != null) return injured && food.nutrition() > 0;
        if (!item.is(Items.POTION)) return false;
        var contents = item.getOrDefault(DataComponents.POTION_CONTENTS, PotionContents.EMPTY);
        boolean useful = false;
        for (var effect : contents.getAllEffects()) {
            var type = effect.getEffect();
            if (!type.value().isBeneficial()) return false;
            if (type.equals(MobEffects.HEAL) || type.equals(MobEffects.REGENERATION)) useful |= injured && !hasEffect(type);
            else useful |= !hasEffect(type);
        }
        return useful;
    }

    void cancelMedical(int now) {
        if (treatment == null) return;
        if (treatment.finishAt() == 0) {
            treatment = null;
            return;
        }
        finishMedical(treatment, now + com.sandrone.cs2grenade.SurgeryKit.CANCEL_TICKS);
    }

    private void finishMedical(MedicalUse use, int now) {
        if (com.sandrone.cs2grenade.SurgeryKit.remainingUses(use.stack()) <= 0) use.stack().shrink(1);
        medicalReady = now + use.profile().cooldownTicks();
        treatment = null;
    }

    private boolean switchToLoadedSpare() {
        var gun = IGun.getIGunOrNull(spareGun);
        if (gun == null) return false;
        var data = com.tacz.guns.api.TimelessAPI.getCommonGunIndex(gun.getGunId(spareGun)).orElse(null);
        if (data == null) return false;
        var gunData = data.getGunData();
        if (gun.getCurrentAmmoCount(spareGun) <= 0
                && (gunData.getBolt() == Bolt.OPEN_BOLT || !gun.hasBulletInBarrel(spareGun))) return false;
        var held = getMainHandItem();
        setItemSlot(EquipmentSlot.MAINHAND, spareGun);
        spareGun = held;
        magazineSize = gunData.getAmmoAmount();
        bolt = gunData.getBolt();
        var cooldown = gunData.getReloadData() == null ? null : gunData.getReloadData().getCooldown();
        emptyReloadTicks = cooldown == null ? 44 : Math.clamp(Math.round(cooldown.getEmptyTime() * 20),15,160);
        tacticalReloadTicks = cooldown == null ? 36 : Math.clamp(Math.round(cooldown.getTacticalTime() * 20),15,160);
        IGunOperator.fromLivingEntity(this).draw(this::getMainHandItem);
        return true;
    }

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
            if (!switchToLoadedSpare()) beginReload(now, gun, stack, true);
            return false;
        }
        IGunOperator operator = IGunOperator.fromLivingEntity(this);
        lastShot = operator.shoot(() -> pitch, () -> yaw);
        if (lastShot == ShootResult.NEED_BOLT) operator.bolt();
        else if (lastShot == ShootResult.NO_AMMO) beginReload(now, gun, stack, true);
        else if (lastShot == ShootResult.NOT_DRAW) operator.draw(this::getMainHandItem);
        return lastShot == ShootResult.SUCCESS;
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
        if (rounds != 0 || !switchToLoadedSpare()) beginReload(now, gun, stack, rounds == 0);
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
