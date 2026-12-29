package com.sandrone.cs2ai.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.sandrone.cs2ai.RaidReturn;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.storage.PlayerDataStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Reject an incomplete raid receipt before vanilla writes the temporary player file. */
@Mixin(PlayerDataStorage.class)
public abstract class RaidReturnDataMixin {
    @ModifyExpressionValue(method = "save", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/player/Player;saveWithoutId(Lnet/minecraft/nbt/CompoundTag;)Lnet/minecraft/nbt/CompoundTag;"))
    private CompoundTag cs2ai$verifyReturn(CompoundTag payload, Player player) {
        RaidReturn.checkPayload(player, payload);
        return payload;
    }
}
