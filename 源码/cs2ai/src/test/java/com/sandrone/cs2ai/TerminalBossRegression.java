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
        check(BotRole.BOSS_KILLA.terminalBoss() && BotRole.BOSS_TAGILLA.terminalBoss()
                && BotRole.BOSS_RESHALA.terminalBoss() && BotRole.BOSS_SANITAR.terminalBoss()
                && BotRole.BOSS_GLUHAR.terminalBoss(), "terminal boss flags");
        check(BotRole.GUARD_RESHALA.terminalGuard() && BotRole.GUARD_SANITAR.terminalGuard()
                && BotRole.GUARD_GLUHAR_ASSAULT.terminalGuard() && BotRole.GUARD_GLUHAR_SCOUT.terminalGuard()
                && BotRole.GUARD_GLUHAR_SECURITY.terminalGuard(), "terminal guard flags");
        check(!BotRole.WEDGE.terminalUnit() && !BotRole.BLACK_DIV.terminalUnit()
                && !BotRole.BLACK_DIV_ELITE.terminalUnit() && !BotRole.KNIGHT.terminalUnit()
                && !BotRole.ROGUE.terminalUnit(), "existing roles unchanged");
        for (var role : BotRole.values()) {
            if (role.terminalUnit()) {
                check(!role.blackFox(), role + " is not blackFox");
                check(!RaidPairs.eligible(role), role + " excluded from blackFox pairs");
                check(!RaidCombat.immuneToGasEffects(role), role + " not immune to teargas");
            }
            check(role.terminalUnit() == (role.terminalBoss() || role.terminalGuard()), role + " terminalUnit");
        }
        check(BotRole.BOSS_KILLA.fastAim() && BotRole.BOSS_TAGILLA.fastAim()
                && BotRole.BOSS_RESHALA.fastAim() && BotRole.BOSS_SANITAR.fastAim()
                && BotRole.BOSS_GLUHAR.fastAim() && BotRole.GUARD_GLUHAR_ASSAULT.fastAim()
                && BotRole.GUARD_GLUHAR_SECURITY.fastAim()
                && !BotRole.GUARD_RESHALA.fastAim() && !BotRole.GUARD_SANITAR.fastAim()
                && !BotRole.GUARD_GLUHAR_SCOUT.fastAim(), "fast aim");
        check(!BotRole.BOSS_KILLA.warnsBeforeFire() && !BotRole.GUARD_SANITAR.warnsBeforeFire()
                && BotRole.BOSS_TAGILLA.warnsBeforeFire() && BotRole.BOSS_RESHALA.warnsBeforeFire()
                && BotRole.BOSS_SANITAR.warnsBeforeFire() && BotRole.BOSS_GLUHAR.warnsBeforeFire(), "SHALL_WARN flags");
        check(BotRole.BOSS_KILLA.painkiller() && BotRole.BOSS_TAGILLA.painkiller()
                && BotRole.BOSS_SANITAR.painkiller() && BotRole.GUARD_SANITAR.painkiller()
                && BotRole.BOSS_GLUHAR.painkiller() && BotRole.GUARD_GLUHAR_ASSAULT.painkiller()
                && BotRole.GUARD_GLUHAR_SCOUT.painkiller() && BotRole.GUARD_GLUHAR_SECURITY.painkiller()
                && !BotRole.BOSS_RESHALA.painkiller() && !BotRole.GUARD_RESHALA.painkiller(), "painkiller flags");
        check(BotRole.BOSS_SANITAR.regenPer40Ticks() == 0.30f
                && BotRole.BOSS_TAGILLA.regenPer40Ticks() == 0.25f
                && BotRole.GUARD_SANITAR.regenPer40Ticks() == 0.25f
                && BotRole.BOSS_KILLA.regenPer40Ticks() == 0f
                && BotRole.BOSS_RESHALA.regenPer40Ticks() == 0f
                && BotRole.BOSS_GLUHAR.regenPer40Ticks() == 0f, "regen scaling");
        check(BotRole.BOSS_KILLA.reloadThreshold() == 15 && BotRole.BOSS_GLUHAR.reloadThreshold() == 15
                && BotRole.BOSS_TAGILLA.reloadThreshold() == -1
                && BotRole.BOSS_RESHALA.reloadThreshold() == -1
                && BotRole.BOSS_SANITAR.reloadThreshold() == -1, "reload thresholds");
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
                RaidWeapons.AA12, RaidWeapons.M1014, RaidWeapons.M870,
                RaidWeapons.FN_FAL, RaidWeapons.HK_G3, RaidWeapons.VECTOR45, RaidWeapons.UZI,
                RaidWeapons.HK_MP5A5, RaidWeapons.SKS_TACTICAL);
        var allAttachments = Set.of(RaidWeapons.SILENCER_URSUS, RaidWeapons.EXTENDED_MAG_2, RaidWeapons.EXTENDED_MAG_3);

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

        // Reshala & guards
        for (int i = 0; i < RaidWeapons.RESHALA_POOL.size(); i++) {
            int roll = i;
            check(RaidWeapons.resolve(BotRole.BOSS_RESHALA, n -> roll, allGuns::contains, allAttachments::contains)
                    .equals(new RaidWeapons.Spec(RaidWeapons.RESHALA_POOL.get(i), Map.of())), "Reshala pool " + i);
            check(RaidWeapons.resolve(BotRole.GUARD_RESHALA, n -> roll, allGuns::contains, allAttachments::contains)
                    .equals(new RaidWeapons.Spec(RaidWeapons.RESHALA_GUARD_POOL.get(i), Map.of())), "Reshala guard pool " + i);
        }
        check(RaidWeapons.resolve(BotRole.BOSS_RESHALA, n -> 0, Set.of(RaidWeapons.M4A1)::contains, allAttachments::contains)
                .equals(new RaidWeapons.Spec(RaidWeapons.M4A1, Map.of())), "Reshala fallback M4A1");

        // Sanitar: silenced SKS (+ ext mag 2) or silenced MP5A5; fallback M870 -> AK47
        var sanitarSks = Map.of(AttachmentType.MUZZLE, RaidWeapons.SILENCER_URSUS,
                AttachmentType.EXTENDED_MAG, RaidWeapons.EXTENDED_MAG_2);
        check(RaidWeapons.resolve(BotRole.BOSS_SANITAR, n -> 0, allGuns::contains, allAttachments::contains)
                .equals(new RaidWeapons.Spec(RaidWeapons.SKS_TACTICAL, sanitarSks)), "Sanitar silenced SKS + ext mag 2");
        check(RaidWeapons.resolve(BotRole.BOSS_SANITAR, n -> 1, allGuns::contains, allAttachments::contains)
                .equals(new RaidWeapons.Spec(RaidWeapons.HK_MP5A5, silencer)), "Sanitar silenced MP5A5");
        check(RaidWeapons.resolve(BotRole.BOSS_SANITAR, n -> 0, allGuns::contains, id -> false)
                .equals(new RaidWeapons.Spec(RaidWeapons.SKS_TACTICAL, Map.of())), "Sanitar missing attachments");
        check(RaidWeapons.resolve(BotRole.BOSS_SANITAR, n -> 0, Set.of(RaidWeapons.M870, RaidWeapons.AK47)::contains, allAttachments::contains)
                .equals(new RaidWeapons.Spec(RaidWeapons.M870, silencer)), "Sanitar fallback M870");
        for (int i = 0; i < RaidWeapons.SANITAR_GUARD_POOL.size(); i++) {
            int roll = i;
            check(RaidWeapons.resolve(BotRole.GUARD_SANITAR, n -> roll, allGuns::contains, allAttachments::contains)
                    .equals(new RaidWeapons.Spec(RaidWeapons.SANITAR_GUARD_POOL.get(i), Map.of())), "Sanitar guard " + i);
        }

        // Glukhar & 3 guard specialties
        check(RaidWeapons.resolve(BotRole.BOSS_GLUHAR, n -> 0, allGuns::contains, allAttachments::contains)
                .equals(new RaidWeapons.Spec(RaidWeapons.FN_FAL, Map.of(AttachmentType.EXTENDED_MAG, RaidWeapons.EXTENDED_MAG_3))),
                "Glukhar FN FAL + ext mag 3");
        check(RaidWeapons.resolve(BotRole.BOSS_GLUHAR, n -> 0,
                Set.of(RaidWeapons.SCAR_H, RaidWeapons.HK_G3, RaidWeapons.AK47)::contains, allAttachments::contains)
                .equals(new RaidWeapons.Spec(RaidWeapons.SCAR_H, Map.of())), "Glukhar fallback SCAR-H no mag");
        check(RaidWeapons.resolve(BotRole.BOSS_GLUHAR, n -> 0,
                Set.of(RaidWeapons.HK_G3, RaidWeapons.AK47)::contains, allAttachments::contains)
                .equals(new RaidWeapons.Spec(RaidWeapons.HK_G3, Map.of())), "Glukhar fallback HK G3");
        check(RaidWeapons.resolve(BotRole.GUARD_GLUHAR_ASSAULT, n -> 1, allGuns::contains, allAttachments::contains)
                .equals(new RaidWeapons.Spec(RaidWeapons.RPK, Map.of())), "Glukhar assault RPK");
        check(RaidWeapons.resolve(BotRole.GUARD_GLUHAR_SCOUT, n -> 2, allGuns::contains, allAttachments::contains)
                .equals(new RaidWeapons.Spec(RaidWeapons.UMP45, Map.of())), "Glukhar scout UMP45");
        check(RaidWeapons.resolve(BotRole.GUARD_GLUHAR_SECURITY, n -> 0, allGuns::contains, allAttachments::contains)
                .equals(new RaidWeapons.Spec(RaidWeapons.SCAR_H, Map.of())), "Glukhar security SCAR-H");
    }

    private static void reshalaSquadTactics() {
        var bossId = new UUID(1, 1);
        var e1 = new UUID(2, 1);
        var squad = new TerminalBossSquad(TerminalBossSquad.Kind.RESHALA, bossId, Vec3.ZERO, 4);
        var bossAi = new TerminalBossAi(BotRole.BOSS_RESHALA);
        var guardAi = new TerminalBossAi(BotRole.GUARD_RESHALA);

        // Reshala retreats behind cover while guards live and enemy > 14m
        var d = bossAi.decide(10, Vec3.ZERO, 1.0, false, true, true, false, false,
                List.of(enemy(e1, 22, 0, true, true, false, false)), null, squad.snapshot(10), 0.5);
        check(d.mode() == TerminalBossAi.TacticMode.RETREAT_COVER && d.action() == TerminalBossAi.Action.RUN_TO_COVER,
                "Reshala retreats with guards alive: " + d);

        // Enemy inside 14m => ASSAULT
        d = bossAi.decide(20, Vec3.ZERO, 1.0, true, true, false, false, false,
                List.of(enemy(e1, 12, 0, true, true, false, false)), null, squad.snapshot(20), 0.5);
        check(d.mode() == TerminalBossAi.TacticMode.ASSAULT, "Reshala assaults inside 14m: " + d);

        // Guard grenade staggering
        check(squad.tryClaimSquadGrenade(30, TerminalBossSquad.RESHALA_GRENADE_STAGGER_TICKS), "first guard grenade");
        check(!squad.tryClaimSquadGrenade(99, TerminalBossSquad.RESHALA_GRENADE_STAGGER_TICKS), "stagger blocks 69 ticks");
        check(squad.tryClaimSquadGrenade(100, TerminalBossSquad.RESHALA_GRENADE_STAGGER_TICKS), "stagger clears at 70 ticks");

        // Guard pulls back when far from boss (> 16m)
        d = guardAi.decide(40, new Vec3(22, 0, 0), 1.0, false, false, false, false, false,
                List.of(enemy(e1, 18, 0, true, true, false, false)), null, squad.snapshot(40), 0.5);
        check(d.mode() == TerminalBossAi.TacticMode.PROTECT_BOSS && d.action() == TerminalBossAi.Action.FLANK_COVER,
                "Reshala guard returns to 16m ring: " + d);

        // Boss dies => guards enter REVENGE, boss without guards assaults
        squad.onBossDeath();
        squad.setAliveGuards(0);
        d = guardAi.decide(50, Vec3.ZERO, 1.0, false, false, false, false, false,
                List.of(enemy(e1, 20, 0, true, true, false, false)), null, squad.snapshot(50), 0.5);
        check(d.mode() == TerminalBossAi.TacticMode.REVENGE, "Reshala guard revenges on boss death: " + d);
        d = bossAi.decide(50, Vec3.ZERO, 1.0, false, false, false, false, false,
                List.of(enemy(e1, 22, 0, true, true, false, false)), null, squad.snapshot(50), 0.5);
        check(d.mode() == TerminalBossAi.TacticMode.ASSAULT, "Reshala without guards fights directly: " + d);
    }

    private static void sanitarSquadTactics() {
        var bossId = new UUID(3, 1);
        var guardId = new UUID(3, 2);
        var e1 = new UUID(4, 1);
        var squad = new TerminalBossSquad(TerminalBossSquad.Kind.SANITAR, bossId, Vec3.ZERO, 2);
        var bossAi = new TerminalBossAi(BotRole.BOSS_SANITAR);
        var guardAi = new TerminalBossAi(BotRole.GUARD_SANITAR);

        // Shared 10s (200 tick) stim cooldown
        check(squad.tryClaimStim(100), "first stim succeeds");
        check(!squad.canUseStim(299) && !squad.tryClaimStim(299), "stim cooldown active at 199 ticks");
        check(squad.canUseStim(300), "stim ready at 200 ticks");

        // Injured guard <= 52% seeks boss heal, boss responds with HEAL_ALLY
        var gDec = guardAi.decide(310, new Vec3(6, 0, 0), 0.45, false, true, false, false, false,
                List.of(enemy(e1, 18, 0, true, true, false, false)), null,
                new TerminalBossAi.SquadSnapshot(true, Vec3.ZERO, 1.0, false, 2, 2, false, false, null, null, null, null), 0.5);
        check(gDec.action() == TerminalBossAi.Action.SEEK_BOSS_HEAL, "injured Sanitar guard seeks boss: " + gDec);
        squad.requestHeal(guardId, new Vec3(6, 0, 0), 310);
        var bDec = bossAi.decide(312, Vec3.ZERO, 0.90, true, true, false, false, false,
                List.of(enemy(e1, 20, 0, true, true, false, false)), null, squad.snapshot(312), 0.5);
        check(bDec.action() == TerminalBossAi.Action.HEAL_ALLY && new Vec3(6, 0, 0).equals(bDec.moveGoal()),
                "Sanitar moves to heal requesting guard: " + bDec);

        // Hit while healing triggers 5s (100 tick) immediate counter-fire
        bossAi.onHitWhileHealing(320);
        check(bossAi.counterFiringUnderHeal(419) && !bossAi.counterFiringUnderHeal(420), "5s hit-under-heal window");
        bDec = bossAi.decide(350, Vec3.ZERO, 0.40, true, true, false, false, false,
                List.of(enemy(e1, 18, 0, true, true, false, false)), null, squad.snapshot(350), 0.5);
        check(bDec.action() == TerminalBossAi.Action.SHOOT_FROM_PLACE, "Sanitar counter-fires while hit under heal: " + bDec);

        // Boss death => guard switches to REVENGE
        squad.onBossDeath();
        gDec = guardAi.decide(430, Vec3.ZERO, 0.90, false, true, false, false, false,
                List.of(enemy(e1, 20, 0, true, true, false, false)), null, squad.snapshot(430), 0.5);
        check(gDec.mode() == TerminalBossAi.TacticMode.REVENGE, "Sanitar guard revenges on boss death: " + gDec);
    }

    private static void gluharSquadTactics() {
        var bossId = new UUID(5, 1);
        var e1 = new UUID(6, 1);
        var e2 = new UUID(6, 2);
        var squad = new TerminalBossSquad(TerminalBossSquad.Kind.GLUHAR, bossId, Vec3.ZERO, 6);
        var bossAi = new TerminalBossAi(BotRole.BOSS_GLUHAR);
        var assaultAi = new TerminalBossAi(BotRole.GUARD_GLUHAR_ASSAULT);
        var scoutAi = new TerminalBossAi(BotRole.GUARD_GLUHAR_SCOUT);
        var secAi = new TerminalBossAi(BotRole.GUARD_GLUHAR_SECURITY);

        // Before scout contact, assault holds/protects; boss defends > 25m
        check(!squad.assaultAuthorized(10), "assault not authorized before contact");
        var aDec = assaultAi.decide(10, Vec3.ZERO, 1.0, true, true, false, false, false,
                List.of(enemy(e1, 30, 0, true, true, false, false)), null, squad.snapshot(10), 0.5);
        check(aDec.mode() == TerminalBossAi.TacticMode.PROTECT_BOSS, "assault protects prior to auth: " + aDec);
        var bDec = bossAi.decide(10, Vec3.ZERO, 1.0, true, true, false, false, false,
                List.of(enemy(e1, 32, 0, true, true, false, false)), null, squad.snapshot(10), 0.5);
        check(bDec.mode() == TerminalBossAi.TacticMode.DEFENCE, "Glukhar defends at 32m with full squad: " + bDec);

        // Scout contact authorizes assault within 45m for 200 ticks
        check(squad.onScoutContact(20) && !squad.onScoutContact(25), "scout contact opens window once");
        aDec = assaultAi.decide(30, Vec3.ZERO, 1.0, false, true, false, false, false,
                List.of(enemy(e1, 35, 0, true, true, false, false)), null, squad.snapshot(30), 0.5);
        check(aDec.mode() == TerminalBossAi.TacticMode.ASSAULT, "assault pushes after scout auth: " + aDec);

        // Scout retreats inside 14m
        var scDec = scoutAi.decide(35, Vec3.ZERO, 1.0, false, true, false, false, false,
                List.of(enemy(e1, 10, 0, true, true, false, false)), null, squad.snapshot(35), 0.5);
        check(scDec.mode() == TerminalBossAi.TacticMode.SCOUT_SKIRMISH && scDec.action() == TerminalBossAi.Action.RUN_TO_COVER,
                "scout retreats inside 14m: " + scDec);

        // Security stays inside 15m ring and prioritizes enemy closest to boss
        var secDec = secAi.decide(40, new Vec3(20, 0, 0), 1.0, false, true, false, false, false,
                List.of(enemy(e1, 25, 0, true, true, false, false), enemy(e2, 4, 0, true, true, false, false)),
                null, squad.snapshot(40), 0.5);
        check(secDec.mode() == TerminalBossAi.TacticMode.PROTECT_BOSS && secDec.action() == TerminalBossAi.Action.FLANK_COVER,
                "security returns to 15m ring: " + secDec);

        // Boss switches to ASSAULT when guards <= half OR enemy <= 25m
        squad.setAliveGuards(3);
        check(squad.bossShouldAssault(40.0), "boss assaults at <=50% guards");
        bDec = bossAi.decide(50, Vec3.ZERO, 1.0, true, true, false, false, false,
                List.of(enemy(e1, 32, 0, true, true, false, false)), null, squad.snapshot(50), 0.5);
        check(bDec.mode() == TerminalBossAi.TacticMode.ASSAULT, "Glukhar assaults after losing half guards: " + bDec);

        // Boss death => security enters REVENGE
        squad.onBossDeath();
        secDec = secAi.decide(60, new Vec3(20, 0, 0), 1.0, false, true, false, false, false,
                List.of(enemy(e1, 20, 0, true, true, false, false)), null, squad.snapshot(60), 0.5);
        check(secDec.mode() == TerminalBossAi.TacticMode.REVENGE, "Glukhar security revenges on boss death: " + secDec);

        // Z08 5-boss pool covers all 5 encounters
        var seen = new java.util.HashSet<TerminalBossSquad.Encounter>();
        for (int i = 0; i < 5; i++) {
            int roll = i;
            seen.add(TerminalBossSquad.rollZ08(n -> roll));
        }
        check(seen.equals(Set.of(
                TerminalBossSquad.Encounter.KILLA, TerminalBossSquad.Encounter.TAGILLA,
                TerminalBossSquad.Encounter.RESHALA, TerminalBossSquad.Encounter.SANITAR,
                TerminalBossSquad.Encounter.GLUHAR)), "Z08 pool covers all 5 bosses: " + seen);
    }

    public static void main(String[] args) {
        roleInvariants();
        raidWeapons();
        killaTactics();
        tagillaMeleeAndSupport();
        reshalaSquadTactics();
        sanitarSquadTactics();
        gluharSquadTactics();
        System.out.println("TerminalBossRegression passed (15 roles, weapons, 5 bosses, squads, Z08 pool)");
    }
}
