package com.sandrone.cs2fairplay;

import com.sandrone.cs2fairplay.GateRules.Trigger;
import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceLocation;

final class GateRegression {
    private static void check(boolean value, String label) {
        if (!value) throw new AssertionError("gates: " + label);
    }

    static void verify(Path waves) throws Exception {
        String tidal = Files.readString(waves.resolveSibling("gates/tidal_station.json"));
        var valid = ResourceLocation.parse("cs2:challenge/gates/tidal_station.json");
        var files = new HashMap<ResourceLocation, String>();
        files.put(valid, tidal);
        int n = 0;
        for (String bad : List.of("{oops", tidal + "{}", tidal.replace("false", "\"false\""),
                tidal.replace("relay:2", "relay:0"), tidal.replace("relay:2", "relay:1x"),
                tidal.replace("energy_red", "unsupported"), tidal.replace("campaign", "all"),
                tidal.replace("north_bridge", "east_bridge"), tidal.replace("[59, 74, 76]", "[59.1, 74, 76]"),
                tidal.replace("[65, 77, 76]", "[58, 77, 76]"), tidal.replace("[65, 77, 76]", "[65, 77, 78]"),
                tidal.replace("[65, 77, 76]", "[6500, 77, 76]"))) {
            files.put(ResourceLocation.parse("cs2:challenge/gates/bad" + n++ + ".json"), bad);
        }
        var errors = new ArrayList<ResourceLocation>();
        var catalog = GateRules.load(files, StringReader::new, (id, ex) -> errors.add(id));
        check(catalog.size() == 1 && errors.size() == n, "isolate malformed maps");
        var rules = catalog.get("tidal_station");
        check(rules.modes().equals(Set.of("campaign")) && !GateRules.teleport(rules, "campaign"),
                "campaign only, walking");
        for (String mode : List.of("survival", "endless", "weekly", "expedition"))
            check(!rules.modes().contains(mode) && GateRules.teleport(rules, mode), "unmatched " + mode);
        check(GateRules.teleport(null, "campaign"), "unconfigured legacy teleport");
        String legacy = """
                {"modes":["campaign"],"gates":[{"id":"test","min":[1,2,3],"max":[1,3,5],"unlock":"wave:3"}]}
                """;
        var old = GateRules.parse(new StringReader(legacy));
        check(old.anchorRole().equals("player") && old.offset(new BlockPos(3,4,5)).equals(BlockPos.ZERO)
                && GateRules.teleport(old, "campaign"), "absolute, default style and stage teleport");
        var replacement = GateRules.load(Map.of(valid, tidal.replace("false", "true")), StringReader::new,
                (id, ex) -> { throw new AssertionError(ex); });
        check(GateRules.teleport(replacement.get("tidal_station"), "campaign")
                && !GateRules.teleport(rules, "campaign"), "reload cannot change held rules");

        var actual = BlockPos.containing(-32.5, 85, -111.25);
        var offset = rules.offset(actual);
        check(rules.anchorRole().equals("relay2") && offset.equals(new BlockPos(-89, 11, -223))
                && rules.offset(null).equals(BlockPos.ZERO), "integer anchor and missing role");
        var moved = rules.resolve(offset, Set.of(2, 5, 7));
        check(moved.gates().getFirst().min().equals(new BlockPos(-30,85,-147))
                && moved.zones().getLast().max().equals(new BlockPos(139,109,-92)), "translate all bounds");
        check(rules.gates().size() == 7 && rules.zones().size() == 4
                && rules.gates().stream().filter(GateRules.Region::alongX).count() == 5, "seven planes");
        var fallback = rules.resolve(BlockPos.ZERO, Set.of(2, 7));
        check(fallback.gates().stream().filter(g -> g.unlock().equals(Trigger.parse("wave:6"))).count() == 3
                && fallback.zones().get(1).unlock().equals(Trigger.parse("wave:6"))
                && fallback.gates().getFirst().unlock().equals(Trigger.parse("relay:2")), "only missing relay falls back");
        var opened = new HashSet<Trigger>();
        int i = 0;
        for (String signal : List.of("relay:2", "relay:5", "relay:7", "evacuation")) {
            var trigger = Trigger.parse(signal);
            var zone = rules.zones().get(i);
            check(rules.blocked(zone.min(), opened) && rules.blocked(zone.max(), opened), "inclusive " + signal);
            if (i == 2) {
                for (int x = 142; x <= 148; x++) {
                    check(!rules.blocked(new BlockPos(x,74,80), opened)
                            && !rules.blocked(new BlockPos(x,74,79), opened)
                            && rules.blocked(new BlockPos(x,74,78), opened), "NE bridge edge");
                }
            }
            opened.add(trigger);
            check(!rules.blocked(zone.min(), opened) && !rules.blocked(zone.max(), opened), "opening " + signal);
            check(rules.gates().stream().filter(g -> !opened.contains(g.unlock())).count()
                    == List.of(6,3,1,0).get(i++), "group release");
        }
        check(!rules.blocked(new BlockPos(40,74,132), Set.of()), "starting platform");
        var locks = new ChallengeGates.Locks();
        var first = new BlockPos(59,74,76);
        var second = new BlockPos(82,74,110);
        locks.add(first);
        locks.add(second);
        var explosion = new ArrayList<>(List.of(first, second, first.west()));
        explosion.removeIf(locks::contains);
        check(explosion.equals(List.of(first.west())), "outside glass not protected");
        locks.release(List.of(first));
        check(!locks.contains(first) && locks.contains(second), "opened cells stop intercepting damage");
        snapshots();
        System.out.println("Challenge gate regression passed");
    }

    private static CompoundTag cell(String dimension, BlockPos pos, String name) {
        var entry = new CompoundTag();
        entry.putString("Dimension", dimension);
        entry.putLong("Pos", pos.asLong());
        var state = new CompoundTag();
        state.putString("Name", name);
        entry.put("State", state);
        return entry;
    }

    private static void snapshots() throws IOException {
        var data = new CompoundTag();
        var list = new ListTag();
        var pos = new BlockPos(-101, -12, 4000);
        list.add(cell("minecraft:overworld", pos, "minecraft:air"));
        list.add(cell("minecraft:the_nether", pos, "minecraft:cave_air"));
        data.put("Entries", list);
        var disk = GateSnapshots.load(data, null).save(new CompoundTag(), null);
        check(data.equals(disk), "SavedData exact round trip");
        var world = new HashMap<String,String>();
        var restarted = GateSnapshots.load(disk, null);
        try {
            restarted.replay((dim, at, state) -> { throw new IOException("offline dimension"); });
            throw new AssertionError("replay swallowed failure");
        } catch (IOException expected) {
            check(disk.equals(restarted.save(new CompoundTag(), null)), "retry journal retained");
        }
        for (int attempt = 0; attempt < 2; attempt++) {
            restarted.replay((dim, at, state) -> {
                check(at.equals(pos), "signed coordinate");
                world.put(dim.toString(), state);
            });
        }
        check(world.equals(Map.of("minecraft:overworld", "minecraft:air",
                "minecraft:the_nether", "minecraft:cave_air")), "crash replay idempotent across dimensions");
        list.add(cell("minecraft:overworld", pos.above(), "minecraft:stone"));
        try {
            GateSnapshots.load(data, null);
            throw new AssertionError("accepted unsafe journal");
        } catch (IllegalArgumentException expected) { }
    }
}
