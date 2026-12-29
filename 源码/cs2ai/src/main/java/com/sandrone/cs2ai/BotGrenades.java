package com.sandrone.cs2ai;

import com.sandrone.cs2grenade.GrenadeLoader;
import com.sandrone.cs2grenade.GrenadeManager;
import com.sandrone.cs2grenade.GrenadeType;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

final class BotGrenades {
    private static final int[] PITCHES = {-25, -12, 0, 12, 24, 38, -42, -55};

    private BotGrenades() {}

    record Throw(String kind, boolean low, net.minecraft.world.item.ItemStack item) {
        Throw(String kind, boolean low) { this(kind, low, net.minecraft.world.item.ItemStack.EMPTY); }
    }
    record Aim(float yaw, float pitch) {
        void apply(TrainingBot bot) {
            bot.setYRot(yaw);
            bot.setYHeadRot(yaw);
            bot.setXRot(pitch);
        }
    }

    static Throw choose(TrainingBot bot, Vec3 contact, boolean behindCover) {
        double distance = bot.distanceToSqr(contact);
        boolean deathmatch = bot.mode == TrainingBot.Mode.DEATHMATCH;
        double maxSpeedSqr = deathmatch ? .09 : .025;
        if (distance < 36 || distance > 36 * 36 || bot.getDeltaMovement().horizontalDistanceSqr() > maxSpeedSqr) return null;
        if (distance > 24 * 24 && bot.getRandom().nextInt(4) != 0) return null;
        String kind = deathmatch
                ? (distance < 16 * 16 || behindCover ? "he" : "flash")
                : (behindCover && distance >= 12 * 12 ? "smoke" : distance < 14 * 14 ? "he" : "flash");
        boolean low = bot.isShiftKeyDown() || behindCover;
        if (!bot.configuredUtilities()) return new Throw(kind, low);
        var item = bot.grenade(kind);
        var id = GrenadeManager.utilityGrenadeId(item);
        return id == null ? null : new Throw(id.getPath(), low, item);
    }

    static Aim aim(TrainingBot bot, Vec3 contact, Throw grenade, int heldTicks) {
        var level = (ServerLevel) bot.level();
        String kind = grenade.kind();
        Vec3 target = kind.equals("smoke") ? bot.position().lerp(contact, .72) : contact;
        GrenadeLoader.ensureLoaded(level.getServer());
        GrenadeType type = GrenadeLoader.get(id(grenade));
        if (type == null) return null;

        Vec3 eye = bot.getEyePosition();
        Vec3 toward = target.subtract(eye);
        float yaw = (float) Math.toDegrees(Math.atan2(-toward.x, toward.z));
        if (!airClear(level, bot, eye, eye.add(Vec3.directionFromRotation(0, yaw).scale(.45)))) return null;
        double best = kind.equals("he") ? 9 : 16;
        Integer bestPitch = null;
        for (int pitch : PITCHES) {
            Vec3 direction = Vec3.directionFromRotation(pitch, yaw);
            Vec3 impact = firstImpact(level, bot, eye, direction, type, heldTicks, grenade.low());
            if (impact == null || bot.distanceToSqr(impact) < (kind.equals("he") ? 36 : 16)) continue;
            double error = target.distanceToSqr(impact);
            if (error < best) {
                best = error;
                bestPitch = pitch;
            }
        }
        if (bestPitch == null || level.getEntitiesOfClass(LivingEntity.class,
                net.minecraft.world.phys.AABB.ofSize(target, 10, 6, 10),
                entity -> entity != bot && entity.isAlive() && bot.isAlliedTo(entity)).size() > 0) return null;

        return new Aim(yaw, bestPitch);
    }

    static boolean release(TrainingBot bot, Throw grenade, int heldTicks) {
        return grenade.item().isEmpty() ? !bot.configuredUtilities()
                && GrenadeManager.throwBotGrenade(bot, id(grenade), heldTicks, grenade.low())
                : GrenadeManager.throwBotGrenade(bot, grenade.item(), heldTicks, grenade.low());
    }

    private static ResourceLocation id(Throw grenade) {
        return grenade.item().isEmpty() ? ResourceLocation.fromNamespaceAndPath("cs2", grenade.kind())
                : GrenadeManager.utilityGrenadeId(grenade.item());
    }

    private static Vec3 firstImpact(ServerLevel level, TrainingBot bot, Vec3 eye, Vec3 direction,
                                    GrenadeType type, int heldTicks, boolean low) {
        Vec3 pos = eye.add(direction.scale(.4));
        if (!airClear(level, bot, eye, pos)) return null;
        Vec3 vel = direction.scale(GrenadeManager.throwSpeed(type, low)).add(bot.getDeltaMovement().scale(type.inheritVelocity()));
        for (int tick = 0; tick < Math.min(GrenadeManager.throwFuse(type, heldTicks), 38); tick++) {
            vel = vel.add(0, -type.gravity(), 0).scale(type.drag());
            Vec3 next = pos.add(vel);
            if (!level.hasChunkAt(BlockPos.containing(next))) return null;
            var hit = level.clip(new ClipContext(pos, next, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, bot));
            if (hit.getType() != HitResult.Type.MISS) return hit.getLocation();
            pos = next;
        }
        return null;
    }

    private static boolean airClear(ServerLevel level, TrainingBot bot, Vec3 from, Vec3 to) {
        return level.hasChunkAt(BlockPos.containing(to))
                && level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, bot))
                        .getType() == HitResult.Type.MISS;
    }
}
