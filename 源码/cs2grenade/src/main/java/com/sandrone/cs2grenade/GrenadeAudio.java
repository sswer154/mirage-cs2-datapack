package com.sandrone.cs2grenade;

import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

final class GrenadeAudio {
    private static final double EXPLOSION_RANGE = 80;
    private static final boolean DRY_EXPLOSIONS = Boolean.getBoolean("cs2grenade.dryExplosions");
    private static final String[] LEGACY_LAYERS = {"close", "far", "distant", "far3"};

    private GrenadeAudio() {}

    static void flash(ServerLevel level, Vec3 origin, double range, Map<UUID, Double> flashed) {
        long seed = DRY_EXPLOSIONS ? level.getRandom().nextLong() : 0;
        String dryEvent = DRY_EXPLOSIONS && indoors(level, origin) ? "flash.dry_burst_indoor" : "flash.dry_burst";
        for (var player : level.players()) {
            var listener = listener(player);
            var ear = listener.getEyePosition();
            double distance = ear.distanceTo(origin);
            if (distance >= range) continue;
            float sensitivity = (float) (1 - .65 * Math.min(1, flashed.getOrDefault(player.getUUID(), 0.0)));
            double fraction = distance / range;
            float pitch = (float) (1.08 - .12 * distance / range);
            if (DRY_EXPLOSIONS) {
                GrenadeManager.playCs2For(player, origin, dryEvent, (float)(sensitivity * (1 - fraction * fraction)), pitch, seed);
            } else {
                String event = indoors(level, origin) ? "flash.burst_indoor" : "flash.burst";
                play(level, player, listener, ear, origin, range, distance, sensitivity, pitch, event);
            }
        }
    }

    static void explosion(ServerLevel level, Vec3 origin, boolean impact) {
        boolean indoors = indoors(level, origin);
        long seed = DRY_EXPLOSIONS ? level.getRandom().nextLong() : 0;
        boolean stone = DRY_EXPLOSIONS && !impact && nearHardSurface(level, origin);
        String dryEvent = (impact ? "grenade.dry_impact" : "grenade.dry_he")
                + (indoors ? "_indoor" : "") + (stone ? "_stone" : "");
        for (var player : level.players()) {
            var target = listener(player);
            var ear = target.getEyePosition();
            double distance = ear.distanceTo(origin);
            if (distance >= EXPLOSION_RANGE) continue;
            if (DRY_EXPLOSIONS) {
                GrenadeManager.playCs2For(player, origin, dryEvent, 1f, 1f, seed);
            } else {
                String prefix = impact ? "grenade.impact_explosion_" : "grenade.explosion_";
                String event = prefix + (indoors ? "indoor" : LEGACY_LAYERS[(int)(distance / 20)]);
                play(level, player, target, ear, origin, EXPLOSION_RANGE, distance, 1f, 1f, event);
            }
        }
    }

    static void burst(ServerLevel level, Vec3 origin, double range, float gain, float pitch, String open, String room) {
        String event = room != null && indoors(level, origin) ? room : open;
        for (var player : level.players()) {
            var listener = listener(player);
            var ear = listener.getEyePosition();
            double distance = ear.distanceTo(origin);
            if (distance < range) play(level, player, listener, ear, origin, range, distance, gain, pitch, event);
        }
    }

    static Entity listener(ServerPlayer player) {
        var target = player.getCamera();
        return target != null && target.level() == player.level() ? target : player;
    }

    private static void play(ServerLevel level, ServerPlayer player, Entity listener, Vec3 ear, Vec3 origin,
                             double range, double distance, float scale, float pitch, String event) {
        double normalized = distance / range;
        float volume = (float) (scale * (1 - normalized * normalized));
        var hit = level.clip(new ClipContext(ear, origin.add(0, .08, 0), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, listener));
        if (hit.getType() == HitResult.Type.BLOCK && hit.getLocation().distanceToSqr(origin) > .12
                && level.getBlockState(hit.getBlockPos()).isSolidRender(level, hit.getBlockPos())) volume *= .65f;
        if (volume >= .01f) GrenadeManager.playCs2For(player, level, origin, event, volume, pitch);
    }

    private static boolean indoors(ServerLevel level, Vec3 origin) {
        var at = BlockPos.containing(origin.add(0, .4, 0));
        return roof(level, at) && (roof(level, at.east(2)) || roof(level, at.south(2)))
                && (roof(level, at.west(2)) || roof(level, at.north(2)));
    }

    private static boolean nearHardSurface(ServerLevel level, Vec3 origin) {
        var center = BlockPos.containing(origin);
        for (var pos : BlockPos.betweenClosed(center.offset(-1, -1, -1), center.offset(1, 1, 1))) {
            if (!level.hasChunkAt(pos) || Vec3.atCenterOf(pos).distanceToSqr(origin) > 2.25) continue;
            var block = level.getBlockState(pos);
            if (!block.isSolidRender(level, pos)) continue;
            var sound = block.getSoundType();
            if (sound == net.minecraft.world.level.block.SoundType.STONE
                    || sound == net.minecraft.world.level.block.SoundType.DEEPSLATE
                    || sound == net.minecraft.world.level.block.SoundType.TUFF) return true;
        }
        return false;
    }

    private static boolean roof(ServerLevel level, BlockPos at) {
        if (!level.hasChunkAt(at)) return false;
        for (int dy = 1; dy <= 8; dy++) {
            var roof = at.above(dy);
            if (level.getBlockState(roof).isSolidRender(level, roof)) return true;
        }
        return false;
    }
}
