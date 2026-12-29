package com.sandrone.cs2ai;

import java.util.List;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

/** A short reaction to the impact vector. No shooter position or new visual samples. */
final class FoxShelter {
    private Vec3 point, threat;
    private UUID attacker;
    private int expires, nextProbe;

    void clear() {
        point = threat = null;
        attacker = null;
        expires = 0;
    }

    void forget(UUID id) {
        if (id.equals(attacker)) clear();
    }

    boolean react(TrainingBot bot, RaidContacts.Fix hit, int now) {
        if (now >= expires) clear();
        if (hit != null && hit.fresh(now, 12) && now >= nextProbe && point == null && bot.onGround()) {
            var work = bot.brain.work();
            if (!work.raidPost.take(bot.getUUID(), now)) return false;
            long started = work.measure();
            try {
                point = FoxPosition.shelter(bot, hit.point(), now);
            } finally {
                work.raidPost.finish(started);
            }
            nextProbe = now + 20;
            if (point == null) return false;
            attacker = hit.player();
            threat = hit.point();
            expires = now + 36;
            bot.raid.tactics.release();
            bot.brain.trace(now, "raid_shelter", bot.position().distanceToSqr(point) < .01 ? "hold" : "move", point);
        }
        if (point == null) return false;
        if (!RaidMovement.sameFloor(bot.position(), point) || bot.raid.dangerous(point, now)
                || !RaidMovement.clear(bot, point) || !RaidMovement.concealed(bot, point, threat)) {
            clear();
            RaidMovement.brake(bot);
            return false;
        }
        var move = RaidMovement.approach(bot, point, .30, now);
        if (move == RaidMovement.Move.BLOCKED) {
            clear();
            return false;
        }
        if (move == RaidMovement.Move.ARRIVED) bot.reloadIfNeeded(now, true);
        bot.brain.turnToward(threat.add(0, 1.2, 0));
        bot.aimWeapon(!bot.isReloading() && !bot.emptyMagazine(), now);
        return true;
    }

    record Inspector(TrainingBot bot, Vec3 end) {}

    static Inspector assign(TrainingBot dead, List<TrainingBot> peers, Vec3 origin, int now) {
        // Pick one free survivor once, when the death is broadcast. Never send Wedge to the body.
        int available = 0;
        var candidates = new java.util.ArrayList<TrainingBot>();
        for (var unit : peers) {
            if (unit == dead || !unit.isAlive() || !dead.raid.sameZone(unit) || !unit.raid.role.blackFox()
                    || !unit.raid.freeToFlank(now) || unit.raid.busyAfterLoss(now)) continue;
            ++available;
            if (unit.raid.role == BotRole.WEDGE || unit.getHealth() <= .48f * unit.getMaxHealth()
                    || !RaidMovement.sameFloor(unit.position(), origin)) continue;
            candidates.add(unit);
        }
        if (available < 2) return null;
        candidates.sort(java.util.Comparator.comparingDouble(unit -> unit.distanceToSqr(origin)));
        for (var unit : candidates) {
            Vec3 end = FoxPosition.inspect(unit, origin, now);
            if (end != null) return new Inspector(unit, end);
        }
        return null;
    }
}
