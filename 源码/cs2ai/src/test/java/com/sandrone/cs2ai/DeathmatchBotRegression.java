package com.sandrone.cs2ai;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.Collectors;
import net.minecraft.world.phys.Vec3;

/** Offline regression suite for Deathmatch shop loadouts, tactics matrix, pre-aim, protection and hotspots. */
public final class DeathmatchBotRegression {
    private static void check(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }

    public static void main(String[] args) throws Exception {
        checkRealShopCatalog();
        checkFallbackAndSelection();
        checkFirstShots();
        checkTierMatrix();
        checkWeaponStyles();
        checkCornerPreAimAndSmoothTurn();
        checkSpawnProtection();
        checkHotspots();
        System.out.println("DeathmatchBotRegression PASSED");
    }

    private static void checkRealShopCatalog() throws Exception {
        Path shopDir = Path.of("../../数据包/cs2_bomb_datapack/data/cs2/function/deathmatch/shop/items");
        List<DeathmatchLoadouts.Entry> entries = DeathmatchLoadouts.loadFromDirectory(shopDir);
        check(DeathmatchLoadouts.filterPool(entries, 0).size() == 31, "all 31 non-sniper primaries");
        check(entries.size() == 45, "expected 45 shop items, got " + entries.size());
        long primaries = entries.stream().filter(DeathmatchLoadouts.Entry::primary).count();
        long secondaries = entries.stream().filter(DeathmatchLoadouts.Entry::secondary).count();
        long withAttachments = entries.stream().filter(e -> !e.attachments().isEmpty()).count();
        check(primaries == 39, "expected 39 primaries, got " + primaries);
        check(secondaries == 6, "expected 6 secondaries, got " + secondaries);
        check(withAttachments == 27, "expected 27 modded items, got " + withAttachments);

        Map<Integer, Long> byCat = entries.stream()
                .collect(Collectors.groupingBy(DeathmatchLoadouts.Entry::category, Collectors.counting()));
        check(byCat.getOrDefault(1, 0L) == 14, "cat 1 rifles == 14");
        check(byCat.getOrDefault(2, 0L) == 6, "cat 2 smgs == 6");
        check(byCat.getOrDefault(3, 0L) == 8, "cat 3 snipers == 8");
        check(byCat.getOrDefault(4, 0L) == 6, "cat 4 shotguns == 6");
        check(byCat.getOrDefault(5, 0L) == 5, "cat 5 mgs == 5");
        check(byCat.getOrDefault(6, 0L) == 6, "cat 6 pistols == 6");

        // Ensure fallback matches the real datapack item count and IDs exactly.
        var realIds = entries.stream().map(DeathmatchLoadouts.Entry::id).collect(Collectors.toSet());
        var fallbackIds = DeathmatchLoadouts.FALLBACK.stream().map(DeathmatchLoadouts.Entry::id).collect(Collectors.toSet());
        check(realIds.equals(fallbackIds), "fallback IDs must mirror datapack shop items");
    }

    private static void checkFallbackAndSelection() {
        var rng = new Random(1348L);
        for (int cat = 0; cat <= 6; cat++) {
            var entry = DeathmatchLoadouts.pickEntry(DeathmatchLoadouts.FALLBACK, cat, rng);
            check(entry != null, "null pick for category " + cat);
            check(DeathmatchLoadouts.filterPool(DeathmatchLoadouts.FALLBACK, cat).stream()
                    .noneMatch(e -> e.category() == 3), "sniper in bot pool " + cat);
            if (cat == 0 || cat == 3) check(entry.primary(), "cat 0 must pick primary");
            else if (cat == 6) check(entry.secondary(), "cat 6 must pick secondary");
            else check(entry.category() == cat && entry.primary(), "cat " + cat + " mismatch: " + entry);
        }
    }

    private static void checkFirstShots() {
        var wrongSlot = new DeathmatchLoadouts.Entry("renamed", 6, "secondary", "tacz:ai_awp", "SEMI", Map.of());
        var marked = new DeathmatchLoadouts.Entry("other", 3, "primary", "other:rifle", "SEMI", Map.of());
        for (int cat = 0; cat <= 6; ++cat) {
            check(DeathmatchLoadouts.filterPool(List.of(wrongSlot, marked), cat).isEmpty(),
                    "sniper-only pool must not reintroduce forbidden fallback");
        }
        int head = 0;
        for (int draw = 0; draw < 1000; draw++) if (DeathmatchTactics.preferHead(draw / 1000f)) head++;
        check(head == 200, "common visible head preference");
        for (var profile : BotProfile.values()) {
            var tier = DeathmatchTactics.tier(profile);
            for (var style : DeathmatchTactics.WeaponStyle.values()) {
                for (double distance : new double[]{.25, 2, 3, 7, 18, 32, 64}) {
                    float floor = DeathmatchTactics.firingError(0, distance, style, false, true, 0, tier);
                    float moving = DeathmatchTactics.firingError(3, distance, style, true, false, 0, tier);
                    check(Float.isFinite(floor) && floor > 0 && moving >= floor, "first shot cone " + profile);
                }
            }
        }
    }

    private static void checkTierMatrix() {
        var easy = DeathmatchTactics.tier(BotProfile.EASY);
        var normal = DeathmatchTactics.tier(BotProfile.NORMAL);
        var hard = DeathmatchTactics.tier(BotProfile.HARD);
        var boss = DeathmatchTactics.tier(BotProfile.BOSS);
        check(easy.counterStrafeChance() < normal.counterStrafeChance()
                && normal.counterStrafeChance() < hard.counterStrafeChance()
                && hard.counterStrafeChance() < boss.counterStrafeChance(), "counter-strafe gradient");
        check(easy.rangeControlWeight() < normal.rangeControlWeight()
                && normal.rangeControlWeight() < hard.rangeControlWeight()
                && hard.rangeControlWeight() < boss.rangeControlWeight(), "range control gradient");
        check(easy.crouchSprayChance() < normal.crouchSprayChance()
                && normal.crouchSprayChance() < hard.crouchSprayChance()
                && hard.crouchSprayChance() < boss.crouchSprayChance(), "crouch spray gradient");
        check(!easy.preAimEnabled() && normal.preAimEnabled() && hard.preAimEnabled() && boss.preAimEnabled(),
                "pre-aim enabled on NORMAL+");
        check(!easy.sidearmSwapEnabled() && normal.sidearmSwapEnabled() && hard.sidearmSwapEnabled() && boss.sidearmSwapEnabled(),
                "sidearm swap enabled on NORMAL+");
        check(!easy.grenadeEnabled() && !normal.grenadeEnabled() && hard.grenadeEnabled() && boss.grenadeEnabled(),
                "DM grenades limited to HARD/BOSS");
        check(DeathmatchTactics.allowGrenade(hard, 0, 300, 260), "hard can throw first grenade off cooldown");
        check(!DeathmatchTactics.allowGrenade(hard, 1, 900, 260), "hard capped at 1 grenade per life");
        check(!DeathmatchTactics.allowGrenade(normal, 0, 900, 0), "normal cannot throw DM grenade");
        check(easy.firstShotBonus() > normal.firstShotBonus()
                && normal.firstShotBonus() > hard.firstShotBonus()
                && hard.firstShotBonus() > boss.firstShotBonus(), "first-shot accuracy improves with tier");
        check(easy.maxTurnDeg() < normal.maxTurnDeg()
                && normal.maxTurnDeg() < hard.maxTurnDeg()
                && hard.maxTurnDeg() < boss.maxTurnDeg(), "turn speed gradient");
    }

    private static void checkWeaponStyles() {
        check(DeathmatchTactics.classify(3, "tacz:ai_awp") == DeathmatchTactics.WeaponStyle.SNIPER, "AWM sniper");
        check(DeathmatchTactics.classify(4, "tacz:aa12") == DeathmatchTactics.WeaponStyle.SHOTGUN, "AA12 shotgun");
        check(DeathmatchTactics.classify(2, "tacz:ump45") == DeathmatchTactics.WeaponStyle.SMG, "UMP45 smg");
        check(DeathmatchTactics.classify(1, "tacz:ak47") == DeathmatchTactics.WeaponStyle.RIFLE, "AK47 rifle");
        check(DeathmatchTactics.classify(5, "tacz:m249") == DeathmatchTactics.WeaponStyle.MG, "M249 mg");
        check(DeathmatchTactics.classify(6, "tacz:deagle") == DeathmatchTactics.WeaponStyle.PISTOL, "Deagle pistol");

        check(DeathmatchTactics.desiredSpacing(DeathmatchTactics.WeaponStyle.SNIPER, 10) == -1, "sniper backs up at 10m");
        check(DeathmatchTactics.desiredSpacing(DeathmatchTactics.WeaponStyle.SNIPER, 32) == 0, "sniper holds at 32m");
        check(DeathmatchTactics.desiredSpacing(DeathmatchTactics.WeaponStyle.SHOTGUN, 20) == 1, "shotgun closes in from 20m");
        check(DeathmatchTactics.desiredSpacing(DeathmatchTactics.WeaponStyle.SHOTGUN, 6) == 0, "shotgun comfortable at 6m");
        check(DeathmatchTactics.shouldSwapToSidearmForSniper(
                DeathmatchTactics.tier(BotProfile.HARD), DeathmatchTactics.WeaponStyle.SNIPER, true, false, true, 7.0),
                "hard sniper swaps to sidearm at 7m");
        check(!DeathmatchTactics.shouldSwapToSidearmForSniper(
                DeathmatchTactics.tier(BotProfile.EASY), DeathmatchTactics.WeaponStyle.SNIPER, true, false, true, 4.0),
                "easy sniper keeps primary");
        check(DeathmatchTactics.shouldSwitchBackToPrimary(true, true, false, 30), "switch back when safe");
        check(DeathmatchTactics.shouldSwitchBackToPrimary(true, false, true, 2), "switch back when sidearm empty");
    }

    private static void checkCornerPreAimAndSmoothTurn() {
        List<Vec3> straight = List.of(new Vec3(1, 0, 0), new Vec3(2, 0, 0), new Vec3(3, 0, 0), new Vec3(4, 0, 0));
        check(DeathmatchTactics.detectCornerPreAim(straight, Vec3.ZERO, 1.62) == null, "straight path has no corner");
        List<Vec3> sharp = List.of(new Vec3(1, 0, 0), new Vec3(2, 0, 0), new Vec3(2, 0, 2), new Vec3(2, 0, 4));
        Vec3 aim = DeathmatchTactics.detectCornerPreAim(sharp, Vec3.ZERO, 1.62);
        check(aim != null && aim.z > 2.0, "90-degree corner triggers pre-aim past corner: " + aim);
        check(!DeathmatchTactics.isSharpCornerDirection(new Vec3(1, 0, 0), new Vec3(0.95, 0, 0.2)), "gentle curve ignored");
        check(DeathmatchTactics.isSharpCornerDirection(new Vec3(1, 0, 0), new Vec3(0.5, 0, 0.86)), "60-deg turn triggers");

        float big = DeathmatchTactics.smoothTurnDelta(90f, DeathmatchTactics.tier(BotProfile.NORMAL), false);
        float small = DeathmatchTactics.smoothTurnDelta(4f, DeathmatchTactics.tier(BotProfile.NORMAL), false);
        check(big > small && big <= DeathmatchTactics.tier(BotProfile.NORMAL).maxTurnDeg(), "progressive turn curve");
    }

    private static void checkSpawnProtection() {
        check(DeathmatchTactics.PROTECTED_TAG.equals("cs2dm_protected"), "shared tag constant");
        check(DeathmatchTactics.targetProtectionPriorityPenalty(true) > 500.0, "protected enemy deprioritized");
        check(DeathmatchTactics.targetProtectionPriorityPenalty(false) == 0.0, "unprotected enemy normal priority");
        check(DeathmatchTactics.shouldHoldFireOnProtected(true), "hold fire on protected enemy");
        check(!DeathmatchTactics.shouldHoldFireOnProtected(false), "fire freely on unprotected enemy");
    }

    private static void checkHotspots() {
        var tracker = new DeathmatchHotspots.Tracker();
        // Cluster shots + hit + kill near (20, 0, 20)
        tracker.record(new Vec3(20, 0, 20), DeathmatchHotspots.WEIGHT_SHOT, 100);
        tracker.record(new Vec3(22, 0, 19), DeathmatchHotspots.WEIGHT_HIT, 105);
        tracker.recordDeath(new Vec3(21, 0, 21), 110);
        check(tracker.clusters.size() == 1, "nearby events merge into 1 cluster");
        check(tracker.clusters.getFirst().heat > 4.0, "cluster heat accumulates");

        // Second cluster with zero deaths near (0, 0, 30)
        tracker.record(new Vec3(0, 0, 30), DeathmatchHotspots.WEIGHT_SHOT, 110);
        tracker.record(new Vec3(0, 0, 30), DeathmatchHotspots.WEIGHT_HIT, 110);
        tracker.record(new Vec3(0, 0, 30), DeathmatchHotspots.WEIGHT_HIT, 110);
        // Repeated deaths at (20,0,20) create a trap penalty so bot avoids own death spot
        tracker.recordDeath(new Vec3(20, 0, 20), 112);
        tracker.recordDeath(new Vec3(20, 0, 20), 114);
        var picked = tracker.pickTarget(Vec3.ZERO, List.of(new Vec3(20, 0, 20)), 120, new Random(7L));
        check(picked != null && picked.distanceTo(new Vec3(0, 0, 30)) < 5.0,
                "bot avoids repeated death trap and picks safe active hotspot: " + picked);

        // TTL decay after 220 ticks
        check(tracker.pickTarget(Vec3.ZERO, List.of(), 120 + DeathmatchHotspots.TTL_TICKS + 5, new Random(1L)) == null,
                "hotspots expire cleanly after 11s");
    }
}
