package com.sandrone.cs2ai;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

/** One board per Icebreaker zone and run. No live entity references or hidden positions. */
final class RaidOrders {
    private final Map<UUID, RaidSquad> lanes = new HashMap<>();
    private final ArrayDeque<Integer> shots = new ArrayDeque<>();
    private final LinkedHashMap<UUID, Integer> queue = new LinkedHashMap<>();
    private int nextShot;
    private boolean longGap;
    private final Map<UUID, Contact> contacts = new HashMap<>();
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

    Vec3 recentIntel(int now) {
        Contact newest = null;
        for (var c : contacts.values()) {
            if (now - c.tick <= 160 && (newest == null || c.tick > newest.tick)) newest = c;
        }
        return newest == null ? null : newest.point;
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
        if (leader != null && lane.equals(front) && now < frontUntil && !target.equals(focus(now))) return true;
        if (!target.equals(focus(now))) return false;
        if (front == null || now >= frontUntil) front = lane;
        if (!front.equals(lane)) return false;
        frontUntil = now + 15;
        return true;
    }

    // Keep cooldowns independent of the bot's current target or cover reservation.
    boolean permit(UUID lane, UUID member, int now, boolean wedge) {
        while (!shots.isEmpty() && now - shots.getFirst() >= 20) shots.removeFirst();
        if (!lanes.computeIfAbsent(lane, ignored -> new RaidSquad()).permit(member, now)) return false;
        if (wedge) return true;
        queue.entrySet().removeIf(e -> now - e.getValue() > 1);
        queue.put(lane, now);
        if (now < nextShot || shots.size() >= 8 || !queue.firstEntry().getKey().equals(lane)) return false;
        // Rotate on permission, but spend the zone slot only on an actual TaCZ shot.
        queue.remove(lane);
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
        contacts.put(player, new Contact(position, now));
    }

    private boolean grouped(UUID id, Vec3 point, int now) {
        for (var e : contacts.entrySet()) {
            if (!e.getKey().equals(id) && now - e.getValue().tick <= 25
                    && e.getValue().point.distanceToSqr(point) <= 36) return true;
        }
        return false;
    }

    boolean clustered(UUID id, int now) {
        var contact = contacts.get(id);
        return contact != null && now - contact.tick <= 25 && grouped(id, contact.point, now);
    }

    void command(UUID commander, UUID seen, Vec3 commanderPos, int now) {
        leader = commander;
        orderUntil = now + 60;
        if (now < nextOrder && focus != null && contacts.containsKey(focus)
                && now - contacts.get(focus).tick <= 25) return;
        nextOrder = now + 20;
        focus = seen;
        // Prefer fresh, isolated sightings. UUID only breaks exact ties.
        UUID best = null;
        int newest = Integer.MIN_VALUE;
        double nearest = Double.POSITIVE_INFINITY;
        for (var e : contacts.entrySet()) {
            var id = e.getKey();
            var c = e.getValue();
            if (now - c.tick > 25 || clustered(id, now)) continue;
            double distance = c.point.distanceToSqr(commanderPos);
            if (best == null || c.tick > newest || c.tick == newest && (distance < nearest
                    || distance == nearest && id.compareTo(best) < 0)) {
                best = id;
                newest = c.tick;
                nearest = distance;
            }
        }
        if (best != null) focus = best;
    }

    UUID focus(int now) {
        return leader != null && now < orderUntil ? focus : null;
    }

    void withdraw(int now) { coverUntil = now + 40; }
    boolean covering(int now) { return leader != null && now < coverUntil; }

    void forget(UUID id) {
        if (id.equals(leader)) {
            leader = front = null;
            orderUntil = coverUntil = nextOrder = 0;
            focus = null;
        }
        attackers.remove(id);
        contacts.remove(id);
        volleys.remove(id);
        if (id.equals(focus)) focus = null;
    }
}
