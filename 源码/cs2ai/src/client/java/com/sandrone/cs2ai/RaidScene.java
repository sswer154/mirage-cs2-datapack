package com.sandrone.cs2ai;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;

/** Client clock, driven by the event age on entry, pause and resume, never by area entry. */
final class RaidScene {
    BlockPos origin;
    BlockPos[] marks = {};
    boolean snow, paused;
    private boolean participant, pulse;
    private int age = -1, recovery;
    static final int FADE = 10;

    void receive(CompoundTag tag, BlockPos player) {
        boolean wasDark = dark(player);
        int elapsed = tag.getInt("outage");
        var next = BlockPos.of(tag.getLong("origin"));
        participant = tag.getBoolean("participant");
        recovery = wasDark && participant && next.equals(origin) && elapsed < 0 ? FADE : 0;
        origin = next;
        age = elapsed;
        paused = tag.getBoolean("paused");
        snow = tag.getBoolean("snow");
        pulse = tag.getBoolean("start") && dark(player) && !paused;
        marks = java.util.Arrays.stream(tag.getLongArray("marks")).limit(96).mapToObj(BlockPos::of)
                .toArray(BlockPos[]::new);
    }

    boolean inside(RaidLighting.Area area, BlockPos world) {
        return origin != null && world != null && area.contains(world.subtract(origin));
    }

    boolean dark(BlockPos player) {
        return participant && age >= 0 && inside(RaidLighting.Area.ENGINE, player);
    }

    void step(BlockPos player) {
        if (!inside(RaidLighting.Area.ENGINE, player)) {
            recovery = 0;
            pulse = false;
        }
        if (paused) return;
        if (age >= 0) age = Math.min(200, age + 1);
        if (recovery > 0) recovery--;
    }

    boolean flicker(boolean reduced) {
        return !reduced && pulse && !paused && (age >= 3 && age < 5 || age >= 10 && age < 13);
    }

    // Positive values darken the scene. Negative values give a short soft lift on power return.
    float shade(BlockPos player, boolean reduced, float partial) {
        if (!participant || !inside(RaidLighting.Area.ENGINE, player)) return 0;
        if (age < 0) return reduced ? 0 : -.08f * Math.max(0, recovery - partial) / FADE;
        if (flicker(reduced)) return .15f;
        float t = Math.clamp((age + (paused ? 0 : partial) - 60) / 140f, 0, 1);
        return .35f - .20f * t * t * (3 - 2 * t);
    }

    static float gust(long tick) {
        double phase = (tick % 240 - 60) / 48.0;
        return Math.abs(phase) < 1 ? (float)(.5 + .5 * Math.cos(Math.PI * phase)) : 0;
    }
}
