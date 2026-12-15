package com.sandrone.cs2ai;

import com.sandrone.cs2ai.mixin.RaidBulletAccess;
import com.tacz.guns.api.event.common.EntityHurtByGunEvent;
import com.tacz.guns.api.event.common.GunDamageSourcePart;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.fml.LogicalSide;

/** Apply the cap once before TaCZ splits a hit into armored and piercing portions. */
record RaidDamage(double head, double penetration, double highPen, double outgoing, double cap) {
    static RaidDamage read(CompoundTag tag, BotRole role) {
        return new RaidDamage(value(tag, "headMultiplier", 4, 1, 8),
                value(tag, "penetrationBonus", .65, 0, 2),
                value(tag, "highPenThreshold", .29, .01, 1),
                value(tag, "damageScale", role.damage, 0, 2),
                value(tag, "shotCap", role.cap, 1, role.cap));
    }

    private static double value(CompoundTag tag, String key, double fallback, double min, double max) {
        double v = tag.getDouble(key);
        return !tag.contains(key, 99) || !Double.isFinite(v) ? fallback : Math.clamp(v, min, max);
    }

    double playerDamage(double base, double ap, boolean headshot) {
        double amount = base * (1 + penetration * ap);
        if (!headshot) return amount;
        double critical = amount * head;
        // A full-power penetrating round has a bounded headshot band. No pellet amplification.
        return ap >= highPen && base >= 4 ? Math.clamp(critical, 32.01, 48) : critical;
    }

    static void onHit(EntityHurtByGunEvent.Pre hit) {
        if (hit.getLogicalSide() != LogicalSide.SERVER || hit.isCanceled()) return;
        if (hit.getAttacker() instanceof TrainingBot bot && bot.raid != null
                && hit.getHurtEntity() instanceof ServerPlayer player) {
            var raid = bot.raid;
            if (!raid.accepts(player) || hit.getBullet() == null
                    || hit.getBullet().getPersistentData().getBoolean("cs2ai_air")) {
                hit.setCanceled(true);
                return;
            }
            double total = hit.getBaseAmount() * (hit.isHeadShot() ? hit.getHeadshotMultiplier() : 1);
            int shot = hit.getBullet().getPersistentData().getInt("cs2ai_tick");
            double bounded = raid.limit(player, shot, total);
            if (bounded <= 0) {
                hit.setCanceled(true);
                return;
            }
            hit.setBaseAmount((float) bounded);
            hit.setHeadshotMultiplier(1);
        } else if (hit.getAttacker() instanceof ServerPlayer player
                && hit.getHurtEntity() instanceof TrainingBot bot && bot.raid != null) {
            if (!bot.raid.accepts(player)) {
                hit.setCanceled(true);
                return;
            }
            var rules = bot.raid.damage;
            float ap = hit.getBullet() instanceof RaidBulletAccess b ? b.cs2ai$penetration() : 0;
            boolean high = hit.isHeadShot() && ap >= rules.highPen && hit.getBaseAmount() >= 4;
            if (high) hit.setDamageSource(GunDamageSourcePart.NON_ARMOR_PIERCING,
                    hit.getDamageSource(GunDamageSourcePart.ARMOR_PIERCING));
            hit.setBaseAmount((float) rules.playerDamage(hit.getBaseAmount(), ap, hit.isHeadShot()));
            hit.setHeadshotMultiplier(1);
        }
    }
}
