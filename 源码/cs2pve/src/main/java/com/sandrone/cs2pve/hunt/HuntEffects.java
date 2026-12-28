package com.sandrone.cs2pve.hunt;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;

/** Keep the original spatial falloff without broadcasting Hunt effects to bystanders. */
final class HuntEffects {
    static void sound(HuntSession session, BlockPos pos, SoundEvent sound, SoundSource source, float volume, float pitch) {
        Vec3 center = Vec3.atCenterOf(pos);
        double radius = sound.getRange(volume);
        var packet = new ClientboundSoundPacket(BuiltInRegistries.SOUND_EVENT.wrapAsHolder(sound),
                source, center.x, center.y, center.z, volume, pitch, session.level.getRandom().nextLong());
        for (var player : session.onlineMembers()) {
            if (HuntBossWire.connected(player) && player.level() == session.level
                    && player.position().distanceToSqr(center) < radius * radius) {
                player.connection.send(packet);
            }
        }
    }

    static <T extends ParticleOptions> void particles(HuntSession session, T options, double x, double y, double z,
                                                     int count, double dx, double dy, double dz, double speed) {
        for (var player : session.onlineMembers()) {
            if (HuntBossWire.connected(player)) {
                session.level.sendParticles(player, options, false, x, y, z, count, dx, dy, dz, speed);
            }
        }
    }

    private HuntEffects() {}
}
