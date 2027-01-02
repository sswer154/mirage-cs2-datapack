package com.sandrone.cs2pve.hunt;

import io.netty.buffer.Unpooled;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;

/** Pure-Java end-to-end regression suite covering every Hunt foundation subsystem & datapack JSON. */
public final class HuntFoundationRegression {
    private static void check(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }

    private static void verifyFeedback() {
        for (var hit : HuntWire.HitType.values()) for (var kind : HuntBossPose.Kind.values()) {
            var expected = new HuntWire.HitFeedbackPayload(hit, kind);
            var bytes = Unpooled.buffer();
            try {
                HuntWire.HitFeedbackPayload.CODEC.encode(bytes, expected);
                check(bytes.readableBytes() == 2 && HuntWire.HitFeedbackPayload.CODEC.decode(bytes).equals(expected)
                        && !bytes.isReadable(), "compact feedback payload");
            } finally {
                bytes.release();
            }
        }
        check(HuntWire.HitType.classify(1, false) == HuntWire.HitType.NORMAL
                && HuntWire.HitType.classify(1.7f, false) == HuntWire.HitType.WEAK
                && HuntWire.HitType.classify(.15f, false) == HuntWire.HitType.SHIELD
                && HuntWire.HitType.classify(.15f, true) == HuntWire.HitType.BREAK,
                "classify by surface before temporary buffs");
        var nest = new HuntDestructible.DamageState("nest", HuntDestructible.Kind.NEST, 4000, false);
        var round = new Object();
        check(!nest.applyDamage(round, "normal", 100, HuntConfig.WeaponCategory.RIFLE, false).accepted()
                && nest.ratio() == 1, "shielded objective has no hit feedback");
        nest.setVulnerable(true);
        var result = nest.applyDamage(round, "normal", 100, HuntConfig.WeaponCategory.RIFLE, false);
        check(result.accepted() && nest.ratio() == result.remainingHp() / 4000f
                && !nest.applyDamage(round, "normal", 100, HuntConfig.WeaponCategory.RIFLE, false).accepted(),
                "nest health and bar share one fraction, no duplicate channel");
    }

    private static void verifyHorde() {
        double previous = 0;
        for (double d = 3.5; d <= 40; d += .125) {
            double w = HuntHordeDirector.weight(d, 1);
            check(w > previous && HuntHordeDirector.weight(d, 2) == w * 2, "far portal and config weights");
            previous = w;
        }
        check(HuntHordeDirector.weight(3.49, 1) == 0 && HuntHordeDirector.weight(40.01, 1) == 0
                && HuntHordeDirector.weight(4, 1) > 0 && HuntHordeDirector.weight(Double.NaN, 1) == 0,
                "allow a sole valid close portal");
        for (var difficulty : HuntDifficulty.values()) for (int n = 1; n <= 4; n++) {
            int cap = difficulty.activeMobCap(n);
            int wait = 0, count = 5;
            for (int active = 0; active <= cap; active++) {
                int next = HuntHordeDirector.interval(130 / difficulty.spawnRateScale(n), active, cap);
                int add = HuntHordeDirector.batch(active, cap, 90);
                check(next >= wait && next >= 10 && add <= count && active + add <= cap, "monotone pressure");
                check(HuntHordeDirector.batch(active, cap, 1) == (active == cap ? 0 : 1), "bounded queue");
                wait = next;
                count = add;
            }
            check(HuntHordeDirector.interval(100, 0, cap) == 45 && HuntHordeDirector.interval(100, cap / 2, cap) == 100
                    && HuntHordeDirector.interval(100, cap * 3 / 4, cap) == 135
                    && HuntHordeDirector.interval(100, cap, cap) == 160
                    && HuntHordeDirector.interval(10, 0, cap) == 10, "cooldown curve and floor");
            check(HuntHordeDirector.batch(0, cap, 90) == 5 && HuntHordeDirector.batch(cap / 2, cap, 90) == 3
                    && HuntHordeDirector.batch(cap - 1, cap, 90) == 1
                    && HuntHordeDirector.batch(cap, cap, 90) == 0, "refill sizes");
        }
    }

    private static void verifySpit() {
        var eye = new Vec3(0, 1.6, 0);
        var feet = new Vec3(16, 0, 0);
        var shot = new HuntSpit(feet, 100);
        var wallShot = new HuntSpit(feet, 100);
        int hits = 0, wallHits = 0;
        for (int t = 100; t <= 130; ++t) {
            if (shot.step(t, eye, (from, to) -> null)) {
                check(t == 124, "total attack time");
                hits++;
            }
            if (wallShot.step(t, eye, (from, to) -> from.x < 8 && to.x >= 8 ? new Vec3(7.97, 1, 0) : null))
                wallHits++;
            if (t < 114) check(shot.casting() && shot.current() == null, "visible windup");
            if (t == 119) check(!shot.casting() && shot.current().y > 1.7 && shot.current().x > 8, "flight arc");
        }
        check(hits == 1 && wallHits == 1 && wallShot.current().x < 8, "one impact or obstruction");
        check(shot.covers(feet, feet.add(0, 1, 0), (a, b) -> null)
                && !shot.covers(feet.add(0, 0, 2), feet.add(0, 1, 2), (a, b) -> null)
                && !wallShot.covers(new Vec3(8.4, 0, 0), new Vec3(8.4, 1, 0), (a, b) -> a),
                "dodge and cover");
    }

    private static void verifyStageTickets() {
        var acquired = new ArrayList<ChunkPos>();
        var released = new ArrayList<ChunkPos>();
        var tickets = new HuntStageArea.Tickets(acquired::add, released::add);
        for (int i = 0; i < 6; i++) tickets.hold(new ChunkPos(i, -1));
        tickets.hold(new ChunkPos(0, -1));
        tickets.retire();
        tickets.hold(new ChunkPos(0, -1));
        tickets.tick();
        check(acquired.size() == 6 && released.isEmpty(), "shared objective retained through handoff");
        tickets.hold(new ChunkPos(1, -1));
        tickets.tick();
        check(released.equals(List.of(new ChunkPos(2, -1), new ChunkPos(3, -1))), "bounded release");
        tickets.retire();
        tickets.hold(new ChunkPos(4, -1));
        tickets.tick();
        check(released.size() == 3 && released.get(2).x == 5, "older deadlines not extended");
        tickets.tick();
        check(released.size() == 5 && !released.contains(new ChunkPos(4, -1)), "retained nest never dropped");
        tickets.hold(new ChunkPos(7, 1));
        tickets.retire();
        tickets.hold(new ChunkPos(8, 1));
        tickets.clear();
        tickets.clear();
        tickets.tick();
        check(acquired.size() == 8 && released.size() == 8 && released.containsAll(acquired),
                "end flushes both active and pending tickets exactly once");
    }

    private static void verifyLobby() {
        var party = new HuntQueue();
        UUID a = UUID.randomUUID(), b = UUID.randomUUID(), c = UUID.randomUUID();
        UUID d = UUID.randomUUID(), e = UUID.randomUUID();
        check(!party.canStart() && !party.toggle(a), "empty or unjoined");
        check(party.join(a, false) && party.canStart(), "standalone commands");
        party.choose(a, HuntFrenzySpec.CRYO);
        check(party.join(a, true) && party.members.size() == 1 && !party.canStart(), "mixed lobby gate");
        check(party.specs.get(a) == HuntFrenzySpec.CRYO && party.toggle(a), "keep preselection");
        check(party.join(b, false) && !party.canStart(), "late join waits for everyone");
        check(party.toggle(b) && party.canStart(), "all ready");
        party.choose(b, HuntFrenzySpec.MEDIC);
        check(!party.canStart() && party.isReady(a) && !party.isReady(b), "spec change resets owner only");
        check(party.toggle(b) && !party.toggle(b) && !party.canStart(), "cancel ready");
        check(party.join(c, true) && party.join(d, true) && !party.join(e, true), "four slots");
        party.leave(b);
        check(!party.specs.containsKey(b) && party.join(e, true), "logout gives slot back");
        party.leave(a);
        check(!party.canStart() && !party.isReady(a), "leave clears ready");
        party.clear();
        check(party.specs.isEmpty() && !party.requiresReady() && !party.canStart(), "reset");
    }

    // A trade removes the real stack even when the hotbar is empty. TaCZ runs on the server.
    private static void tradeSlots() {
        if (net.neoforged.fml.loading.LoadingModList.get() == null)
            net.neoforged.fml.loading.LoadingModList.of(List.of(), List.of(), List.of(), new ArrayList<>(), Map.of());
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        var bag = new net.minecraft.world.entity.player.Inventory(null);
        var grid = new net.minecraft.world.SimpleContainer(4);
        var menu = net.minecraft.world.inventory.ChestMenu.oneRow(1, bag);
        var old = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.CROSSBOW);
        for (int i = 0; i < 6; i++) {
            if (i < 4) grid.setItem(i, old);
            else if (i == 4) menu.setCarried(old);
            else bag.setItem(net.minecraft.world.entity.player.Inventory.SLOT_OFFHAND, old);
            var at = PlayerItemSlot.find(bag, 36, grid, menu, item -> item == old);
            check(at != null && at.stack() == old, "missing trade item " + i);
            at.clear();
            check(grid.isEmpty() && menu.getCarried().isEmpty() && bag.isEmpty(), "old item left at " + i);
        }
    }

    public static void main(String[] args) throws Exception {
        var food = new net.minecraft.world.food.FoodData();
        food.setFoodLevel(3);
        food.setSaturation(0);
        HuntSession.refillFood(food);
        check(food.getFoodLevel() == 20 && food.getSaturationLevel() == 20, "hunter can sprint");
        food.setSaturation(1);
        HuntSession.refillFood(food);
        HuntSession.refillFood(food);
        check(food.getFoodLevel() == 20 && food.getSaturationLevel() == 20, "full hunger needs saturation too");
        check(HuntSession.effectiveDamage(10, 10, 5) == 0, "fully absorbed hit");
        check(HuntSession.effectiveDamage(10, 6, 9) == 4, "post mitigation");
        check(HuntSession.effectiveDamage(3, 0, 80) == 3, "no overkill charge");
        check(HuntSession.effectiveDamage(3, 1, 1) == 1, "nested hit cap");
        check(HuntSession.effectiveDamage(3, 1, Float.NaN) == 0, "invalid damage");
        HuntPersistenceRegression.verify();
        verifyLobby();
        verifyStageTickets();
        verifySpit();
        verifyHorde();
        verifyFeedback();
        // Ordinary players must not claim the shared lobby through a test map.
        check(HuntMapDef.canSelect("metro_zero", false), "public Metro lobby");
        check(!HuntMapDef.canSelect("whitebox_test", false), "whitebox hidden before joining");
        check(HuntMapDef.canSelect("whitebox_test", true), "operator test lobby");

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
        check(HuntUpgrades.ammoBoxLevel(0) == 0 && HuntUpgrades.ammoBoxLevel(1) == 1
                && HuntUpgrades.ammoBoxLevel(2) == 2 && HuntUpgrades.ammoBoxLevel(3) == 2,
                "Ammo box tiers iron/gold/diamond");
        check(HuntUpgrades.magazineBonusPct(0) == 0 && HuntUpgrades.magazineBonusPct(1) == 50
                && HuntUpgrades.magazineBonusPct(2) == 100 && HuntUpgrades.magazineBonusPct(3) == 100,
                "Logistics magazine bonus Lv0=0 Lv1=50 Lv2/3=100");
        check(HuntUpgrades.reloadMoveBonusPct(0) == 0 && HuntUpgrades.reloadMoveBonusPct(2) == 0
                && HuntUpgrades.reloadMoveBonusPct(3) == 30,
                "Logistics Lv3 mobility reload +30%");
        check(up.nextCost(HuntUpgrades.Track.ATTACK, 10) == -1, "Maxed track returns -1");

        // 2b. WeaponCategory classification for full arsenal
        check(HuntConfig.WeaponCategory.classifyGunId("tacz:ump45") == HuntConfig.WeaponCategory.SMG, "ump45 SMG");
        check(HuntConfig.WeaponCategory.classifyGunId("tacz:hk_mp5a5") == HuntConfig.WeaponCategory.SMG, "mp5 SMG");
        check(HuntConfig.WeaponCategory.classifyGunId("tacz:vector45") == HuntConfig.WeaponCategory.SMG, "vector45 SMG");
        check(HuntConfig.WeaponCategory.classifyGunId("tacz:p90") == HuntConfig.WeaponCategory.SMG, "p90 SMG");
        check(HuntConfig.WeaponCategory.classifyGunId("tacz:m870") == HuntConfig.WeaponCategory.SHOTGUN, "m870 SHOTGUN");
        check(HuntConfig.WeaponCategory.classifyGunId("tacz:spas_12") == HuntConfig.WeaponCategory.SHOTGUN, "spas_12 SHOTGUN");
        check(HuntConfig.WeaponCategory.classifyGunId("tacz:m1014") == HuntConfig.WeaponCategory.SHOTGUN, "m1014 SHOTGUN");
        check(HuntConfig.WeaponCategory.classifyGunId("tacz:aa12") == HuntConfig.WeaponCategory.SHOTGUN, "aa12 SHOTGUN");
        check(HuntConfig.WeaponCategory.classifyGunId("tacz:db_long") == HuntConfig.WeaponCategory.SHOTGUN, "db_long SHOTGUN");
        check(HuntConfig.WeaponCategory.classifyGunId("tacz:ak47") == HuntConfig.WeaponCategory.RIFLE, "ak47 RIFLE");
        check(HuntConfig.WeaponCategory.classifyGunId("tacz:m4a1") == HuntConfig.WeaponCategory.RIFLE, "m4a1 RIFLE");
        check(HuntConfig.WeaponCategory.classifyGunId("tacz:aug") == HuntConfig.WeaponCategory.RIFLE, "aug RIFLE");
        check(HuntConfig.WeaponCategory.classifyGunId("tacz:qbz_191") == HuntConfig.WeaponCategory.RIFLE, "qbz_191 RIFLE");
        check(HuntConfig.WeaponCategory.classifyGunId("tacz:hk416d") == HuntConfig.WeaponCategory.RIFLE, "hk416d RIFLE");
        check(HuntConfig.WeaponCategory.classifyGunId("tacz:scar_h") == HuntConfig.WeaponCategory.RIFLE, "scar_h RIFLE");
        check(HuntConfig.WeaponCategory.classifyGunId("tacz:rpk") == HuntConfig.WeaponCategory.MG, "rpk MG");
        check(HuntConfig.WeaponCategory.classifyGunId("tacz:fn_evolys") == HuntConfig.WeaponCategory.MG, "fn_evolys MG");
        check(HuntConfig.WeaponCategory.classifyGunId("tacz:m249") == HuntConfig.WeaponCategory.MG, "m249 MG");
        check(HuntConfig.WeaponCategory.classifyGunId("tacz:mg42") == HuntConfig.WeaponCategory.MG, "mg42 MG");
        check(HuntConfig.WeaponCategory.classifyGunId("tacz:smg_custom") == HuntConfig.WeaponCategory.SMG, "smg prefix");
        check(HuntConfig.WeaponCategory.classifyGunId("tacz:SMG_MP5") == HuntConfig.WeaponCategory.SMG, "SMG prefix");
        check(HuntConfig.WeaponCategory.classifyGunId("tacz:ump45") == HuntConfig.WeaponCategory.SMG, "ump45 SMG");
        check(HuntConfig.WeaponCategory.classifyGunId("tacz:minigun") == HuntConfig.WeaponCategory.MG, "minigun MG");
        check(HuntConfig.WeaponCategory.classifyGunId("tacz:mk14") == HuntConfig.WeaponCategory.SNIPER, "mk14 SNIPER");
        check(HuntConfig.WeaponCategory.classifyGunId("tacz:ai_awp") == HuntConfig.WeaponCategory.SNIPER, "ai_awp SNIPER");
        check(HuntConfig.WeaponCategory.classifyGunId("tacz:m107") == HuntConfig.WeaponCategory.SNIPER, "m107 SNIPER");
        check(HuntConfig.WeaponCategory.classifyGunId("tacz:deagle") == HuntConfig.WeaponCategory.PISTOL, "deagle PISTOL");
        check(HuntConfig.WeaponCategory.classifyGunId("tacz:b93r") == HuntConfig.WeaponCategory.PISTOL, "b93r PISTOL");
        check(HuntConfig.WeaponCategory.SNIPER.bonusAgainstBossWeakpoint()
                && !HuntConfig.WeaponCategory.RIFLE.bonusAgainstBossWeakpoint(), "SNIPER weakpoint flag");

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
        // Verify SNIPER weakpoint 1.25x bonus applies only to unbroken weakpoints (> 1.0x)
        var weakRig = new HuntBossPart.Rig(List.of(
                new HuntBossDef.PartDef("shield", "巨盾", -0.8f, 0f, 0.45f, 0.8f, 2f, 1.0f, true, 0.15f, 0f, ""),
                new HuntBossDef.PartDef("torso", "躯干", -0.6f, 0f, -0.45f, 0.6f, 2f, 0.45f, true, 1.0f, 0f, ""),
                new HuntBossDef.PartDef("head", "弱点", -0.5f, 2.0f, -0.5f, 0.5f, 2.8f, 0.5f, true, 2.0f, 0f, "")), 1.0f);
        var sniperWeak = weakRig.applyContact(new Object(), "normal", weakRig.parts().get(2), 100f, false, true);
        var sniperBody = weakRig.applyContact(new Object(), "normal", weakRig.parts().get(1), 100f, false, true);
        var sniperShield = weakRig.applyContact(new Object(), "normal", weakRig.parts().get(0), 100f, false, true);
        var rifleWeak = weakRig.applyContact(new Object(), "normal", weakRig.parts().get(2), 100f, false, false);
        check(Math.abs(sniperWeak.appliedDamage() - 250f) < 1e-3f, "SNIPER weakpoint 2.0 * 1.25 = 250");
        check(Math.abs(sniperBody.appliedDamage() - 100f) < 1e-3f, "SNIPER torso no weakpoint bonus");
        check(Math.abs(sniperShield.appliedDamage() - 15f) < 1e-3f, "SNIPER shield no weakpoint bonus");
        check(Math.abs(rifleWeak.appliedDamage() - 200f) < 1e-3f, "RIFLE weakpoint no sniper bonus");

        // 6. Telegraph wire round-trip & HELL filter
        HuntTelegraph nonLethal = HuntTelegraph.cone(7, 1, 2, 3, 45f, 8f, 90f, 40, false, 0xFF2255);
        check(nonLethal.visibleOn(HuntDifficulty.NORMAL) && !nonLethal.visibleOn(HuntDifficulty.HELL),
                "HELL hides non-lethal telegraph");
        var buf = Unpooled.buffer();
        nonLethal.write(buf);
        HuntTelegraph dec = HuntTelegraph.read(buf);
        check(dec.id() == 7 && dec.shape() == HuntTelegraph.Shape.CONE && dec.colorRgb() == 0xFF2255,
                "Telegraph wire round-trip");
        buf.release();
        check(!HuntTelegraph.cone(8,0,0,0,0,1,Float.MAX_VALUE,20,true,0).validForDraw(),
                "unbounded sector rejected");
        check(!HuntTelegraph.circle(9,Double.NaN,0,0,2,20,true,0).validForDraw(),
                "non-finite center rejected");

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
        check(cp.tickVote(HuntDifficulty.HARD, 2) == HuntCheckpoint.VoteOutcome.PENDING, "1/2 cannot force retry");
        cp.vote(p2, true);
        check(cp.tickVote(HuntDifficulty.HARD, 2) == HuntCheckpoint.VoteOutcome.RETRY, "2/2 retries");
        check(cp.retriesUsed() == 1, "Retry counter incremented");
        cp.beginWipeVote(HuntDifficulty.HARD);
        cp.vote(p1, false);
        cp.vote(p2, false);
        check(cp.tickVote(HuntDifficulty.HARD, 4) == HuntCheckpoint.VoteOutcome.PENDING, "2/4 cannot force quit");
        cp.vote(UUID.randomUUID(), false);
        check(cp.tickVote(HuntDifficulty.HARD, 4) == HuntCheckpoint.VoteOutcome.QUIT, "3/4 quits immediately");
        cp.beginWipeVote(HuntDifficulty.HARD);
        cp.vote(p1, false);
        cp.vote(p2, true);
        for (int i = 1; i < HuntCheckpoint.VOTE_DURATION_TICKS; i++) {
            check(cp.tickVote(HuntDifficulty.HARD, 2) == HuntCheckpoint.VoteOutcome.PENDING, "tie waits for timeout");
        }
        check(cp.tickVote(HuntDifficulty.HARD, 2) == HuntCheckpoint.VoteOutcome.RETRY, "tie retries once");
        cp.beginWipeVote(HuntDifficulty.HARD);
        for (int i = 1; i < 60; i++) cp.tickVote(HuntDifficulty.HARD, 2);
        check(cp.tickVote(HuntDifficulty.HARD, 2) == HuntCheckpoint.VoteOutcome.QUIT && cp.retriesUsed() == 2,
                "empty vote cannot exceed retry budget");
        cp = new HuntCheckpoint();
        cp.beginWipeVote(HuntDifficulty.NORMAL);
        for (int i = 1; i < HuntCheckpoint.VOTE_DURATION_TICKS; i++) cp.tickVote(HuntDifficulty.NORMAL, 3);
        check(cp.tickVote(HuntDifficulty.NORMAL, 3) == HuntCheckpoint.VoteOutcome.RETRY, "no votes defaults to retry");
        cp.beginWipeVote(HuntDifficulty.NORMAL);
        cp.vote(p1, false);
        check(cp.tickVote(HuntDifficulty.NORMAL, 2) == HuntCheckpoint.VoteOutcome.PENDING, "1/2 cannot force quit");
        check(cp.tickVote(HuntDifficulty.NORMAL, 1) == HuntCheckpoint.VoteOutcome.QUIT, "recalculate after departure");

        cp.beginWipeVote(HuntDifficulty.NORMAL);
        cp.vote(p1, false);
        for (int i = 1; i < HuntCheckpoint.VOTE_DURATION_TICKS; i++) {
            check(cp.tickVote(HuntDifficulty.NORMAL, 2) == HuntCheckpoint.VoteOutcome.PENDING, "one quit waits");
        }
        check(cp.tickVote(HuntDifficulty.NORMAL, 2) == HuntCheckpoint.VoteOutcome.QUIT, "plurality wins on timeout");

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
            check(!shop.starters().isEmpty() && shop.items().size() >= 22, "Real shop.json expanded arsenal valid");
            check(shop.items().stream().anyMatch(i -> "ammo_refill".equals(i.id()) && i.isAmmo() && i.cost() == 90),
                    "ammo_refill priced at 90");
            var realUp = HuntUpgrades.fromJson(Files.readString(huntDir.resolve("upgrades.json"), StandardCharsets.UTF_8));
            check(realUp.nextCost(HuntUpgrades.Track.ATTACK, 0) == 300, "Real upgrades.json valid");
            var enemies = HuntConfig.EnemyDef.fromJson(Files.readString(huntDir.resolve("enemies.json"), StandardCharsets.UTF_8));
            check(enemies.size() >= 6, "Real enemies.json valid");
            var map = HuntMapDef.fromJson(Files.readString(huntDir.resolve("maps/whitebox_test.json"), StandardCharsets.UTF_8));
            var vr = HuntStageGraph.validate(map);
            check(vr.valid(), "Real whitebox_test.json invalid: " + vr.errors());
            check(map.stages().size() == 5 && map.bosses().size() == 2, "whitebox_test has 5 acts & 2 bosses");
            var metro = HuntMapDef.fromJson(Files.readString(huntDir.resolve("maps/metro_zero.json"), StandardCharsets.UTF_8));
            for (var st : metro.stages()) {
                check(!st.name().contains(" · "), "metro_zero stage name has no task suffix: " + st.name());
            }
            for (var def : enemies.values()) {
                check(com.sandrone.cs2coopmodels.CoopVariant.HUNT_VARIANTS.contains(def.coopVariant()),
                        "dedicated hunt skin variant for " + def.id() + ": " + def.coopVariant());
            }
        }

        // 11. Issue #1345 & #1346 regressions: caster visibility, bounded sidearm ammo, 3s revive + lock, medkit, HUD title
        check(HuntSession.canObserve(true, true, false), "member sees Hunt");
        check(HuntSession.canObserve(true, false, true), "same-level caster sees Hunt");
        check(!HuntSession.canObserve(false, false, true), "other-level caster blocked");
        check(!HuntSession.canObserve(true, false, false), "bystander blocked");

        check(HuntTaCZBridge.boundedAdd(0, 17, 150) == 17, "empty box accepts 17");
        check(HuntTaCZBridge.boundedAdd(140, 60, 150) == 10, "partial box clamped to cap");
        check(HuntTaCZBridge.boundedAdd(150, 60, 150) == 0, "full box adds zero");

        HuntPlayerState downState = new HuntPlayerState(p1, "Down", 0, HuntFrenzySpec.FIREPOWER);
        downState.downed = true;
        downState.downRemainingTicks = HuntSession.DOWN_BLEED_TICKS;
        for (int t = 1; t < HuntSession.REVIVE_TICKS; t++) {
            check(!HuntSession.stepRevive(downState, p2), "revive not instant at tick " + t);
            check(downState.downRemainingTicks == HuntSession.DOWN_BLEED_TICKS, "bleed locked during revive");
        }
        check(HuntSession.stepRevive(downState, p2), "revive completes at 3s (60 ticks)");
        downState.reviveProgressTicks = 30;
        check(!HuntSession.stepRevive(downState, null), "abort returns false");
        check(downState.reviveProgressTicks == 0 && downState.downRemainingTicks == HuntSession.DOWN_BLEED_TICKS - 1,
                "leaving resets progress and resumes bleed");

        check(Math.abs(HuntShop.medkitHealAmount(20f) - 12f) < 1e-4f, "medkit heals 60% of 20 = 12");
        check(Math.abs(HuntShop.medkitHealAmount(44f) - 26.4f) < 1e-4f, "medkit heals 60% of 44 = 26.4");
        check(Math.abs(HuntShop.MEDKIT_ABSORPTION - 4.0f) < 1e-4f, "medkit grants 4 absorption");
        check("第3幕 · 货运中转库".equals(HuntSession.formatHudStageTitle(3, "货运中转库 · 双点拆巢")),
                "HUD title strips task suffix");
        check("第5幕 · 孵化中枢".equals(HuntSession.formatHudStageTitle(5, "孵化中枢")), "HUD title preserves clean name");

        // 12. Issue #1349 regressions: full-mod attachments, fire modes, defaults parity, price monotonicity & mag scaling
        if (args.length >= 1) {
            Path huntDir = Path.of(args[0]);
            var shop = HuntConfig.ShopConfig.fromJson(Files.readString(huntDir.resolve("shop.json"), StandardCharsets.UTF_8));
            var defaults = HuntConfig.ShopConfig.defaults();
            check(shop.starters().equals(defaults.starters()), "shop.json starters match defaults");
            check(shop.items().equals(defaults.items()), "shop.json items match defaults");
            java.util.Map<String, HuntConfig.ShopItemDef> byId = new java.util.LinkedHashMap<>();
            for (var s : shop.starters()) byId.put(s.id(), s);
            for (var it : shop.items()) byId.put(it.id(), it);
            for (var it : byId.values()) {
                if (!it.isGun()) continue;
                check(!it.fireMode().isEmpty(), "fireMode set for " + it.id());
                if ("tacz:minigun".equals(it.itemId())) {
                    check(it.attachments().isEmpty(), "minigun has no attachment slots");
                } else {
                    check(!it.attachments().isEmpty(), "full-mod attachments present for " + it.id());
                }
            }
            check("huanmeng:m856a1_556_mag".equals(byId.get("m4a1").attachments().get("EXTENDED_MAG"))
                    && byId.get("m4a1").attachments().size() == 5, "m4a1 aligned to m4a1_full");
            check("huanmeng:ps_762x39_mag".equals(byId.get("ak47").attachments().get("EXTENDED_MAG"))
                    && byId.get("ak47").attachments().size() == 4, "ak47 aligned to ak_full");
            check("huanmeng:m856a1_556_mag".equals(byId.get("hk416d").attachments().get("EXTENDED_MAG"))
                    && byId.get("hk416d").attachments().size() == 5, "hk416d aligned to dm hk416");
            check("huanmeng:dbp191_58_mag".equals(byId.get("qbz191").attachments().get("EXTENDED_MAG"))
                    && byId.get("qbz191").attachments().size() == 5, "qbz191 aligned to dm qbz191");
            check("tacz:ammo_mod_fmj".equals(byId.get("m1014").attachments().get("EXTENDED_MAG"))
                    && byId.get("m1014").attachments().size() == 3, "m1014 aligned to xm1014_full");
            check("tacz:extended_mag_1".equals(byId.get("aa12").attachments().get("EXTENDED_MAG"))
                    && byId.get("aa12").attachments().size() == 4, "aa12 aligned to dm aa12");
            check("huanmeng:hp_556_mag".equals(byId.get("aug").attachments().get("EXTENDED_MAG")), "aug aligned to hp_556_mag");
            check("huanmeng:n7n31_9x19_mag".equals(byId.get("mp5").attachments().get("EXTENDED_MAG")), "mp5 aligned to n7n31");
            check("huanmeng:hydrashok_45_mag".equals(byId.get("ump45").attachments().get("EXTENDED_MAG")), "ump45 aligned to hydrashok");
            java.util.Map<HuntConfig.WeaponCategory, Integer> prevCost = new java.util.EnumMap<>(HuntConfig.WeaponCategory.class);
            for (var it : shop.items()) {
                if (!it.isGun()) continue;
                var cat = HuntConfig.WeaponCategory.classifyGunId(it.itemId());
                Integer prev = prevCost.put(cat, it.cost());
                check(prev == null || it.cost() > prev, "strict ascending cost in " + cat + " at " + it.id());
            }
        }
        check(HuntTaCZBridge.scaleMag(60, 50, "tacz:hk_mp5a5") == 90, "MP5 ext 60 +50% = 90");
        check(HuntTaCZBridge.scaleMag(60, 100, "tacz:hk_mp5a5") == 120, "MP5 ext 60 +100% = 120");
        check(HuntTaCZBridge.scaleMag(12, 50, "tacz:m1014") == 18, "M1014 ext 12 +50% = 18");
        check(HuntTaCZBridge.scaleMag(12, 100, "tacz:m1014") == 24, "M1014 ext 12 +100% = 24");
        check(HuntTaCZBridge.scaleMag(16, 50, "tacz:aa12") == 24, "AA12 ext 16 +50% = 24");
        check(HuntTaCZBridge.scaleMag(16, 100, "tacz:aa12") == 32, "AA12 ext 16 +100% = 32");

        HuntRouteRegression.main(args);
        HuntBossRegression.main(new String[0]);
        com.sandrone.cs2pve.fx.PveBatchRegression.run();
        tradeSlots();
        System.out.println("HuntFoundationRegression PASSED");
    }
}
