package com.sandrone.cs2footsteps;

import com.sandrone.cs2footsteps.GrenadeThrowPayload.Action;
import com.sandrone.cs2footsteps.GrenadeThrowPayload.ThrowStrength;
import java.util.ArrayDeque;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * 客户端三键拉环输入状态机：左键高抛、双键中抛、右键低抛，含双键松开容错与反悔切档。
 */
final class GrenadeThrowInput {
    static final int MID_RELEASE_GRACE = 3;

    private boolean pinned;
    private int seq;
    private int pinnedSlot = -1;
    private String pinnedItemKey;
    private ThrowStrength strength = ThrowStrength.HIGH;
    private boolean midLatched;
    private int midGraceRemaining;
    private boolean waitForRelease;

    // KeyMapping consumes clicks before ClientTick.Post. Keep presses that were
    // already released by the time the tick polls the physical key state.
    private int clickSlot = -1;
    private String clickItem;
    private boolean clickLeft, clickRight;
    private static final int QUEUE_TICKS = 8;
    private int sampleTick, startedAt;
    private record Queued(Decision cancel, String key, int start) {}
    private final ArrayDeque<Queued> queued = new ArrayDeque<>();

    void press(int slot, String key, boolean left) {
        if (key == null || waitForRelease) return;
        if (slot != clickSlot || !key.equals(clickItem)) clearClicks();
        clickSlot = slot;
        clickItem = key;
        if (left) clickLeft = true;
        else clickRight = true;
    }

    private void clearClicks() {
        clickSlot = -1;
        clickItem = null;
        clickLeft = clickRight = false;
    }

    // A quick release can still be queued on the server for six ticks plus two
    // ticks of draw tolerance. A menu or a slot change can still cancel that pin.
    void sample(boolean eligible, boolean onCooldown, int slot, String key, boolean left, boolean right,
                boolean rightAllowed, Consumer<Decision> send) {
        sampleTick++;
        // A rejected second tap must not displace a still-queued first tap.
        // At most one start per sample, only the last eight ticks can be pending.
        for (var it = queued.iterator(); it.hasNext();) {
            var candidate = it.next();
            if (sampleTick - candidate.start() > QUEUE_TICKS) {
                it.remove();
            } else if (!eligible || slot != candidate.cancel().slot() || !Objects.equals(candidate.key(), key)) {
                send.accept(candidate.cancel());
                it.remove();
            }
        }
        boolean matched = slot == clickSlot && Objects.equals(key, clickItem);
        boolean pressedLeft = matched && clickLeft, pressedRight = matched && clickRight;
        clearClicks();
        var decision = tick(eligible, onCooldown, slot, key, left || pressedLeft, right || pressedRight,
                rightAllowed || pressedRight);
        if (decision != null) emit(decision, key, send);
        if (pinned && !left && !right && (pressedLeft || pressedRight)) {
            var up = tick(eligible, onCooldown, slot, key, false, false, false);
            if (up != null) emit(up, key, send);
        }
    }

    private void emit(Decision d, String key, Consumer<Decision> send) {
        if (d.action() == Action.PIN_START) {
            startedAt = sampleTick;
        } else if (d.action() == Action.RELEASE && sampleTick - startedAt < QUEUE_TICKS) {
            var cancel = new Decision(Action.CANCEL, d.seq(), d.slot(), d.strength());
            queued.addLast(new Queued(cancel, key, startedAt));
        }
        send.accept(d);
    }

    record Decision(Action action, int seq, int slot, ThrowStrength strength) {
    }

    static boolean grenadeUtil(String util) {
        return !util.isEmpty() && !"repair_kit".equals(util)
                && !"surgery_kit".equals(util) && !"golden_star".equals(util);
    }

    static String hudLabel(ThrowStrength strength) {
        return switch (strength) {
            case HIGH -> "高抛";
            case MID -> "中抛";
            case LOW -> "低抛";
        };
    }

    Decision tick(boolean eligible, boolean onCooldown, int slot, String itemKey,
                  boolean leftDown, boolean rightDown, boolean rmbAuthorized) {
        if (!eligible) {
            if (pinned) {
                int oldSeq = seq;
                int oldSlot = pinnedSlot;
                ThrowStrength oldStrength = strength;
                clearPin();
                waitForRelease = leftDown || rightDown;
                return new Decision(Action.CANCEL, oldSeq, oldSlot, oldStrength);
            }
            // A shot or interaction begun with another item must not turn into a pin.
            waitForRelease = leftDown || rightDown;
            return null;
        }
        if (pinned) {
            if (slot != pinnedSlot || !Objects.equals(itemKey, pinnedItemKey)) {
                int oldSeq = seq;
                int oldSlot = pinnedSlot;
                ThrowStrength oldStrength = strength;
                clearPin();
                waitForRelease = leftDown || rightDown;
                return new Decision(Action.CANCEL, oldSeq, oldSlot, oldStrength);
            }
            if (leftDown && rightDown) {
                midLatched = true;
                midGraceRemaining = 0;
                strength = ThrowStrength.MID;
                return null;
            }
            if (!leftDown && !rightDown) {
                int outSeq = seq;
                int outSlot = pinnedSlot;
                ThrowStrength outStrength = strength;
                clearPin();
                waitForRelease = false;
                return new Decision(Action.RELEASE, outSeq, outSlot, outStrength);
            }
            if (midLatched) {
                if (midGraceRemaining == 0) {
                    midGraceRemaining = MID_RELEASE_GRACE;
                } else {
                    midGraceRemaining--;
                    if (midGraceRemaining == 0) {
                        midLatched = false;
                        strength = leftDown ? ThrowStrength.HIGH : ThrowStrength.LOW;
                    }
                }
            } else {
                strength = leftDown ? ThrowStrength.HIGH : ThrowStrength.LOW;
            }
            return null;
        }
        if (waitForRelease) {
            if (!leftDown && !rightDown) {
                waitForRelease = false;
            }
            return null;
        }
        if (onCooldown) {
            return null;
        }
        boolean effectiveRight = rightDown && (rmbAuthorized || leftDown);
        if (leftDown || effectiveRight) {
            seq = (seq + 1) & 0x7FFFFFFF;
            if (seq == 0) {
                seq = 1;
            }
            pinned = true;
            pinnedSlot = slot;
            pinnedItemKey = itemKey;
            if (leftDown && effectiveRight) {
                strength = ThrowStrength.MID;
                midLatched = true;
            } else if (leftDown) {
                strength = ThrowStrength.HIGH;
                midLatched = false;
            } else {
                strength = ThrowStrength.LOW;
                midLatched = false;
            }
            midGraceRemaining = 0;
            return new Decision(Action.PIN_START, seq, slot, strength);
        }
        return null;
    }

    void onServerCancel(int cancelSeq, boolean anyKeyDown) {
        queued.removeIf(candidate -> candidate.cancel().seq() == cancelSeq);
        if (pinned && seq == cancelSeq) {
            clearPin();
            waitForRelease = anyKeyDown;
        }
    }

    void reset() {
        clearPin();
        clearClicks();
        queued.clear();
        waitForRelease = false;
    }

    private void clearPin() {
        pinned = false;
        pinnedSlot = -1;
        pinnedItemKey = null;
        midLatched = false;
        midGraceRemaining = 0;
    }

    boolean isPinned() {
        return pinned;
    }

    ThrowStrength currentStrength() {
        return strength;
    }

    int currentSeq() {
        return seq;
    }
}
