package com.sandrone.cs2ai;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ClientboundSetTimePacket;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.payload.ClientboundCustomSetTimePayload;

/** Exercise the shipped files and their production validation without bootstrapping a game server. */
public final class RaidWorldRegression {
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static JsonObject read(String name) throws Exception {
        var path = Path.of("../../数据包/cs2_bomb_datapack/data/cs2/icebreaker", name);
        return JsonParser.parseString(Files.readString(path)).getAsJsonObject();
    }

    private static void reject(JsonObject map, JsonObject loot, String message) {
        try {
            RaidWorldPlan.parse(map, loot);
            throw new AssertionError(message);
        } catch (IllegalArgumentException expected) {
            // Rejection happens before the first player or world write.
        }
    }

    static JsonObject gate(JsonObject map, String id) {
        for (var raw : map.getAsJsonArray("gates")) {
            var g = raw.getAsJsonObject();
            if (id.equals(g.get("id").getAsString())) return g;
        }
        throw new AssertionError("Missing test gate " + id);
    }

    // Keep the shipped route but replace the geometry in memory while awaiting the actual V3 world.
    static JsonObject v3(JsonObject base) {
        var map = base.deepCopy();
        map.addProperty("mapId", "Icebreaker-Raid-V3-Doors");
        map.addProperty("mapVersion", "3.1-doors");
        map.add("chunkTickets", JsonParser.parseString("""
                {"minChunkX":-3,"maxChunkX":2,"minChunkZ":-10,"maxChunkZ":9}
                """));
        var loot = new JsonArray();
        loot.add(map.getAsJsonArray("loot").get(0));
        map.add("loot", loot);
        for (var raw : map.getAsJsonArray("gates")) {
            var g = raw.getAsJsonObject();
            var single = new JsonArray();
            single.add(g.getAsJsonArray("blocks").get(0));
            g.add("blocks", single);
        }
        var engine = gate(map, "engine");
        engine.remove("face");
        engine.remove("interactBlock");
        engine.add("interactBlocks", JsonParser.parseString("[[-9,69,24],[9,69,24]]"));
        engine.add("faces", JsonParser.parseString("""
                [{"min":[-8,68,24],"max":[-8,69,24]}, {"min":[8,68,24],"max":[8,69,24]}]
                """));
        engine.add("blocks", JsonParser.parseString("""
                [{"block":[-8,68,24],"state":"minecraft:iron_door"}, {"block":[-8,69,24],"state":"minecraft:iron_door"},
                 {"block":[8,68,24],"state":"minecraft:iron_door"}, {"block":[8,69,24],"state":"minecraft:iron_door"}]
                """));
        return map;
    }

    private static void flexiblePlan(JsonObject base, JsonObject loot) {
        var map = v3(base);
        var plan = RaidWorldPlan.parse(map, loot);
        check(plan.chunkTickets().equals(new RaidWorldPlan.ChunkTickets(-3, 2, -10, 9)), "custom ticket range");
        check(plan.faces().size() == 11 && plan.caches().size() == 1, "variable gate and cache counts");
        check(plan.faces().stream().filter(f -> f.gate().equals("engine")).count() == 4, "linked gate cells");
        check(plan.faces().stream().anyMatch(f -> f.pos().equals(new BlockPos(8, 69, 24))), "second face");

        var bad = map.deepCopy();
        bad.addProperty("mapVersion", "4.1");
        reject(bad, loot, "cross-version map");
        bad = map.deepCopy();
        bad.getAsJsonObject("chunkTickets").addProperty("minChunkX", 3);
        reject(bad, loot, "inverted ticket range");
        bad = map.deepCopy();
        bad.getAsJsonObject("chunkTickets").remove("maxChunkZ");
        reject(bad, loot, "partial ticket range");
        bad = map.deepCopy();
        bad.getAsJsonArray("gates").remove(1);
        reject(bad, loot, "missing gate");
        bad = map.deepCopy();
        gate(bad, "chain").addProperty("id", "engine");
        reject(bad, loot, "duplicate gate");
        bad = map.deepCopy();
        gate(bad, "captain").addProperty("id", "unknown");
        reject(bad, loot, "unknown gate");
        bad = map.deepCopy();
        gate(bad, "frozen").add("blocks", new JsonArray());
        reject(bad, loot, "empty gate");
        bad = map.deepCopy();
        var cells = gate(bad, "engine").getAsJsonArray("blocks");
        cells.add(cells.get(0));
        reject(bad, loot, "duplicate gate cell");
        bad = map.deepCopy();
        gate(bad, "engine").getAsJsonArray("blocks").get(0).getAsJsonObject()
                .add("block", JsonParser.parseString("[0,68,24]"));
        reject(bad, loot, "gap between faces");
        bad = map.deepCopy();
        gate(bad, "engine").getAsJsonArray("blocks").get(0).getAsJsonObject()
                .add("block", JsonParser.parseString("[-9,69,24]"));
        reject(bad, loot, "button outside gate face");
        bad = map.deepCopy();
        bad.getAsJsonArray("loot").get(0).getAsJsonObject().add("block", JsonParser.parseString("[8,68,24]"));
        reject(bad, loot, "cache overlaps gate");
        bad = map.deepCopy();
        bad.add("loot", new JsonArray());
        reject(bad, loot, "no caches");
        for (var pool : Set.of("", "  ", "missing")) {
            bad = map.deepCopy();
            bad.getAsJsonArray("loot").get(0).getAsJsonObject().addProperty("pool", pool);
            reject(bad, loot, "invalid pool name " + pool);
        }
        var empty = loot.deepCopy();
        var usedPool = map.getAsJsonArray("loot").get(0).getAsJsonObject().get("pool").getAsString();
        empty.getAsJsonObject("pools").add(usedPool, new JsonArray());
        reject(map, empty, "empty pool");
    }

    private static void repairBench(JsonObject map) {
        var rules = new RaidRules(map, 0);
        var lower = new BlockPos(-5, 76, -56);
        var upper = lower.above();
        var station = rules.stations.get(lower);
        check(station != null && station == rules.stations.get(upper) && station.id().equals("repair_bench")
                && station.stage() == 2 && RaidRules.REPAIR_TICKS == 200, "one shared stage-2 repair bench");
        check(rules.nearRepairBench(Vec3.atCenterOf(lower).add(5, 0, 0))
                && rules.nearRepairBench(Vec3.atCenterOf(upper).add(5, 0, 0))
                && !rules.nearRepairBench(Vec3.atCenterOf(upper).add(5.01, 0, 0)), "five-block bench reach");
        for (String key : Set.of("stage", "usesPerPlayerPerRaid", "cost", "repairTicks")) {
            var invalid = map.deepCopy();
            invalid.getAsJsonObject("interactions").getAsJsonObject("repair_bench").addProperty(key, 3);
            try {
                new RaidRules(invalid, 0);
                throw new AssertionError("accepted invalid repair bench " + key);
            } catch (IllegalArgumentException expected) {
                // The free, once-per-raid action and the data pack must agree.
            }
        }
    }

    private static void timeRecovery(boolean restart, boolean daylight) throws Exception {
        var file = Files.createTempFile("icebreaker-time", ".dat");
        var level = Files.createTempFile("icebreaker-level", ".dat");
        try {
            var raid = new RaidWorld(new CompoundTag());
            var original = new RaidWorld.Time(6_000_000_123L, daylight);
            var now = new AtomicLong(original.dayTime());
            var rules = new GameRules();
            var cycle = rules.getRule(GameRules.RULE_DAYLIGHT);
            cycle.set(daylight, null);
            Runnable fail = () -> { throw new IllegalStateException("simulated failure"); };
            try {
                raid.recordTime(original, fail);
                throw new AssertionError("failed checkpoint accepted");
            } catch (IllegalStateException expected) {
                check(!raid.active(), "no time mutation before durable snapshot");
            }
            raid.recordTime(original, () -> {
                check(raid.active() && now.get() == original.dayTime(), "journal first");
                raid.setDirty();
                raid.save(file.toFile(), null);
            });
            RaidWorld.Time.MIDNIGHT.apply(now.get(), rules, null, now::set);
            var recovered = restart
                    ? new RaidWorld(NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap()).getCompound("data"))
                    : raid;
            check(recovered.active(), "time-only recovery");
            try {
                recovered.recordTime(RaidWorld.Time.MIDNIGHT, () -> {});
                throw new AssertionError("overwrote pending time");
            } catch (IllegalStateException expected) {
                check(recovered.active(), "keep original snapshot");
            }
            var root = new CompoundTag();
            var data = new CompoundTag();
            root.put("Data", data);
            data.putLong("DayTime", now.get());
            data.put("GameRules", rules.createTag());
            NbtIo.writeCompressed(root, level);
            recovered.restoreTime(time -> time.apply(now.get(), rules, null, now::set));
            check(now.get() == original.dayTime() && cycle.get() == daylight, "full time and rule restored");
            try {
                recovered.finishReset(() -> original.verify(level), () -> {});
                throw new AssertionError("discarded journal with stale level.dat");
            } catch (IllegalStateException expected) {
                check(recovered.active(), "keep journal on failed world save");
            }
            data.putLong("DayTime", now.get());
            data.put("GameRules", rules.createTag());
            NbtIo.writeCompressed(root, level);
            try {
                recovered.finishReset(() -> original.verify(level), fail);
                throw new AssertionError("missing final checkpoint failure");
            } catch (IllegalStateException expected) {
                check(recovered.active(), "keep journal on failed final checkpoint");
            }
            recovered.finishReset(() -> original.verify(level), () -> {
                recovered.setDirty();
                recovered.save(file.toFile(), null);
            });
            var clean = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap()).getCompound("data");
            check(!clean.contains("dayTime") && !clean.contains("daylight") && !new RaidWorld(clean).active(),
                    "do not roll back a future session");
        } finally {
            Files.deleteIfExists(file);
            Files.deleteIfExists(level);
        }
    }

    private static void missingFurniture() {
        var state = Blocks.BARREL.defaultBlockState().setValue(net.minecraft.world.level.block.BarrelBlock.FACING,
                net.minecraft.core.Direction.NORTH);
        var air = Blocks.AIR.defaultBlockState();
        var saved = new CompoundTag();
        saved.putLong("pos", new BlockPos(12, 69, 99).asLong());
        saved.put("state", NbtUtils.writeBlockState(state));
        var contents = new CompoundTag();
        contents.putString("CustomName", "\"Supplies\"");
        saved.put("barrel", contents);
        RaidCache.journal(saved, state, java.util.UUID.randomUUID());
        var ordinary = new ListTag();
        ordinary.add(saved);
        RaidCache.markMissingCrates(ordinary, () -> { throw new AssertionError("unexpected vanilla checkpoint"); });
        check(!RaidCache.missingCrate(saved), "vanilla fallback keeps normal ownership checks");
        saved.putString(RaidStageLayout.TARGET, RaidCache.CRATE.toString());
        check(RaidCache.validOriginal(saved, state), "recover old crate snapshots");
        check(!RaidCache.validOriginal(saved, air)
                && !RaidCache.validOriginal(saved, state.cycle(net.minecraft.world.level.block.BarrelBlock.FACING)),
                "verify original facing");
        var corrupt = saved.copy();
        corrupt.remove(RaidStageLayout.OWNER);
        check(!RaidCache.validOriginal(corrupt, state), "missing owner");
        corrupt = saved.copy();
        corrupt.remove("barrel");
        check(!RaidCache.validOriginal(corrupt, state), "missing barrel data");
        var temporary = corrupt.copy();
        temporary.putLong("pos", new BlockPos(-18, 104, 69).asLong());
        temporary.put("state", NbtUtils.writeBlockState(air));
        check(RaidCache.validOriginal(temporary, air), "relocated cache leaves original air");

        var cells = new ListTag();
        cells.add(saved);
        cells.add(temporary);
        var root = new CompoundTag();
        root.put("blocks", cells);
        var world = new RaidWorld(root);
        var original = cells.copy();
        try {
            RaidCache.markMissingCrates(cells, () -> { throw new IllegalStateException("write failed"); });
            throw new AssertionError("must not mutate the world before saving the missing registry marker");
        } catch (IllegalStateException expected) {
            check(cells.equals(original), "roll back markers so checkpoint can retry");
        }
        var snapshot = new CompoundTag();
        RaidCache.markMissingCrates(cells, () -> world.save(snapshot, null));
        var during = RaidWorld.loadJournal(snapshot);
        var replay = during.save(new CompoundTag(), null).getList("blocks", net.minecraft.nbt.Tag.TAG_COMPOUND);
        check(replay.size() == 2 && RaidCache.missingCrate(replay.getCompound(0))
                && RaidCache.missingCrate(replay.getCompound(1)), "mark both before the first chunk save");
        RaidCache.markMissingCrates(replay, () -> { throw new AssertionError("must not rewrite markers"); });
        var pending = new ListTag();
        pending.add(replay.getCompound(0));
        try {
            world.finishReset(pending, () -> {}, () -> { throw new IllegalStateException("checkpoint"); });
            throw new AssertionError("partial reset accepted a failed checkpoint");
        } catch (IllegalStateException expected) {
            check(world.save(new CompoundTag(), null).get("blocks").equals(cells), "preserve original journal");
        }
        world.finishReset(pending, () -> {}, () -> {});
        var retry = RaidWorld.loadJournal(world.save(new CompoundTag(), null));
        check(retry.active() && pending.equals(retry.save(new CompoundTag(), null).get("blocks")),
                "only the occupied site and original data survive for retry");
        retry.finishReset(() -> {}, () -> {});
        check(!retry.active(), "verified repair can release the next game");
    }

    private static void atmosphereClocks() {
        var vanilla = new ClientboundSetTimePacket(1240L, 3500L, true);
        check(RaidLoop.midnightPacket(vanilla) instanceof ClientboundSetTimePacket locked
                && locked.getGameTime() == 1240L && locked.getDayTime() == -18000L
                && vanilla.getDayTime() == 3500L, "vanilla daytime broadcast is not mutated");
        for (boolean running : new boolean[]{true, false}) {
            var original = new ClientboundCustomSetTimePayload(1260L, 3500L, running, .75f, .5f);
            var packet = new ClientboundCustomPayloadPacket(original);
            check(RaidLoop.isAtmospherePacket(packet), "negotiated clock must not bypass midnight");
            check(RaidLoop.midnightPacket(packet) instanceof ClientboundCustomPayloadPacket replacement
                    && replacement.payload() instanceof ClientboundCustomSetTimePayload clock
                    && clock.gameTime() == 1260L && clock.dayTime() == 18000L && !clock.gameRule()
                    && clock.dayTimeFraction() == 0f && clock.dayTimePerTick() == .5f,
                    "NeoForge keeps game time and clock speed, freezes only local daylight");
            check(packet.payload() == original && original.dayTime() == 3500L && original.gameRule() == running
                    && original.dayTimeFraction() == .75f, "same broadcast for other viewers is intact");
        }
        var snow = new ClientboundCustomPayloadPacket(new RaidAtmosphereWire(true));
        check(!RaidLoop.isAtmospherePacket(snow) && RaidLoop.midnightPacket(snow) == snow,
                "unrelated custom payload is untouched");
    }

    public static void main(String[] args) throws Exception {
        var map = read("raid_v3.json");
        repairBench(map);
        var loot = read("loot.json");
        RaidStageRegression.verify(map, loot, read("stage_layout.json"), read("encounters.json"));
        var plan = RaidWorldPlan.parse(map, loot);
        check(plan.faces().size() == 108 && plan.caches().size() == 33, "V3-Doors coverage including locker without B1 engine doors");
        check(plan.chunkTickets().equals(new RaidWorldPlan.ChunkTickets(-2, 1, -9, 8)), "default ticket range");
        check(plan.faces().stream().filter(f -> f.gate().equals("frozen")
                && (f.state().equals("minecraft:blue_ice") || f.state().equals("minecraft:packed_ice"))).count() == 12,
                "horizontal ice");
        check(plan.faces().stream().filter(f -> f.gate().equals("return")).count() == 40,
                "bridge shortcut");
        var random = new Random(411);
        var seen = new HashSet<String>();
        for (var cache : plan.caches()) {
            for (int i = 0; i < 64; i++) {
                var items = plan.roll(cache, random);
                check(!items.isEmpty() && items.size() <= 2 && items.stream().allMatch(
                        id -> cache.pool().contains(id) || RaidCollectibles.tier(id) != null), "invalid cache");
                seen.addAll(items);
            }
        }
        check(seen.containsAll(Set.of("speed", "regeneration", "ammo", "medkit", "bandage", "impact", "repair_kit")),
                "missing supplies");
        var supply = loot.getAsJsonObject("pools").getAsJsonArray("supply");
        check(supply.contains(new com.google.gson.JsonPrimitive("repair_kit")), "kit in supply barrels");
        var duplicate = map.deepCopy();
        var caches = duplicate.getAsJsonArray("loot");
        caches.set(1, caches.get(0));
        reject(duplicate, loot, "duplicate barrel");
        flexiblePlan(map, loot);
        var invalid = loot.deepCopy();
        invalid.addProperty("minRolls", 0);
        reject(map, invalid, "empty caches");
        invalid = loot.deepCopy();
        invalid.getAsJsonObject("pools").getAsJsonArray("medical").add("blowtorch");
        reject(map, invalid, "quest item in loot");
        invalid = loot.deepCopy();
        invalid.getAsJsonObject("collectibles").getAsJsonObject("ordinary").addProperty("low", -1);
        reject(map, invalid, "negative rate");
        invalid = loot.deepCopy();
        invalid.getAsJsonObject("collectibles").getAsJsonObject("captain").addProperty("high", 90);
        reject(map, invalid, "collectible rates exceed 100 percent");
        RaidDoorRegression.bootstrap();
        missingFurniture();
        var original = Blocks.BARREL.defaultBlockState().setValue(net.minecraft.world.level.block.BarrelBlock.FACING,
                net.minecraft.core.Direction.WEST);
        check(RaidCache.target(original) == original && RaidCache.type(original)
                && !RaidCache.type(Blocks.CHEST.defaultBlockState()), "missing furniture retains barrel state only");
        check(RaidCache.CRATE.toString().equals("refurbished_furniture:acacia_crate"), "supported single-block crate");
        try {
            RaidCache.target(Blocks.CHEST.defaultBlockState());
            throw new AssertionError("never promote a regular chest");
        } catch (IllegalArgumentException expected) {
            // Other container types are not declared loot points.
        }
        var journal = new CompoundTag();
        var owner = java.util.UUID.randomUUID();
        RaidCache.journal(journal, original, owner);
        check(owner.equals(journal.getUUID(RaidStageLayout.OWNER))
                && RaidStageLayout.matches(journal, original)
                && !RaidStageLayout.matches(journal, Blocks.CHEST.defaultBlockState()), "rollback guards ownership and type");
        RaidLightingRegression.verify(plan, read("lighting.json"), read("encounters.json"));
        RaidCollectiblesRegression.verify(map, loot);
        RaidThrowablesRegression.verify(map, loot, read("loadout.json"));
        RaidShipDoorsRegression.verify(map, plan);
        RaidEntryRegression.verify(map, plan);
        RaidInventoryRegression.verify();
        timeRecovery(false, true);
        timeRecovery(true, true);
        timeRecovery(true, false);
        new RaidWorld(new CompoundTag()).restoreTime(t -> { throw new AssertionError("legacy time mutation"); });
        atmosphereClocks();
        var mixins = com.google.gson.JsonParser.parseString(java.nio.file.Files.readString(
                java.nio.file.Path.of("src/main/resources/cs2ai.mixins.json"))).getAsJsonObject();
        var atmosphere = new com.google.gson.JsonPrimitive("RaidAtmosphereMixin");
        check(mixins.getAsJsonArray("mixins").contains(atmosphere)
                && !mixins.getAsJsonArray("server").contains(atmosphere), "clock filter loads on integrated servers");
        var midnight = RaidLoop.midnightPacket(1234L);
        check(midnight.getGameTime() == 1234L && midnight.getDayTime() == -18000L, "per-player frozen midnight packet");
        check(!RaidLoop.shouldSnow(1) && RaidLoop.shouldSnow(2) && RaidLoop.shouldSnow(7), "snow starts at engine stage");
        check(RaidLoop.isAtmospherePacket(midnight)
                && RaidLoop.isAtmospherePacket(new net.minecraft.network.protocol.game.ClientboundGameEventPacket(
                        net.minecraft.network.protocol.game.ClientboundGameEventPacket.START_RAINING, 0f))
                && RaidLoop.isAtmospherePacket(new net.minecraft.network.protocol.game.ClientboundGameEventPacket(
                        net.minecraft.network.protocol.game.ClientboundGameEventPacket.STOP_RAINING, 0f))
                && RaidLoop.isAtmospherePacket(new net.minecraft.network.protocol.game.ClientboundGameEventPacket(
                        net.minecraft.network.protocol.game.ClientboundGameEventPacket.RAIN_LEVEL_CHANGE, 1f))
                && RaidLoop.isAtmospherePacket(new net.minecraft.network.protocol.game.ClientboundGameEventPacket(
                        net.minecraft.network.protocol.game.ClientboundGameEventPacket.THUNDER_LEVEL_CHANGE, 0f))
                && !RaidLoop.isAtmospherePacket(new net.minecraft.network.protocol.game.ClientboundGameEventPacket(
                        net.minecraft.network.protocol.game.ClientboundGameEventPacket.CHANGE_GAME_MODE, 0f)),
                "atmosphere packet filter");
        System.out.println("RaidWorldRegression passed (shipped V3-Doors and synthetic variants)");
    }
}
