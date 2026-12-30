package com.sandrone.cs2ai;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Voice cooldowns, spawn budgets and the transfer of real, worn raid gear. */
public final class LootVoiceRegression {
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void armorLoot() {
        RaidDoorRegression.bootstrap();
        var registries = VanillaRegistries.createLookup();
        var stock = new ArrayDeque<ItemStack>();
        CorpseLoot.packArmor(ItemStack.EMPTY, stock);
        CorpseLoot.packArmor(new ItemStack(Items.NETHERITE_HELMET), stock);
        check(stock.isEmpty(), "empty slots and unmarked armor");
        var eligible = Set.of(BotRole.BLACK_DIV, BotRole.BLACK_DIV_ELITE, BotRole.WEDGE);
        for (var role : BotRole.values()) {
            check(role.blackFox() == eligible.contains(role), role + " corpse eligibility");
            if (!role.blackFox()) continue;
            for (var slot : RaidArmor.SLOTS) {
                var piece = RaidZones.spawnArmor(role, slot, registries);
                var broken = piece.copy();
                broken.setDamageValue(broken.getMaxDamage());
                CorpseLoot.packArmor(broken, stock);
                check(stock.isEmpty(), role + " broken " + slot);
                piece.setDamageValue(piece.getMaxDamage() - 1);
                var before = piece.copy();
                CorpseLoot.packArmor(piece, stock);
                CorpseLoot.packArmor(piece, stock);
                check(piece.isEmpty() && stock.size() == 1, role + " transfer once " + slot);
                var recovered = stock.removeFirst();
                check(ItemStack.isSameItemSameComponents(before, recovered)
                        && recovered.isEnchanted() == (role == BotRole.WEDGE), role + " preserve gear " + slot);
            }
        }
    }

    public static void main(String[] args) {
        armorLoot();
        check(CorpseLoot.SIZE == 3 * 9, "standard chest size");
        check(BotVoice.RANGE == 24, "3D voice range");
        var expected = Set.of(
                "voice.rogue.spot",
                "voice.rogue.grenade_throw",
                "voice.rogue.grenade_evade",
                "voice.rogue.reload",
                "voice.rogue.heal",
                "voice.rogue.death",
                "voice.blackdiv.spot", "voice.blackdiv.flank", "voice.blackdiv.grenade_throw",
                "voice.blackdiv.grenade_evade", "voice.blackdiv.reload", "voice.blackdiv.heal",
                "voice.blackdiv.death", "voice.knight.aggro", "voice.wedge.peek", "voice.wedge.gas",
                "voice.wedge.spot", "voice.wedge.grenade_throw", "voice.wedge.grenade_evade",
                "voice.wedge.reload", "voice.wedge.heal", "voice.wedge.death",
                "voice.knight.grenade_evade", "voice.knight.reload", "voice.knight.heal",
                "voice.knight.death",
                "voice.killa.spot", "voice.killa.aggro", "voice.killa.grenade_throw",
                "voice.killa.grenade_evade", "voice.killa.reload", "voice.killa.heal",
                "voice.killa.death",
                "voice.tagilla.spot", "voice.tagilla.aggro", "voice.tagilla.melee",
                "voice.tagilla.rally", "voice.tagilla.grenade_throw", "voice.tagilla.grenade_evade",
                "voice.tagilla.reload", "voice.tagilla.heal", "voice.tagilla.death",
                "voice.reshala.spot", "voice.reshala.grenade_throw", "voice.reshala.grenade_evade",
                "voice.reshala.reload", "voice.reshala.heal", "voice.reshala.death",
                "voice.sanitar.spot", "voice.sanitar.stim", "voice.sanitar.grenade_throw",
                "voice.sanitar.grenade_evade", "voice.sanitar.reload", "voice.sanitar.heal",
                "voice.sanitar.death",
                "voice.gluhar.spot", "voice.gluhar.assault", "voice.gluhar.grenade_throw",
                "voice.gluhar.grenade_evade", "voice.gluhar.reload", "voice.gluhar.heal",
                "voice.gluhar.death");
        var cues = BotVoice.Cue.values();
        check(cues.length == expected.size()
                && Arrays.stream(cues).map(c -> c.path).collect(Collectors.toSet()).equals(expected), "sound keys");
        check(BotVoice.spotCue(BotRole.BLACK_DIV) == BotVoice.Cue.SPOT
                && BotVoice.spotCue(BotRole.BLACK_DIV_ELITE) == BotVoice.Cue.SPOT
                && BotVoice.spotCue(BotRole.WEDGE) == BotVoice.Cue.WEDGE_SPOT
                && BotVoice.spotCue(BotRole.KNIGHT) == BotVoice.Cue.AGGRO
                && BotVoice.spotCue(BotRole.ROGUE) == BotVoice.Cue.ROGUE_SPOT
                && BotVoice.spotCue(BotRole.BOSS_KILLA) == BotVoice.Cue.KILLA_SPOT
                && BotVoice.spotCue(BotRole.BOSS_TAGILLA) == BotVoice.Cue.TAGILLA_SPOT
                && BotVoice.spotCue(BotRole.BOSS_RESHALA) == BotVoice.Cue.RESHALA_SPOT
                && BotVoice.spotCue(BotRole.GUARD_RESHALA) == BotVoice.Cue.RESHALA_SPOT
                && BotVoice.spotCue(BotRole.BOSS_SANITAR) == BotVoice.Cue.SANITAR_SPOT
                && BotVoice.spotCue(BotRole.GUARD_SANITAR) == BotVoice.Cue.SANITAR_SPOT
                && BotVoice.spotCue(BotRole.BOSS_GLUHAR) == BotVoice.Cue.GLUHAR_SPOT
                && BotVoice.spotCue(BotRole.GUARD_GLUHAR_ASSAULT) == BotVoice.Cue.GLUHAR_SPOT
                && BotVoice.spotCue(BotRole.GUARD_GLUHAR_SCOUT) == BotVoice.Cue.GLUHAR_SPOT
                && BotVoice.spotCue(BotRole.GUARD_GLUHAR_SECURITY) == BotVoice.Cue.GLUHAR_SPOT, "spot role routing");
        check(BotVoice.grenadeThrowCue(BotRole.WEDGE, true) == BotVoice.Cue.GAS
                && BotVoice.grenadeThrowCue(BotRole.WEDGE, false) == BotVoice.Cue.WEDGE_GRENADE_THROW
                && BotVoice.grenadeThrowCue(BotRole.BLACK_DIV, false) == BotVoice.Cue.GRENADE_THROW
                && BotVoice.grenadeThrowCue(BotRole.BOSS_KILLA, false) == BotVoice.Cue.KILLA_GRENADE_THROW
                && BotVoice.grenadeThrowCue(BotRole.BOSS_TAGILLA, false) == BotVoice.Cue.TAGILLA_GRENADE_THROW
                && BotVoice.grenadeThrowCue(BotRole.BOSS_RESHALA, false) == BotVoice.Cue.RESHALA_GRENADE_THROW
                && BotVoice.grenadeThrowCue(BotRole.GUARD_RESHALA, false) == BotVoice.Cue.RESHALA_GRENADE_THROW
                && BotVoice.grenadeThrowCue(BotRole.BOSS_SANITAR, false) == BotVoice.Cue.SANITAR_GRENADE_THROW
                && BotVoice.grenadeThrowCue(BotRole.GUARD_SANITAR, false) == BotVoice.Cue.SANITAR_GRENADE_THROW
                && BotVoice.grenadeThrowCue(BotRole.BOSS_GLUHAR, false) == BotVoice.Cue.GLUHAR_GRENADE_THROW
                && BotVoice.grenadeThrowCue(BotRole.GUARD_GLUHAR_ASSAULT, false) == BotVoice.Cue.GLUHAR_GRENADE_THROW
                && BotVoice.grenadeThrowCue(BotRole.GUARD_GLUHAR_SCOUT, false) == BotVoice.Cue.GLUHAR_GRENADE_THROW
                && BotVoice.grenadeThrowCue(BotRole.GUARD_GLUHAR_SECURITY, false) == BotVoice.Cue.GLUHAR_GRENADE_THROW
                && BotVoice.grenadeThrowCue(BotRole.KNIGHT, false) == null, "grenade throw role routing");
        check(BotVoice.grenadeEvadeCue(BotRole.WEDGE) == BotVoice.Cue.WEDGE_GRENADE_EVADE
                && BotVoice.grenadeEvadeCue(BotRole.KNIGHT) == BotVoice.Cue.KNIGHT_GRENADE_EVADE
                && BotVoice.grenadeEvadeCue(BotRole.BLACK_DIV_ELITE) == BotVoice.Cue.GRENADE_EVADE
                && BotVoice.grenadeEvadeCue(BotRole.BOSS_KILLA) == BotVoice.Cue.KILLA_GRENADE_EVADE
                && BotVoice.grenadeEvadeCue(BotRole.BOSS_TAGILLA) == BotVoice.Cue.TAGILLA_GRENADE_EVADE
                && BotVoice.grenadeEvadeCue(BotRole.BOSS_RESHALA) == BotVoice.Cue.RESHALA_GRENADE_EVADE
                && BotVoice.grenadeEvadeCue(BotRole.GUARD_RESHALA) == BotVoice.Cue.RESHALA_GRENADE_EVADE
                && BotVoice.grenadeEvadeCue(BotRole.BOSS_SANITAR) == BotVoice.Cue.SANITAR_GRENADE_EVADE
                && BotVoice.grenadeEvadeCue(BotRole.GUARD_SANITAR) == BotVoice.Cue.SANITAR_GRENADE_EVADE
                && BotVoice.grenadeEvadeCue(BotRole.BOSS_GLUHAR) == BotVoice.Cue.GLUHAR_GRENADE_EVADE
                && BotVoice.grenadeEvadeCue(BotRole.GUARD_GLUHAR_ASSAULT) == BotVoice.Cue.GLUHAR_GRENADE_EVADE
                && BotVoice.grenadeEvadeCue(BotRole.GUARD_GLUHAR_SCOUT) == BotVoice.Cue.GLUHAR_GRENADE_EVADE
                && BotVoice.grenadeEvadeCue(BotRole.GUARD_GLUHAR_SECURITY) == BotVoice.Cue.GLUHAR_GRENADE_EVADE
                && BotVoice.grenadeEvadeCue(BotRole.ROGUE) == BotVoice.Cue.ROGUE_GRENADE_EVADE, "grenade evade role routing");
        check(BotVoice.reloadCue(BotRole.WEDGE) == BotVoice.Cue.WEDGE_RELOAD
                && BotVoice.reloadCue(BotRole.KNIGHT) == BotVoice.Cue.KNIGHT_RELOAD
                && BotVoice.reloadCue(BotRole.BLACK_DIV) == BotVoice.Cue.RELOAD
                && BotVoice.reloadCue(BotRole.BOSS_KILLA) == BotVoice.Cue.KILLA_RELOAD
                && BotVoice.reloadCue(BotRole.BOSS_TAGILLA) == BotVoice.Cue.TAGILLA_RELOAD
                && BotVoice.reloadCue(BotRole.BOSS_RESHALA) == BotVoice.Cue.RESHALA_RELOAD
                && BotVoice.reloadCue(BotRole.GUARD_RESHALA) == BotVoice.Cue.RESHALA_RELOAD
                && BotVoice.reloadCue(BotRole.BOSS_SANITAR) == BotVoice.Cue.SANITAR_RELOAD
                && BotVoice.reloadCue(BotRole.GUARD_SANITAR) == BotVoice.Cue.SANITAR_RELOAD
                && BotVoice.reloadCue(BotRole.BOSS_GLUHAR) == BotVoice.Cue.GLUHAR_RELOAD
                && BotVoice.reloadCue(BotRole.GUARD_GLUHAR_ASSAULT) == BotVoice.Cue.GLUHAR_RELOAD
                && BotVoice.reloadCue(BotRole.GUARD_GLUHAR_SCOUT) == BotVoice.Cue.GLUHAR_RELOAD
                && BotVoice.reloadCue(BotRole.GUARD_GLUHAR_SECURITY) == BotVoice.Cue.GLUHAR_RELOAD
                && BotVoice.reloadCue(BotRole.ROGUE) == BotVoice.Cue.ROGUE_RELOAD, "reload role routing");
        check(BotVoice.healCue(BotRole.WEDGE) == BotVoice.Cue.WEDGE_HEAL
                && BotVoice.healCue(BotRole.KNIGHT) == BotVoice.Cue.KNIGHT_HEAL
                && BotVoice.healCue(BotRole.BLACK_DIV) == BotVoice.Cue.HEAL
                && BotVoice.healCue(BotRole.BOSS_KILLA) == BotVoice.Cue.KILLA_HEAL
                && BotVoice.healCue(BotRole.BOSS_TAGILLA) == BotVoice.Cue.TAGILLA_HEAL
                && BotVoice.healCue(BotRole.BOSS_RESHALA) == BotVoice.Cue.RESHALA_HEAL
                && BotVoice.healCue(BotRole.GUARD_RESHALA) == BotVoice.Cue.RESHALA_HEAL
                && BotVoice.healCue(BotRole.BOSS_SANITAR) == BotVoice.Cue.SANITAR_HEAL
                && BotVoice.healCue(BotRole.GUARD_SANITAR) == BotVoice.Cue.SANITAR_HEAL
                && BotVoice.healCue(BotRole.BOSS_GLUHAR) == BotVoice.Cue.GLUHAR_HEAL
                && BotVoice.healCue(BotRole.GUARD_GLUHAR_ASSAULT) == BotVoice.Cue.GLUHAR_HEAL
                && BotVoice.healCue(BotRole.GUARD_GLUHAR_SCOUT) == BotVoice.Cue.GLUHAR_HEAL
                && BotVoice.healCue(BotRole.GUARD_GLUHAR_SECURITY) == BotVoice.Cue.GLUHAR_HEAL
                && BotVoice.healCue(BotRole.ROGUE) == BotVoice.Cue.ROGUE_HEAL, "heal role routing");
        check(BotVoice.deathCue(BotRole.WEDGE) == BotVoice.Cue.WEDGE_DEATH
                && BotVoice.deathCue(BotRole.KNIGHT) == BotVoice.Cue.KNIGHT_DEATH
                && BotVoice.deathCue(BotRole.BLACK_DIV_ELITE) == BotVoice.Cue.DEATH
                && BotVoice.deathCue(BotRole.BOSS_KILLA) == BotVoice.Cue.KILLA_DEATH
                && BotVoice.deathCue(BotRole.BOSS_TAGILLA) == BotVoice.Cue.TAGILLA_DEATH
                && BotVoice.deathCue(BotRole.BOSS_RESHALA) == BotVoice.Cue.RESHALA_DEATH
                && BotVoice.deathCue(BotRole.GUARD_RESHALA) == BotVoice.Cue.RESHALA_DEATH
                && BotVoice.deathCue(BotRole.BOSS_SANITAR) == BotVoice.Cue.SANITAR_DEATH
                && BotVoice.deathCue(BotRole.GUARD_SANITAR) == BotVoice.Cue.SANITAR_DEATH
                && BotVoice.deathCue(BotRole.BOSS_GLUHAR) == BotVoice.Cue.GLUHAR_DEATH
                && BotVoice.deathCue(BotRole.GUARD_GLUHAR_ASSAULT) == BotVoice.Cue.GLUHAR_DEATH
                && BotVoice.deathCue(BotRole.GUARD_GLUHAR_SCOUT) == BotVoice.Cue.GLUHAR_DEATH
                && BotVoice.deathCue(BotRole.GUARD_GLUHAR_SECURITY) == BotVoice.Cue.GLUHAR_DEATH
                && BotVoice.deathCue(BotRole.ROGUE) == BotVoice.Cue.ROGUE_DEATH, "death role routing");
        check(BotVoice.grenadeThrowCue(BotRole.ROGUE, false) == BotVoice.Cue.ROGUE_GRENADE_THROW,
                "rogue grenade is not a black fox cue");
        for (var role : BotRole.values()) {
            for (var cue : cues) {
                String family = switch (role) {
                    case BLACK_DIV, BLACK_DIV_ELITE -> "blackdiv";
                    case KNIGHT -> "knight";
                    case WEDGE -> "wedge";
                    case ROGUE -> "rogue";
                    case BOSS_KILLA -> "killa";
                    case BOSS_TAGILLA -> "tagilla";
                    case BOSS_RESHALA, GUARD_RESHALA -> "reshala";
                    case BOSS_SANITAR, GUARD_SANITAR -> "sanitar";
                    case BOSS_GLUHAR, GUARD_GLUHAR_ASSAULT, GUARD_GLUHAR_SCOUT, GUARD_GLUHAR_SECURITY -> "gluhar";
                };
                check(BotVoice.accepts(role, cue) == cue.path.startsWith("voice." + family + "."),
                        role + " must never play a foreign cue " + cue);
            }
        }
        check(BotVoice.matchesFile(BotVoice.Cue.SPOT, "voice/blackdiv/spot_1")
                && !BotVoice.matchesFile(BotVoice.Cue.SPOT, "voice/rogue/spot")
                && !BotVoice.matchesFile(BotVoice.Cue.ROGUE_DEATH, "voice/blackdiv/death")
                && !BotVoice.matchesFile(BotVoice.Cue.KILLA_DEATH, "voice/tagilla/death")
                && !BotVoice.matchesFile(BotVoice.Cue.RESHALA_SPOT, "voice/sanitar/spot")
                && !BotVoice.matchesFile(BotVoice.Cue.SANITAR_STIM, "voice/gluhar/stim")
                && BotVoice.matchesFile(BotVoice.Cue.GLUHAR_ASSAULT, "voice/gluhar/assault_1")
                && BotVoice.matchesFile(BotVoice.Cue.TAGILLA_MELEE, "voice/tagilla/melee_1")
                && BotVoice.matchesFile(BotVoice.Cue.ROGUE_DEATH, "custom/voices/line_18"),
                "reject cross-role sound files without breaking custom pack layouts");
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
            if (cue.death()) {
                check(gate.claim("sea", "engine", second, cue, 11), cue + " separate deaths in one squad");
                check(!gate.claim("sea", "engine", second, cue, 12), cue + " repeated personal death");
            } else {
                check(!gate.claim("sea", "engine", second, cue, 11), cue + " squad cooldown");
                check(gate.claim("sea", "engine", second, cue, 12), cue + " squad boundary");
            }
            int cd = BotVoice.Cooldowns.personalCooldown(cue);
            check(!gate.claim("sea", "engine", first, cue, cd - 1), cue + " personal cooldown");
            check(gate.claim("sea", "engine", first, cue, cd), cue + " personal boundary");
            gate.clear("sea", "pad");
            check(!gate.claim("sea", "engine", first, cue, cd), "unrelated cleanup");
            gate.clear("sea", "engine");
            check(gate.claim("sea", "engine", first, cue, cd), "zone cleanup");
            check(gate.claim("sea", "engine", first, cue, cd + 500), "expired cooldown");
        }
        gate.clear();
        check(!BotConfig.vanillaVoices(), "default mute without loaded config");
        for (var role : BotRole.values()) {
            var death = BotVoice.deathCue(role);
            if (death == null) continue;
            for (var cue : cues) {
                check(BotVoice.supersedes(cue, death) == !cue.death(), "terminal priority over " + cue);
                check(!BotVoice.supersedes(death, cue), "death cannot be displaced by " + cue);
            }
            check(BotVoice.supersedes(BotVoice.reloadCue(role), death)
                    && !BotVoice.supersedes(death, BotVoice.reloadCue(role)), role + " death during reload");
        }
        check(BotVoice.supersedes(BotVoice.Cue.RELOAD, BotVoice.Cue.SPOT)
                && !BotVoice.supersedes(BotVoice.Cue.GRENADE_EVADE, BotVoice.Cue.HEAL), "ordinary priorities");
        var message = new BotVoiceWire(first, BotVoice.Cue.DEATH.path, 1.25, 2.5, -3.5);
        var buffer = io.netty.buffer.Unpooled.buffer();
        try {
            BotVoiceWire.CODEC.encode(buffer, message);
            check(message.equals(BotVoiceWire.CODEC.decode(buffer)), "per-speaker channel and position");
        } finally { buffer.release(); }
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

        // Wedge voice throttling invariants
        check(BotVoice.Cooldowns.personalCooldown(BotVoice.Cue.PEEK) == 400
                && BotVoice.Cooldowns.personalCooldown(BotVoice.Cue.WEDGE_SPOT) == 300
                && BotVoice.Cooldowns.personalCooldown(BotVoice.Cue.GAS) == 300
                && BotVoice.Cooldowns.personalCooldown(BotVoice.Cue.WEDGE_GRENADE_THROW) == 300
                && BotVoice.Cooldowns.personalCooldown(BotVoice.Cue.WEDGE_RELOAD) == 300
                && BotVoice.Cooldowns.personalCooldown(BotVoice.Cue.WEDGE_HEAL) == 300
                && BotVoice.Cooldowns.personalCooldown(BotVoice.Cue.WEDGE_GRENADE_EVADE) == 160
                && BotVoice.Cooldowns.personalCooldown(BotVoice.Cue.WEDGE_DEATH) == 36
                && BotVoice.Cooldowns.anyPersonalCooldown(BotVoice.Cue.WEDGE_SPOT) == 240
                && BotVoice.Cooldowns.anyPersonalCooldown(BotVoice.Cue.PEEK) == 240
                && BotVoice.Cooldowns.personalCooldown(BotVoice.Cue.SPOT) == 36
                && BotVoice.Cooldowns.anyPersonalCooldown(BotVoice.Cue.SPOT) == 8
                && RaidTactics.WEDGE_PEEK_VOICE_CHANCE == 0.25f, "wedge cooldown constants");
        gate.clear();
        check(gate.claim("sea", "wedge", first, BotVoice.Cue.WEDGE_SPOT, 100), "wedge spot");
        check(!gate.claim("sea", "wedge", first, BotVoice.Cue.WEDGE_RELOAD, 339), "wedge quiet window blocks ordinary");
        check(gate.claim("sea", "wedge", first, BotVoice.Cue.WEDGE_RELOAD, 340), "wedge quiet window boundary");
        gate.clear();
        check(gate.claim("sea", "wedge", first, BotVoice.Cue.WEDGE_SPOT, 100), "wedge spot before evade");
        check(gate.claim("sea", "wedge", first, BotVoice.Cue.WEDGE_GRENADE_EVADE, 150), "wedge evade interrupts quiet window");
        check(!gate.claim("sea", "wedge", first, BotVoice.Cue.WEDGE_GRENADE_EVADE, 309), "wedge evade 8s cooldown");
        check(gate.claim("sea", "wedge", first, BotVoice.Cue.WEDGE_GRENADE_EVADE, 310), "wedge evade 8s boundary");
        check(!gate.claim("sea", "wedge", first, BotVoice.Cue.WEDGE_RELOAD, 339), "wedge quiet window stays active after evade");
        check(gate.claim("sea", "wedge", first, BotVoice.Cue.WEDGE_DEATH, 339), "wedge death interrupts");

        for (var role : BotRole.values()) {
            var kit = CorpseLoot.Kit.forRole(role);
            if (role == BotRole.BOSS_KILLA) {
                check(kit.equals(new CorpseLoot.Kit(2, 1, 0, 2, 24)), "killa kit");
                continue;
            }
            if (role == BotRole.BOSS_TAGILLA) {
                check(kit.equals(new CorpseLoot.Kit(2, 1, 0, 3, 20)), "tagilla kit");
                continue;
            }
            if (role == BotRole.BOSS_RESHALA) {
                check(kit.equals(new CorpseLoot.Kit(1, 1, 0, 2, 16)), "reshala kit");
                continue;
            }
            if (role == BotRole.GUARD_RESHALA) {
                check(kit.equals(new CorpseLoot.Kit(3, 1, 0, 1, 16)), "guard reshala kit");
                continue;
            }
            if (role == BotRole.BOSS_SANITAR) {
                check(kit.equals(new CorpseLoot.Kit(1, 1, 0, 5, 16)), "sanitar kit");
                continue;
            }
            if (role == BotRole.GUARD_SANITAR) {
                check(kit.equals(new CorpseLoot.Kit(1, 1, 0, 4, 16)), "guard sanitar kit");
                continue;
            }
            if (role == BotRole.BOSS_GLUHAR) {
                check(kit.equals(new CorpseLoot.Kit(2, 1, 0, 2, 24)), "gluhar kit");
                continue;
            }
            if (role == BotRole.GUARD_GLUHAR_ASSAULT || role == BotRole.GUARD_GLUHAR_SECURITY) {
                check(kit.equals(new CorpseLoot.Kit(2, 1, 0, 2, 20)), role + " kit");
                continue;
            }
            if (role == BotRole.GUARD_GLUHAR_SCOUT) {
                check(kit.equals(new CorpseLoot.Kit(1, 1, 0, 1, 16)), "guard gluhar scout kit");
                continue;
            }
            if (!role.blackFox()) {
                check(kit.equals(new CorpseLoot.Kit(0, 0, 0, 0, 0)), role + " no drop");
                continue;
            }
            check(kit.he() == 1 && kit.flash() == 1, role + " utility counts");
            int gas = role == BotRole.WEDGE ? 3 : role == BotRole.BLACK_DIV_ELITE ? 2 : 1;
            check(kit.gas() == gas && kit.charges() == gas, role + " gas and medicine");
            check(kit.looseAmmo(-1) == 0 && kit.looseAmmo(0) == 0, role + " empty reserve");
            check(kit.looseAmmo(Integer.MAX_VALUE) == 0, role + " no training reserve");
            check(kit.looseAmmo(128) == 8 + (gas - 1) * 4, role + " ammo cap");
            for (int r = 0; r < 100; r++) {
                check(kit.looseAmmo(r) == Math.min(r, kit.ammoCap()), "ammo exceeds reserve");
            }
        }
        System.out.println("Loot and voice regression passed");
    }
}
