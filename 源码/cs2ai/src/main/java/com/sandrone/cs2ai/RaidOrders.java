package com.sandrone.cs2ai;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

/** One board per Icebreaker zone and run. No live entity references or hidden positions. */
final class RaidOrders {
    final FoxOrders fox = new FoxOrders();
    enum Directive { NONE, PIN, FLANK, BLOCK }

    // Only confirmed visual observations enter this map. Sound, proximity and
    // relayed alerts cannot move a sighting, extend its age or authorize a shot.
    record Sighting(Vec3 point, int tick, UUID observer, Vec3 motion,
                    boolean sniper, boolean rescuing, boolean reloading) {
        boolean fresh(int now, int window) {
            return now >= tick && now - tick <= window;
        }
    }

    private static final int SEARCH_MEMORY = 260; // Wedge starts searching after 240 unseen ticks.
    private static final int COMMAND_MEMORY = 25;
    private static final int ORDER_DURATION = 60;
    private static final int RELOAD_WINDOW = 15;
    private static final int PEEK_WINDOW = 100;

    private static final class Track {
        private Sighting last;
        private Vec3 peek;
        private int peekAt;
        private boolean lostBehindCover;

        void observe(UUID observer, Vec3 point, int now, boolean sniper, boolean rescuing, boolean reloading) {
            // A dozen bots seeing a player on the same tick still make one observation.
            if (last != null && now <= last.tick) return;
            Vec3 motion = Vec3.ZERO;
            if (last != null) {
                int elapsed = now - last.tick;
                if (elapsed == 1 && Math.abs(point.y - last.point.y) <= 1.25) {
                    var delta = point.subtract(last.point);
                    if (delta.horizontalDistanceSqr() <= .64) motion = delta.multiply(1, 0, 1);
                }
                // A player must actually leave the team's view and reappear at
                // the same edge. Continuous exposure cannot refresh this window.
                if (lostBehindCover && elapsed >= 5 && elapsed <= PEEK_WINDOW && near(point, last.point)) {
                    peek = last.point;
                    peekAt = now;
                }
            }
            if (peek != null && (now - peekAt > PEEK_WINDOW || !near(peek, point))) peek = null;
            lostBehindCover = false;
            last = new Sighting(point, now, observer, motion, sniper, rescuing, reloading);
        }

        private static boolean near(Vec3 a, Vec3 b) {
            return Math.abs(a.y - b.y) <= 1.25 && a.distanceToSqr(b) <= 6.25;
        }

        boolean repeated(Vec3 point, int now) {
            return peek != null && now >= peekAt && now - peekAt <= PEEK_WINDOW && near(point, peek);
        }
    }

    private final Map<UUID, RaidSquad> lanes = new HashMap<>();
    private final ArrayDeque<Integer> shots = new ArrayDeque<>();
    private final LinkedHashMap<UUID, Integer> queue = new LinkedHashMap<>();
    private int nextShot;
    private int nextSolve;

    // Failure consumes computation time, never a grenade. Persist across squad reformation.
    boolean maySolve(int now) { return now >= nextSolve; }
    void solved(int now, boolean thrown) { nextSolve = now + (thrown ? 42 : 16); }

    void occluded(UUID player, UUID observer, int now) {
        var track = contacts.get(player);
        if (track == null || !track.last.fresh(now, PEEK_WINDOW) || track.last.tick == now) return;
        // Only the last actual viewer can establish a loss. A teammate's subsequent
        // sighting (including on this tick) clears the evidence.
        if (observer.equals(track.last.observer)) track.lostBehindCover = true;
    }
    private boolean longGap;
    private final Map<UUID, Track> contacts = new HashMap<>();
    private final Map<UUID, Volley> volleys = new HashMap<>();
    private record Contact(Vec3 point, int tick) {}
    // The last three distinct sounds suffice to detect three shots in a sliding window.
    private record Volley(Vec3 point, int oldest, int middle, int last) {}
    private UUID leader, focus, front;
    private int frontUntil, orderUntil, coverUntil, nextOrder;
    private final Map<UUID, Integer> attackers = new HashMap<>();
    private final ArrayDeque<Contact> losses = new ArrayDeque<>();
    private final ArrayDeque<Contact> hazards = new ArrayDeque<>();

    void attacked(UUID attacker, int now) { attackers.put(attacker, now + 360); }

    boolean retaliate(UUID attacker, int now) {
        return now < attackers.getOrDefault(attacker, 0);
    }

    Sighting recentIntel(UUID player, int now) {
        var track = contacts.get(player);
        return track != null && track.last.fresh(now, SEARCH_MEMORY) ? track.last : null;
    }

    // Whole-team summary only. A bot searching for an individual must query by id.
    Vec3 recentIntel(int now) {
        Sighting newest = null;
        for (var track : contacts.values()) {
            var sight = track.last;
            if (sight.fresh(now, 160) && (newest == null || sight.tick > newest.tick)) newest = sight;
        }
        return newest == null ? null : newest.point;
    }

    boolean reloading(UUID player, int now) {
        var sight = recentIntel(player, now);
        return sight != null && sight.reloading && sight.fresh(now, RELOAD_WINDOW);
    }

    boolean repeatedCover(UUID player, Vec3 point, int now) {
        var track = contacts.get(player);
        return track != null && point != null && track.repeated(point, now);
    }

    final FoxAdvance advance = new FoxAdvance();

    boolean crossesLoss(Vec3 feet, Vec3 goal, int now) {
        // Avoid the exact firing lane immediately, before a second loss marks a larger hazard.
        for (var loss : losses) {
            if (now - loss.tick < 50 && (FoxAdvance.inLane(feet, goal, loss.point)
                    || goal.distanceToSqr(loss.point) < 2.25 && goal.distanceToSqr(loss.point) < feet.distanceToSqr(loss.point)))
                return true;
        }
        return false;
    }

    boolean loss(Vec3 origin, int now) {
        while (!losses.isEmpty() && now - losses.getFirst().tick >= 200) losses.removeFirst();
        boolean repeated = losses.stream().anyMatch(c -> origin.distanceToSqr(c.point) <= 36);
        var incident = new Contact(origin, now);
        if (repeated) {
            for (var old : losses) if (old.point.distanceToSqr(origin) <= 36) hazards.add(new Contact(old.point, now));
            hazards.add(incident);
        }
        losses.add(incident);
        return repeated;
    }

    boolean dangerous(Vec3 point, int now) {
        while (!hazards.isEmpty() && now - hazards.getFirst().tick >= 200) hazards.removeFirst();
        for (var c : hazards) if (point.distanceToSqr(c.point) <= 36) return true;
        return false;
    }

    void disband(UUID lane) {
        lanes.remove(lane);
        queue.remove(lane);
        if (lane.equals(front)) front = null;
    }

    // One engaged pair pins the reported target. The other searchers may circle it.
    boolean pin(UUID lane, UUID target, int now) {
        UUID ordered = focus(now);
        if (ordered == null) return false;
        if (!ordered.equals(target)) return false;
        if (front == null || now >= frontUntil) front = lane;
        if (!front.equals(lane)) return false;
        frontUntil = now + 15;
        return true;
    }

    // Keep cooldowns independent of the bot's current target or cover reservation.
    boolean permit(UUID lane, UUID member, int now, boolean wedge) {
        while (!shots.isEmpty() && now - shots.getFirst() >= 20) shots.removeFirst();
        var group = lanes.computeIfAbsent(lane, ignored -> new RaidSquad());
        if (wedge) return group.permit(member, now);
        if (!group.ready(member, now)) return false;
        queue.entrySet().removeIf(e -> now - e.getValue() > 1);
        queue.put(lane, now);
        if (now < nextShot || shots.size() >= 8 || !queue.firstEntry().getKey().equals(lane)) return false;
        // Rotate on permission, but spend the zone slot only on an actual TaCZ shot.
        queue.remove(lane);
        group.rotate(member);
        return true;
    }

    void fired(UUID lane, UUID member, int now, int gap, boolean wedge) {
        // A death during TaCZ callbacks can dissolve the pair before success is reported.
        var group = lanes.get(lane);
        if (group != null) group.fired(member, now, gap);
        if (!wedge) {
            shots.addLast(now);
            nextShot = now + (longGap ? 3 : 2);
            longGap = !longGap;
        }
    }

    void heardShot(UUID player, Vec3 point, int now) {
        var old = volleys.get(player);
        if (old != null && now <= old.last) return;
        if (old == null || now - old.last > 100 || old.point.distanceToSqr(point) > 6.25) {
            volleys.put(player, new Volley(point, -1, -1, now));
        } else if (now - old.last >= 5) {
            volleys.put(player, new Volley(old.point, old.middle, old.last, now));
        }
    }

    boolean fortified(UUID id, Vec3 point, int now) {
        var v = volleys.get(id);
        return v != null && v.oldest >= 0 && now - v.oldest <= 100 && now - v.last < 60 && v.point.distanceToSqr(point) <= 9;
    }

    void report(UUID player, Vec3 position, int now) {
        report(player, position, now, null, false, false, false);
    }

    void report(UUID player, Vec3 position, int now, UUID observer,
                boolean sniper, boolean rescuing, boolean reloading) {
        contacts.computeIfAbsent(player, ignored -> new Track())
                .observe(observer, position, now, sniper, rescuing, reloading);
    }

    boolean clustered(UUID id, int now) {
        var own = recentIntel(id, now);
        if (own == null || !own.fresh(now, COMMAND_MEMORY)) return false;
        for (var e : contacts.entrySet()) {
            var other = e.getValue().last;
            if (!id.equals(e.getKey()) && other.fresh(now, COMMAND_MEMORY)
                    && other.point.distanceToSqr(own.point) <= 36) return true;
        }
        return false;
    }

    private int threat(UUID id, Sighting sight, int now) {
        // Rescue takes precedence even when a second threat is an isolated sniper.
        int score = sight.rescuing && sight.fresh(now, 10) ? 100 : 0;
        if (sight.sniper) score += 40;
        if (!clustered(id, now)) score += 20;
        if (repeatedCover(id, sight.point, now)) score += 15;
        if (reloading(id, now)) score += 12;
        return score;
    }

    void command(UUID commander, UUID seen, Vec3 commanderPos, int now) {
        var current = recentIntel(seen, now);
        if (current == null || !current.fresh(now, COMMAND_MEMORY)) return;
        leader = commander;
        var previous = recentIntel(focus, now);
        if (now < nextOrder && previous != null && previous.fresh(now, COMMAND_MEMORY)) {
            // Seeing B cannot prolong a standing order against an unseen A.
            orderUntil = previous.tick + ORDER_DURATION;
            return;
        }
        nextOrder = now + 20;
        UUID best = null;
        int priority = Integer.MIN_VALUE, newest = Integer.MIN_VALUE;
        double nearest = Double.POSITIVE_INFINITY;
        for (var e : contacts.entrySet()) {
            var id = e.getKey();
            var c = e.getValue().last;
            if (!c.fresh(now, COMMAND_MEMORY)) continue;
            int score = threat(id, c, now);
            double distance = c.point.distanceToSqr(commanderPos);
            if (best == null || score > priority || score == priority && (c.tick > newest
                    || c.tick == newest && (distance < nearest || distance == nearest && id.compareTo(best) < 0))) {
                best = id;
                priority = score;
                newest = c.tick;
                nearest = distance;
            }
        }
        if (!java.util.Objects.equals(focus, best)) {
            front = null;
            frontUntil = 0;
        }
        focus = best;
        orderUntil = newest + ORDER_DURATION;
    }

    UUID focus(int now) {
        return leader != null && now < orderUntil ? focus : null;
    }

    Directive directive(UUID lane, UUID target, RaidPairs.Duty duty, int now) {
        if (covering(now)) return Directive.PIN;
        UUID ordered = focus(now);
        if (ordered == null || !ordered.equals(target)) return Directive.NONE;
        boolean frontPair = pin(lane, target, now);
        var sight = recentIntel(target, now);
        if (sight == null) return Directive.NONE;
        if (frontPair && !reloading(target, now) && !repeatedCover(target, sight.point, now)
                && !fortified(target, sight.point, now)) return Directive.PIN;
        // One pair can split when the target is vulnerable or holds an angle.
        // A second pair attacks from the side even during ordinary focus fire.
        return duty == RaidPairs.Duty.SEARCH ? Directive.FLANK : Directive.BLOCK;
    }

    void withdraw(int now) { coverUntil = now + 40; }
    boolean covering(int now) { return leader != null && now < coverUntil; }

    void forget(UUID id) {
        fox.forget(id);
        if (id.equals(leader)) {
            leader = front = null;
            orderUntil = coverUntil = nextOrder = 0;
            focus = null;
        }
        attackers.remove(id);
        contacts.remove(id);
        volleys.remove(id);
        if (id.equals(focus)) {
            focus = front = null;
            nextOrder = 0;
        }
    }
}
