package com.sandrone.cs2footsteps.audio;

import java.util.List;
import java.util.function.ToDoubleFunction;

/** A shared admission policy for the client tick, the decoder queue and OpenAL sources. */
public final class AudioPriority {
    public static final double BLAST = 3;
    public static final double LOCAL = 2;
    public static final double EFFECT = 1.99;
    public static final int MAX_REMOTE_VOICES = 12;
    public static final int MAX_REMOTE_PER_PLAYER = 2;
    static final int MAX_PENDING = 32;
    static final int MAX_SOURCES = 16;
    public static final int FREE = -1;
    public static final int REJECT = -2;

    private AudioPriority() {}

    public interface Step {
        Object player();
        double priority();
    }

    public static double footstep(boolean own, boolean player, double weight) {
        // Preserve relative loudness within each tier without letting a loud bot evict a player.
        return own ? LOCAL : (player ? 1 : 0) + .98 * weight / (1 + weight);
    }

    public static int remoteSlot(List<? extends Step> playing, Step next) {
        if (next.priority() >= LOCAL) return FREE;
        int remote = 0, same = 0, weakest = FREE, fromPlayer = FREE;
        for (int i = 0; i < playing.size(); i++) {
            Step voice = playing.get(i);
            if (voice.priority() >= LOCAL) continue;
            remote++;
            if (weakest < 0 || playing.get(weakest).priority() > voice.priority()) weakest = i;
            if (voice.player() != next.player()) continue;
            same++;
            if (fromPlayer < 0 || playing.get(fromPlayer).priority() > voice.priority()) fromPlayer = i;
        }
        int victim = same >= MAX_REMOTE_PER_PLAYER ? fromPlayer : remote >= MAX_REMOTE_VOICES ? weakest : FREE;
        return victim >= 0 && playing.get(victim).priority() >= next.priority() ? REJECT : victim;
    }

    static <T> int slot(List<T> voices, int limit, double incoming, ToDoubleFunction<T> priority) {
        if (voices.size() < limit) return FREE;
        int weakest = 0;
        for (int i = 1; i < voices.size(); i++) {
            if (priority.applyAsDouble(voices.get(i)) < priority.applyAsDouble(voices.get(weakest))) weakest = i;
        }
        return priority.applyAsDouble(voices.get(weakest)) > incoming ? REJECT : weakest;
    }

    static <T> int next(List<T> voices, ToDoubleFunction<T> priority) {
        int best = 0;
        for (int i = 1; i < voices.size(); i++) {
            if (priority.applyAsDouble(voices.get(i)) > priority.applyAsDouble(voices.get(best))) best = i;
        }
        return best;
    }
}
