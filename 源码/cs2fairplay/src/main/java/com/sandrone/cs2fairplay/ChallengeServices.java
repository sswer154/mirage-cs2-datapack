package com.sandrone.cs2fairplay;

import java.util.function.BooleanSupplier;

/** One ledger per PlayerRun. Only successful deliveries spend a rest quota. */
final class ChallengeServices {
    static final String OBJECTIVE = "cs2_pve_service";
    static final int REROLL_PRICE = 300;
    static final int EXTRA_PRICE = 1200;
    static final int UPGRADE_PRICE = 500;
    /** Also written into the service scoreboard so cs2shop can render the armor upgrade. */
    static final int ARMOR_UPGRADED = 1 << 27;
    private static final int CYCLE_WAVES = 10;
    // Server-only cs2shop reads these flags for display. Commands use the ledger itself.
    private static final int GIFTED = 8;
    private static final int CAN_REROLL = 16;
    private static final int WEEKLY = 32;
    private static final int REROLLED = 64;
    private static final int NO_ALTERNATIVE = 128;
    private static final int PENDING = 256;
    private static final int ACTIVE = 512;
    private static final int OFFER_REROLLED = 2048;
    private static final int USED_REROLL = 4096;
    private static final int CAN_BUY = 8192;
    private static final int EXTRA_THIS_REST = 16384;
    private static final int MAXED = 32768;
    private static final int EXTRA_SHIFT = 16;

    enum Service {
        ARMOR(2, 280, "护甲补给", "领取人的护甲无需补给。"),
        HEAL(4, 180, "医疗补给", "领取人当前无需治疗或临时护盾。");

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
    private int offerCycle = -1;
    private int rerolls;
    private int extras;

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

    // A personal upgrade is independent of the once-per-rest repair and gift ledgers.
    static String upgradeArmor(int balance, boolean upgraded, BooleanSupplier deliver) {
        if (upgraded) return "护甲已经升级为下界合金。";
        if (balance < UPGRADE_PRICE) return "挑战积分不足。";
        if (!deliver.getAsBoolean()) return "无法升级整套护甲，请先检查装备栏。未扣分。";
        return null;
    }

    static float healTo(float health, float maximum) {
        return health <= 0 || health >= maximum ? health : maximum;
    }

    private static int cycle(int upcoming) {
        return (upcoming - 1) / CYCLE_WAVES;
    }

    private void startCycle(int upcoming) {
        int current = cycle(upcoming);
        if (current > offerCycle) {
            offerCycle = current;
            rerolls = extras = 0;
        }
    }

    int status(int upcoming, boolean weekly, boolean solo, ChallengePerks perks) {
        if (upcoming <= 0 || upcoming < restWave || cycle(upcoming) < offerCycle) return 0;
        int flags = ACTIVE | used(upcoming);
        if (weekly) flags |= WEEKLY;
        if (cycle(upcoming) == offerCycle) {
            if (rerolls > 0) flags |= USED_REROLL;
            if (rerolls >= 2) flags |= REROLLED;
            flags |= extras << EXTRA_SHIFT;
        }
        if (perks.hasPendingOptions()) {
            flags |= PENDING;
            if (perks.rerolled()) flags |= OFFER_REROLLED;
            if (!perks.hasAlternative(solo)) flags |= NO_ALTERNATIVE;
            if (upcoming >= 3 && (flags & (WEEKLY | REROLLED | NO_ALTERNATIVE | OFFER_REROLLED)) == 0)
                flags |= CAN_REROLL;
        } else if (!perks.canUpgrade(solo)) {
            flags |= MAXED;
        } else if (upcoming >= 3 && (flags & EXTRA_THIS_REST) == 0 && (flags >>> EXTRA_SHIFT) < 3) {
            flags |= CAN_BUY;
        }
        return flags;
    }

    String reroll(int upcoming, boolean weekly, boolean solo, ChallengePerks perks, int balance, long seed) {
        int flags = status(upcoming, weekly, solo, perks);
        if ((flags & WEEKLY) != 0) return "每周挑战禁用强化重抽。";
        if ((flags & OFFER_REROLLED) != 0) return "本次抽选已经重抽过。";
        if ((flags & REROLLED) != 0) return "本周期已重抽两次。";
        if ((flags & NO_ALTERNATIVE) != 0) return "没有其他可选强化，未扣分。";
        if ((flags & CAN_REROLL) == 0) return "第 3 波起，有待选强化时可重抽。";
        if (balance < REROLL_PRICE) return "强化重抽需要 300 积分。";
        if (!perks.reroll(seed ^ (long) (cycle(upcoming) == offerCycle ? rerolls : 0) * 0x9E3779B97F4A7C15L, solo))
            return "没有其他可选强化，未扣分。";
        startCycle(upcoming);
        rerolls++;
        record(upcoming, 0);
        return null;
    }

    String extra(int upcoming, boolean weekly, boolean solo, ChallengePerks perks, int balance, long runSeed) {
        int flags = status(upcoming, weekly, solo, perks);
        if ((flags & PENDING) != 0) return "请先领取当前待选强化。";
        if ((flags & MAXED) != 0) return "所有可选强化已满级。";
        if ((flags & EXTRA_THIS_REST) != 0) return "本次休整已购买额外强化抽选。";
        int purchased = flags >>> EXTRA_SHIFT;
        if (purchased >= 3) return "本周期额外强化抽选已用完。";
        if ((flags & CAN_BUY) == 0) return "第 3 波起可在休整期间购买。";
        if (balance < EXTRA_PRICE) return "额外强化抽选需要 1200 积分。";
        // The week/map seed never depends on UUID, purchase timing, join order or event RNG.
        long ordinal = 3L * cycle(upcoming) + purchased + 1;
        perks.prepareOffer(new java.util.Random(runSeed ^ (ordinal * 0xD1B54A32D192ED03L)), solo);
        if (!perks.hasPendingOptions()) return "没有可选强化。";
        startCycle(upcoming);
        extras++;
        record(upcoming, EXTRA_THIS_REST);
        return null;
    }
}
