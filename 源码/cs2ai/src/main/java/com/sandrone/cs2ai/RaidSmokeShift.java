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
                    || inCloud(level, end) || occupied(bot, peers, start, end)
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

    // Check the swept lane, not just the landing point. A bot already touching a
    // teammate may still sidestep out of the overlap.
    static boolean crosses(Vec3 from, Vec3 end, Vec3 ally) {
        if (ally.distanceToSqr(end) < 1) return true;
        double dx = end.x - from.x, dz = end.z - from.z;
        double length2 = dx * dx + dz * dz;
        double dot = (ally.x - from.x) * dx + (ally.z - from.z) * dz;
        if (dot <= 0 || dot >= length2) return false;
        double t = dot / length2;
        return ally.distanceToSqr(from.x + dx * t, from.y, from.z + dz * t) < .7 * .7;
    }

    private static boolean occupied(TrainingBot bot, List<TrainingBot> peers, Vec3 from, Vec3 end) {
        for (var peer : peers) {
            if (peer == bot || peer.raidMatch != bot.raidMatch || !peer.isAlive()) continue;
            if (crosses(from, end, peer.position())) return true;
            var planned = peer.raid == null ? null : peer.raid.suppression.reservedStep();
            if (planned != null && crosses(from, end, planned)) return true;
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

    static boolean step(TrainingBot bot, List<TrainingBot> peers, Vec3 end, Vec3 axis, int now) {
        Vec3 feet = bot.position();
        Vec3 delta = end.subtract(feet).multiply(1, 0, 1);
        var level = (ServerLevel) bot.level();
        RaidMovement.brake(bot);
        if (!RaidMovement.sameFloor(feet, end) || delta.lengthSqr() <= .01 || delta.lengthSqr() > 25
                || bot.raid.dangerous(end, now) || inCloud(level, end)) return false;
        var squad = bot.raidMatch.squads.get(bot.raid.zoneId);
        if ((squad != null && squad.occupied(bot.getUUID(), end)) || occupied(bot, peers, feet, end)) return false;
        Vec3 step = delta.normalize().scale(Math.min(delta.length(), RaidMovement.directSpeed(bot, .26) * bot.postureMovement(now)));
        Vec3 next = feet.add(step);
        if (!RaidMovement.clear(bot, next) || bot.raid.dangerous(next, now)
                || inCloud(level, next) && !inCloud(level, feet)) return false;
        bot.setDeltaMovement(step.x, bot.getDeltaMovement().y, step.z);
        bot.brain.turnToward(bot.getEyePosition().add(axis.scale(10)));
        bot.aimWeapon(true, now);
        return true;
    }
}
