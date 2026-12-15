package com.sandrone.cs2fairplay.mixin;

import com.sandrone.cs2fairplay.ActivityTeams;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.scores.ScoreboardSaveData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Keep the original assignment in the same world snapshot as the temporary scoreboard team. */
@Mixin(ScoreboardSaveData.class)
abstract class ActivityTeamDataMixin implements ActivityTeams.Store {
    @Unique private static final String cs2fairplay$KEY = "cs2fairplay:activity_teams";
    @Unique private CompoundTag cs2fairplay$history = new CompoundTag();

    @Override public CompoundTag cs2fairplay$activityTeams() {
        return cs2fairplay$history;
    }

    @Inject(method = "load", at = @At("RETURN"))
    private void cs2fairplay$loadTeams(CompoundTag root, HolderLookup.Provider registries,
                                        CallbackInfoReturnable<ScoreboardSaveData> result) {
        cs2fairplay$history = root.getCompound(cs2fairplay$KEY).copy();
    }

    @Inject(method = "save", at = @At("RETURN"))
    private void cs2fairplay$saveTeams(CompoundTag root, HolderLookup.Provider registries,
                                        CallbackInfoReturnable<CompoundTag> result) {
        if (!cs2fairplay$history.isEmpty()) result.getReturnValue().put(cs2fairplay$KEY, cs2fairplay$history.copy());
        else result.getReturnValue().remove(cs2fairplay$KEY);
    }
}
