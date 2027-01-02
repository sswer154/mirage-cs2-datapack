package com.sandrone.cs2ai;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntUnaryOperator;

/** One finite draw and one dispatch clock per sector, shared by the party. */
final class TerminalHorde {
    private record Strength(int waves, int min, int max) {}

    private record Sector(int zone, List<String> lanes, Strength regular, Strength surge) {
        // Keep both three-man attacks on the barracks. Only the remainder
        // converge on the road, which has its own proximity trigger.
        int opening() { return zone == 1 ? 2 : 0; }

        int capacity(Strength strength) {
            return Math.ceilDiv(strength.max - 3 * opening(), strength.waves - opening());
        }
    }

    private static final List<Sector> SECTORS = List.of(
            new Sector(1, List.of("scav1", "scav1b", "scav2", "scav2b"),
                    new Strength(4, 10, 14), new Strength(4, 18, 18)),
            new Sector(2, List.of("scav3", "scav3b", "scav3c", "scav3d"),
                    new Strength(3, 12, 16), new Strength(4, 20, 24)),
            new Sector(3, List.of("scav4", "scav4b", "scav4c", "scav4d"),
                    new Strength(3, 6, 10), new Strength(4, 12, 16)));

    static void validate(List<TerminalSite.Group> groups) {
        var lanes = new HashMap<String, TerminalSite.Group>();
        for (var g : groups) if (g.index() <= 3 && g.side().equals("scav")) lanes.put(g.id(), g);
        for (var sector : SECTORS) {
            int capacity = Math.max(sector.capacity(sector.regular), sector.capacity(sector.surge));
            var phase = sector.zone == 3 ? TerminalMission.Step.CARD : TerminalMission.Step.KEY;
            int previous = -1;
            for (int i = 0; i < sector.lanes.size(); i++) {
                String id = sector.lanes.get(i);
                var group = lanes.remove(id);
                // Every mobile wave keeps a spare approach even at its peak.
                int required = i < sector.opening() ? 3 : capacity + 1;
                boolean first = i == 0 || i == sector.opening();
                if (group == null || group.index() != sector.zone || group.phase() != phase
                        || group.spawn().size() < required || (first ? group.delay() != 0 : group.delay() <= previous))
                    throw new IllegalArgumentException("终点站游荡者波次无效 " + id);
                previous = group.delay();
            }
        }
        if (!lanes.isEmpty()) throw new IllegalArgumentException("终点站游荡者编队未纳入波次 " + lanes.keySet());
    }

    static Map<String, Order> roll(List<TerminalSite.Group> groups, int percent, IntUnaryOperator random) {
        var lanes = new HashMap<String, TerminalSite.Group>();
        for (var g : groups) lanes.put(g.id(), g);
        var orders = new HashMap<String, Order>();
        for (var sector : SECTORS) {
            var clock = new TerminalHorde(sector.zone == 1 ? 80 : 160);
            boolean surge = random.applyAsInt(100) < percent;
            var strength = surge ? sector.surge : sector.regular;
            int waves = strength.waves - sector.opening();
            int total = strength.min + random.applyAsInt(strength.max - strength.min + 1);
            int mobile = total - 3 * sector.opening();
            int offset = random.applyAsInt(waves);
            for (int i = 0; i < sector.lanes.size(); i++) {
                var group = lanes.get(sector.lanes.get(i));
                int size = 0;
                if (i < sector.opening()) size = 3;
                else if (i < strength.waves) {
                    size = mobile / waves;
                    if ((i - sector.opening() + offset) % waves < mobile % waves) size++;
                }
                int delay = group.delay();
                if (delay > 0) {
                    if (surge && sector.zone != 1) delay = delay * 4 / 5;
                    int spread = Math.min(5, delay / 50);
                    delay += (random.applyAsInt(2 * spread + 1) - spread) * 10;
                }
                int first = random.applyAsInt(group.spawn().size());
                orders.put(group.id(), clock.new Order(size, delay, first));
            }
        }
        return Map.copyOf(orders);
    }

    private final int separation;
    private Order last;
    private int next;

    private TerminalHorde(int separation) { this.separation = separation; }

    final class Order {
        private final int size, delay, firstSlot;
        private int waited;

        private Order(int size, int delay, int firstSlot) {
            this.size = size;
            this.delay = delay;
            this.firstSlot = firstSlot;
        }

        int size() { return size; }
        int delay() { return delay; }
        int firstSlot() { return firstSlot; }

        // Called once per encounter pass, regardless of how many players are nearby.
        boolean due(boolean present) {
            if (!present || size == 0) return false;
            if (waited >= delay) return true;
            waited += 10;
            return false;
        }

        boolean ready(int now) { return last == this || now >= next; }

        // A partial dispatch can finish as slots open up. A different wave
        // waits from the last successful insertion, including on a revisit.
        void dispatched(int now) {
            last = this;
            next = now + separation;
        }
    }
}
