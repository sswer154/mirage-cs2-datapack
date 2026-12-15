package com.sandrone.cs2ai;

import com.sandrone.cs2grenade.GrenadeManager;
import com.sandrone.cs2grenade.GrenadeManager.BotThreat;
import java.util.List;
import java.util.UUID;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

/** Delayed raid HE only. Both the live projectile and the predicted landing
 * count, including when the bot has no current combat target. */
final class GrenadeEvade {
    private UUID danger;
    private Vec3 destination;
    private int replanAt;
    private int runUntil;

    boolean tick(TrainingBot bot, String zone, int now) {
        var threats = GrenadeManager.raidThreats((ServerLevel) bot.level());
        Vec3 start = bot.position();
        BotThreat nearest = null;
        double best = Double.MAX_VALUE;
        for (var threat : threats) {
            double d = distance(start, threat);
            if (d <= threat.radius() && d < best) {
                nearest = threat;
                best = d;
            }
        }
        if (nearest == null && (danger == null || now >= runUntil)) {
            danger = null;
            destination = null;
            return false;
        }
        if (nearest != null) {
            if (!nearest.id().equals(danger)) {
                if (danger == null) {
                    if (bot.raid != null) BotVoice.emit(bot, zone, BotVoice.grenadeEvadeCue(bot.raid.role));
                    bot.brain.trace(now, "grenade_evade", zone, nearest.position());
                }
                danger = nearest.id();
                replanAt = now;
                runUntil = now + 12;
            }
            if (now >= replanAt) {
                destination = escape(bot, nearest, threats);
                replanAt = now + 5;
            }
        }
        bot.cancelMedical(now);
        bot.cancelBackpackUse();
        bot.sprint(true, now);
        if (destination == null) RaidMovement.brake(bot);
        else if (RaidMovement.approach(bot, destination, .36, now) != RaidMovement.Move.MOVING) replanAt = now;
        return true;
    }

    private static double distance(Vec3 pos, BotThreat threat) {
        return Math.min(pos.distanceTo(threat.position()), pos.distanceTo(threat.projectile()));
    }

    private static Vec3 escape(TrainingBot bot, BotThreat threat, List<BotThreat> threats) {
        Vec3 start = bot.position();
        Vec3 source = start.distanceToSqr(threat.position()) <= start.distanceToSqr(threat.projectile())
                ? threat.position() : threat.projectile();
        Vec3 away = RaidMovement.horizontal(start.subtract(source));
        Vec3 side = RaidMovement.side(away);
        double best = distance(start, threat);
        Vec3 choice = null;
        for (Vec3 heading : List.of(away, away.add(side).normalize(), away.subtract(side).normalize(), side, side.reverse())) {
            Vec3 point = start;
            for (int i = 1; i <= 22; i++) {
                Vec3 next = start.add(heading.scale(i * .30));
                if (!RaidMovement.clear(bot, next)) break;
                point = next;
            }
            if (point == start) continue;
            double score = Double.MAX_VALUE;
            for (var other : threats) score = Math.min(score, distance(point, other));
            if (!bot.brain.blocksClear(threat.position().add(0, .2, 0), point.add(0, .9, 0))) score += 3;
            if (score > best) {
                best = score;
                choice = point;
            }
        }
        return choice;
    }
}
