package com.sandrone.cs2footsteps;

import com.sandrone.cs2footsteps.GrenadeThrowPayload.Action;
import com.sandrone.cs2footsteps.GrenadeThrowPayload.ThrowStrength;
import java.util.Objects;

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

    record Decision(Action action, int seq, int slot, ThrowStrength strength) {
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
            if (!leftDown && !rightDown) {
                waitForRelease = false;
            }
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
        if (pinned && seq == cancelSeq) {
            clearPin();
            waitForRelease = anyKeyDown;
        }
    }

    void reset() {
        clearPin();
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
