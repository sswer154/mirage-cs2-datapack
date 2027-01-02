package com.sandrone.cs2ai;

import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.entity.ShootResult;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.api.item.gun.FireMode;
import com.tacz.guns.network.NetworkHandler;
import com.tacz.guns.network.message.event.ServerMessageGunReload;
import com.tacz.guns.resource.pojo.data.gun.Bolt;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.level.Level;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.Vindicator;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.phys.Vec3;

final class TrainingBot extends Vindicator {
    private static final ResourceLocation LIU = ResourceLocation.fromNamespaceAndPath("bf1", "liu");
    private static final net.minecraft.server.level.TicketType<java.util.UUID> EDITOR_TICKET =
            net.minecraft.server.level.TicketType.create("cs2ai_editor", java.util.UUID::compareTo);
    private static final net.minecraft.server.level.TicketType<java.util.UUID> PVP_TICKET =
            net.minecraft.server.level.TicketType.create("cs2ai_pvp_bot", java.util.UUID::compareTo);
    private net.minecraft.world.level.ChunkPos editorChunk;
    private net.minecraft.world.level.ChunkPos pvpChunk;
    enum Mode { TRAINING, DEATHMATCH, EXPEDITION }

    final BotBrain brain;
    RaidCombat raid;
    RaidZones raidMatch;
    private Component raidName;

    void hideRaidName() {
        if (getCustomName() != null) raidName = getCustomName();
        setCustomNameVisible(false);
        setCustomName(null);
    }

    // Keep server-side kill, debug and loot labels without syncing a nameplate to clients.
    @Override public Component getName() { return raidName != null ? raidName : super.getName(); }

    // LivingEntity sets this flag only after NeoForge accepts the death. Discard is not a kill.
    boolean confirmedDeath() { return dead; }

    void configureRaid(net.minecraft.nbt.CompoundTag config, int players) {
        if (mode != Mode.EXPEDITION || raid != null) throw new IllegalStateException("Not a fresh expedition bot");
        raid = new RaidCombat(this, config);
        hideRaidName();
        addTag("cs2_icebreaker");
        if (raid.role.blackFox()) addTag("cs2_gasmask_active");
        addTag(RaidCombat.PREFIX + raid.zoneId);
        getAttribute(Attributes.MAX_HEALTH).setBaseValue(raid.role.health(players));
        setHealth(getMaxHealth());
        if (raid.faction != RaidFaction.CIVILIAN && utilities.stream().allMatch(ItemStack::isEmpty))
            CorpseLoot.equipDefaults(this, raid.role);
        Cs2Ai.broadcastAppearance(this);
    }
    Mode mode = Mode.TRAINING;
    String expeditionGroup = "";
    BotPolicy expeditionPolicy = BotPolicy.DEFAULT;
    TrainingBot escort;
    String expeditionPhase = "";
    byte[] skinPng = new byte[0];
    boolean slimSkin;
    private int magazineSize;
    private Bolt bolt;
    private int emptyReloadTicks;
    private int tacticalReloadTicks;
    private final ServerLevel serverLevel;
    private int reloadReady;
    private int backpackCapacity;
    private final java.util.Map<net.minecraft.resources.ResourceLocation, Integer> expeditionAmmo = new java.util.HashMap<>();
    private ShootResult lastShot;
    private static final EntityDimensions CROUCH_DIMENSIONS = EntityDimensions.scalable(.6f, 1.5f).withEyeHeight(1.27f);
    private static final EntityDimensions PRONE_DIMENSIONS = EntityDimensions.scalable(.6f, .6f).withEyeHeight(.4f);
    private int sprintStoppedAt = Integer.MIN_VALUE / 2;
    private int postureReadyAt;
    private int lastProneShot = Integer.MIN_VALUE / 2;
    int lastServerShotTick = -1;
    private ItemStack spareGun = ItemStack.EMPTY;
    private boolean usingSidearm;
    private int sidearmSwitchAt = -100;
    private int dmCrouchUntil;
    private ItemStack meleeWeapon = ItemStack.EMPTY;
    private ItemStack stashedGun = ItemStack.EMPTY;
    private int nextMeleeSwing;
    private java.util.List<ItemStack> utilities = java.util.List.of();
    private boolean configuredUtilities;
    private MedicalUse treatment;
    private BackpackUse backpackAction;
    private int medicalReady;

    private record MedicalUse(ItemStack stack, com.sandrone.cs2grenade.SurgeryKit.Profile profile,
                              int startAt, int finishAt) {}

    private record BackpackUse(int slot, int finishAt) {}

    private static void initializeLiuMode(ItemStack stack) {
        var gun = IGun.getIGunOrNull(stack);
        if (gun != null && LIU.equals(gun.getGunId(stack))) {
            // Apocalypse maps the Liu's self-loading, one-shot-per-click action to BURST.
            gun.setFireMode(stack, FireMode.BURST);
        }
    }

    void secondary(ItemStack stack) {
        initializeLiuMode(stack);
        spareGun = stack;
    }

    void configureMeleeWeapon(ItemStack stack) {
        meleeWeapon = stack == null ? ItemStack.EMPTY : stack.copy();
    }

    boolean meleeDrawn() {
        return !stashedGun.isEmpty();
    }

    void drawMelee(int now) {
        if (meleeWeapon.isEmpty() || meleeDrawn()) return;
        aimWeapon(false, now);
        reloadReady = 0;
        stashedGun = getMainHandItem().copy();
        setItemSlot(EquipmentSlot.MAINHAND, meleeWeapon.copy());
        setDropChance(EquipmentSlot.MAINHAND, 0);
    }

    void drawPrimaryGun(int now) {
        if (!meleeDrawn()) return;
        setItemSlot(EquipmentSlot.MAINHAND, stashedGun);
        setDropChance(EquipmentSlot.MAINHAND, 0);
        stashedGun = ItemStack.EMPTY;
        IGunOperator.fromLivingEntity(this).draw(this::getMainHandItem);
    }

    boolean performMeleeStrike(net.minecraft.world.entity.LivingEntity target, int now) {
        if (target == null || !target.isAlive() || now < nextMeleeSwing) return false;
        double dx = target.getX() - getX(), dy = target.getY() - getY(), dz = target.getZ() - getZ();
        if (dx * dx + dz * dz > TerminalBossAi.TAGILLA_MELEE_REACH_SQR || Math.abs(dy) > 2.2) return false;
        if (!brain.blocksClear(getEyePosition(), target.getBoundingBox().getCenter())) return false;
        nextMeleeSwing = now + TerminalBossAi.TAGILLA_MELEE_SWING_COOLDOWN;
        swing(net.minecraft.world.InteractionHand.MAIN_HAND, true);
        serverLevel.playSound(null, blockPosition(), net.minecraft.sounds.SoundEvents.MACE_SMASH_GROUND,
                getSoundSource(), 1.1f, 0.9f);
        boolean hit = target.hurt(damageSources().mobAttack(this), TerminalBossAi.TAGILLA_MELEE_DAMAGE);
        if (hit) {
            double h = Math.max(1.0e-4, Math.hypot(dx, dz));
            target.push(dx / h * 0.45, 0.22, dz / h * 0.45);
            target.addEffect(new net.minecraft.world.effect.MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 30, 1));
        }
        return hit;
    }

    void utilities(java.util.List<ItemStack> items) {
        utilities(items, Math.max(items.size(), 4));
    }

    void utilities(java.util.List<ItemStack> items, int capacity) {
        utilities = new java.util.ArrayList<>(items);
        backpackCapacity = capacity;
        configuredUtilities = true;
    }

    private net.minecraft.resources.ResourceLocation ammoId(ItemStack weapon) {
        var gun = IGun.getIGunOrNull(weapon);
        if (gun == null) return null;
        var index = com.tacz.guns.api.TimelessAPI.getCommonGunIndex(gun.getGunId(weapon));
        return index.map(data -> data.getGunData().getAmmoId()).orElse(null);
    }

    private int reserve(ItemStack weapon) {
        if (mode != Mode.EXPEDITION) return Integer.MAX_VALUE;
        var ammo = ammoId(weapon);
        if (ammo == null) return 0;
        return expeditionAmmo.computeIfAbsent(ammo, ignored -> magazineSize * 2);
    }

    java.util.function.Supplier<java.util.List<net.minecraft.core.BlockPos>> supplyContainers = java.util.List::of;

    boolean wantsSupply(net.minecraft.world.entity.item.ItemEntity entity) {
        if (mode != Mode.EXPEDITION || !entity.isAlive() || entity.hasPickUpDelay()
                || entity.getTarget() != null) return false;
        return wantsSupply(entity.getItem());
    }

    boolean wantsSupply(ItemStack item) {
        if (mode != Mode.EXPEDITION || item.isEmpty()) return false;
        var ammo = com.tacz.guns.api.item.IAmmo.getIAmmoOrNull(item);
        if (ammo != null) return ammo.getAmmoId(item).equals(ammoId(getMainHandItem()))
                && reserve(getMainHandItem()) < magazineSize;
        if (item.getItem() instanceof net.minecraft.world.item.ArmorItem armor) {
            var current = getItemBySlot(armor.getEquipmentSlot());
            return current.isEmpty() || current.getItem() instanceof net.minecraft.world.item.ArmorItem old
                    && armor.getDefense() > old.getDefense();
        }
        var medical = com.sandrone.cs2grenade.SurgeryKit.profileOf(item);
        return (medical != null && com.sandrone.cs2grenade.SurgeryKit.remainingUses(item) > 0 || canUseBackpackItem(item))
                && utilities.stream().noneMatch(stack -> !stack.isEmpty() && ItemStack.isSameItemSameComponents(stack, item))
                && (utilities.size() < backpackCapacity || utilities.stream().anyMatch(ItemStack::isEmpty));
    }

    boolean takeSupply(net.minecraft.world.entity.item.ItemEntity entity) {
        if (!wantsSupply(entity) || distanceToSqr(entity) > 2.25) return false;
        var end = entity.getBoundingBox().getCenter();
        if (entity.level() != level() || level().clip(new net.minecraft.world.level.ClipContext(
                getEyePosition(), end, net.minecraft.world.level.ClipContext.Block.COLLIDER,
                net.minecraft.world.level.ClipContext.Fluid.NONE, this)).getType()
                != net.minecraft.world.phys.HitResult.Type.MISS) return false;
        var item = entity.getItem();
        if (!takeSupply(item)) return false;
        if (item.isEmpty()) entity.discard();
        else entity.setItem(item);
        return true;
    }

    boolean takeSupply(ItemStack item) {
        if (!wantsSupply(item)) return false;
        var ammo = com.tacz.guns.api.item.IAmmo.getIAmmoOrNull(item);
        if (ammo != null) {
            int count = Math.min(item.getCount(), magazineSize * 2 - reserve(getMainHandItem()));
            expeditionAmmo.merge(ammo.getAmmoId(item), count, Integer::sum);
            item.shrink(count);
        } else if (item.getItem() instanceof net.minecraft.world.item.ArmorItem armor) {
            setItemSlot(armor.getEquipmentSlot(), item.split(1));
            setDropChance(armor.getEquipmentSlot(), 0);
        } else {
            int slot = utilities.indexOf(ItemStack.EMPTY);
            if (slot < 0) {
                for (int i = 0; i < utilities.size(); i++) {
                    if (utilities.get(i).isEmpty()) { slot = i; break; }
                }
            }
            if (slot >= 0) utilities.set(slot, item.split(1));
            else utilities.add(item.split(1));
        }
        return true;
    }

    @Override protected void hurtArmor(DamageSource source, float damage) {
        if (mode != Mode.EXPEDITION || RaidDamage.resolving(this, source)) return;
        for (var slot : RaidArmor.SLOTS) {
            var item = getItemBySlot(slot);
            if (item.getItem() instanceof net.minecraft.world.item.ArmorItem) {
                item.hurtAndBreak(Math.max(1, (int) (damage / 4)), this, slot);
            }
        }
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

    boolean treating() { return treatment != null; }

    boolean hasMedical() {
        if (treatment != null) return true;
        for (var stack : utilities) {
            var profile = com.sandrone.cs2grenade.SurgeryKit.profileOf(stack);
            if (profile != null && com.sandrone.cs2grenade.SurgeryKit.remainingUses(stack) > 0) return true;
        }
        return false;
    }

    boolean committedTreatment() {
        return treatment != null && treatment.finishAt() != 0;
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

    boolean usingSidearm() {
        return usingSidearm;
    }

    int ticksOnSidearm(int now) {
        return usingSidearm ? Math.max(0, now - sidearmSwitchAt) : 0;
    }

    boolean hasLoadedSpare() {
        var gun = IGun.getIGunOrNull(spareGun);
        if (gun == null) return false;
        var data = com.tacz.guns.api.TimelessAPI.getCommonGunIndex(gun.getGunId(spareGun)).orElse(null);
        if (data == null) return false;
        var gunData = data.getGunData();
        return gun.getCurrentAmmoCount(spareGun) > 0
                || (gunData.getBolt() != Bolt.OPEN_BOLT && gun.hasBulletInBarrel(spareGun));
    }

    boolean isManualActionSniper() {
        var index = currentGunIndex();
        if (index == null) return false;
        var data = index.getGunData();
        if (data.getBolt() == Bolt.MANUAL_ACTION) return true;
        String type = index.getType();
        return "sniper".equals(type) && data.getFireModeSet().stream().noneMatch(m -> m == FireMode.AUTO);
    }

    void setDmCrouchUntil(int until) {
        dmCrouchUntil = until;
    }

    boolean isDmCrouching(int now) {
        return mode == Mode.DEATHMATCH && now < dmCrouchUntil && getPose() == Pose.CROUCHING;
    }

    private int resolvedMagazineSize(ItemStack stack, com.tacz.guns.resource.pojo.data.gun.GunData gunData) {
        int base = gunData.getAmmoAmount();
        try {
            int attached = com.tacz.guns.util.AttachmentDataUtils.getAmmoCountWithAttachment(stack, gunData);
            if (attached > 0) return attached;
        } catch (RuntimeException ignored) {
        }
        return base;
    }

    boolean switchToSidearm(int now) {
        if (usingSidearm || !hasLoadedSpare()) return false;
        return switchToLoadedSpare(now);
    }

    boolean switchBackToPrimary(int now) {
        if (!usingSidearm || spareGun.isEmpty()) return false;
        var gun = IGun.getIGunOrNull(spareGun);
        if (gun == null) return false;
        var data = com.tacz.guns.api.TimelessAPI.getCommonGunIndex(gun.getGunId(spareGun)).orElse(null);
        if (data == null) return false;
        var gunData = data.getGunData();
        var held = getMainHandItem();
        setItemSlot(EquipmentSlot.MAINHAND, spareGun);
        spareGun = held;
        magazineSize = resolvedMagazineSize(getMainHandItem(), gunData);
        bolt = gunData.getBolt();
        var cooldown = gunData.getReloadData() == null ? null : gunData.getReloadData().getCooldown();
        emptyReloadTicks = cooldown == null ? 44 : Math.clamp(Math.round(cooldown.getEmptyTime() * 20), 15, 160);
        tacticalReloadTicks = cooldown == null ? 36 : Math.clamp(Math.round(cooldown.getTacticalTime() * 20), 15, 160);
        reloadReady = 0;
        usingSidearm = false;
        sidearmSwitchAt = now;
        IGunOperator.fromLivingEntity(this).draw(this::getMainHandItem);
        return true;
    }

    private boolean switchToLoadedSpare() {
        return switchToLoadedSpare(serverLevel.getServer().getTickCount());
    }

    private boolean switchToLoadedSpare(int now) {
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
        magazineSize = resolvedMagazineSize(getMainHandItem(), gunData);
        bolt = gunData.getBolt();
        var cooldown = gunData.getReloadData() == null ? null : gunData.getReloadData().getCooldown();
        emptyReloadTicks = cooldown == null ? 44 : Math.clamp(Math.round(cooldown.getEmptyTime() * 20),15,160);
        tacticalReloadTicks = cooldown == null ? 36 : Math.clamp(Math.round(cooldown.getTacticalTime() * 20),15,160);
        reloadReady = 0;
        usingSidearm = !usingSidearm;
        sidearmSwitchAt = now;
        IGunOperator.fromLivingEntity(this).draw(this::getMainHandItem);
        return true;
    }

    TrainingBot(ServerLevel level, BotProfile profile, ItemStack weapon, int magazineSize, Bolt bolt,
                int emptyReloadTicks, int tacticalReloadTicks,
                Vec3 pos, float yaw, double weaponSight,
                java.util.function.BiConsumer<TrainingBot, BotBrain.Contact> reportContact,
                BotWork work, BotDebug debug) {
        super(EntityType.VINDICATOR, level);
        var navigation = (GroundPathNavigation) getNavigation();
        getAttribute(Attributes.FOLLOW_RANGE).setBaseValue(28);
        // TaCZ applies gun weight and stance modifiers to the movement attribute.
        // Use the player walking baseline instead of the Vindicator's faster base.
        getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0.1);
        navigation.setMaxVisitedNodesMultiplier(1.5f);
        navigation.setCanOpenDoors(true);
        navigation.setCanFloat(true);
        this.magazineSize = magazineSize;
        this.bolt = bolt;
        this.emptyReloadTicks = emptyReloadTicks;
        this.tacticalReloadTicks = tacticalReloadTicks;
        this.serverLevel = level;
        moveTo(pos.x, pos.y, pos.z, yaw, 0);
        setYHeadRot(yaw);
        brain = new BotBrain(this, profile, weaponSight, reportContact, work, debug);
        setCustomName(Component.literal("训练 Bot · " + profile.name()));
        setCustomNameVisible(true);
        setAggressive(false);
        addTag("cs2_training_bot");
        setCanPickUpLoot(false);
        initializeLiuMode(weapon);
        setItemSlot(EquipmentSlot.MAINHAND, weapon);
        setDropChance(EquipmentSlot.MAINHAND, 0);
    }

    @Override
    protected PathNavigation createNavigation(Level level) {
        return new BotNavigation.Ground(this, level);
    }

    @Override
    protected void customServerAiStep() {
        // Vindicator replaces this flag with the vanilla village raid state each
        // tick. Preserve our own setting, including the disabled editor preview.
        var evaluator = getNavigation().getNodeEvaluator();
        boolean canOpen = evaluator.canOpenDoors();
        super.customServerAiStep();
        evaluator.setCanOpenDoors(canOpen);
    }

    @Override
    protected EntityDimensions getDefaultDimensions(Pose pose) {
        return switch (pose) {
            case CROUCHING -> CROUCH_DIMENSIONS;
            case SWIMMING -> PRONE_DIMENSIONS;
            default -> super.getDefaultDimensions(pose);
        };
    }

    void updatePosture(int now) {
        Pose current = BotNavigation.clearance(this, position());
        Pose required = current != null ? current : getPose();
        var path = getNavigation().getPath();
        if (path != null && !path.isDone()) {
            BlockPos nextPos = path.getNextNodePos();
            Vec3 next = BotNavigation.landing(level(), nextPos);
            if (distanceToSqr(next) <= 1.7 * 1.7 && Math.abs(next.y - getY()) <= BotNavigation.STEP) {
                PathType door = BotNavigation.doorType(level(), nextPos, level().getBlockState(nextPos),
                        getNavigation().getNodeEvaluator().canOpenDoors());
                Pose ahead = BotNavigation.clearance(this, next);
                if (door == PathType.BLOCKED || ahead == null) {
                    // Keep the path until the door goal opens a wooden or copper door.
                    if (door != PathType.WALKABLE_DOOR) getNavigation().stop();
                } else if (ahead == Pose.SWIMMING || required == Pose.STANDING) {
                    required = ahead;
                }
            }
        }
        if (mode == Mode.DEATHMATCH && required == Pose.STANDING && now < dmCrouchUntil && onGround()) {
            required = Pose.CROUCHING;
        } else if (mode == Mode.DEATHMATCH && getPose() == Pose.CROUCHING && now >= dmCrouchUntil
                && (current == null || current == Pose.STANDING)) {
            required = Pose.STANDING;
        }
        if (required == getPose() || now < postureReadyAt) return;
        if (required == Pose.SWIMMING) {
            if (!onGround() || !BotNavigation.clears(this, Pose.SWIMMING, position())) return;
            if (isSprinting()) {
                sprint(false, now);
                return;
            }
            if (now == sprintStoppedAt) return;
            postureReadyAt = now + 10;
        } else if (isProne()) {
            postureReadyAt = now + 14;
        }
        boolean wasProne = isProne();
        setPose(required);
        setShiftKeyDown(required == Pose.CROUCHING);
        if (wasProne != isProne()) IGunOperator.fromLivingEntity(this).crawl(isProne());
    }

    boolean isProne() {
        return getPose() == Pose.SWIMMING;
    }

    double postureMovement(int now) {
        if (now < postureReadyAt || isProne() && now - lastProneShot < 6) return 0;
        if (isProne()) return .46;
        return getPose() == Pose.CROUCHING ? .30 : 1;
    }

    @Override
    public void setSpeed(float speed) {
        super.setSpeed(speed);
        // Mob.setSpeed also copies the speed into its forward input. Ground travel
        // then multiplies that input by the speed again, unlike player travel.
        if (speed > 0 && onGround() && !isInLiquid()) setZza(1);
    }

    @Override
    public void move(MoverType type, Vec3 step) {
        var post = brain == null ? null : brain.terminalPost();
        if (post != null && type == MoverType.SELF) {
            var allowed = post.limit(position(), step);
            if (allowed != step) {
                var velocity = getDeltaMovement();
                setDeltaMovement(allowed.x == step.x ? velocity.x : 0, velocity.y,
                        allowed.z == step.z ? velocity.z : 0);
                step = allowed;
            }
        }
        // Momentum and MoveControl may cut a corner after a path was accepted. Keep gravity
        // and vertical knockback intact. A bank expanding onto the bot must still allow egress.
        if (type == MoverType.SELF && step.horizontalDistanceSqr() > 1e-8
                && !BotNavigation.smokeStep(this, position(), position().add(step))) {
            step = new Vec3(0, step.y, 0);
            setDeltaMovement(0, getDeltaMovement().y, 0);
        }
        super.move(type, step);
    }

    @Override
    public void travel(Vec3 input) {
        int now = serverLevel.getServer().getTickCount();
        if (postureMovement(now) == 0) {
            setDeltaMovement(0, getDeltaMovement().y, 0);
            input = new Vec3(0, input.y, 0);
        }
        super.travel(input);
    }

    private boolean blocksHands(int now) {
        return now < postureReadyAt || isProne() && (!getNavigation().isDone()
                || getDeltaMovement().horizontalDistanceSqr() > 1.0e-6);
    }

    void draw() {
        IGunOperator operator = IGunOperator.fromLivingEntity(this);
        operator.initialData();
        operator.draw(this::getMainHandItem);
    }

    void aimWeapon(boolean aiming, int now) {
        aiming &= !isSprinting() && !blocksHands(now);
        var operator = IGunOperator.fromLivingEntity(this);
        if (operator.getDataHolder().isAiming != aiming) operator.aim(aiming);
        if (isAggressive() != aiming) setAggressive(aiming);
    }

    boolean holdingAim(int now) {
        return isAggressive() && !isReloading() && !isSprinting() && !blocksHands(now) && !committedTreatment()
                && IGunOperator.fromLivingEntity(this).getDataHolder().isAiming;
    }

    void updateMagazine(int now) {
        if (reloadReady == 0 || now < reloadReady) return;
        ItemStack gun = getMainHandItem();
        IGun weapon = IGun.getIGunOrNull(gun);
        if (weapon != null) {
            int existing = roundsLeft(weapon, gun);
            int added = Math.min(Math.max(0, magazineSize - existing), reserve(gun));
            if (mode == Mode.EXPEDITION && added > 0) expeditionAmmo.merge(ammoId(gun), -added, Integer::sum);
            int rounds = existing + added;
            boolean chambered = rounds > 0 && bolt != Bolt.OPEN_BOLT;
            weapon.setCurrentAmmoCount(gun, rounds - (chambered ? 1 : 0));
            weapon.setBulletInBarrel(gun, chambered);
        }
        reloadReady = 0;
    }

    void sprint(boolean enabled, int now) {
        enabled &= getPose() == Pose.STANDING && now >= postureReadyAt && now > sprintStoppedAt;
        if (isSprinting() && !enabled) sprintStoppedAt = now;
        if (isSprinting() != enabled) setSprinting(enabled);
    }

    boolean shootAt(float pitch, float yaw, int now) {
        if (isSprinting()) {
            sprint(false, now);
            return false;
        }
        if (blocksHands(now)) return false;
        var index = currentGunIndex();
        if (index != null && now - sprintStoppedAt < Math.max(1, Math.ceil(index.getGunData().getSprintTime() * 20))) {
            return false;
        }
        if (reloadReady != 0) return false;
        ItemStack stack = getMainHandItem();
        IGun gun = IGun.getIGunOrNull(stack);
        if (gun == null) return false;
        IGunOperator operator = IGunOperator.fromLivingEntity(this);
        var bound = operator.getDataHolder().currentGunItem;
        if (bound == null || bound.get() != stack) operator.draw(this::getMainHandItem);
        if (roundsLeft(gun, stack) == 0) {
            if (brain.allowsSidearmSwap()) switchToLoadedSpare();
            lastShot = ShootResult.NO_AMMO;
            return false;
        }
        lastShot = operator.shoot(() -> pitch, () -> yaw);
        if (lastShot == ShootResult.NEED_BOLT) operator.bolt();
        else if (lastShot == ShootResult.IS_SPRINTING) sprint(false, now);
        else if (lastShot == ShootResult.NOT_DRAW) operator.draw(this::getMainHandItem);
        if (lastShot == ShootResult.SUCCESS && isProne()) lastProneShot = now;
        return lastShot == ShootResult.SUCCESS;
    }

    boolean automaticWeapon() {
        var stack = getMainHandItem();
        var gun = IGun.getIGunOrNull(stack);
        return gun != null && gun.getFireMode(stack) == com.tacz.guns.api.item.gun.FireMode.AUTO;
    }

    private com.tacz.guns.resource.index.CommonGunIndex currentGunIndex() {
        var stack = getMainHandItem();
        var gun = IGun.getIGunOrNull(stack);
        return gun == null ? null : com.tacz.guns.api.TimelessAPI.getCommonGunIndex(gun.getGunId(stack)).orElse(null);
    }

    int shortBurstRange() {
        var index = currentGunIndex();
        return index == null ? 38 : switch (index.getType()) {
            case "smg" -> 36;
            case "mg", "machine_gun" -> 46;
            case "pistol", "shotgun" -> 24;
            default -> 44;
        };
    }

    double bulletTravelTicks(double distance) {
        var index = currentGunIndex();
        return index == null ? 0 : Math.clamp(distance * 20 / Math.max(1, index.getBulletData().getSpeed()), 0, 3);
    }

    double aimSpreadScale() {
        var index = currentGunIndex();
        if (index == null) return 1;
        float inaccuracy = index.getGunData().getInaccuracy(
                com.tacz.guns.resource.pojo.data.gun.InaccuracyType.AIM);
        return Math.clamp(.85 + inaccuracy * .10, .85, 1.4);
    }

    boolean coolingDown() {
        return lastShot == ShootResult.COOL_DOWN;
    }

    boolean emptyMagazine() {
        var stack = getMainHandItem();
        var gun = IGun.getIGunOrNull(stack);
        return gun != null && roundsLeft(gun, stack) == 0;
    }

    boolean isReloading() {
        return reloadReady != 0;
    }

    boolean lowAmmo() {
        var stack = getMainHandItem();
        var gun = IGun.getIGunOrNull(stack);
        if (gun == null) return false;
        int threshold = raid != null && raid.role.reloadThreshold() > 0
                ? raid.role.reloadThreshold() : Math.max(1, magazineSize / 4);
        return magazineSize > 1 && roundsLeft(gun, stack) <= threshold;
    }

    boolean reloadIfNeeded(int now, boolean safe) {
        if (reloadReady != 0) return true;
        var stack = getMainHandItem();
        var gun = IGun.getIGunOrNull(stack);
        if (gun == null) return false;
        int rounds = roundsLeft(gun, stack);
        if (rounds == 0 && !safe && brain.allowsSidearmSwap() && switchToLoadedSpare()) return true;
        if (!safe || rounds > 0 && !lowAmmo()) return false;
        if (reserve(stack) == 0) return false;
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
    }

    String weaponStatus() {
        if (reloadReady != 0) return "补弹中";
        var stack = getMainHandItem();
        var gun = IGun.getIGunOrNull(stack);
        if (gun == null) return "无可用枪械";
        return (lastShot == null ? "未开火" : lastShot.name()) + " · " + roundsLeft(gun, stack) + " 发"
                + (mode == Mode.EXPEDITION ? " / 备弹 " + reserve(stack) : "");
    }

    @Override public boolean isAlliedTo(net.minecraft.world.entity.Entity other) {
        if (raid != null && other instanceof TrainingBot peer && raid.sameZone(peer)) return true;
        if (other instanceof TrainingBot && getTeam() == null && other.getTeam() == null) return other == this;
        return super.isAlliedTo(other);
    }

    // Inherit Entity.playStepSound: Fair Play filters its vanilla fallback per listener.
    @Override protected SoundEvent getAmbientSound() {
        return BotConfig.vanillaVoices() ? super.getAmbientSound() : null;
    }
    @Override protected SoundEvent getHurtSound(DamageSource damage) {
        return BotConfig.vanillaVoices() ? super.getHurtSound(damage) : null;
    }
    @Override protected SoundEvent getDeathSound() {
        return BotConfig.vanillaVoices() ? super.getDeathSound() : null;
    }

    void keepEditorChunk() {
        var current = chunkPosition();
        if (current.equals(editorChunk)) return;
        serverLevel.getChunkSource().addRegionTicket(EDITOR_TICKET, current, 2, getUUID(), true);
        releaseEditorChunk();
        editorChunk = current;
    }

    private void releaseEditorChunk() {
        if (editorChunk == null) return;
        serverLevel.getChunkSource().removeRegionTicket(EDITOR_TICKET, editorChunk, 2, getUUID(), true);
        editorChunk = null;
    }

    void keepPvpChunk() {
        if (mode != Mode.DEATHMATCH || !isAlive() || isRemoved() || released) {
            releasePvpChunk();
            return;
        }
        var current = chunkPosition();
        if (current.equals(pvpChunk)) return;
        serverLevel.getChunkSource().addRegionTicket(PVP_TICKET, current, 2, getUUID(), true);
        releasePvpChunk();
        pvpChunk = current;
    }

    void releasePvpChunk() {
        if (pvpChunk == null) return;
        serverLevel.getChunkSource().removeRegionTicket(PVP_TICKET, pvpChunk, 2, getUUID(), true);
        pvpChunk = null;
    }

    private boolean released;

    void releaseResources() {
        if (released) return;
        released = true;
        releaseEditorChunk();
        releasePvpChunk();
        if (raidMatch != null) {
            if (raid != null) {
                var board = raidMatch.orders(raid.zoneId);
                board.disband(raidMatch.pairs.team(getUUID()));
                board.forget(getUUID());
            }
            raidMatch.pairs.leave(getUUID());
        }
        if (raid != null) raid.tactics.release();
        brain.release();
        expeditionGroup = "";
        escort = null;
        expeditionPolicy = BotPolicy.DEFAULT;
        supplyContainers = java.util.List::of;
        treatment = null;
        backpackAction = null;
        stashedGun = ItemStack.EMPTY;
        meleeWeapon = ItemStack.EMPTY;
    }

    @Override
    public void die(DamageSource source) {
        releasePvpChunk();
        if (raidMatch != null && raid != null) raidMatch.orders(raid.zoneId).forget(getUUID());
        super.die(source);
    }

    @Override public void remove(RemovalReason reason) {
        releaseResources();
        super.remove(reason);
    }

    void configureEditorPreview() {
        ((GroundPathNavigation) getNavigation()).setCanOpenDoors(false);
        goalSelector.removeAllGoals(goal -> true);
        setNoAi(true);
        setInvulnerable(true);
    }

    @Override protected void registerGoals() { goalSelector.addGoal(0, new BotOpenDoorGoal(this)); }
    @Override public boolean shouldBeSaved() { return false; }
    @Override public boolean removeWhenFarAway(double distance) { return false; }
    @Override protected boolean shouldDespawnInPeaceful() { return false; }
    @Override protected void dropAllDeathLoot(ServerLevel level, DamageSource source) {
        if (raidMatch != null && raidMatch.terminal) return;
        if (raid != null) {
            CorpseLoot.onDeath(this, raid.role, raid.zoneId, utilities, ammoId(getMainHandItem()),
                    reserve(getMainHandItem()), source.getEntity());
        }
    }
}
