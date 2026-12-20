package com.sandrone.scorchwing;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.entity.PartEntity;

/** A contact region owned and tracked by the multipart parent, never spawned separately. */
public final class ScorchwingPart extends PartEntity<ScorchwingEntity> {
    private final ScorchwingParts parts;
    private final String name;
    private boolean positioned;

    // An engine, wing or jaw has no eye. Put the synthetic eye outside the hit
    // volume so TaCZ's generic eye-height fallback cannot stack a headshot
    // multiplier on top of BossRules. The anatomical head uses those rules too.
    private static final EntityDimensions CONTACT =
        EntityDimensions.fixed(1, 1).withEyeHeight(-1.0F);

    ScorchwingPart(ScorchwingEntity owner, ScorchwingParts parts, String name) {
        super(owner);
        this.parts = parts;
        this.name = name;
        noPhysics = true;
        refreshDimensions();
    }

    public String partName() { return name; }

    void place(AABB box) {
        double x = (box.minX + box.maxX) * .5;
        double z = (box.minZ + box.maxZ) * .5;
        boolean reset = !positioned || distanceToSqr(x, box.minY, z) > 16;
        setOldPosAndRot();
        setPos(x, box.minY, z);
        // The animated volume has independent X and Z extents. Vanilla
        // EntityDimensions assumes a square base, so set the actual AABB last.
        setBoundingBox(box);
        if (reset) setOldPosAndRot();
        positioned = true;
    }

    @Override public boolean isPickable() {
        return positioned && isAlive() && getParent().isAlive() && !getParent().isRemoved()
            && !getParent().clip().equals("death");
    }

    @Override public boolean hurt(DamageSource source, float amount) {
        if (level().isClientSide || !isPickable() || !(amount > 0) || !Float.isFinite(amount)
            || source.is(DamageTypeTags.IS_EXPLOSION) || isInvulnerableTo(source)) {
            return false;
        }
        return parts.hit(this, source, amount);
    }

    // The root alone handles explosions. Letting them hit every contact box
    // would both multiply damage and add bogus knockback to the moving parts.
    @Override public boolean ignoreExplosion(Explosion explosion) { return true; }
    @Override public boolean is(Entity other) { return this == other || getParent() == other; }
    @Override public EntityDimensions getDimensions(Pose pose) { return CONTACT; }
    @Override public boolean shouldBeSaved() { return false; }
    @Override protected void defineSynchedData(SynchedEntityData.Builder builder) {}
    @Override protected void readAdditionalSaveData(CompoundTag tag) {}
    @Override protected void addAdditionalSaveData(CompoundTag tag) {}
}
