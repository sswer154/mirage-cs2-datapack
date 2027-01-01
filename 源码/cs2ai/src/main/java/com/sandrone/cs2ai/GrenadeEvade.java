package com.sandrone.cs2ai;

import com.sandrone.cs2grenade.GrenadeManager;
import com.sandrone.cs2grenade.GrenadeManager.BotThreat;
import java.util.List;
import java.util.UUID;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

/** HE always takes priority. Flash reactions require visual or audible evidence. */
final class GrenadeEvade {
    private UUID danger;
    private Vec3 destination;
    private int replanAt;
    private int runUntil;
    private Vec3 flashOrigin, shelter, blindGoal;
    private int flashUntil, blindReplan;

    void flashed(Vec3 point, int now) {
        flashOrigin = point;
        flashUntil = now + 120;
        blindGoal = null;
        blindReplan = now;
    }

    static void faceAway(TrainingBot bot, Vec3 source) {
        Vec3 away = RaidMovement.horizontal(bot.position().subtract(source));
        float yaw = (float) Math.toDegrees(Math.atan2(-away.x, away.z));
        bot.setYRot(yaw);
        bot.setYHeadRot(yaw);
        bot.setXRot(0);
    }

    private static Vec3 retreat(TrainingBot bot, Vec3 source, Vec3 hide, int steps, boolean coverOnly) {
        Vec3 start = bot.position();
        if (!bot.brain.blocksClear(bot.getEyePosition(), source)) return start;
        if (hide != null && start.distanceToSqr(hide) <= steps * steps * .09
                && RaidMovement.lane(bot, start, hide)
                && !bot.brain.blocksClear(hide.add(0, bot.getEyeHeight(), 0), source)) return hide;
        Vec3 away = RaidMovement.horizontal(start.subtract(source));
        Vec3 side = RaidMovement.side(away);
        Vec3 fallback = null;
        double best = start.distanceToSqr(source);
        for (var heading : List.of(away, side, side.reverse(), away.add(side).normalize(), away.subtract(side).normalize())) {
            for (int i = 1; i <= steps; i++) {
                Vec3 point = start.add(heading.scale(i * .30));
                if (!RaidMovement.clear(bot, point)) break;
                if (!bot.brain.blocksClear(point.add(0, bot.getEyeHeight(), 0), source)) return point;
                if (!coverOnly && point.distanceToSqr(source) > best) {
                    best = point.distanceToSqr(source);
                    fallback = point;
                }
            }
        }
        return fallback;
    }

    void blinded(TrainingBot bot, Vec3 threat, int now) {
        Vec3 source = now < flashUntil ? flashOrigin : null;
        if (source == null && threat != null) source = threat.add(0, 1.5, 0);
        if (source == null) source = bot.getEyePosition().add(bot.getLookAngle());
        if (now >= blindReplan) {
            blindGoal = retreat(bot, source, shelter, 14, false);
            blindReplan = now + 8;
        }
        if (blindGoal == null || RaidMovement.approach(bot, blindGoal, .24, now) != RaidMovement.Move.MOVING) {
            RaidMovement.brake(bot);
            if (!bot.brain.blocksClear(bot.getEyePosition(), source)) bot.reloadIfNeeded(now, true);
        }
    }

    void rememberShelter(Vec3 position) { shelter = position; }

    static BotThreat nearest(TrainingBot bot, List<BotThreat> threats) {
        Vec3 start = bot.position();
        BotThreat nearest = null;
        double best = Double.MAX_VALUE;
        for (var threat : threats) {
            double d = distance(start, threat);
            if (threat.flash() && (bot.raidMatch == null || d > threat.radius()
                    || !bot.brain.blocksClear(bot.getEyePosition(), threat.position())
                    || !bot.brain.blocksClear(bot.getEyePosition(), threat.projectile())
                            && !(threat.audible() && start.distanceToSqr(threat.projectile()) <= 64))) continue;
            if (d <= threat.radius() && (nearest == null || nearest.flash() && !threat.flash()
                    || nearest.flash() == threat.flash() && d < best)) {
                nearest = threat;
                best = d;
            }
        }
        return nearest;
    }

    boolean tick(TrainingBot bot, String zone, int now) {
        var threats = GrenadeManager.raidThreats((ServerLevel) bot.level());
        var nearest = nearest(bot, threats);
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
                runUntil = nearest.flash() ? now : now + 12;
            }
            if (now >= replanAt) {
                if (nearest.flash()) {
                    int steps = Math.min(16, Math.max(0, nearest.ticks() - 2));
                    destination = steps > 2 ? retreat(bot, nearest.position(), shelter, steps, true) : null;
                    if (destination == null) destination = retreat(bot, nearest.position(), shelter, 12, false);
                } else destination = escape(bot, nearest, threats);
                replanAt = now + 5;
            }
        }
        if (nearest != null && nearest.flash()) faceAway(bot, nearest.position());
        bot.cancelMedical(now);
        bot.cancelBackpackUse();
        bot.sprint(true, now);
        if (destination == null) RaidMovement.brake(bot);
        else if (RaidMovement.approach(bot, destination, .36, now) != RaidMovement.Move.MOVING) replanAt = now;
        return true;
    }

    static double distance(Vec3 pos, BotThreat threat) {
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
            for (var other : threats) if (!other.flash()) score = Math.min(score, distance(point, other));
            if (!bot.brain.blocksClear(threat.position().add(0, .2, 0), point.add(0, .9, 0))) score += 3;
            if (score > best) {
                best = score;
                choice = point;
            }
        }
        return choice;
    }
}
