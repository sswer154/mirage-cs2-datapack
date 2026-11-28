package com.sandrone.cs2fairplay.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.sandrone.cs2fairplay.MatchFairPlay;
import java.util.Arrays;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageEffects;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ServerLevel.class)
abstract class SpectatorHurtSoundMixin {
    @WrapOperation(method = "playSeededSound(Lnet/minecraft/world/entity/player/Player;DDDLnet/minecraft/core/Holder;Lnet/minecraft/sounds/SoundSource;FFJ)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/server/players/PlayerList;broadcast(Lnet/minecraft/world/entity/player/Player;DDDDLnet/minecraft/resources/ResourceKey;Lnet/minecraft/network/protocol/Packet;)V"))
    private void cs2fairplay$sendHurtSoundToCamera(PlayerList players, Player origin, double x, double y, double z,
                                                  double range, ResourceKey<Level> dimension, Packet<?> packet,
                                                  Operation<Void> original) {
        original.call(players, origin, x, y, z, range, dimension, packet);
        if (!(origin instanceof ServerPlayer target) || !(packet instanceof ClientboundSoundPacket sound)
                || sound.getSource() != SoundSource.PLAYERS || target.distanceToSqr(x, y, z) != 0
                || !Arrays.stream(DamageEffects.values()).anyMatch(effect -> effect.sound() == sound.getSound().value())) {
            return;
        }
        double rangeSquared = range * range;
        for (var viewer : players.getPlayers()) {
            if (viewer.level().dimension() == dimension && viewer.distanceToSqr(x, y, z) >= rangeSquared
                    && MatchFairPlay.isWatchingPlayer(viewer, target)) {
                viewer.connection.send(packet);
            }
        }
    }
}
