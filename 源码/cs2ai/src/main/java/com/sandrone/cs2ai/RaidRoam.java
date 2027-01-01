package com.sandrone.cs2ai;

import java.util.List;
import java.util.function.Predicate;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** One idle destination per bot. Normal raid navigation handles each leg and ordinary doors. */
final class RaidRoam {
    private static final int INTERVAL = 5;
    private static final int PROBES = 20;
    private final BotProgress progress = new BotProgress();
    private List<Vec3> anchors = List.of();
    private Vec3 goal, blocked;
    private List<Vec3> opening = List.of();
    private int nextPost;
    private boolean advanceOpening;
    private int blockedUntil, dwellUntil, anchorCursor = -1;
    private int lastSample = Integer.MIN_VALUE;

    // Combat and evasion still own movement. Resume an unfinished opening only while idle.
    void opening(List<Vec3> path) { opening(path, false); }

    void opening(List<Vec3> path, boolean advance) {
        advanceOpening = advance;
        opening = List.copyOf(path);
        nextPost = 0;
        reset();
    }

    void setAnchors(List<Vec3> points) {
        anchors = points == null ? List.of() : List.copyOf(points);
        anchorCursor = -1;
    }

    boolean openingPending() { return nextPost < opening.size(); }
    Vec3 goal() { return goal; }
    boolean dwelling(int now) { return now < dwellUntil; }

    void reset() {
        goal = blocked = null;
        dwellUntil = 0;
        progress.clear();
    }

    Vec3 smokePost(Vec3 feet, int now, boolean holding, Predicate<Vec3> covered) {
        if (holding) progress.clear();
        if (!openingPending() || dwelling(now)) return null;
        Vec3 post = opening.get(nextPost);
        if (goal != null && !goal.equals(post) || RaidInvestigation.arrived(feet, post)) return null;
        return covered.test(post) ? post : null;
    }

    Vec3 next(TrainingBot bot, int now) {
        var sector = bot.brain.terminalPost();
        if (sector != null && goal == null && openingPending())
            nextPost = sector.resumePumpRoute(bot.position(), opening, nextPost);
        if (bot.raid.role.blackFox()) {
            // Keep an authored post pending during a temporary seal. Random patrols may pick a new post.
            var watch = smokePost(bot.position(), now, bot.brain.watchingSmoke(now - 1),
                    p -> BotNavigation.smoky(bot, p) && bot.brain.inArea(p) && !bot.brain.inRoamExcluded(p));
            if (watch != null) {
                bot.brain.holdSmoke(watch, now);
                return null;
            }
        }
        return next(bot.brain.expeditionBounds(), bot.position(), bot.getId(), now, bot.getRandom(),
                point -> bot.brain.wasRejected(point, now) || bot.raid.dangerous(point, now) || bot.brain.inRoamExcluded(point)
                        || bot.brain.blocksRaidApproach(point),
                point -> RaidMovement.clear(bot, point),
                bot.raid.role.blackFox() ? p -> bot.brain.blocksClear(bot.getEyePosition(), p.add(0, 1.1, 0)) : null,
                true);
    }

    Vec3 next(AABB area, Vec3 feet, int id, int now, RandomSource random,
              Predicate<Vec3> rejected, Predicate<Vec3> clear) {
        return next(area, feet, id, now, random, rejected, clear, null, false);
    }

    Vec3 next(AABB area, Vec3 feet, int id, int now, RandomSource random,
              Predicate<Vec3> rejected, Predicate<Vec3> clear, Predicate<Vec3> localSight) {
        return next(area, feet, id, now, random, rejected, clear, localSight, false);
    }

    Vec3 next(AABB area, Vec3 feet, int id, int now, RandomSource random,
              Predicate<Vec3> rejected, Predicate<Vec3> clear, Predicate<Vec3> localSight, boolean paced) {
        if (area == null) {
            reset();
            return null;
        }
        if (paced && now < dwellUntil) return null;
        // Spread both floor probes and destination rechecks over server ticks.
        boolean due = localSight != null && lastSample == Integer.MIN_VALUE
                || now != lastSample && Math.floorMod(now + id, INTERVAL) == 0;
        if (due) lastSample = now;
        int remaining = PROBES;
        if (goal != null) {
            if (area.contains(goal)) {
                if (!RaidInvestigation.arrived(feet, goal)) {
                    remaining--; // Reserve a probe for rechecking the old destination.
                    if (!rejected.test(goal) && progress.advance(goal, feet, now) == null
                            && (!due || clear.test(goal))) return goal;
                    // A blocked doorway or an unreachable floor should not immediately attract us again.
                    blocked = goal;
                    blockedUntil = now + 100;
                } else {
                    // Consume the post before dwelling. Combat can pull us away during this pause.
                    if (nextPost < opening.size() && opening.get(nextPost).equals(goal)) nextPost++;
                    if (paced && !(advanceOpening && nextPost < opening.size())) {
                        goal = null;
                        progress.clear();
                        dwellUntil = now + 45 + random.nextInt(35);
                        return null;
                    }
                }
            }
            goal = null;
            progress.clear();
        }
        if (!due) return null;

        // An assigned first leg has priority over the random patrol. Skip a blocked leg
        // instead of forcing a teleport, crossing a forbidden corridor or stalling forever.
        while (nextPost < opening.size() && remaining > 0) {
            var point = opening.get(nextPost);
            remaining--;
            if (area.contains(point) && !RaidInvestigation.arrived(feet, point) && !rejected.test(point)
                    && !(blocked != null && now < blockedUntil && blocked.distanceToSqr(point) < 9)
                    && clear.test(point)) {
                progress.advance(point, feet, now);
                return goal = point;
            }
            nextPost++;
        }

        // Authored room/cover anchors ignore wall line-of-sight so bots can patrol between connected rooms.
        if (!anchors.isEmpty() && (paced || random.nextInt(100) < 65)) {
            int count = Math.min(anchors.size(), 8);
            int start = anchorCursor < 0 ? Math.floorMod(id + random.nextInt(anchors.size()), anchors.size())
                    : Math.floorMod(anchorCursor, anchors.size());
            for (int i = 0; i < count && remaining > 0; i++) {
                remaining--;
                // Always advance, including failed windows. Otherwise one blocked room can
                // permanently starve the rest of a long authored route.
                anchorCursor = (start + i + 1) % anchors.size();
                var point = anchors.get((start + i) % anchors.size());
                if (!area.contains(point) || RaidInvestigation.arrived(feet, point) || rejected.test(point)
                        || blocked != null && now < blockedUntil && blocked.distanceToSqr(point) < 9
                        || !clear.test(point)) continue;
                progress.advance(point, feet, now);
                return goal = point;
            }
        }

        // Prefer short, visible legs on this deck for foxes. Spend the remaining probes on
        // the wider zone if the room is cramped. Navigation still checks the actual path.
        if (localSight != null) {
            double angle = random.nextDouble() * (2 * Math.PI);
            for (int i = 0; i < 8 && remaining > 0; i++) {
                remaining--;
                double radius = 4 + random.nextInt(9);
                angle += Math.PI * .75;
                var point = new Vec3(Math.floor(feet.x + radius * Math.cos(angle)) + .5, Math.floor(feet.y),
                        Math.floor(feet.z + radius * Math.sin(angle)) + .5);
                if (!area.contains(point) || rejected.test(point)
                        || blocked != null && now < blockedUntil && blocked.distanceToSqr(point) < 9
                        || !clear.test(point) || !localSight.test(point)) continue;
                progress.advance(point, feet, now);
                return goal = point;
            }
        }

        // Pick columns across the entire zone. A random starting height also visits lower decks
        // beneath solid roofs. Never use a direct path test here: long rooms exceed follow range.
        int minX = (int) Math.ceil(area.minX - .5), minZ = (int) Math.ceil(area.minZ - .5);
        int minY = (int) Math.ceil(area.minY);
        int width = (int) Math.ceil(area.maxX - .5) - minX;
        int depth = (int) Math.ceil(area.maxZ - .5) - minZ;
        int height = (int) Math.ceil(area.maxY) - minY;
        if (width <= 0 || depth <= 0 || height <= 0) return null;
        while (remaining > 0) {
            double x = minX + random.nextInt(width) + .5;
            double z = minZ + random.nextInt(depth) + .5;
            int start = random.nextInt(height);
            for (int i = 0; i < height && remaining > 0; i++, remaining--) {
                var point = new Vec3(x, minY + (start + i) % height, z);
                if (RaidInvestigation.arrived(feet, point) || rejected.test(point)
                        || blocked != null && now < blockedUntil && blocked.distanceToSqr(point) < 9
                        || !clear.test(point)) continue;
                progress.advance(point, feet, now);
                return goal = point;
            }
        }
        return null;
    }
}
