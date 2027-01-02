package com.sandrone.cs2grenade;

import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

final class GrenadeAudio {
    private static final String[] LEGACY_LAYERS = {"close", "far", "distant"};

    private GrenadeAudio() {}

    static void flash(ServerLevel level, Vec3 origin, ResourceLocation type, Map<UUID, Double> flashed) {
        var profile = GrenadeAudioConfig.get("flash", type);
        if (!profile.enabled()) return;
        long seed = level.getRandom().nextLong();
        String event = indoors(level, origin) ? "flash.burst_indoor" : "flash.burst";
        for (var player : level.players()) {
            var ear = listener(player).getEyePosition();
            double distance = ear.distanceTo(origin);
            float sensitivity = (float) (1 - .65 * Math.min(1, flashed.getOrDefault(player.getUUID(), 0.0)));
            float pitch = (float) (1.08 - .12 * Math.min(distance / profile.range(), 1));
            play(level, player, ear, origin, profile, distance, sensitivity, pitch, event, seed, false);
        }
    }

    static void explosion(ServerLevel level, Vec3 origin, ResourceLocation type, boolean impact) {
        var profile = GrenadeAudioConfig.get(impact ? "impact" : "he", type);
        if (!profile.enabled()) return;
        boolean indoor = indoors(level, origin);
        boolean stone = !impact && nearHardSurface(level, origin);
        long seed = level.getRandom().nextLong();
        String prefix = impact ? "grenade.impact_explosion_" : "grenade.explosion_";
        for (var player : level.players()) {
            var ear = listener(player).getEyePosition();
            double distance = ear.distanceTo(origin);
            // 与塔科夫一致：只给基准音量，距离衰减交给音频引擎的 rolloff，不做射线遮挡衰减。
            float volume = 1f;
            int band = profile.band(distance);
            String event = prefix + (indoor ? "indoor" : LEGACY_LAYERS[band]);
            if (GrenadeSoundPayload.send(player, event, origin, volume, 1f, seed, profile, stone)) continue;
            if (!indoor && blendLegacy(player, origin, profile, distance, volume, prefix, seed)) continue;
            GrenadeManager.playCs2ForRange(player, origin, event, volume, 1f, seed, profile.range());
        }
    }

    private static boolean blendLegacy(ServerPlayer player, Vec3 origin, GrenadeAudioConfig.Profile profile,
                                       double distance, float volume, String prefix, long seed) {
        for (int lower = 0; lower < 2; lower++) {
            float boundary = lower == 0 ? profile.near() : profile.far();
            float width = lower == 0 ? profile.nearTransition() : profile.farTransition();
            float half = width * .5f;
            if (half <= 0 || Math.abs(distance - boundary) >= half) continue;
            float upper = (float)((distance - boundary + half) / width);
            GrenadeManager.playCs2For(player, origin, prefix + LEGACY_LAYERS[lower], volume * (1 - upper), 1f, seed);
            GrenadeManager.playCs2For(player, origin, prefix + LEGACY_LAYERS[lower + 1], volume * upper, 1f, seed);
            return true;
        }
        return false;
    }

    static void burst(ServerLevel level, Vec3 origin, GrenadeAudioConfig.Profile profile,
                      float gain, float pitch, String event) {
        if (!profile.enabled()) return;
        long seed = level.getRandom().nextLong();
        var vanilla = event.startsWith("minecraft:")
                ? Holder.direct(SoundEvent.createVariableRangeEvent(ResourceLocation.parse(event))) : null;
        for (var player : level.players()) {
            var listener = listener(player);
            var ear = listener.getEyePosition();
            double distance = ear.distanceTo(origin);
            if (vanilla != null) {
                float volume = volume(level, listener, ear, origin, profile.attenuation(distance) * gain);
                if (volume <= 0 || player.connection == null) continue;
                player.connection.send(new ClientboundSoundPacket(vanilla, SoundSource.BLOCKS,
                        origin.x, origin.y, origin.z, volume, pitch, seed));
                continue;
            }
            play(level, player, ear, origin, profile, distance, gain, pitch, event, seed, false);
        }
    }

    static void smokeHiss(ServerPlayer player, ServerLevel level, Vec3 origin, GrenadeAudioConfig.Profile profile,
                          float gain, String event) {
        if (listener(player).getEyePosition().distanceTo(origin) > profile.range()) return;
        long seed = level.getRandom().nextLong();
        if (!GrenadeSoundPayload.send(player, event, origin, gain, 1f, seed, profile, false)) {
            GrenadeManager.playCs2ForRange(player, origin, event, gain, 1f, seed, profile.range());
        }
    }

    static Entity listener(ServerPlayer player) {
        var target = player.getCamera();
        return target != null && target.level() == player.level() ? target : player;
    }

    private static void play(ServerLevel level, ServerPlayer player, Vec3 ear, Vec3 origin,
                             GrenadeAudioConfig.Profile profile, double distance, float scale, float pitch, String event,
                             long seed, boolean stone) {
        float volume = volume(level, listener(player), ear, origin, profile.attenuation(distance) * scale);
        if (volume <= 0) return;
        if (!GrenadeSoundPayload.send(player, event, origin, volume, pitch, seed, profile, stone)) {
            GrenadeManager.playCs2For(player, origin, event, volume, pitch, seed);
        }
    }

    private static float volume(ServerLevel level, Entity listener, Vec3 ear, Vec3 origin, float dry) {
        if (dry <= 0) return 0;
        var direction = origin.subtract(ear);
        if (direction.lengthSqr() < 1e-6) return dry;
        var unit = direction.normalize();
        var right = unit.cross(new Vec3(0, 1, 0));
        if (right.lengthSqr() < 1e-6) right = unit.cross(new Vec3(1, 0, 0));
        right = right.normalize();
        var up = right.cross(unit).normalize();
        int blocked = 0;
        for (int i = 0; i < 5; i++) {
            double side = switch (i) { case 1 -> .35; case 2 -> -.35; default -> 0; };
            double rise = switch (i) { case 3 -> .35; case 4 -> -.35; default -> 0; };
            var end = origin.add(right.scale(side)).add(up.scale(rise)).add(0, .08, 0);
            var hit = level.clip(new ClipContext(ear, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, listener));
            if (hit.getType() == HitResult.Type.BLOCK && hit.getLocation().distanceToSqr(end) > .12
                    && level.getBlockState(hit.getBlockPos()).isSolidRender(level, hit.getBlockPos())) blocked++;
        }
        // 只有部分射线被挡时只做轻微衰减，避免露头也被当成完全遮挡。
        return dry * (1f - .3f * blocked / 5f);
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
