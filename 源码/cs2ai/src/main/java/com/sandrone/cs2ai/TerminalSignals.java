package com.sandrone.cs2ai;

import java.util.EnumMap;
import net.minecraft.world.phys.Vec3;

/** Shared by the entire run, independent of loaded entities and of the ticket clock. */
final class TerminalSignals {
    enum Event { APPROACH, ARMORY, MARINE, RAIL, DEPOTS, PUMP, YARD, PIER }

    private final EnumMap<Event, Integer> entered = new EnumMap<>(Event.class);
    private static final int MINUTE = 1200;
    // Pace the reference encounters for the 45-minute campaign. No event
    // blocks a mission objective and a second player never resets a timer.
    static final int ADMIN = 855 * 20;
    static final int FUEL = 22 * MINUTE;
    static final int YARD = 28 * MINUTE;
    static final int PIER = 29 * MINUTE;
    static final int TRANSFER = 30 * MINUTE;

    private static boolean strip(double x, double z, double x1, double z1, double x2, double z2,
                                 double radius) {
        double dx = x2 - x1, dz = z2 - z1;
        double along = (x - x1) * dx + (z - z1) * dz;
        double norm = dx * dx + dz * dz;
        double side = (x - x1) * dz - (z - z1) * dx;
        return along >= 0 && along <= norm && side * side <= radius * radius * norm;
    }

    // Oriented lanes fitted to the observed entrances, in survey space.
    // These are encounter cues, never used for clipping an AI path.
    void visit(Vec3 feet, int now) {
        if (feet.y < 62 || feet.y >= 74) return;
        double x = feet.x, z = feet.z;
        if (strip(x, z, 778, 294, 822, 302, 9)) remember(Event.APPROACH, now);
        if (x >= 735 && x < 800 && z >= 232 && z < 299) remember(Event.ARMORY, now);
        if (x >= 750 && x < 803 && z >= 179 && z < 227 + .268 * (x - 774.5) && z < 232)
            remember(Event.MARINE, now);
        if (strip(x, z, 772, 393, 886, 399, 6.5)) remember(Event.RAIL, now);
        if (strip(x, z, 620, 353, 639, 357, 5.5) || strip(x, z, 606, 344, 623, 361, 4))
            remember(Event.DEPOTS, now);
        if (z >= 150 && z < 192 && x >= 249 + .268 * (189 - z) && x < 261 + .268 * (189 - z))
            remember(Event.PUMP, now);
        if (strip(x, z, 330, 315, 371, 294, 9) || strip(x, z, 190, 463, 258, 465, 10))
            remember(Event.YARD, now);
        if (x >= 54 && x < 104 && z >= 554 && z < 580) remember(Event.PIER, now);
    }

    private void remember(Event event, int now) { entered.putIfAbsent(event, now); }
    boolean seen(Event event) { return entered.containsKey(event); }

    boolean ready(String group, int now) {
        return switch (group) {
            case "armory", "armory_east" -> seen(Event.APPROACH) || seen(Event.ARMORY);
            case "scav3", "scav3b", "scav3c" -> seen(Event.ARMORY);
            case "screening", "scav4", "scav4b", "scav4c" -> seen(Event.MARINE);
            case "siding" -> seen(Event.RAIL);
            case "admin" -> now >= ADMIN;
            case "depots", "depots_west" -> seen(Event.DEPOTS);
            case "fuel" -> seen(Event.PUMP) || now >= FUEL;
            case "fork", "north", "sheds" -> seen(Event.YARD) || now >= YARD;
            case "pier", "garrison7" -> seen(Event.PIER);
            default -> true;
        };
    }

    boolean movePier(int now) {
        Integer first = entered.get(Event.PIER);
        if (first == null) return false;
        // Fast runs encounter the original T5 deployment. A late arrival
        // can find the same three fighters already far down the quay.
        return now >= TRANSFER || now - first >= TRANSFER - PIER;
    }

    boolean clocked(String id) {
        return switch (id) {
            case "armory", "armory_east", "scav3", "scav3b", "scav3c", "scav4", "scav4b",
                 "scav4c", "screening", "admin", "siding", "depots", "depots_west", "fuel",
                 "fork", "north", "sheds", "pier", "garrison7" -> true;
            default -> false;
        };
    }
}
