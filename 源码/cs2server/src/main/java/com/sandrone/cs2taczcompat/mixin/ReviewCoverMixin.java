package com.sandrone.cs2taczcompat.mixin;

import com.google.gson.Gson;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.sandrone.cs2taczcompat.CoverAudit;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/** Attach verified hits to the same sealed screening report. Do not alter vision or smoke/snap checks. */
@Pseudo
@Mixin(targets = "com.sandrone.cs2fairplay.ReviewScreening", remap = false)
abstract class ReviewCoverMixin {
    @Unique private final CoverAudit cs2cover$audit = new CoverAudit();

    @ModifyExpressionValue(method = "recordGunHit", at = @At(value = "INVOKE",
            target = "Lcom/sandrone/cs2fairplay/OccludedTracking;solidWallBetween(Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec3;Z)Z"), require = 0)
    private boolean cs2cover$record(boolean occluded, MinecraftServer server, ServerPlayer shooter, ServerPlayer victim,
                                     int auditTick, int gameTick, int round, String weapon) {
        return !cs2cover$audit.record(shooter, victim, auditTick, round, weapon) && occluded;
    }

    @WrapOperation(method = "write", at = @At(value = "INVOKE",
            target = "Lcom/google/gson/Gson;toJson(Ljava/lang/Object;)Ljava/lang/String;"), require = 0)
    private String cs2cover$report(Gson gson, Object report, Operation<String> original) {
        if (cs2cover$audit.empty()) return original.call(gson, report);
        var json = gson.toJsonTree(report).getAsJsonObject();
        json.add("penetration", gson.toJsonTree(cs2cover$audit));
        return original.call(gson, json);
    }
}
