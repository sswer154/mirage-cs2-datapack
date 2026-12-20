package com.sandrone.cs2fairplay;

import com.sandrone.cs2fairplay.ChallengeHud.Frame;
import com.sandrone.cs2fairplay.ChallengeHud.Member;
import com.sandrone.cs2fairplay.ChallengeHud.Status;
import io.netty.buffer.Unpooled;
import java.util.List;
import net.minecraft.world.phys.Vec3;

final class ChallengeDifficultyRegression {
    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }

    static void run(ChallengeRules rules) {
        // 1. Parsing & weekly lock
        check(ChallengeDifficulty.parse(null) == ChallengeDifficulty.NORMAL, "null parses to normal");
        check(ChallengeDifficulty.parse("hard") == ChallengeDifficulty.HARD, "hard parse");
        check(ChallengeDifficulty.parse("HELL") == ChallengeDifficulty.HELL, "hell parse");
        check(ChallengeDifficulty.parse("unknown") == ChallengeDifficulty.NORMAL, "unknown falls back to normal");
        for (var d : ChallengeDifficulty.values()) {
            check(d.effectiveForMode(true) == ChallengeDifficulty.HARD, "weekly locks to hard: " + d);
            check(d.effectiveForMode(false) == d, "non-weekly keeps chosen difficulty: " + d);
        }

        // 2. Total waves & 15-wave Hell scaling
        check(rules.totalWaves(ChallengeDifficulty.NORMAL) == 10, "normal 10 waves");
        check(rules.totalWaves(ChallengeDifficulty.HARD) == 10, "hard 10 waves");
        check(rules.totalWaves(ChallengeDifficulty.HELL) == 15, "hell 15 waves");
        check(rules.enemyKindFor(5, 0, ChallengeDifficulty.HARD).equals("elite")
                && rules.enemyKindFor(5, 1, ChallengeDifficulty.HARD).equals("healer"), "hard wave 5 elite + healer");
        check(rules.enemyKindFor(8, 0, ChallengeDifficulty.HARD).equals("elite"), "hard wave 8 elite raid");
        check(rules.enemyKindFor(5, 0, ChallengeDifficulty.HELL).equals("elite")
                && rules.enemyKindFor(5, 1, ChallengeDifficulty.HELL).equals("elite"), "hell wave 5 double elite");
        check(rules.enemyKindFor(10, 0, ChallengeDifficulty.HELL).equals("elite")
                && rules.enemyKindFor(10, 1, ChallengeDifficulty.HELL).equals("elite")
                && rules.enemyKindFor(10, 2, ChallengeDifficulty.HELL).equals("healer"), "hell wave 10 mid-boss double elite + healer");
        check(rules.enemyKindFor(13, 0, ChallengeDifficulty.HELL).equals("elite"), "hell wave 13 elite");
        check(rules.enemyKindFor(15, 0, ChallengeDifficulty.HELL).equals("boss"), "hell wave 15 final boss");

        // Verify continuous growth across Hell waves 10..15
        for (int w = 11; w <= 15; w++) {
            check(rules.count(w, 2, ChallengeDifficulty.HELL) > rules.count(w - 1, 2, ChallengeDifficulty.HELL),
                    "hell count grows at wave " + w);
            check(rules.hp("normal", w, 1, false, false, ChallengeDifficulty.HELL)
                    > rules.hp("normal", w - 1, 1, false, false, ChallengeDifficulty.HELL), "hell normal hp grows " + w);
            check(rules.attackAt(3, w, ChallengeDifficulty.HELL) > rules.attackAt(3, w - 1, ChallengeDifficulty.HELL),
                    "hell damage grows " + w);
            check(rules.waveReward(w, ChallengeDifficulty.HELL) > rules.waveReward(w - 1, ChallengeDifficulty.HELL),
                    "hell reward grows " + w);
        }
        check(rules.waveReward(1, ChallengeDifficulty.HARD) == Math.round(520 * 1.10), "hard reward boost");
        check(rules.waveReward(1, ChallengeDifficulty.HELL) == Math.round(520 * 1.20), "hell reward boost");
        check(ChallengeDifficulty.HELL.startCredits(1200) == 1100, "hell start credits");
        check(ChallengeDifficulty.HARD.startCredits(1200) == 1200, "hard start credits");

        // 3. Resistance 1A + 皮肤硬化 event (never reaches 5 = invincible)
        check(ChallengeDifficulty.NORMAL.effectiveResistance("normal", 0, false) == 0, "normal baseline 0");
        check(ChallengeDifficulty.HARD.effectiveResistance("normal", 0, true) == 1, "hard hardened normal -> 1");
        check(ChallengeDifficulty.HARD.effectiveResistance("spore", 0, true) == 1, "hard hardened special -> +1");
        check(ChallengeDifficulty.HARD.effectiveResistance("screamer", 1, true) == 2, "hard hardened special 1 -> 2");
        check(ChallengeDifficulty.HELL.effectiveResistance("normal", 0, false) == 1, "hell global +1 normal 0 -> 1");
        check(ChallengeDifficulty.HELL.effectiveResistance("heavy", 1, false) == 2, "hell global +1 heavy 1 -> 2");
        check(ChallengeDifficulty.HELL.effectiveResistance("boss", 2, false) == 3, "hell global +1 boss 2 -> 3");
        check(ChallengeDifficulty.HELL.effectiveResistance("normal", 0, true) == 2, "hell hardened normal 0+1+1 -> 2");
        check(ChallengeDifficulty.HELL.effectiveResistance("normal", 2, true) == 3, "hell hardened normal cap 3");
        check(ChallengeDifficulty.HELL.effectiveResistance("spore", 2, true) == 4, "hell hardened special cap 4");
        check(ChallengeDifficulty.HELL.effectiveResistance("boss", 3, true) == 4, "endless boss never reaches resistance V");
        check(ChallengeDifficulty.HELL.effectiveResistance("healer", 4, true) == 4, "special never reaches resistance V");

        // 4. Persistent uninterruptible relay (Hard 10s / Hell 20s)
        var xPos = new double[]{20.0};
        var progress = new CampaignProgress<Integer, String>((pt, id) -> {
            double d = pt - xPos[0];
            return d * d;
        });
        var points = List.of(0, 10);
        var idle = progress.relayPersistent(1, points, List.of("p1"));
        check(!idle.active() && idle.ticks() == 0 && idle.point() == 10, "idle shows nearest terminal");
        xPos[0] = 11.0; // enters terminal 10 within 2.5 blocks
        var start = progress.relayPersistent(2, points, List.of("p1"));
        check(start.active() && start.justStarted() && start.ticks() == 1 && start.point() == 10, "touch locks terminal");
        xPos[0] = 80.0; // player runs far away to kite reinforcements!
        for (int t = 3; t <= 401; t++) {
            var st = progress.relayPersistent(t, points, List.of("p1"));
            check(st.active() && !st.justStarted() && st.point() == 10 && st.ticks() == t - 1,
                    "leaving never cancels persistent relay at tick " + t);
        }
        check(ChallengeDifficulty.HARD.relayTicks() == 200 && ChallengeDifficulty.HELL.relayTicks() == 400,
                "hard 10s / hell 20s relay timers");
        check(ChallengeDifficulty.HARD.evacAmbushCount(4) == 6 && ChallengeDifficulty.HELL.evacAmbushCount(4) == 12,
                "evac ambush scaling");

        // 5. Spore zone geometry, damage cadence, expiry
        var zone = new ChallengeSporeZone(null, new Vec3(10, 64, 10), 3.0, 100, 120, 1.0f);
        check(zone.contains(new Vec3(12.5, 64.0, 10.0)), "inside spore zone");
        check(!zone.contains(new Vec3(13.5, 64.0, 10.0)), "outside horizontal radius");
        check(!zone.contains(new Vec3(10.0, 67.0, 10.0)), "outside vertical tolerance");
        check(zone.dueDamage(100) && !zone.dueDamage(105) && zone.dueDamage(110), "damage every 10 ticks");
        check(!zone.expired(219) && zone.expired(220), "expires cleanly after 120 ticks");

        // 6. Leaderboard difficulty isolation (Normal preserves coop_1 key!)
        String normKey = ChallengeBoard.key("tidal", "campaign", ChallengeDifficulty.NORMAL, "2026-12-14", true);
        String hardKey = ChallengeBoard.key("tidal", "campaign", ChallengeDifficulty.HARD, "2026-12-14", true);
        String hellKey = ChallengeBoard.key("tidal", "campaign", ChallengeDifficulty.HELL, "2026-12-14", true);
        check(normKey.equals("coop_1/campaign/tidal/team"), "normal keeps legacy coop_1 key");
        check(!normKey.equals(hardKey) && !hardKey.equals(hellKey) && !normKey.equals(hellKey), "distinct difficulty boards");
        check(ChallengeBoard.key("tidal", "weekly", ChallengeDifficulty.NORMAL, "2026-12-14", true)
                .equals(ChallengeBoard.key("tidal", "weekly", ChallengeDifficulty.HELL, "2026-12-14", true)),
                "weekly board locks to hard");

        // 7. HUD wire roundtrip & difficulty badges
        var hellRelay = new Frame("RELAY:X", 5, 8, -1, List.of(new Member("A", 18, 20, 4, Status.ACTIVE, 0, false, false, 1)));
        var hardEvac = new Frame("EVACUATION:H", 10, 4, -1, List.of(new Member("A", 18, 20, 4, Status.ACTIVE, 0, false, false, 1)));
        check(hellRelay.difficulty() == ChallengeDifficulty.HELL && hellRelay.modeLabel().equals("战役·狱")
                && hellRelay.progress(0).equals("终端同步"), "hell relay HUD");
        check(hardEvac.difficulty() == ChallengeDifficulty.HARD && hardEvac.modeLabel().equals("战役·困")
                && hardEvac.progress(0).equals("撤离集合"), "hard evac HUD");
        var buf = Unpooled.buffer();
        try {
            Frame.CODEC.encode(buf, hellRelay);
            check(Frame.CODEC.decode(buf).equals(hellRelay), "hell HUD packet roundtrip");
            buf.clear();
            Frame.CODEC.encode(buf, hardEvac);
            check(Frame.CODEC.decode(buf).equals(hardEvac), "hard HUD packet roundtrip");
        } finally {
            buf.release();
        }

        // 8. Downed bleedout timer scaling
        var p = new ChallengePerks();
        p.startDown(100, ChallengeDifficulty.HELL.downedTicks());
        check(p.until == 500, "hell 20s downed timer");
        p.startDown(100, ChallengeDifficulty.HARD.downedTicks());
        check(p.until == 600, "hard 25s downed timer");
        events();
        mechanics(rules);
    }

    private static void mechanics(ChallengeRules rules) {
        for (int tick = 0; tick < 400; tick++) {
            boolean stopped = (tick >= 100 && tick < 120) || (tick >= 200 && tick < 220)
                    || (tick >= 300 && tick < 320);
            check(ChallengeDifficulty.stopWindow(tick) == stopped, "The World window at " + tick);
        }
        var rng = new java.util.Random(1176);
        for (var difficulty : ChallengeDifficulty.values()) {
            int wave = rules.totalWaves(difficulty);
            int base = rules.initialCount(wave, 4, false, false, difficulty);
            int pending = 5;
            int cap = difficulty.maxSporePerWave(wave);
            check(rules.enemyKindFor(wave, 0, difficulty).equals("boss"), "final wave boss");
            for (int index = 0; index < base + 5; index++) {
                boolean intruder = ChallengeDifficulty.isIntruderSlot(base + 5 - index, pending);
                check(intruder == (index >= base), "extra specials preserve existing wave and boss");
                if (intruder) {
                    var kind = difficulty.intruderKind(rules, wave, cap, rng);
                    check(ChallengeDifficulty.isSpecial(kind) && !kind.equals("spore"), "spore limit");
                    pending--;
                }
            }
            check(pending == 0, "one extra special per player plus one");
        }
        var ledger = new ChallengeMode.WaveReward(8, 36, 900, false, true);
        int total = 0;
        for (int i = 0; i < 38; i++) {
            var id = new java.util.UUID(1176, i);
            ledger.spawned(id, i < 2);
            if (ledger.defeated(id)) total += ledger.bounty();
            check(!ledger.defeated(id), "duplicate kills and reinforcements earn no bounty");
            check(total == Math.min(600, 20 * Math.max(0, i - 1)), "bounty cap and payout");
        }
        var first = new Deathmatch.Spawn(null, Vec3.ZERO, 0f, 0f, null);
        var next = new Deathmatch.Spawn(null, new Vec3(5, 0, 0), 0f, 0f, null);
        ChallengeMode.SupplyProgress progress = null;
        for (int tick = 1; tick <= 85; tick++) {
            progress = ChallengeMode.SupplyProgress.advance(progress, first);
            check(progress.complete() == (tick == 40), "one supply per continuous sneak");
        }
        check(ChallengeMode.SupplyProgress.advance(progress, next).ticks() == 1, "cannot carry progress between relays");
        check(ChallengeMode.SupplyProgress.advance(null, first).ticks() == 1, "restarting requires another 40 ticks");
    }

    private static void events() {
        for (var difficulty : ChallengeDifficulty.values()) {
            check(difficulty.positiveChance(1) == difficulty.positiveChance(2), "wave 1 keeps base rate if queried");
            check(Math.abs(difficulty.positiveChance(2) - switch (difficulty) {
                case NORMAL -> 0.35;
                case HARD -> 0.30;
                case HELL -> 0.18;
            }) < 1e-9, "positive base rate " + difficulty);
            check(Math.abs(difficulty.positiveChance(12) - switch (difficulty) {
                case NORMAL -> 0.70;
                case HARD -> 0.60;
                case HELL -> 0.45;
            }) < 1e-9 && difficulty.positiveChance(20) == difficulty.positiveChance(12), "positive cap and endless plateau " + difficulty);
            check(Math.abs(difficulty.negativeChance(2) - switch (difficulty) {
                case NORMAL -> 0.12;
                case HARD -> 0.22;
                case HELL -> 0.40;
            }) < 1e-9, "negative base rate " + difficulty);
            check(Math.abs(difficulty.negativeChance(12) - switch (difficulty) {
                case NORMAL -> 0.40;
                case HARD -> 0.55;
                case HELL -> 0.75;
            }) < 1e-9 && difficulty.negativeChance(20) == difficulty.negativeChance(12), "negative cap and endless plateau " + difficulty);
            check(Math.abs(difficulty.worldChance(2) - 0.02) < 1e-9 && Math.abs(difficulty.worldChance(12) - 0.06) < 1e-9
                    && difficulty.worldChance(20) == difficulty.worldChance(12), "The World ramp 2% to 6%");
            double prevPositive = -1, prevNegative = -1, prevWorld = -1;
            for (int wave = 2; wave <= 12; wave++) {
                check(difficulty.positiveChance(wave) > prevPositive && difficulty.negativeChance(wave) > prevNegative
                        && difficulty.worldChance(wave) > prevWorld, "linear growth at wave " + wave);
                prevPositive = difficulty.positiveChance(wave);
                prevNegative = difficulty.negativeChance(wave);
                prevWorld = difficulty.worldChance(wave);
            }
        }
        check(ChallengeDifficulty.NORMAL.positiveChance(2) > ChallengeDifficulty.NORMAL.negativeChance(2)
                && ChallengeDifficulty.HELL.negativeChance(2) > ChallengeDifficulty.HELL.positiveChance(2), "difficulty leanings");
        var rng = new java.util.Random(0x5EED1176L);
        int quietWaves = 0, bothEvents = 0;
        for (var difficulty : ChallengeDifficulty.values()) {
            for (int wave : new int[]{1, 2, 3, 7, 12, 18, 30}) {
                for (int i = 0; i < 2500; i++) {
                    for (boolean mist : new boolean[]{true, false}) {
                        var r = difficulty.rollEvents(rng, wave, mist);
                        if (wave < 2) {
                            check(!r.hasPositive() && !r.hasNegative(), "wave 1 has no events");
                            continue;
                        }
                        // Positive and negative rolls are independent: a wave may have none, either one, or both.
                        if (!r.hasPositive() && !r.hasNegative()) quietWaves++;
                        if (r.hasPositive() && r.hasNegative()) bothEvents++;
                        check(r.positive().isEmpty() || r.positive().equals(ChallengeDifficulty.WORLD)
                                || ChallengeDifficulty.POSITIVE_EVENTS.contains(r.positive()), "positive comes from ordinary pool or The World");
                        check(r.negative().isEmpty() || ChallengeDifficulty.HIGH_NEGATIVE_EVENTS.contains(r.negative())
                                || ChallengeDifficulty.NORMAL_NEGATIVE_EVENTS.contains(r.negative()), "negative comes from known pools");
                        check(r.highNegative() == false || r.hasPositive(), "high negative always grants a positive event");
                        check(!r.worldActive() || r.highNegative(), "The World binds a high negative");
                        check(!r.worldActive() || !ChallengeDifficulty.POSITIVE_EVENTS.contains(r.positive()), "The World excludes ordinary positive");
                        check(mist || !"迷雾".equals(r.negative()), "mist respects per-run lock");
                    }
                }
            }
        }
        check(quietWaves > 0 && bothEvents > 0, "independent event rolls can be empty or combined");
        var sample = new java.util.Random(1176L);
        int worldAt2 = 0, worldAt14 = 0;
        int[] negativeCounts = new int[ChallengeDifficulty.HIGH_NEGATIVE_EVENTS.size() + ChallengeDifficulty.NORMAL_NEGATIVE_EVENTS.size()];
        var pool = new java.util.ArrayList<String>(ChallengeDifficulty.HIGH_NEGATIVE_EVENTS);
        pool.addAll(ChallengeDifficulty.NORMAL_NEGATIVE_EVENTS);
        int trials = 60000, withMist = 0;
        for (int i = 0; i < trials; i++) {
            var early = ChallengeDifficulty.NORMAL.rollEvents(sample, 2, true);
            if (early.worldActive()) {
                worldAt2++;
                check(early.highNegative(), "sampled The World binds high negative");
            }
            var late = ChallengeDifficulty.NORMAL.rollEvents(sample, 14, true);
            if (late.worldActive()) {
                worldAt14++;
                check(late.highNegative(), "sampled late The World binds high negative");
            }
            var onlyNegative = ChallengeDifficulty.NORMAL.rollEvents(sample, 2, true);
            if (onlyNegative.hasNegative() && !onlyNegative.worldActive()) {
                negativeCounts[pool.indexOf(onlyNegative.negative())]++;
                if ("迷雾".equals(onlyNegative.negative())) withMist++;
            }
        }
        check(worldAt2 > trials * 0.010 && worldAt2 < trials * 0.032, "warmup The World low rate: " + worldAt2);
        check(worldAt14 > trials * 0.043 && worldAt14 < trials * 0.078, "capped The World low rate: " + worldAt14);
        int mistIndex = ChallengeDifficulty.HIGH_NEGATIVE_EVENTS.indexOf("迷雾");
        int hardenedIndex = ChallengeDifficulty.HIGH_NEGATIVE_EVENTS.indexOf("皮肤硬化");
        check(withMist > 0 && negativeCounts[mistIndex] * 2 < negativeCounts[hardenedIndex], "mist weight is lower than other negatives");
    }
}
