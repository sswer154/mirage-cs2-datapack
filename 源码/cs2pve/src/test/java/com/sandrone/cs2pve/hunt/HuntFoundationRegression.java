package com.sandrone.cs2pve.hunt;

import io.netty.buffer.Unpooled;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

/** Pure-Java end-to-end regression suite covering every Hunt foundation subsystem & datapack JSON. */
public final class HuntFoundationRegression {
    private static void check(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }

    public static void main(String[] args) throws Exception {
        // 1. Difficulty & 1-4 player scaling
        check(HuntDifficulty.NORMAL.activeMobCap(1) == 24, "1p cap 24");
        check(HuntDifficulty.NORMAL.activeMobCap(2) == 28, "2p cap 28");
        check(HuntDifficulty.NORMAL.activeMobCap(3) == 32, "3p cap 32");
        check(HuntDifficulty.NORMAL.activeMobCap(4) == 36, "4p cap 36");
        check(HuntDifficulty.NORMAL.canRetry(99), "NORMAL unlimited retries");
        check(HuntDifficulty.HARD.canRetry(1) && !HuntDifficulty.HARD.canRetry(2), "HARD max 2 retries");
        check(HuntDifficulty.HELL.canRetry(0) && !HuntDifficulty.HELL.canRetry(1), "HELL max 1 retry");
        check(!HuntDifficulty.HELL.showNonLethalTelegraphs && HuntDifficulty.HELL.extraPhase2Moves, "HELL flags");

        // 2. Upgrades linear curve
        HuntUpgrades up = HuntUpgrades.defaults();
        check(HuntUpgrades.attackBonusPct(0) == 0 && HuntUpgrades.attackBonusPct(10) == 150, "ATK Lv0-10 = 100%-250%");
        check(HuntUpgrades.maxHealth(0) == 20 && HuntUpgrades.maxHealth(6) == 44, "HP Lv0-6 = 20-44");
        check(HuntUpgrades.reloadBonusPct(5) == 40 && HuntUpgrades.rateBonusPct(5) == 20, "Handling Lv5");
        check(Math.abs(HuntUpgrades.ammoRefillMultiplier(3) - 1.75f) < 1e-4f, "Logistics Lv3");
        check(up.nextCost(HuntUpgrades.Track.ATTACK, 10) == -1, "Maxed track returns -1");

        // 3. Frenzy 3-choice specs
        UUID p1 = UUID.randomUUID(), p2 = UUID.randomUUID();
        HuntPlayerState ps = new HuntPlayerState(p1, "Alice", 600, HuntFrenzySpec.FIREPOWER);
        ps.attackLv = 10;
        ps.handlingLv = 5;
        ps.addFrenzyCharge(100);
        check(ps.canActivateFrenzy() && ps.activateFrenzy(), "Activate FIREPOWER frenzy");
        check(ps.effectiveDamageBonusPct() == 175, "Lv10 ATK + FIREPOWER frenzy = +175%");
        check(ps.effectiveNoAmmoConsume(), "FIREPOWER frenzy disables ammo consume");
        var snap = ps.snapshot();
        ps.coins = 0;
        ps.attackLv = 0;
        ps.restore(snap);
        check(ps.coins == 600 && ps.attackLv == 10 && ps.frenzyActiveTicks == 0, "Checkpoint snapshot restore");

        // 4. DestructibleObjective TaCZ dual-channel dedup & 1.5x shotgun/explosive bonus
        HuntDestructible.DamageState bar = new HuntDestructible.DamageState(
                "bar1", HuntDestructible.Kind.BARRICADE, 100f, true);
        Object proj = new Object();
        var h1 = bar.applyDamage(proj, "tacz:bullet", 20f, HuntConfig.WeaponCategory.SHOTGUN, false);
        var h1Dup = bar.applyDamage(proj, "tacz:bullet", 20f, HuntConfig.WeaponCategory.SHOTGUN, false);
        var h1Ap = bar.applyDamage(proj, "tacz:bullet_ignore_armor", 10f, HuntConfig.WeaponCategory.SHOTGUN, false);
        check(h1.accepted() && Math.abs(h1.appliedDamage() - 30f) < 1e-4f, "Shotgun 1.5x on barricade = 30");
        check(!h1Dup.accepted(), "Duplicate same-channel bullet rejected");
        check(h1Ap.accepted() && Math.abs(h1Ap.appliedDamage() - 15f) < 1e-4f, "Distinct AP channel accepted once");
        var pillar = new HuntDestructible.DamageState("pil", HuntDestructible.Kind.BOSS_PILLAR, 50f, false);
        check(!pillar.applyDamage(new Object(), "ch", 999f, HuntConfig.WeaponCategory.LAUNCHER, true).accepted(),
                "Invulnerable pillar rejects damage");
        pillar.setVulnerable(true);
        check(pillar.applyDamage(new Object(), "ch", 50f, HuntConfig.WeaponCategory.RIFLE, false).destroyed(),
                "Vulnerable pillar breaks cleanly");

        // 5. Multi-part Boss rotated hitboxes, breakable limb disabling skill & dedup
        var partDefs = List.of(
                new HuntBossDef.PartDef("shield", "巨盾", -0.8f, 0f, 0.45f, 0.8f, 2f, 1.0f, true, 0.15f, 0f, ""),
                new HuntBossDef.PartDef("back", "核心", -0.5f, 0.8f, -1.0f, 0.5f, 1.8f, -0.45f, true, 2.0f, 100f, "charge"));
        HuntBossPart.Rig rig = new HuntBossPart.Rig(partDefs, 1.0f);
        Object bp = new Object();
        var backHit = rig.applyHit(bp, "normal", Vec3.ZERO, 0f, new Vec3(0, 1.2, -0.7), 60f, false);
        var shieldHitSameProj = rig.applyHit(bp, "normal", Vec3.ZERO, 0f, new Vec3(0, 1.0, 0.7), 60f, false);
        check(backHit.accepted() && backHit.partBroken() && "charge".equals(backHit.disabledSkill()),
                "Back core 2x breaks on 60 raw (120 applied) & disables charge");
        check(!shieldHitSameProj.accepted(), "Same projectile cannot hit a second boss part");
        // Verify rotated yaw=180 swaps front/back Z axis
        var rotBox = rig.parts().get(0).worldBox(Vec3.ZERO, 180f);
        check(rotBox.maxZ < -0.4, "yaw=180 rotates front shield to negative Z");

        // 6. Telegraph wire round-trip & HELL filter
        HuntTelegraph nonLethal = HuntTelegraph.cone(7, 1, 2, 3, 45f, 8f, 90f, 40, false, 0xFF2255);
        check(nonLethal.visibleOn(HuntDifficulty.NORMAL) && !nonLethal.visibleOn(HuntDifficulty.HELL),
                "HELL hides non-lethal telegraph");
        var buf = Unpooled.buffer();
        nonLethal.write(buf);
        HuntTelegraph dec = HuntTelegraph.read(buf);
        check(dec.id() == 7 && dec.shape() == HuntTelegraph.Shape.CONE && dec.colorRgb() == 0xFF2255,
                "Telegraph wire round-trip");

        // 7. Stats, DPS share %, Boss MVP & Grading
        HuntStats stats = new HuntStats();
        stats.recordDamage(p1, "Alice", 300, true, false);
        stats.recordDamage(p2, "Bob", 100, true, false);
        check(Math.abs(stats.dpsSharePct(p1) - 75f) < 0.01f, "Alice DPS share 75%");
        check(stats.bossMvp().name.equals("Alice"), "Boss MVP Alice");
        var sRank = HuntGrading.evaluate(HuntDifficulty.HELL, 800, 1080, 0, 0);
        check(sRank.rank() == HuntGrading.Rank.S && sRank.score() > 2000, "Perfect HELL run is S rank");
        var cRank = HuntGrading.evaluate(HuntDifficulty.NORMAL, 2500, 1080, 3, 10);
        check(cRank.rank() == HuntGrading.Rank.C, "Slow multi-retry run is C rank");

        // 8. Checkpoint vote
        HuntCheckpoint cp = new HuntCheckpoint();
        cp.beginWipeVote(HuntDifficulty.HARD);
        cp.vote(p1, true);
        check(cp.tickVote(HuntDifficulty.HARD, 2) == HuntCheckpoint.VoteOutcome.RETRY, "1/2 majority retries");
        check(cp.retriesUsed() == 1, "Retry counter incremented");

        // 9. Stage DAG cycle/unreachable rejection
        HuntMapDef cyclic = HuntMapDef.fromJson("""
                {"id":"bad","name":"bad","stages":[
                  {"id":"a","type":"HOLD_TIMER","next":["b"]},
                  {"id":"b","type":"HOLD_TIMER","next":["a"]}
                ]}""");
        check(!HuntStageGraph.validate(cyclic).valid(), "Cycle must fail validation");
        HuntMapDef branched = HuntMapDef.fromJson("""
                {"id":"branch","name":"branch","stages":[
                  {"id":"start","type":"BRANCH_CHOICE","next":["left","right"]},
                  {"id":"left","type":"HOLD_TIMER","next":["end"]},
                  {"id":"right","type":"HOLD_TIMER","next":["end"]},
                  {"id":"end","type":"HOLD_TIMER","next":[]}
                ]}""");
        check(HuntStageGraph.validate(branched).valid(), "Branch DAG must validate");
        HuntStageGraph bg = new HuntStageGraph(branched);
        bg.advance("right");
        check("right".equals(bg.currentId()), "Branch choice navigates to right");

        // 10. Validate real datapack JSON files if directory arg provided
        if (args.length >= 1) {
            Path huntDir = Path.of(args[0]);
            var shop = HuntConfig.ShopConfig.fromJson(Files.readString(huntDir.resolve("shop.json"), StandardCharsets.UTF_8));
            check(!shop.starters().isEmpty() && shop.items().size() >= 8, "Real shop.json valid");
            var realUp = HuntUpgrades.fromJson(Files.readString(huntDir.resolve("upgrades.json"), StandardCharsets.UTF_8));
            check(realUp.nextCost(HuntUpgrades.Track.ATTACK, 0) == 300, "Real upgrades.json valid");
            var enemies = HuntConfig.EnemyDef.fromJson(Files.readString(huntDir.resolve("enemies.json"), StandardCharsets.UTF_8));
            check(enemies.size() >= 6, "Real enemies.json valid");
            var map = HuntMapDef.fromJson(Files.readString(huntDir.resolve("maps/whitebox_test.json"), StandardCharsets.UTF_8));
            var vr = HuntStageGraph.validate(map);
            check(vr.valid(), "Real whitebox_test.json invalid: " + vr.errors());
            check(map.stages().size() == 5 && map.bosses().size() == 2, "whitebox_test has 5 acts & 2 bosses");
        }

        HuntRouteRegression.main(args);
        HuntBossRegression.main(new String[0]);
        System.out.println("HuntFoundationRegression PASSED");
    }
}
