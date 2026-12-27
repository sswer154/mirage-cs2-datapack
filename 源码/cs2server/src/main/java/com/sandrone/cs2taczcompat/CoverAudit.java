package com.sandrone.cs2taczcompat;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

/** A synchronous TaCZ damage call can straddle two armor components. Never key this by player or time. */
public final class CoverAudit {
    private static final ThreadLocal<Hit> ACTIVE = new ThreadLocal<>();
    private final List<Entry> entries = new ArrayList<>();
    private int overflow;

    public record Hit(Entity shooter, Entity victim, int bullet, String material, Vec3 entry, Vec3 exit, float retained) {}
    public record Entry(int tick, int round, int bullet, String shooter, String victim, String weapon,
                        String material, double[] entry, double[] exit, float retained) {}

    public static Hit swap(Hit value) {
        Hit previous = ACTIVE.get();
        if (value == null) ACTIVE.remove();
        else ACTIVE.set(value);
        return previous;
    }

    public boolean record(Entity shooter, Entity target, int tick, int round, String weapon) {
        var hit = ACTIVE.get();
        if (hit == null || shooter != hit.shooter || target != hit.victim) return false;
        if (entries.size() < 4096) {
            entries.add(new Entry(tick, round, hit.bullet, shooter.getScoreboardName(), target.getScoreboardName(),
                    weapon, hit.material, xyz(hit.entry), xyz(hit.exit), hit.retained));
        } else overflow++;
        return true;
    }

    private static double[] xyz(Vec3 v) { return new double[] {v.x, v.y, v.z}; }
    public boolean empty() { return entries.isEmpty(); }
}
