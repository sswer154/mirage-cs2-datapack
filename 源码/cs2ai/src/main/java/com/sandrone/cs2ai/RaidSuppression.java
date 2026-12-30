package com.sandrone.cs2ai;

import com.sandrone.cs2grenade.GrenadeManager;
import java.util.List;
import java.util.UUID;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** A separate, bounded response per defender. Only a fixed smoke bearing is shared. */
final class RaidSuppression {
    record Profile(int delay, int minimum, int maximum, double yaw, double pitch, int cooldown) {}
    private static final Profile LINE = new Profile(8, 3, 5, 8, 3, 100);
    private static final Profile ELITE = new Profile(5, 5, 7, 5, 2, 60);
    private static final Profile WEDGE = new Profile(3, 6, 9, 4, 1.5, 44);

    static Profile profile(BotRole role) {
        return switch (role) {
            case BLACK_DIV -> LINE;
            case BLACK_DIV_ELITE -> ELITE;
            case WEDGE -> WEDGE;
            default -> null;
        };
    }

    static Vec3 direction(Vec3 travel) {
        if (!Double.isFinite(travel.lengthSqr()) || travel.horizontalDistanceSqr() < 1e-6) return null;
        return travel.normalize().scale(-1);
    }

    static Vec3 bearing(Vec3 eye, Vec3 contact, Vec3 reverse) {
        var line = contact.subtract(eye);
        if (!Double.isFinite(line.lengthSqr()) || line.lengthSqr() > 96 * 96) return null;
        if (line.lengthSqr() < 1) return reverse;
        // Do not turn a defender on the far side of the cloud back towards the victim.
        return line.dot(reverse) > 0 && line.horizontalDistanceSqr() > 1e-6 ? line.normalize() : null;
    }

    static Vec3 scatter(Vec3 axis, Profile p, RandomSource random) {
        double yaw = Math.atan2(-axis.x, axis.z) + Math.toRadians((2 * random.nextDouble() - 1) * p.yaw);
        double pitch = Math.atan2(axis.y, axis.horizontalDistance()) + Math.toRadians((2 * random.nextDouble() - 1) * p.pitch);
        pitch = Math.clamp(pitch, -Math.PI / 2, Math.PI / 2);
        double h = Math.cos(pitch);
        return new Vec3(-Math.sin(yaw) * h, Math.sin(pitch), Math.cos(yaw) * h);
    }

    enum Trigger { HIT, LOST, GRAZE, SOUND }
    private Trigger trigger;
    private int visibleSince = -1;
    private UUID source;
    private int volume, readyAt, expires, cooldown, assistAt, remaining, fired;
    private Vec3 axis, shot, destination;
    private boolean starting, moving, flanking;
    private double flankSide;

    boolean active() { return axis != null; }
    Vec3 reservedStep() { return moving ? destination : null; }
    boolean available(int now) { return now >= cooldown && (!active() || flanking); }

    boolean begin(BotRole role, UUID attacker, Vec3 travel, int smoke, int now, RandomSource random) {
        return begin(role, attacker, travel, smoke, now, random, Trigger.HIT);
    }

    boolean begin(BotRole role, UUID attacker, Vec3 travel, int smoke, int now, RandomSource random, Trigger cause) {
        var p = profile(role);
        Vec3 reverse = direction(travel);
        if (p == null || reverse == null || smoke < 0 || attacker == null) return false;
        // A noise or near miss can precede the real hit in the same tick.
        boolean upgrade = active() && !moving && !flanking && fired == 0 && attacker.equals(source)
                && smoke == volume && cause.ordinal() < trigger.ordinal();
        if (!available(now) && !upgrade) return false;
        int oldStart = readyAt;
        cancel();
        trigger = cause;
        source = attacker;
        volume = smoke;
        axis = reverse;
        starting = true;
        readyAt = now + p.delay + (cause == Trigger.HIT ? 0 : cause == Trigger.LOST ? 2 : 4);
        if (upgrade) readyAt = Math.min(oldStart, readyAt);
        expires = readyAt + 36;
        remaining = switch (cause) {
            case HIT -> p.minimum + random.nextInt(p.maximum - p.minimum + 1);
            case LOST -> Math.max(2, p.minimum - 1);
            case GRAZE, SOUND -> role == BotRole.BLACK_DIV ? 2 : 3;
        };
        fired = 0;
        if (!upgrade) cooldown = now + p.cooldown;
        return true;
    }

    void cancel() {
        axis = shot = destination = null;
        source = null;
        visibleSince = -1;
        starting = moving = flanking = false;
        flankSide = 0;
    }

    boolean yieldToSight(UUID seen, int now) {
        if (seen == null) {
            visibleSince = -1;
            return false;
        }
        if (moving || flanking || !seen.equals(source)) return true;
        if (visibleSince == -1) visibleSince = now;
        return now - visibleSince >= 6;
    }

    void forget(UUID player) {
        if (player.equals(source)) cancel();
    }

    private void invite(TrainingBot bot, List<TrainingBot> peers, int now) {
        if (bot.raid.role == BotRole.BLACK_DIV) return;
        var pairs = bot.raidMatch.pairs;
        boolean commander = bot.raid.role == BotRole.WEDGE;
        var partner = pairs.partner(bot.getUUID());
        if (!commander && partner == null) return;
        // Wedge commands the zone but is never assigned a permanent pair.
        // Prefer an idle unpaired defender, without rewriting anyone's assignment.
        TrainingBot mate = null;
        double best = Double.POSITIVE_INFINITY;
        for (var candidate : peers) {
            if (candidate == bot || !candidate.isAlive() || !bot.raid.sameZone(candidate)
                    || !RaidPairs.eligible(candidate.raid.role)
                    || !commander && !candidate.getUUID().equals(partner)
                    || !RaidMovement.sameFloor(bot.position(), candidate.position())
                    || !candidate.raid.freeToFlank(now)) continue;
            var response = candidate.raid.suppression;
            double cost = bot.distanceToSqr(candidate);
            if (cost > 144 || response.active() || now < response.assistAt) continue;
            if (pairs.partner(candidate.getUUID()) != null) cost += 145;
            if (cost < best) {
                mate = candidate;
                best = cost;
            }
        }
        if (mate == null) return;
        var other = mate.raid.suppression;
        var side = RaidMovement.side(RaidMovement.horizontal(axis));
        other.flankSide = Math.signum(mate.position().subtract(bot.position()).dot(side));
        other.axis = axis;
        other.source = source;
        other.flanking = other.starting = true;
        other.assistAt = now + 60;
        other.volume = volume;
        other.expires = now + 26;
    }

    // Only an accepted real shot spends a round of the burst. The squad lane, gun
    // cooldown and normal server projectile cap are all still authoritative.
    boolean tick(TrainingBot bot, List<TrainingBot> peers, int now) {
        var level = (ServerLevel) bot.level();
        if (!active()) return false;
        if (!bot.isAlive() || bot.isReloading() || bot.treating() || bot.committedTreatment()
                || !bot.raid.tactics.canRespond(now) || !GrenadeManager.activeSmoke(level, volume)) {
            cancel();
            return false;
        }
        if (starting) {
            starting = false;
            bot.raid.startResponse();
            RaidMovement.brake(bot);
            if (flanking) {
                if (now >= expires) { cancel(); return false; }
                move(bot, peers, now);
                if (!active()) return false;
            }
        }
        if (moving) {
            if (now < expires && destination != null && RaidSmokeShift.step(bot, peers, destination, axis, now)) return true;
            cancel();
            return false;
        }
        if (bot.emptyMagazine() || remaining <= 0 || now >= expires) {
            move(bot, peers, now);
            return true;
        }
        RaidMovement.brake(bot);
        bot.aimWeapon(true, now);
        var eye = bot.getEyePosition();
        if (shot == null) {
            // Reject a blocked direction, not the entire burst. Narrow the last
            // samples around the fixed bearing without reading the target again.
            for (int attempt = 0; attempt < 6; ++attempt) {
                Vec3 candidate = scatter(axis, profile(bot.raid.role), bot.getRandom());
                if (attempt >= 4) candidate = candidate.lerp(axis, .65).normalize();
                var end = eye.add(candidate.scale(96));
                var bank = GrenadeManager.smokeContact(level, volume, eye, end);
                if (bank != null && bot.brain.blocksClear(eye, bank)
                        && bot.brain.blocksClear(eye, eye.add(candidate.scale(1.5))) && safe(bot, peers, eye, end)) {
                    shot = candidate;
                    break;
                }
            }
            if (shot == null) {
                move(bot, peers, now);
                return true;
            }
        }
        var end = eye.add(shot.scale(96));
        if (!bot.brain.turnToward(end) || now < readyAt || !bot.raid.weaponReady(now)) return true;
        var smoke = GrenadeManager.smokeContact(level, volume, eye, end);
        if (smoke == null || !bot.brain.blocksClear(eye, smoke)
                || !bot.brain.blocksClear(eye, eye.add(shot.scale(1.5))) || !safe(bot, peers, eye, end)) {
            // An ally may have crossed during the turn. Drop the aim and re-sample.
            shot = null;
            return true;
        }
        var board = bot.raidMatch.orders(bot.raid.zoneId);
        var member = bot.getUUID();
        var team = bot.raidMatch.pairs.team(member);
        boolean boss = bot.raid.role == BotRole.WEDGE;
        if (!board.permit(team, member, now, boss) || !bot.raid.suppress(end, now)) return true;
        board.fired(team, member, now, 3, boss);
        remaining--;
        shot = null;
        if (++fired == 1) invite(bot, peers, now);
        return true;
    }

    static boolean blocks(AABB body, Vec3 from, Vec3 to) {
        var box = body.inflate(.25);
        return box.contains(from) || box.clip(from, to).isPresent();
    }

    static boolean safe(TrainingBot bot, List<TrainingBot> peers, Vec3 eye, Vec3 end) {
        for (var peer : peers) {
            if (peer != bot && peer.raidMatch == bot.raidMatch && peer.isAlive()
                    && blocks(peer.getBoundingBox(), eye, end)) return false;
        }
        return true;
    }

    private void move(TrainingBot bot, List<TrainingBot> peers, int now) {
        destination = RaidSmokeShift.choose(bot, peers, axis, flanking, flankSide, now);
        moving = true;
        expires = now + 26;
        if (destination == null) cancel();
    }
}
