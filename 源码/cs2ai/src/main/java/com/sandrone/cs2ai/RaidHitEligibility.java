package com.sandrone.cs2ai;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.projectile.Projectile;

/** Player hits on an existing Icebreaker unit use the unit's own squad, independent of zone activation. */
record RaidHitEligibility(boolean standingMember, boolean sameLevel, boolean connected,
                          boolean creative, boolean paused) {
    boolean allowed() {
        return standingMember && sameLevel && connected && !creative && !paused;
    }

    static boolean accepts(TrainingBot victim, ServerPlayer player) {
        // Authored expeditions still require the original zone and bounds.
        if (victim.raidMatch == null) return victim.raid.accepts(player);
        return new RaidHitEligibility(victim.raidMatch.participating(player), player.level() == victim.level(),
                !player.isRemoved() && !player.hasDisconnected(), player.isCreative(), victim.raidMatch.paused()).allowed();
    }

    static boolean icebreakerDamage(TrainingBot victim, DamageSource source) {
        if (source.getEntity() instanceof ServerPlayer player) return accepts(victim, player);
        if (source.getDirectEntity() instanceof ServerPlayer player) return accepts(victim, player);
        if (source.getDirectEntity() instanceof Projectile projectile && projectile.getOwner() instanceof ServerPlayer player)
            return accepts(victim, player);
        // Environmental damage follows the existing reconnect pause.
        return !victim.raidMatch.paused();
    }
}
