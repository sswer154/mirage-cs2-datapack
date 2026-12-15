package com.sandrone.cs2ai;

import java.util.Arrays;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** The production cooldowns and spawn budgets do not require a Minecraft bootstrap. */
public final class LootVoiceRegression {
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        check(CorpseLoot.SIZE == 3 * 9, "standard chest size");
        check(BotVoice.RANGE == 24, "3D voice range");
        var expected = Set.of(
                "voice.blackdiv.spot", "voice.blackdiv.flank", "voice.blackdiv.grenade_throw",
                "voice.blackdiv.grenade_evade", "voice.blackdiv.reload", "voice.blackdiv.heal",
                "voice.blackdiv.death", "voice.knight.aggro", "voice.wedge.peek", "voice.wedge.gas",
                "voice.wedge.spot", "voice.wedge.grenade_throw", "voice.wedge.grenade_evade",
                "voice.wedge.reload", "voice.wedge.heal", "voice.wedge.death",
                "voice.knight.grenade_evade", "voice.knight.reload", "voice.knight.heal",
                "voice.knight.death");
        var cues = BotVoice.Cue.values();
        check(cues.length == expected.size()
                && Arrays.stream(cues).map(c -> c.path).collect(Collectors.toSet()).equals(expected), "sound keys");
        check(BotVoice.spotCue(BotRole.BLACK_DIV) == BotVoice.Cue.SPOT
                && BotVoice.spotCue(BotRole.BLACK_DIV_ELITE) == BotVoice.Cue.SPOT
                && BotVoice.spotCue(BotRole.WEDGE) == BotVoice.Cue.WEDGE_SPOT
                && BotVoice.spotCue(BotRole.KNIGHT) == BotVoice.Cue.AGGRO
                && BotVoice.spotCue(BotRole.ROGUE) == null, "spot role routing");
        check(BotVoice.grenadeThrowCue(BotRole.WEDGE, true) == BotVoice.Cue.GAS
                && BotVoice.grenadeThrowCue(BotRole.WEDGE, false) == BotVoice.Cue.WEDGE_GRENADE_THROW
                && BotVoice.grenadeThrowCue(BotRole.BLACK_DIV, false) == BotVoice.Cue.GRENADE_THROW
                && BotVoice.grenadeThrowCue(BotRole.KNIGHT, false) == null, "grenade throw role routing");
        check(BotVoice.grenadeEvadeCue(BotRole.WEDGE) == BotVoice.Cue.WEDGE_GRENADE_EVADE
                && BotVoice.grenadeEvadeCue(BotRole.KNIGHT) == BotVoice.Cue.KNIGHT_GRENADE_EVADE
                && BotVoice.grenadeEvadeCue(BotRole.BLACK_DIV_ELITE) == BotVoice.Cue.GRENADE_EVADE
                && BotVoice.grenadeEvadeCue(BotRole.ROGUE) == null, "grenade evade role routing");
        check(BotVoice.reloadCue(BotRole.WEDGE) == BotVoice.Cue.WEDGE_RELOAD
                && BotVoice.reloadCue(BotRole.KNIGHT) == BotVoice.Cue.KNIGHT_RELOAD
                && BotVoice.reloadCue(BotRole.BLACK_DIV) == BotVoice.Cue.RELOAD
                && BotVoice.reloadCue(BotRole.ROGUE) == null, "reload role routing");
        check(BotVoice.healCue(BotRole.WEDGE) == BotVoice.Cue.WEDGE_HEAL
                && BotVoice.healCue(BotRole.KNIGHT) == BotVoice.Cue.KNIGHT_HEAL
                && BotVoice.healCue(BotRole.BLACK_DIV) == BotVoice.Cue.HEAL
                && BotVoice.healCue(BotRole.ROGUE) == null, "heal role routing");
        check(BotVoice.deathCue(BotRole.WEDGE) == BotVoice.Cue.WEDGE_DEATH
                && BotVoice.deathCue(BotRole.KNIGHT) == BotVoice.Cue.KNIGHT_DEATH
                && BotVoice.deathCue(BotRole.BLACK_DIV_ELITE) == BotVoice.Cue.DEATH
                && BotVoice.deathCue(BotRole.ROGUE) == null, "death role routing");
        var gate = new BotVoice.Cooldowns();
        var first = new UUID(1, 1);
        var second = new UUID(1, 2);
        for (var cue : cues) {
            gate.clear();
            check(!gate.claim("sea", " ", first, cue, 0), "blank zone");
            check(gate.claim("sea", "engine", first, cue, 0), cue + " first trigger");
            check(!gate.claim("sea", "engine", first, cue, 0), cue + " same tick");
            check(gate.claim("sea", "pad", second, cue, 0), cue + " independent zone");
            check(gate.claim("other", "engine", second, cue, 0), cue + " independent dimension");
            check(!gate.claim("sea", "engine", second, cue, 11), cue + " squad cooldown");
            check(gate.claim("sea", "engine", second, cue, 12), cue + " squad boundary");
            check(!gate.claim("sea", "engine", first, cue, 35), cue + " personal cooldown");
            check(gate.claim("sea", "engine", first, cue, 36), cue + " personal boundary");
            gate.clear("sea", "pad");
            check(!gate.claim("sea", "engine", first, cue, 36), "unrelated cleanup");
            gate.clear("sea", "engine");
            check(gate.claim("sea", "engine", first, cue, 36), "zone cleanup");
            check(gate.claim("sea", "engine", first, cue, 200), "expired cooldown");
        }
        gate.clear();
        check(gate.claim("sea", "engine", first, BotVoice.Cue.SPOT, 50), "spot");
        check(!gate.claim("sea", "engine", second, BotVoice.Cue.FLANK, 53), "mixed squad chatter");
        check(gate.claim("sea", "engine", second, BotVoice.Cue.FLANK, 54), "mixed squad boundary");
        check(!gate.claim("sea", "engine", second, BotVoice.Cue.HEAL, 61), "mixed personal chatter");
        check(gate.claim("sea", "engine", second, BotVoice.Cue.GRENADE_EVADE, 61), "urgent interrupt");
        check(!gate.claim("sea", "engine", first, BotVoice.Cue.GRENADE_EVADE, 61), "urgent dedupe");
        check(gate.claim("sea", "engine", second, BotVoice.Cue.DEATH, 61), "death interrupt");
        check(gate.claim("sea", "engine", first, BotVoice.Cue.WEDGE_GRENADE_EVADE, 61), "wedge evade interrupt");
        check(gate.claim("sea", "engine", first, BotVoice.Cue.WEDGE_DEATH, 61), "wedge death interrupt");
        check(gate.claim("sea", "engine", first, BotVoice.Cue.KNIGHT_GRENADE_EVADE, 61), "knight evade interrupt");
        check(gate.claim("sea", "engine", first, BotVoice.Cue.KNIGHT_DEATH, 61), "knight death interrupt");

        for (var role : BotRole.values()) {
            var kit = CorpseLoot.Kit.forRole(role);
            if (!role.blackFox()) {
                check(kit.equals(new CorpseLoot.Kit(0, 0, 0, 0, 0)), role + " no drop");
                continue;
            }
            check(kit.he() == 1 && kit.flash() == 1, role + " utility counts");
            int gas = role == BotRole.WEDGE ? 2 : role == BotRole.BLACK_DIV_ELITE ? 1 : 0;
            check(kit.gas() == gas && kit.charges() == 1 + gas, role + " gas and medicine");
            check(kit.looseAmmo(-1) == 0 && kit.looseAmmo(0) == 0, role + " empty reserve");
            check(kit.looseAmmo(Integer.MAX_VALUE) == 0, role + " no training reserve");
            check(kit.looseAmmo(128) == 8 + gas * 4, role + " ammo cap");
            for (int r = 0; r < 100; r++) {
                check(kit.looseAmmo(r) == Math.min(r, kit.ammoCap()), "ammo exceeds reserve");
            }
        }
        System.out.println("Loot and voice regression passed");
    }
}
