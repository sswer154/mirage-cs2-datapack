package com.sandrone.cs2ai;

import com.sandrone.cs2grenade.GrenadeLoader;
import com.sandrone.cs2grenade.GrenadeManager;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import java.util.UUID;
import java.util.function.Predicate;

/** Personal visual samples only. Never read a hidden player's live velocity or facing. */
final class RaidThrow {
    private UUID player;
    private Vec3 feet, look, velocity;
    private int seen;
    private double eyeHeight;
    private Failure failure;

    // Short negative cache only. A successful arc is always re-simulated against live geometry and allies.
    private record Failure(UUID player, String kind, Vec3 eye, Vec3 movement, Vec3 feet, Vec3 look,
                           Vec3 velocity, double height, int tick) {}

    boolean unchangedFailure(String kind, Vec3 eye, Vec3 movement, int now) {
        var old = failure;
        return old != null && now >= old.tick && now - old.tick < 40 && old.player.equals(player)
                && old.kind.equals(kind) && old.eye.distanceToSqr(eye) < .0625
                && old.movement.distanceToSqr(movement) < .0025 && old.feet.distanceToSqr(feet) < .0625
                && old.velocity.distanceToSqr(velocity) < .0025 && old.height == eyeHeight
                && (!kind.equals("flash") || old.look.dot(look) > .98);
    }

    void failed(String kind, Vec3 eye, Vec3 movement, int now) {
        failure = new Failure(player, kind, eye, movement, feet, look, velocity, eyeHeight, now);
    }

    void observe(UUID id, Vec3 pos, Vec3 facing, double height, int now) {
        velocity = Vec3.ZERO;
        if (id.equals(player) && now == seen + 1) {
            var delta = pos.subtract(feet);
            if (delta.horizontalDistanceSqr() <= .36 && Math.abs(delta.y) < .6)
                velocity = delta.multiply(1, 0, 1);
        }
        player = id;
        feet = pos;
        look = facing;
        eyeHeight = height;
        seen = now;
    }

    void reset() { player = null; failure = null; }

    boolean fresh(UUID id, int now) {
        return id != null && id.equals(player) && now >= seen && now - seen <= 20;
    }

    Vec3 lead(int now, int fuse, Predicate<Vec3> clear) {
        // Limit extrapolation to six blocks, stopping at the first wall or deck edge.
        Vec3 result = feet;
        if (velocity.horizontalDistanceSqr() < .0016) return result;
        for (int i = 1; i <= Math.min(40, now - seen + fuse); i++) {
            Vec3 next = feet.add(velocity.scale(i));
            if (next.distanceToSqr(feet) > 36 || !clear.test(next)) break;
            result = next;
        }
        return result;
    }

    record Solution(BotGrenades.Aim rotation, BotGrenades.Throw grenade) {}
    private record Arc(int pitch, boolean low) {}
    private static final Arc[] ARCS = {
            new Arc(0, true), new Arc(24, true), new Arc(55, true), new Arc(-18, true),
            new Arc(-42, false), new Arc(-18, false), new Arc(0, false), new Arc(24, false),
            new Arc(55, false), new Arc(68, false), new Arc(76, false), new Arc(82, false)
    };

    // The low-strength high arc comes down just past a bank at room-scale distances.
    private static final Arc[] BANK_FLASH = {
            new Arc(-42, true), new Arc(-34, true), new Arc(-24, true), new Arc(-18, true),
            new Arc(-42, false), new Arc(-18, false)
    };

    Solution aim(TrainingBot bot, BotGrenades.Throw grenade, UUID id, int now) {
        if (!fresh(id, now)) return null;
        failure = null;
        return solve(bot, grenade, null, now);
    }

    // An observed smoke bank is a fixed world-space goal. It provides no player information.
    Solution bank(TrainingBot bot, BotGrenades.Throw grenade, Vec3 bank, int now) {
        return bank == null ? null : solve(bot, grenade, bank, now);
    }

    private Solution solve(TrainingBot bot, BotGrenades.Throw grenade, Vec3 bank, int now) {
        var level = (ServerLevel) bot.level();
        GrenadeLoader.ensureLoaded(level.getServer());
        var key = GrenadeManager.utilityGrenadeId(grenade.item());
        if (key == null) return null;
        var type = GrenadeLoader.get(key);
        if (type == null || !type.effect().equals(grenade.kind())) return null;
        boolean flash = grenade.kind().equals("flash");
        boolean gas = bank != null && grenade.kind().equals("teargas");
        int fuse = GrenadeManager.throwFuse(type, 0);
        Vec3 goal = bank != null ? bank : flash ? feet : lead(now, fuse, p -> bot.brain.inArea(p)
                && level.hasChunkAt(BlockPos.containing(p)) && BotNavigation.blockStandable(bot, p));
        if (!bot.brain.inArea(goal)) return null;
        var eye = bot.getEyePosition();
        if (bank == null && GrenadeManager.smokePassage(level, eye, goal.add(0, 1.2, 0)) >= 0)
            return null; // All anti-smoke utility shares the same match-wide allowance.
        var targetEye = bank == null ? goal.add(0, eyeHeight, 0) : bank;
        Vec3 toward = goal.subtract(eye);
        float yaw = (float) Math.toDegrees(Math.atan2(-toward.x, toward.z));
        double best = Double.POSITIVE_INFINITY;
        Solution aim = null;
        // Direct arcs, both cover edges and wider bank shots. Simulate until the fuse expires.
        var peers = bot.raidMatch.allies(bot);
        for (int offset : new int[]{0, -9, 9, -28, 28}) {
            for (var arc : bank != null && flash ? BANK_FLASH : ARCS) {
                int pitch = arc.pitch;
                var direction = Vec3.directionFromRotation(pitch, yaw + offset);
                var start = eye.add(direction.scale(.4));
                if (!bot.brain.blocksClear(eye, start)) continue;
                var speed = direction.scale(GrenadeManager.throwSpeed(type, arc.low))
                        .add(bot.getDeltaMovement().scale(type.inheritVelocity()));
                var burst = GrenadeManager.raidDetonation(level, bot, type, start, speed, fuse);
                if (burst == null || !bot.brain.inArea(burst) || bot.distanceToSqr(burst) < (flash ? 16 : gas ? 9 : 36)) continue;
                double score = burst.distanceToSqr(goal);
                if (bank != null) {
                    double tolerance = flash ? 3 : Math.min(4, type.radius());
                    if (score > tolerance * tolerance || !bot.brain.blocksClear(targetEye, burst)) continue;
                    // Burst beyond the smoke face. An explosion buried in the cloud
                    // must not count as safe just because its own voxel hides the flash.
                    if (flash && (GrenadeManager.insideSmoke(level, burst)
                            || unsafeFlash(bot, burst, type.radius(), fuse))) continue;
                    if (!flash && !gas && bot.distanceToSqr(burst) <= type.radius() * type.radius()) continue;
                } else if (flash) {
                    var ray = burst.subtract(targetEye);
                    double facing = look.dot(ray.normalize());
                    if (facing < .25 || ray.length() > Math.min(12, type.radius())
                            || !bot.brain.blocksClear(targetEye, burst)) continue;
                    score = ray.lengthSqr() * .12 + (1 - facing) * 12;
                } else if (score > Math.min(25, type.radius() * type.radius())) continue;
                if (score >= best) continue;
                boolean unsafe = false;
                for (var peer : peers) {
                    // Gas affects players only. Do not treat a masked fox like a frag victim.
                    if (gas && peer.raid != null && peer.raid.role.blackFox()) continue;
                    boolean risk = flash ? (bank != null ? unsafeFlash(peer, burst, type.radius(), fuse)
                            : exposed(peer, burst, type.radius()))
                            : peer.distanceToSqr(burst) <= Math.pow(Math.max(5, type.radius()), 2);
                    if (risk) {
                        unsafe = true;
                        break;
                    }
                }
                if (!unsafe) {
                    best = score;
                    aim = new Solution(new BotGrenades.Aim(yaw + offset, pitch),
                            new BotGrenades.Throw(grenade.kind(), arc.low, grenade.item()));
                    if (best < .25) return aim;
                }
            }
        }
        return aim;
    }

    private static boolean unsafeFlash(TrainingBot bot, Vec3 burst, double radius, int fuse) {
        var eye = bot.getEyePosition();
        double d = eye.distanceToSqr(burst);
        return d < 25 || d < radius * radius
                && (!bot.brain.knownChunks(eye, burst) || !bot.brain.shielded(eye, burst, fuse));
    }

    private static boolean exposed(TrainingBot peer, Vec3 burst, double radius) {
        var ray = burst.subtract(peer.getEyePosition());
        return ray.lengthSqr() < radius * radius && peer.brain.blocksClear(peer.getEyePosition(), burst)
                && (ray.lengthSqr() < 25 || peer.getLookAngle().dot(ray.normalize()) > .1);
    }
}
