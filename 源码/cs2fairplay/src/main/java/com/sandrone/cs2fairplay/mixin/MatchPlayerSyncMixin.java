package com.sandrone.cs2fairplay.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.sandrone.cs2fairplay.MatchFairPlay;
import net.minecraft.server.level.ServerEntity;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Upgrades active Bomb/DM participant position sync from vanilla 10 Hz (2 ticks) to 20 Hz (1 tick),
 * preserving idle deduplication, relative delta encoding, interpolation and anti-wallhack visibility (#1251).
 */
@Mixin(ServerEntity.class)
abstract class MatchPlayerSyncMixin {
    @Shadow @Final private Entity entity;

    @ModifyExpressionValue(method = "sendChanges", at = @At(value = "FIELD",
            target = "Lnet/minecraft/server/level/ServerEntity;updateInterval:I", opcode = Opcodes.GETFIELD))
    private int cs2fairplay$matchPlayerInterval(int original) {
        return entity instanceof ServerPlayer player && MatchFairPlay.highRatePlayerSync(player) ? 1 : original;
    }
}
