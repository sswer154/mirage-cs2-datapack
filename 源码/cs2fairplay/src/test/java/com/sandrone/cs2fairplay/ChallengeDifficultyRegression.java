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
    }
}
