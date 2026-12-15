package com.sandrone.cs2grenade;

import java.util.ArrayList;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.CustomModelData;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

final class RaidGrenades {
    private static final ResourceKey<DamageType> FRAGMENT = ResourceKey.create(Registries.DAMAGE_TYPE,
            ResourceLocation.fromNamespaceAndPath("cs2", "raid_fragment"));

    private RaidGrenades() {}

    static boolean participant(Entity entity) {
        return entity != null && RaidGrenadeRules.participant(entity.getTags());
    }

    static ItemStack item(String kind, int count) {
        if (count <= 0) return ItemStack.EMPTY;
        String name;
        int model;
        switch (kind) {
            case "he" -> { name = "破片手雷"; model = 722002; }
            case "flash" -> { name = "闪光弹"; model = 722003; }
            case "teargas" -> { name = "催泪弹"; model = 722001; }
            case "impact" -> { name = "碰炸手雷"; model = 722007; }
            default -> throw new IllegalArgumentException("Unknown raid utility " + kind);
        }
        ItemStack stack = new ItemStack(Items.SNOWBALL, count);
        if (count > stack.getMaxStackSize()) throw new IllegalArgumentException("Oversized raid utility stack");
        CompoundTag data = new CompoundTag();
        data.putString("cs2_util", kind);
        data.putBoolean("cs2_raid", true);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(data));
        stack.set(DataComponents.CUSTOM_MODEL_DATA, new CustomModelData(model));
        stack.set(DataComponents.ITEM_NAME, Component.literal(name));
        return stack;
    }

    static Vec3 impact(ServerLevel level, LivingEntity thrower, Vec3 from, Vec3 to, BlockHitResult block) {
        var targets = new ArrayList<AABB>();
        for (Entity e : level.getEntities(thrower, new AABB(from, to).inflate(.1),
                candidate -> !candidate.isSpectator() && candidate.canBeHitByProjectile())) {
            targets.add(e.getBoundingBox().inflate(.06));
        }
        Vec3 wall = block == null ? null : block.getLocation();
        Vec3 hit = RaidGrenadeRules.firstContact(from, to, wall, targets);
        if (wall != null && wall.equals(hit)) {
            // Keep the blast on the side of the face that was struck.
            return wall.add(Vec3.atLowerCornerOf(block.getDirection().getNormal()).scale(.01));
        }
        return hit;
    }

    static boolean clear(ServerLevel level, Vec3 from, Vec3 to, Entity entity) {
        return level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, entity)).getType() == HitResult.Type.MISS;
    }

    static void blast(ServerLevel level, Vec3 pos, LivingEntity thrower, GrenadeType type) {
        boolean impact = "impact".equals(type.effect());
        // One deterministic hit. The legacy random fragments must not extend this radius.
        var profile = impact
                ? new RaidGrenadeRules.Blast(type.pierceDamage(), type.pierceInner(), type.pierceOuter())
                : RaidGrenadeRules.FRAGMENT;
        var source = new GrenadeExplosionDamageSource(level, thrower, type.id(), FRAGMENT, pos);
        var bounds = new AABB(pos, pos).inflate(profile.outer());
        for (var victim : level.getEntitiesOfClass(LivingEntity.class, bounds)) {
            if (!participant(victim) || !victim.isAlive() || victim.isSpectator()) continue;
            float damage = profile.damage(victim.position().distanceTo(pos));
            if (damage > 0 && clear(level, pos, victim.getBoundingBox().getCenter(), victim)) {
                victim.hurt(source, damage);
            }
        }
        level.sendParticles(ParticleTypes.EXPLOSION_EMITTER, pos.x, pos.y, pos.z, 1, 0, 0, 0, 0);
        GrenadeAudio.explosion(level, pos, type.id(), impact);
    }
}
