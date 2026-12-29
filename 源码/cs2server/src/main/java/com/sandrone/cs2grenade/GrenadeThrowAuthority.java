package com.sandrone.cs2grenade;

import java.util.Objects;
import java.util.Set;

/**
 * 服务端三键拉环投掷状态规则，与具体 Minecraft 实例解耦以便回归测试。
 */
final class GrenadeThrowAuthority {
    static final int PIN_MIN_TICKS = 6;
    static final int DRAW_LATENCY_TOLERANCE = 2;
    static final int WORLD_INTERACT_WINDOW = 1;

    private GrenadeThrowAuthority() {
    }

    static final class PinState {
        final int seq;
        final int slot;
        final String util;
        final int pinTick;
        final int minReadyTick;
        final Object raidScope;
        Object itemData;
        boolean released;
        GrenadeThrowPayload.ThrowStrength releaseStrength;

        PinState(int seq, int slot, String util, int pinTick, int minReadyTick, Object raidScope) {
            this.seq = seq;
            this.slot = slot;
            this.util = util;
            this.pinTick = pinTick;
            this.minReadyTick = minReadyTick;
            this.raidScope = raidScope;
        }
    }

    record StartResult(boolean accepted, PinState pin) {
    }

    enum ReleaseKind {
        IGNORE,
        INVALID_CANCEL,
        THROW_NOW,
        QUEUED
    }

    record ReleaseResult(ReleaseKind kind, GrenadeThrowPayload.ThrowStrength strength) {
        static final ReleaseResult IGNORE = new ReleaseResult(ReleaseKind.IGNORE, null);
        static final ReleaseResult INVALID_CANCEL = new ReleaseResult(ReleaseKind.INVALID_CANCEL, null);
        static final ReleaseResult QUEUED = new ReleaseResult(ReleaseKind.QUEUED, null);

        static ReleaseResult throwNow(GrenadeThrowPayload.ThrowStrength strength) {
            return new ReleaseResult(ReleaseKind.THROW_NOW, strength);
        }
    }

    enum TickKind {
        NONE,
        KEEP,
        CANCEL,
        THROW
    }

    record TickResult(TickKind kind, GrenadeThrowPayload.ThrowStrength strength) {
        static final TickResult NONE = new TickResult(TickKind.NONE, null);
        static final TickResult KEEP = new TickResult(TickKind.KEEP, null);
        static final TickResult CANCEL = new TickResult(TickKind.CANCEL, null);

        static TickResult throwNow(GrenadeThrowPayload.ThrowStrength strength) {
            return new TickResult(TickKind.THROW, strength);
        }
    }

    static boolean isDowned(Set<String> tags) {
        return tags != null && (tags.contains("cs2_raid_down")
                || tags.contains("cs2_rainport_down")
                || tags.contains("cs2_hunt_down"));
    }

    // The client cycles through positive 31-bit values. Ignore a retransmitted
    // start even after its original pin has already been thrown or cancelled.
    static boolean fresh(int seq, Integer last) {
        if (seq <= 0) return false;
        if (last == null) return true;
        int advance = (seq - last) & Integer.MAX_VALUE;
        return advance > 0 && advance < (1 << 30);
    }

    static boolean worldInteractRecent(Integer lastInteractTick, int now) {
        return lastInteractTick != null && now - lastInteractTick >= 0
                && now - lastInteractTick <= WORLD_INTERACT_WINDOW;
    }

    static double speedMultiplier(GrenadeType type, GrenadeThrowPayload.ThrowStrength strength) {
        return switch (strength) {
            case HIGH -> type.speedHighScale();
            case MID -> type.speedMidScale();
            case LOW -> type.speedLowScale();
        };
    }

    static StartResult tryStart(PinState existing, boolean hasLegacyPending, boolean eligible, int now,
                                Integer drawReady, int seq, int slot, String util, Object raidScope) {
        if (!eligible || existing != null || hasLegacyPending || seq <= 0 || slot < 0 || slot > 8
                || util == null || util.isEmpty()) {
            return new StartResult(false, null);
        }
        if (drawReady != null && now + DRAW_LATENCY_TOLERANCE < drawReady) {
            return new StartResult(false, null);
        }
        int baseReady = Math.max(now, drawReady == null ? now : drawReady);
        return new StartResult(true, new PinState(seq, slot, util, now, baseReady + PIN_MIN_TICKS, raidScope));
    }

    static ReleaseResult handleRelease(PinState pin, boolean eligible, int now, int seq, int slot,
                                       String util, Object raidScope, GrenadeThrowPayload.ThrowStrength strength) {
        if (pin == null || pin.seq != seq) {
            return ReleaseResult.IGNORE;
        }
        if (!eligible || pin.slot != slot || !pin.util.equals(util) || !Objects.equals(pin.raidScope, raidScope)) {
            return ReleaseResult.INVALID_CANCEL;
        }
        if (pin.released) {
            return ReleaseResult.IGNORE;
        }
        if (now >= pin.minReadyTick) {
            return ReleaseResult.throwNow(strength);
        }
        pin.released = true;
        pin.releaseStrength = strength;
        return ReleaseResult.QUEUED;
    }

    static TickResult tickPin(PinState pin, boolean eligible, int now, int currentSlot,
                              String currentUtil, Object currentRaidScope) {
        if (pin == null) {
            return TickResult.NONE;
        }
        if (!eligible || currentSlot != pin.slot || !pin.util.equals(currentUtil)
                || !Objects.equals(pin.raidScope, currentRaidScope)) {
            return TickResult.CANCEL;
        }
        if (pin.released && now >= pin.minReadyTick) {
            return TickResult.throwNow(pin.releaseStrength);
        }
        return TickResult.KEEP;
    }

    static boolean matchesCancel(PinState pin, int seq) {
        return pin != null && pin.seq == seq;
    }
}
