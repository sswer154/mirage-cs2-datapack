package com.sandrone.cs2pve.fx;

import com.sandrone.cs2pve.fx.PveBatch.Cue;
import com.sandrone.cs2pve.fx.PveBatch.Emitter;
import com.sandrone.cs2pve.fx.PveBatch.Shape;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.phys.Vec3;

/** All producers share a session queue. Reserve room for late warnings even after heavy ambient effects. */
final class PveBudget {
    static final int MAX_PACKETS = 512, LEGACY_PACKETS = 96, CLIENT_SAMPLES = 384, LEGACY_SAMPLES = 192;
    enum Priority { WARNING, TRAJECTORY, AMBIENT }
    private record Entry(Cue cue, Object recipient) {}

    private final List<Entry> warnings = new ArrayList<>(), trajectories = new ArrayList<>(), ambient = new ArrayList<>();

    void clearWarnings(Object recipient) {
        if (recipient != null) warnings.removeIf(entry -> entry.recipient == recipient);
    }

    void add(Cue cue, Priority priority, Object recipient) {
        List<Entry> bucket = switch (priority) {
            case WARNING -> warnings;
            case TRAJECTORY -> trajectories;
            case AMBIENT -> ambient;
        };
        if (bucket.size() < PveBatch.MAX_CUES) bucket.add(new Entry(cue,recipient));
    }

    List<Cue> select(Vec3 eye, Object viewer) {
        List<Cue> visible = new ArrayList<>();
        for (List<Entry> bucket : List.of(warnings,trajectories,ambient)) {
            for (Entry entry : bucket) {
                if ((entry.recipient == null || entry.recipient == viewer) && entry.cue.nearby(eye)) {
                    visible.add(entry.cue);
                    if (visible.size() == PveBatch.MAX_CUES) return visible;
                }
            }
        }
        return visible;
    }

    static boolean singleCloud(List<Cue> cues) {
        return cues.size() == 1 && cues.getFirst().shape() == Shape.CLOUD;
    }

    static int legacyShare(int total,int legacy) {
        return Math.min(LEGACY_PACKETS,Math.max(0,MAX_PACKETS-total+legacy) / Math.max(1,legacy));
    }

    /** Use the same endpoint/whole-circle sampler on either side. Never truncate just one side of a warning. */
    static int draw(List<Cue> cues, int available, boolean legacy, Emitter emitter) {
        int remaining = available, shapes = 0, samples = legacy ? LEGACY_SAMPLES : available;
        int vanillaClouds = 6;
        for (Cue cue : cues) if (cue.geometry()) shapes++;
        for (Cue cue : cues) {
            if (remaining <= 0 || samples <= 0) break;
            int count = Math.min(samples,cue.samples());
            if (cue.geometry()) {
                int minimum = cue.shape() == Shape.LINE ? 2 : Math.min(6,cue.samples());
                int fair = Math.max(minimum,Math.min(samples,remaining)/shapes--);
                if (legacy) count = Math.min(count,Math.max(minimum,Math.min(16,(count+1)/2)));
                else if (cue.shape() == Shape.RING) count = Math.min(count,cue.count() >= 40 ? 32 : 24);
                count = Math.min(count,Math.min(remaining,fair));
                if (count < minimum) continue;
            } else {
                if (cue.shape() == Shape.CLOUD && legacy && cue.ink() != Palette.FLASH
                        && cue.ink() != Palette.SONIC && vanillaClouds-- <= 0) continue;
                if (count >= 4) count = (3*count+3)/4;
                if (legacy) {
                    count = Math.min(count,6);
                    if (cue.trail() && remaining == 1) count = 1;
                }
            }
            if (!legacy) count = Math.min(count,remaining);
            cue.emit(count,emitter);
            int packets = cue.geometry() ? count : cue.trail() && count > 1 ? 2 : 1;
            remaining -= legacy ? packets : count;
            samples -= count;
        }
        return available-remaining;
    }
}
