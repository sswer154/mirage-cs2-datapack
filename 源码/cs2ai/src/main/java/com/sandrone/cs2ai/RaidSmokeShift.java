package com.sandrone.cs2ai;

import com.sandrone.cs2grenade.GrenadeManager;
import java.util.List;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

/** A single short lateral leg. No navigation fallback, door interaction or blind push. */
final class RaidSmokeShift {
    private RaidSmokeShift() {}
    private static final double[] OFFSETS = {2, -2, 3, -3, 4, -4};

    private static boolean inCloud(ServerLevel level, Vec3 point) {
        return GrenadeManager.insideSmoke(level, point.add(0, .9, 0))
                || GrenadeManager.insideSmoke(level, point.add(0, 1.5, 0));
    }

    static Vec3 choose(TrainingBot bot, List<TrainingBot> peers, Vec3 axis, boolean flank, double flankSide, int now) {
        Vec3 start = bot.position();
        Vec3 forward = RaidMovement.horizontal(axis);
        Vec3 side = RaidMovement.side(forward);
        if (flankSide == 0 && bot.getRandom().nextBoolean()) side = side.scale(-1);
        var level = (ServerLevel) bot.level();
        var board = bot.raidMatch.squads.get(bot.raid.zoneId);
        boolean inside = inCloud(level, start);
        Vec3 fallback = null;
        // The virtual observation is fixed by the incoming bearing. Never sample the attacker's feet.
        Vec3 threat = start.add(forward.scale(10));
        for (double offset : OFFSETS) {
            // A supporting unit widens its angle instead of walking across the muzzle.
            if (offset * flankSide < 0) continue;
            Vec3 end = start.add(side.scale(offset));
            if (bot.brain.wasRejected(end, now) || bot.raid.dangerous(end, now)
                    || board != null && board.occupied(bot.getUUID(), end)
                    || inCloud(level, end) || occupied(bot, peers, end)
                    || !RaidMovement.lane(bot, start, end) || !smokeLane(level, start, end, inside)) continue;
            if (!flank && RaidMovement.concealed(bot, end, threat)) return end;
            if (flank) {
                var eye = end.add(0, bot.getEyeHeight(), 0);
                var watch = threat.add(0, 1.4, 0);
                if (bot.brain.blocksClear(eye, watch) && !GrenadeManager.isRayOccludedBySmoke(level, eye, watch))
                    return end;
            }
            if (fallback == null || flank) fallback = end;
        }
        return fallback;
    }

    private static boolean occupied(TrainingBot bot, List<TrainingBot> peers, Vec3 end) {
        for (var peer : peers) {
            if (peer != bot && peer.raidMatch == bot.raidMatch && peer.isAlive() && peer.distanceToSqr(end) < 1) return true;
        }
        return false;
    }

    // A bot already enveloped by gas can leave it, but cannot go back through the cloud.
    private static boolean smokeLane(ServerLevel level, Vec3 start, Vec3 end, boolean inside) {
        int samples = (int) Math.ceil(start.distanceTo(end) / .3);
        for (int i = 1; i <= samples; i++) {
            boolean next = inCloud(level, start.lerp(end, i / (double) samples));
            if (next && !inside) return false;
            inside = next;
        }
        return true;
    }

    static boolean step(TrainingBot bot, Vec3 end, Vec3 axis, int now) {
        Vec3 feet = bot.position();
        Vec3 delta = end.subtract(feet).multiply(1, 0, 1);
        var level = (ServerLevel) bot.level();
        RaidMovement.brake(bot);
        if (!RaidMovement.sameFloor(feet, end) || delta.lengthSqr() <= .01 || delta.lengthSqr() > 25
                || bot.raid.dangerous(end, now) || inCloud(level, end)) return false;
        Vec3 step = delta.normalize().scale(Math.min(delta.length(), .26 * bot.postureMovement(now)));
        Vec3 next = feet.add(step);
        if (!RaidMovement.clear(bot, next) || bot.raid.dangerous(next, now)
                || inCloud(level, next) && !inCloud(level, feet)) return false;
        bot.setDeltaMovement(step.x, bot.getDeltaMovement().y, step.z);
        bot.brain.turnToward(bot.getEyePosition().add(axis.scale(10)));
        bot.aimWeapon(true, now);
        return true;
    }
}
