package com.sandrone.cs2fairplay;

import java.util.function.BooleanSupplier;

/** One ledger per PlayerRun. Only successful deliveries spend a rest quota. */
final class ChallengeServices {
    static final String OBJECTIVE = "cs2_pve_service";
    static final int REROLL_PRICE = 600;
    private static final int CYCLE_WAVES = 10;
    // Server-only cs2shop reads these flags for display. Commands use the ledger itself.
    private static final int GIFTED = 8;
    private static final int CAN_REROLL = 16;
    private static final int WEEKLY = 32;
    private static final int REROLLED = 64;
    private static final int NO_ALTERNATIVE = 128;
    private static final int PENDING = 256;
    private static final int ACTIVE = 512;

    enum Service {
        AMMO(1, 100, "常规补给", "无法完成常规补给，请检查领取人的装备及背包空间。"),
        ARMOR(2, 280, "护甲补给", "领取人的护甲无需补给。"),
        HEAL(4, 180, "医疗补给", "领取人当前无需治疗。");

        final int bit;
        final int price;
        final String label;
        final String failed;

        Service(int bit, int price, String label, String failed) {
            this.bit = bit;
            this.price = price;
            this.label = label;
            this.failed = failed;
        }
    }

    private int restWave;
    private int received;
    private int rerolledCycle = -1;

    private int used(int upcoming) {
        return restWave == upcoming ? received : 0;
    }

    private void record(int upcoming, int flag) {
        received = used(upcoming) | flag;
        restWave = upcoming;
    }

    String supply(int upcoming, int balance, Service service, ChallengeServices recipient, BooleanSupplier deliver) {
        if (upcoming <= 0 || upcoming < restWave || upcoming < recipient.restWave) return "休整已结束。";
        boolean gift = recipient != this;
        if ((recipient.used(upcoming) & service.bit) != 0) return "领取人本次休整已领取" + service.label + "。";
        if (gift && (used(upcoming) & GIFTED) != 0) return "本次休整已为队友代付过一次。";
        if (balance < service.price) return "挑战积分不足。";
        if (!deliver.getAsBoolean()) return service.failed;
        recipient.record(upcoming, service.bit);
        if (gift) record(upcoming, GIFTED);
        return null;
    }

    static float healTo(float health, float maximum) {
        return health <= 0 || health >= maximum ? health : Math.min(maximum, health + 6);
    }

    private static int cycle(int upcoming) {
        return (upcoming - 1) / CYCLE_WAVES;
    }

    private int rerollFlags(int upcoming, boolean weekly, boolean solo, ChallengePerks perks) {
        int flags = weekly ? WEEKLY : 0;
        if (cycle(upcoming) <= rerolledCycle) flags |= REROLLED;
        if (perks.hasPendingOptions()) {
            flags |= PENDING;
            if (!perks.hasAlternative(solo)) flags |= NO_ALTERNATIVE;
        }
        if (flags == PENDING && upcoming >= 3 && upcoming % 2 == 1) flags |= CAN_REROLL;
        return flags;
    }

    int status(int upcoming, boolean weekly, boolean solo, ChallengePerks perks) {
        return ACTIVE | used(upcoming) | rerollFlags(upcoming, weekly, solo, perks);
    }

    String reroll(int upcoming, boolean weekly, boolean solo, ChallengePerks perks, int balance, long seed) {
        int flags = rerollFlags(upcoming, weekly, solo, perks);
        if ((flags & WEEKLY) != 0) return "每周挑战禁用强化重抽。";
        if ((flags & REROLLED) != 0) return "本周期已重抽，每十波限一次。";
        if ((flags & NO_ALTERNATIVE) != 0) return "没有其他可选强化，未扣分。";
        if ((flags & CAN_REROLL) == 0) return "第 3 波起，在奇数波开局前有待选强化时可重抽。";
        if (balance < REROLL_PRICE) return "强化重抽需要 600 积分。";
        if (!perks.reroll(seed, solo)) return "没有其他可选强化，未扣分。";
        rerolledCycle = cycle(upcoming);
        return null;
    }
}
