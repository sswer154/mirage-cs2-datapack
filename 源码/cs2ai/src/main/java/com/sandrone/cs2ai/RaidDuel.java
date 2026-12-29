package com.sandrone.cs2ai;

import java.util.List;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

/** Bot engagements use their own visual warm-up and never alter the player's aim or retaliation clock. */
final class RaidDuel {
    private UUID opponent;
    private int since, last, nextCheck;

    void reset() {
        opponent = null;
        nextCheck = 0;
    }

    private boolean visible(TrainingBot bot, TrainingBot other, double limit) {
        if (other == bot || !bot.raid.accepts(other) || bot.distanceToSqr(other) > limit) return false;
        var point = other.getBoundingBox().getCenter();
        return bot.getLookAngle().dot(point.subtract(bot.getEyePosition()).normalize()) >= bot.raid.role.fovCos
                && bot.raid.clear(point);
    }

    boolean tick(TrainingBot bot, List<TrainingBot> peers, double rangeSquared, int now) {
        if (bot.isNoAi() || bot.committedTreatment()) {
            reset();
            return false;
        }
        if (opponent == null && now < nextCheck) return false;
        TrainingBot enemy = null;
        if (opponent != null) {
            for (var other : peers) {
                if (opponent.equals(other.getUUID()) && visible(bot, other, rangeSquared)) {
                    enemy = other;
                    break;
                }
            }
        }
        if (enemy == null) {
            opponent = null;
            if (now < nextCheck) return false;
            nextCheck = now + 6 + (bot.getId() & 3);
            double nearest = rangeSquared;
            for (var other : peers) {
                if (visible(bot, other, nearest)) {
                    enemy = other;
                    nearest = bot.distanceToSqr(other);
                }
            }
            if (enemy == null) return false;
            opponent = enemy.getUUID();
            since = now;
            bot.brain.trace(now, "raid_enemy", enemy.raid.faction.name(), enemy.position());
        }
        if (last != now - 1) since = now;
        last = now;
        Vec3 end = enemy.getBoundingBox().getCenter();
        RaidMovement.brake(bot);
        boolean aligned = bot.brain.turnToward(end);
        bot.reloadIfNeeded(now, bot.emptyMagazine());
        bot.aimWeapon(!bot.isReloading(), now);
        if (!aligned || bot.isReloading() || bot.emptyMagazine() || now - since < 16
                || !bot.raid.weaponReady(now)) return true;
        var from = bot.getEyePosition();
        for (var other : peers) {
            if (other == bot || other == enemy || !other.isAlive() || other.level() != bot.level()) continue;
            if (RaidSuppression.blocks(other.getBoundingBox(), from, end)) return true;
        }
        for (var player : bot.level().players()) {
            if (player.isAlive() && !player.isSpectator() && RaidSuppression.blocks(player.getBoundingBox(), from, end))
                return true;
        }
        var id = bot.getUUID();
        var lane = bot.raidMatch.pairs.team(id);
        var orders = bot.raidMatch.orders(bot.raid.zoneId);
        boolean fox = bot.raid.role.blackFox();
        boolean wedge = bot.raid.role == BotRole.WEDGE;
        if (fox && !orders.permit(lane, id, now, wedge)) return true;
        if (bot.raid.fireAtBot(enemy, end, now) && fox) orders.fired(lane, id, now, 4, wedge);
        return true;
    }
}
