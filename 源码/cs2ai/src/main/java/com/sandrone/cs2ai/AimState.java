package com.sandrone.cs2ai;

import java.util.ArrayDeque;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

final class AimState {
    private Entity target;
    private final ArrayDeque<Integer> pending = new ArrayDeque<>();
    Vec3 observed, planned;
    int misses;

    void track(Entity next, int now) {
        if (target != next) {
            target = next;
            pending.clear();
            observed = planned = null;
            misses = 0;
        }
        while (!pending.isEmpty() && pending.peekFirst() <= now) {
            pending.removeFirst();
            misses = Math.min(8, misses + 1);
        }
    }
    void fired(int now, double flight) {
        pending.addLast(now + Math.clamp((int)Math.ceil(flight) + 6, 8, 40));
    }
    void confirmed(Entity victim) {
        if (victim == target) {
            pending.clear();
            misses = 0;
        }
    }
    float feedback(float error) {
        return error * (1f - Math.min(4, misses / 2) * .025f);
    }
}
