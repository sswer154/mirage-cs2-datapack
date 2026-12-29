package com.sandrone.cs2ai;

import com.tacz.guns.api.item.attachment.AttachmentType;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

/** Deterministic offline checks for Killa, Tagilla and BossTagillaHelpsKilla decisions. */
public final class TerminalBossRegression {
    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }

    private static TerminalBossAi.EnemySnapshot enemy(UUID id, double dist, double dy,
                                                      boolean visible, boolean shootable,
                                                      boolean inSmoke, boolean vulnerable) {
        return new TerminalBossAi.EnemySnapshot(id, new Vec3(dist, dy, 0), dist, dy,
                visible, shootable, inSmoke, vulnerable);
    }

    private static void roleInvariants() {
        check(BotRole.BOSS_KILLA.terminalBoss() && BotRole.BOSS_TAGILLA.terminalBoss(), "terminal boss flags");
        check(!BotRole.WEDGE.terminalBoss() && !BotRole.BLACK_DIV.terminalBoss()
                && !BotRole.BLACK_DIV_ELITE.terminalBoss() && !BotRole.KNIGHT.terminalBoss()
                && !BotRole.ROGUE.terminalBoss(), "existing roles unchanged");
        check(!BotRole.BOSS_KILLA.blackFox() && !BotRole.BOSS_TAGILLA.blackFox(), "bosses are not blackFox");
        check(BotRole.BOSS_KILLA.fastAim() && BotRole.BOSS_TAGILLA.fastAim(), "fast aim");
        check(!BotRole.BOSS_KILLA.warnsBeforeFire() && BotRole.BOSS_TAGILLA.warnsBeforeFire(), "SHALL_WARN flags");
        check(BotRole.BOSS_KILLA.painkiller() && BotRole.BOSS_TAGILLA.painkiller(), "painkiller flags");
        check(BotRole.BOSS_TAGILLA.regenPer40Ticks() == 0.25f && BotRole.BOSS_KILLA.regenPer40Ticks() == 0f,
                "Tagilla regen scaling (7.5 HP/min over 150 HP)");
        check(BotRole.BOSS_KILLA.reloadThreshold() == 15 && BotRole.BOSS_TAGILLA.reloadThreshold() == -1,
                "Killa reload threshold");
        check(!RaidPairs.eligible(BotRole.BOSS_KILLA) && !RaidPairs.eligible(BotRole.BOSS_TAGILLA),
                "bosses excluded from blackFox pairs");
        check(!RaidCombat.immuneToGasEffects(BotRole.BOSS_KILLA) && !RaidCombat.immuneToGasEffects(BotRole.BOSS_TAGILLA),
                "bosses not immune to teargas");
    }

    private static void killaTactics() {
        var killa = new TerminalBossAi(BotRole.BOSS_KILLA);
        var e1 = new UUID(0, 1);
        var e2 = new UUID(0, 2);
        var e3 = new UUID(0, 3);
        var e4 = new UUID(0, 4);

        // 1. 3+ enemies >= 30m within 45m and |dy| <= 5 => DEFENCE
        var farThree = List.of(
                enemy(e1, 35, 0, true, true, false, false),
                enemy(e2, 38, 2, true, true, false, false),
                enemy(e3, 42, -4, true, false, false, false));
        var d = killa.decide(100, Vec3.ZERO, 1.0, true, true, true, false, false, farThree, null, 0.9);
        check(d.mode() == TerminalBossAi.TacticMode.DEFENCE && d.action() == TerminalBossAi.Action.SHOOT_FROM_PLACE,
                "Killa enters DEFENCE at >=3 far enemies: " + d);

        // 2. Out of 45m range or |dy| > 5 should NOT count toward 3-enemy DEFENCE threshold
        var outOfFilter = List.of(
                enemy(e1, 35, 0, true, true, false, false),
                enemy(e2, 46, 0, true, true, false, false),
                enemy(e3, 35, 6.5, true, true, false, false),
                enemy(e4, 38, 1, true, true, false, false));
        d = killa.decide(101, Vec3.ZERO, 1.0, true, true, true, false, false, outOfFilter, null, 0.9);
        check(d.mode() == TerminalBossAi.TacticMode.ASSAULT, "Killa ignores >45m / >5m Y delta: " + d);

        // 3. Any enemy < 30m forces ASSAULT even with 3 enemies
        var oneClose = List.of(
                enemy(e1, 25, 0, true, true, false, false),
                enemy(e2, 35, 0, true, true, false, false),
                enemy(e3, 39, 0, true, true, false, false));
        d = killa.decide(102, Vec3.ZERO, 1.0, true, true, true, false, false, oneClose, null, 0.9);
        check(d.mode() == TerminalBossAi.TacticMode.ASSAULT, "Killa ASSAULT when one enemy <30m: " + d);

        // 4. Distance bands: <=8m DOGFIGHT, 8..22m ATTACK_MOVING / hit => ZIGZAG_ADVANCE
        d = killa.decide(110, Vec3.ZERO, 1.0, false, true, true, false, false,
                List.of(enemy(e1, 7.5, 0, true, true, false, false)), null, 0.9);
        check(d.action() == TerminalBossAi.Action.DOGFIGHT, "Killa close dogfight: " + d);

        d = killa.decide(111, Vec3.ZERO, 1.0, false, true, true, false, false,
                List.of(enemy(e1, 16, 0, true, true, false, false)), null, 0.9);
        check(d.action() == TerminalBossAi.Action.ATTACK_MOVING, "Killa mid attack moving: " + d);

        killa.onHit(112);
        d = killa.decide(120, Vec3.ZERO, 1.0, false, true, true, false, false,
                List.of(enemy(e1, 16, 0, true, true, false, false)), null, 0.9);
        check(d.action() == TerminalBossAi.Action.ZIGZAG_ADVANCE, "Killa mid zigzag after hit: " + d);
        check(killa.zigzagSide(0) != killa.zigzagSide(14), "zigzag alternates every 14 ticks");

        // 5. Smoke suppression (only when not low ammo <= 15)
        d = killa.decide(130, Vec3.ZERO, 1.0, false, true, true, false, false,
                List.of(enemy(e1, 20, 0, false, false, true, false)), null, 0.9);
        check(d.action() == TerminalBossAi.Action.SHOOT_TO_SMOKE, "Killa shoots into smoke: " + d);
        d = killa.decide(131, Vec3.ZERO, 1.0, false, true, true, false, true,
                List.of(enemy(e1, 20, 0, false, false, true, false)), null, 0.9);
        check(d.action() == TerminalBossAi.Action.RUN_TO_COVER, "Killa seeks cover when low ammo in smoke: " + d);

        // 6. Post-grenade 2s (40 tick) suppression window
        killa.onGrenadeThrown(200);
        d = killa.decide(220, Vec3.ZERO, 1.0, false, true, true, false, false,
                List.of(enemy(e1, 20, 0, true, true, false, false)), null, 0.9);
        check(d.action() == TerminalBossAi.Action.SUPPRESS_AFTER_GRENADE, "Killa suppresses after grenade: " + d);
        d = killa.decide(241, Vec3.ZERO, 1.0, false, true, true, false, false,
                List.of(enemy(e1, 20, 0, true, true, false, false)), null, 0.9);
        check(d.action() != TerminalBossAi.Action.SUPPRESS_AFTER_GRENADE, "post-grenade suppression expires");

        // 7. Contusion timer (5s = 100 ticks)
        killa.onContused(300);
        check(killa.isContused(399) && !killa.isContused(400), "contusion duration 100 ticks");

        // 8. Low HP out-of-sight heal in cover
        d = killa.decide(410, Vec3.ZERO, 0.45, true, true, true, false, false,
                List.of(enemy(e1, 20, 0, false, false, false, false)), null, 0.9);
        check(d.action() == TerminalBossAi.Action.HEAL_IN_COVER, "Killa heals in cover: " + d);

        // 9. Search timeout (800 ticks = 40s)
        d = killa.decide(500, Vec3.ZERO, 1.0, false, true, true, false, false,
                List.of(enemy(e1, 20, 0, true, true, false, false)), null, 0.9);
        check(d.focusTarget().equals(e1), "record last seen at 500");
        d = killa.decide(1299, Vec3.ZERO, 1.0, false, true, true, false, false, List.of(), null, 0.9);
        check(d.action() == TerminalBossAi.Action.SEARCH, "Killa still searches at 799 ticks unseen");
        d = killa.decide(1301, Vec3.ZERO, 1.0, false, true, true, false, false, List.of(), null, 0.9);
        check(d.action() == TerminalBossAi.Action.IDLE, "Killa stops searching after 800 ticks");

        // 10. AimEscalation.skipWarning skips AIR -> LIMB immediately
        var aim = new AimEscalation();
        var target = new Object();
        aim.tick(target, 10, true, true, 5, AimEscalation.Mode.ICEBREAKER);
        check(aim.stage() == AimEscalation.Stage.AIR, "starts at AIR");
        aim.skipWarning(10);
        check(aim.stage() == AimEscalation.Stage.LIMB && aim.ready(10), "skipWarning moves to LIMB and ready");
    }

    private static void tagillaMeleeAndSupport() {
        var tagilla = new TerminalBossAi(BotRole.BOSS_TAGILLA);
        var e1 = new UUID(0, 11);
        var e2 = new UUID(0, 12);
        var e3 = new UUID(0, 13);

        // 1. Opportunistic melee roll (<0.75 triggers, >=0.75 stays ranged) + callForSavages cooldown
        var vuln = List.of(enemy(e1, 12, 0, true, true, false, true));
        var d = tagilla.decide(0, Vec3.ZERO, 1.0, false, true, false, false, false, vuln, null, 0.80);
        check(!tagilla.inMelee() && d.callForSavages(), "roll 0.80 skips melee, triggers first callForSavages");
        d = tagilla.decide(10, Vec3.ZERO, 1.0, false, true, false, false, false, vuln, null, 0.50);
        check(tagilla.inMelee() && d.action() == TerminalBossAi.Action.MELEE_CHASE && !d.callForSavages(),
                "roll 0.50 enters melee chase, callForSavages respects cooldown");

        // 2. Strike when inside 2.6m
        d = tagilla.decide(20, Vec3.ZERO, 1.0, false, true, false, false, false,
                List.of(enemy(e1, 2.4, 0, true, true, false, false)), null, 0.9);
        check(d.action() == TerminalBossAi.Action.MELEE_STRIKE, "Tagilla strikes within 2.6m");

        // 3. EndOneMeleeAttack: >=3 close enemies aborts melee immediately
        var three = List.of(
                enemy(e1, 5, 0, true, true, false, false),
                enemy(e2, 8, 0, true, true, false, false),
                enemy(e3, 12, 0, true, true, false, false));
        d = tagilla.decide(30, Vec3.ZERO, 1.0, false, true, false, false, false, three, null, 0.1);
        check(!tagilla.inMelee() && d.mode() != TerminalBossAi.TacticMode.MELEE, "3+ close enemies abort melee");

        // 4. Abort melee when distance > 18m
        d = tagilla.decide(40, Vec3.ZERO, 1.0, false, true, false, false, false,
                List.of(enemy(e1, 6.0, 0, true, true, false, false)), null, 0.9);
        check(tagilla.inMelee(), "direct melee at 6m");
        d = tagilla.decide(45, Vec3.ZERO, 1.0, false, true, false, false, false,
                List.of(enemy(e1, 19.0, 0, true, true, false, false)), null, 0.9);
        check(!tagilla.inMelee(), "melee aborts >18m");

        // 5. Abort melee when |dy| > 3.5m
        d = tagilla.decide(50, Vec3.ZERO, 1.0, false, true, false, false, false,
                List.of(enemy(e1, 6.0, 0, true, true, false, false)), null, 0.9);
        check(tagilla.inMelee(), "re-enter melee at 6m");
        d = tagilla.decide(55, Vec3.ZERO, 1.0, false, true, false, false, false,
                List.of(enemy(e1, 6.0, 4.0, true, true, false, false)), null, 0.9);
        check(!tagilla.inMelee(), "melee aborts on |dy| > 3.5m");

        // 6. Abort melee after 160 tick timeout
        d = tagilla.decide(100, Vec3.ZERO, 1.0, false, true, false, false, false,
                List.of(enemy(e1, 6.0, 0, true, true, false, false)), null, 0.9);
        check(tagilla.inMelee(), "melee starts at 100");
        d = tagilla.decide(261, Vec3.ZERO, 1.0, false, true, false, false, false,
                List.of(enemy(e1, 10.0, 0, true, true, false, false)), null, 0.9);
        check(!tagilla.inMelee(), "melee aborts after 160 ticks");

        // 7. Call for savages re-arms at 300 ticks
        d = tagilla.decide(300, Vec3.ZERO, 1.0, false, true, false, false, false,
                List.of(enemy(e1, 20.0, 0, true, true, false, false)), null, 0.9);
        check(d.callForSavages(), "callForSavages re-arms at 300 ticks");

        // 8. Ambush grenade when target hides at medium range + cooldown 140 ticks
        d = tagilla.decide(310, Vec3.ZERO, 1.0, false, true, true, false, false,
                List.of(enemy(e1, 16.0, 0, false, false, false, false)), null, 0.9);
        check(d.action() == TerminalBossAi.Action.AMBUSH_GRENADE, "ambush grenade at hidden mid-range target: " + d);
        tagilla.onGrenadeThrown(310);
        d = tagilla.decide(350, Vec3.ZERO, 1.0, false, true, true, false, false,
                List.of(enemy(e1, 16.0, 0, false, false, false, false)), null, 0.9);
        check(d.action() != TerminalBossAi.Action.AMBUSH_GRENADE, "ambush grenade respects cooldown");

        // 9. BossTagillaHelpsKilla brother support + fallback when Killa dies
        var killaAlive = new TerminalBossAi.BrotherState(true, new Vec3(4, 0, 0), true, 0.65, e2, new Vec3(20, 0, 0));
        d = tagilla.decide(400, Vec3.ZERO, 1.0, false, true, false, false, false,
                List.of(enemy(e2, 20.0, 0, true, true, false, false)), killaAlive, 0.9);
        check(d.mode() == TerminalBossAi.TacticMode.BROTHER_SUPPORT
                && d.action() == TerminalBossAi.Action.GUARD_BROTHER
                && e2.equals(d.focusTarget()), "Tagilla guards threatened Killa: " + d);

        var killaDead = new TerminalBossAi.BrotherState(false, new Vec3(4, 0, 0), false, 0.0, e2, new Vec3(20, 0, 0));
        d = tagilla.decide(405, Vec3.ZERO, 1.0, false, true, false, false, false,
                List.of(enemy(e2, 20.0, 0, true, true, false, false)), killaDead, 0.9);
        check(d.mode() != TerminalBossAi.TacticMode.BROTHER_SUPPORT, "Tagilla leaves support when Killa dies: " + d);

        // 10. Empty magazine close rush
        d = tagilla.decide(420, Vec3.ZERO, 1.0, false, true, false, true, true,
                List.of(enemy(e1, 10.0, 0, true, true, false, false)), null, 0.95);
        check(tagilla.inMelee() && d.action() == TerminalBossAi.Action.MELEE_CHASE, "dry mag rushes within 12m");
    }

    private static void raidWeapons() {
        var allGuns = Set.of(
                RaidWeapons.M4A1, RaidWeapons.P90, RaidWeapons.RPK, RaidWeapons.M249, RaidWeapons.AK47,
                RaidWeapons.M16A4, RaidWeapons.UMP45, RaidWeapons.SCAR_L, RaidWeapons.SCAR_H, RaidWeapons.HK416D,
                RaidWeapons.AA12, RaidWeapons.M1014, RaidWeapons.M870);
        var allAttachments = Set.of(RaidWeapons.SILENCER_URSUS, RaidWeapons.EXTENDED_MAG_3);

        // BOSS_TAGILLA: AA12 -> M1014 -> M870, no attachments
        check(RaidWeapons.resolve(BotRole.BOSS_TAGILLA, n -> 0, allGuns::contains, allAttachments::contains)
                .equals(new RaidWeapons.Spec(RaidWeapons.AA12, Map.of())), "Tagilla AA12");
        check(RaidWeapons.resolve(BotRole.BOSS_TAGILLA, n -> 0,
                Set.of(RaidWeapons.M1014, RaidWeapons.M870)::contains, allAttachments::contains)
                .equals(new RaidWeapons.Spec(RaidWeapons.M1014, Map.of())), "Tagilla fallback M1014");
        check(RaidWeapons.resolve(BotRole.BOSS_TAGILLA, n -> 0,
                Set.of(RaidWeapons.M870)::contains, allAttachments::contains)
                .equals(new RaidWeapons.Spec(RaidWeapons.M870, Map.of())), "Tagilla fallback M870");
        check(RaidWeapons.resolve(BotRole.BOSS_TAGILLA, n -> 0, id -> false, allAttachments::contains) == null,
                "Tagilla none");

        // BOSS_KILLA: RPK + extended_mag_3 -> M249 (no mag) -> AK47 (no mag)
        check(RaidWeapons.resolve(BotRole.BOSS_KILLA, n -> 0, allGuns::contains, allAttachments::contains)
                .equals(new RaidWeapons.Spec(RaidWeapons.RPK,
                        Map.of(AttachmentType.EXTENDED_MAG, RaidWeapons.EXTENDED_MAG_3))),
                "Killa RPK with extended mag 3");
        check(RaidWeapons.resolve(BotRole.BOSS_KILLA, n -> 0, allGuns::contains, id -> false)
                .equals(new RaidWeapons.Spec(RaidWeapons.RPK, Map.of())),
                "Killa RPK without missing mag");
        check(RaidWeapons.resolve(BotRole.BOSS_KILLA, n -> 0,
                Set.of(RaidWeapons.M249, RaidWeapons.AK47)::contains, allAttachments::contains)
                .equals(new RaidWeapons.Spec(RaidWeapons.M249, Map.of())),
                "Killa fallback M249 no mag");
        check(RaidWeapons.resolve(BotRole.BOSS_KILLA, n -> 0,
                Set.of(RaidWeapons.AK47)::contains, allAttachments::contains)
                .equals(new RaidWeapons.Spec(RaidWeapons.AK47, Map.of())),
                "Killa fallback AK47 no mag");

        // ROGUE: full 4-gun pool, partial subset, and M4A1 fallback
        for (int i = 0; i < RaidWeapons.ROGUE_POOL.size(); i++) {
            int roll = i;
            var spec = RaidWeapons.resolve(BotRole.ROGUE, n -> roll, allGuns::contains, allAttachments::contains);
            check(spec.equals(new RaidWeapons.Spec(RaidWeapons.ROGUE_POOL.get(i), Map.of())),
                    "Rogue pool index " + i);
        }
        check(RaidWeapons.resolve(BotRole.ROGUE, n -> 1,
                Set.of(RaidWeapons.M16A4, RaidWeapons.SCAR_L)::contains, allAttachments::contains)
                .equals(new RaidWeapons.Spec(RaidWeapons.SCAR_L, Map.of())), "Rogue partial pool");
        check(RaidWeapons.resolve(BotRole.ROGUE, n -> 0,
                Set.of(RaidWeapons.M4A1)::contains, allAttachments::contains)
                .equals(new RaidWeapons.Spec(RaidWeapons.M4A1, Map.of())), "Rogue fallback M4A1");

        // KNIGHT: SCAR-H -> HK416D -> M4A1
        check(RaidWeapons.resolve(BotRole.KNIGHT, n -> 0, allGuns::contains, allAttachments::contains)
                .equals(new RaidWeapons.Spec(RaidWeapons.SCAR_H, Map.of())), "Knight SCAR-H");
        check(RaidWeapons.resolve(BotRole.KNIGHT, n -> 0,
                Set.of(RaidWeapons.HK416D, RaidWeapons.M4A1)::contains, allAttachments::contains)
                .equals(new RaidWeapons.Spec(RaidWeapons.HK416D, Map.of())), "Knight fallback HK416D");
        check(RaidWeapons.resolve(BotRole.KNIGHT, n -> 0,
                Set.of(RaidWeapons.M4A1)::contains, allAttachments::contains)
                .equals(new RaidWeapons.Spec(RaidWeapons.M4A1, Map.of())), "Knight fallback M4A1");

        // BLACK_DIV & BLACK_DIV_ELITE: 50/50 M4A1 or P90, both with silencer
        var silencer = Map.of(AttachmentType.MUZZLE, RaidWeapons.SILENCER_URSUS);
        for (var role : List.of(BotRole.BLACK_DIV, BotRole.BLACK_DIV_ELITE)) {
            check(RaidWeapons.resolve(role, n -> 0, allGuns::contains, allAttachments::contains)
                    .equals(new RaidWeapons.Spec(RaidWeapons.M4A1, silencer)), role + " M4A1 silenced");
            check(RaidWeapons.resolve(role, n -> 1, allGuns::contains, allAttachments::contains)
                    .equals(new RaidWeapons.Spec(RaidWeapons.P90, silencer)), role + " P90 silenced");
            check(RaidWeapons.resolve(role, n -> 1, Set.of(RaidWeapons.M4A1)::contains, allAttachments::contains)
                    .equals(new RaidWeapons.Spec(RaidWeapons.M4A1, silencer)), role + " P90 missing -> M4A1");
            check(RaidWeapons.resolve(role, n -> 1, allGuns::contains, id -> false)
                    .equals(new RaidWeapons.Spec(RaidWeapons.P90, Map.of())), role + " silencer missing");
        }

        // WEDGE: always M4A1 + silencer (never P90)
        for (int roll : new int[]{0, 1}) {
            check(RaidWeapons.resolve(BotRole.WEDGE, n -> roll, allGuns::contains, allAttachments::contains)
                    .equals(new RaidWeapons.Spec(RaidWeapons.M4A1, silencer)), "Wedge fixed M4A1 silenced");
        }
        check(RaidWeapons.resolve(BotRole.WEDGE, n -> 0, Set.of(RaidWeapons.P90)::contains, allAttachments::contains) == null,
                "Wedge does not fall back to P90");
        check(RaidWeapons.resolve(BotRole.WEDGE, n -> 0, Set.of(RaidWeapons.M4A1)::contains, id -> false)
                .equals(new RaidWeapons.Spec(RaidWeapons.M4A1, Map.of())), "Wedge silencer missing");
    }

    public static void main(String[] args) {
        roleInvariants();
        raidWeapons();
        killaTactics();
        tagillaMeleeAndSupport();
        System.out.println("TerminalBossRegression passed (roles, weapons, Killa tactics, Tagilla melee/support, brother sync)");
    }
}
