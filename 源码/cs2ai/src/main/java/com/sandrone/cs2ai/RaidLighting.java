package com.sandrone.cs2ai;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.locks.LockSupport;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

/** All lighting edits belong to one run. Never put a world coordinate in the shipped data. */
final class RaidLighting {
    static final int LIMIT = 384;
    static float gust(long tick) {
        double phase = (tick % 240 - 60) / 48.0;
        return Math.abs(phase) < 1 ? (float)(.5 + .5 * Math.cos(Math.PI * phase)) : 0;
    }

    private static final String TARGET = "raidLampTarget";
    enum Area {
        ENGINE(-18, 56, -39, 18, 75, 6),
        DECK(-25, 75, -125, 25, 84, -64),
        BEND(-25, 67, -134, 25, 74, -87);

        final RaidRules.Box bounds;
        Area(int x, int y, int z, int x1, int y1, int z1) {
            bounds = new RaidRules.Box(new BlockPos(x, y, z), new BlockPos(x1, y1, z1));
        }
        boolean contains(BlockPos local) { return bounds.has(local); }
    }

    record Lamp(BlockPos pos, Area area, boolean beacon) {}
    record Change(BlockPos pos, BlockState original, BlockState installed) {
        CompoundTag snapshot() {
            CompoundTag tag = new CompoundTag();
            tag.putLong("pos", pos.asLong());
            tag.put("state", NbtUtils.writeBlockState(original));
            tag.put(TARGET, NbtUtils.writeBlockState(installed));
            return tag;
        }
    }

    final BlockPos offset;
    final List<Lamp> lamps = new ArrayList<>();
    private final List<Change> baseline = new ArrayList<>();
    private final List<Change> outage = new ArrayList<>();
    private final Set<BlockPos> occupied = new HashSet<>();
    private int returnTick = -1;

    private RaidLighting(BlockPos offset) {
        this.offset = offset;
    }

    static RaidLighting parse(RaidShipDoors ship, JsonObject file) {
        RaidLighting result = new RaidLighting(ship == null ? null : ship.offset());
        if (file == null || ship == null) return result;
        if (!file.has("enabled") || !file.get("enabled").isJsonPrimitive()
                || !file.getAsJsonPrimitive("enabled").isBoolean()) throw new IllegalArgumentException("lighting.enabled");
        if (!file.get("enabled").getAsBoolean()) return result;
        var seen = new HashSet<BlockPos>();
        for (var area : Area.values()) {
            String prefix = area.name().toLowerCase(java.util.Locale.ROOT);
            for (boolean mark : new boolean[]{false, true}) {
                String key = prefix + (mark ? "Beacons" : "Dim");
                var entries = file.getAsJsonArray(key);
                if (entries == null || entries.size() > (mark ? 32 : LIMIT))
                    throw new IllegalArgumentException("Invalid lighting group " + key);
                for (var raw : entries) {
                    var local = RaidRules.pos(raw.getAsJsonArray());
                    if (!area.contains(local) || !seen.add(local))
                        throw RaidStagePlan.problem(local, "灯位越界或重复 " + key);
                    result.lamps.add(new Lamp(result.offset.offset(local), area, mark));
                }
            }
        }
        return result;
    }

    void validate(RaidWorldPlan.ChunkTickets tickets) {
        for (var lamp : lamps) {
            var p = lamp.pos;
            int x = p.getX() >> 4, z = p.getZ() >> 4;
            if (p.getY() < -64 || p.getY() > 319 || x < tickets.minChunkX() || x > tickets.maxChunkX()
                    || z < tickets.minChunkZ() || z > tickets.maxChunkZ())
                throw RaidStagePlan.problem(p, "灯位超出世界或区块票范围");
        }
    }

    List<String> report(ServerLevel level, List<String> base) {
        var lines = new ArrayList<>(base);
        if (lamps.isEmpty()) return lines;
        for (var area : Area.values()) {
            int dim = 0, marks = 0, skipped = 0;
            for (var lamp : lamps) {
                if (lamp.area != area) continue;
                if (!source(level.getBlockState(lamp.pos)) || level.getBlockEntity(lamp.pos) != null) skipped++;
                else if (lamp.beacon) marks++;
                else dim++;
            }
            String name = switch (area) {
                case ENGINE -> "轮机舱";
                case DECK -> "停机坪";
                case BEND -> "U 型弯";
            };
            lines.add(name + " · 常态熄灯 " + dim + " · 警示灯 " + marks + " · 非预期灯具跳过 " + skipped);
        }
        return lines;
    }

    static boolean source(BlockState state) {
        return state.is(Blocks.SEA_LANTERN) || state.is(Blocks.OCHRE_FROGLIGHT)
                || state.is(Blocks.WAXED_COPPER_BULB) && state.getValue(BlockStateProperties.LIT);
    }

    static BlockState replacement(boolean beacon) {
        return beacon ? Blocks.WAXED_WEATHERED_COPPER_BULB.defaultBlockState()
                .setValue(BlockStateProperties.LIT, true) : Blocks.GRAY_CONCRETE.defaultBlockState();
    }

    static boolean journaled(CompoundTag tag) {
        return tag.contains(TARGET) || tag.getBoolean("raidBlackout");
    }

    // Block updates run on the light thread. An immediate save/stop can otherwise persist
    // the restored lamps with the blackout light arrays, even though their block states match.
    static void beforeSave(ServerLevel level, Set<ChunkPos> changed) {
        if (changed.isEmpty()) return;
        var source = level.getChunkSource();
        var light = source.getLightEngine();
        var pending = CompletableFuture.allOf(changed.stream()
                .map(p -> light.waitForPendingTasks(p.x, p.z)).toArray(CompletableFuture[]::new));
        // Never wait indefinitely for another server tick while shutting down.
        long start = System.nanoTime();
        while (!pending.isDone() && System.nanoTime() - start < 25_000_000L) {
            light.tryScheduleUpdate();
            LockSupport.parkNanos(250_000L);
        }
        boolean ready = pending.isDone() && !pending.isCompletedExceptionally();
        var relight = new HashSet<LevelChunk>();
        // Light can propagate up to 14 blocks across a chunk boundary. Never load extra chunks.
        var nearby = new HashSet<ChunkPos>();
        for (var p : changed) {
            for (int x = -1; x <= 1; ++x) for (int z = -1; z <= 1; ++z)
                nearby.add(new ChunkPos(p.x + x, p.z + z));
        }
        for (var p : nearby) {
            var chunk = source.getChunkNow(p.x, p.z);
            if (chunk == null) continue;
            chunk.setUnsaved(true);
            if (!ready && chunk.isLightCorrect()) {
                chunk.setLightCorrect(false);
                relight.add(chunk);
            }
        }
        // On a slow shutdown the save must request relighting on load. If the server
        // keeps running, restore the flag only on the same chunks after propagation.
        if (!relight.isEmpty()) pending.thenRunAsync(() -> {
            for (var chunk : relight) {
                var p = chunk.getPos();
                if (source.getChunkNow(p.x, p.z) == chunk) chunk.setLightCorrect(true);
            }
        }, level.getServer());
    }

    static boolean mayRestore(CompoundTag tag, BlockState live) {
        // Read pre-0.5.27 journals as well. Never overwrite a different block placed during play.
        if (tag.contains(TARGET)) return tag.getCompound(TARGET).equals(NbtUtils.writeBlockState(live));
        return !tag.getBoolean("raidBlackout") || live.is(Blocks.GRAY_CONCRETE);
    }

    private void include(ServerLevel level, ListTag journal, List<Change> changes, BlockPos pos, boolean marker) {
        if (occupied.contains(pos)) return;
        var original = level.getBlockState(pos);
        if (!source(original) || level.getBlockEntity(pos) != null) return;
        var change = new Change(pos, original, replacement(marker));
        occupied.add(pos);
        journal.add(change.snapshot());
        changes.add(change);
    }

    void snapshot(ServerLevel level, ListTag journal) {
        for (int i = 0; i < journal.size(); ++i)
            occupied.add(BlockPos.of(journal.getCompound(i).getLong("pos")));
        for (var lamp : lamps) {
            if (lamp.area == Area.ENGINE && lamp.beacon) continue;
            include(level, journal, baseline, lamp.pos, lamp.beacon);
        }
    }

    long[] markers() {
        return java.util.stream.Stream.concat(baseline.stream(), outage.stream())
                .filter(c -> c.installed.is(Blocks.WAXED_WEATHERED_COPPER_BULB))
                .mapToLong(c -> c.pos.asLong()).toArray();
    }

    void apply(ServerLevel level) {
        for (var c : baseline) RaidWorld.write(level, c.pos, c.installed);
    }

    boolean start(ServerLevel level, ListTag journal, List<BlockPos> candidates, Runnable checkpoint) {
        if (!outage.isEmpty() || offset == null) return false;
        for (var p : candidates) {
            if (Area.ENGINE.contains(p.subtract(offset))) include(level, journal, outage, p, false);
        }
        if (outage.isEmpty()) return false;
        int cut = outage.size();
        for (var lamp : lamps) {
            if (lamp.area == Area.ENGINE && lamp.beacon) include(level, journal, outage, lamp.pos, true);
        }
        checkpoint.run();
        for (var c : outage) RaidWorld.write(level, c.pos, c.installed);
        com.mojang.logging.LogUtils.getLogger().info(
                "[cs2raid] blackout: {} additional lights off, {} emergency lights", cut, outage.size() - cut);
        return true;
    }

    // Bring the three longitudinal circuits back separately. End-of-run recovery always
    // uses the original snapshot, even halfway through this sequence.
    static int circuit(int z) { return z < -24 ? 0 : z < -9 ? 1 : 2; }

    void restorePower(ServerLevel level) {
        returnTick = 0;
        tick(level);
    }

    void tick(ServerLevel level) {
        if (returnTick < 0) return;
        if (returnTick % 5 == 0) {
            for (var c : outage) {
                if (circuit(c.pos.getZ() - offset.getZ()) == returnTick / 5
                        && level.getBlockState(c.pos) == c.installed) RaidWorld.write(level, c.pos, c.original);
            }
        }
        if (++returnTick > 10) {
            returnTick = -1;
            outage.clear();
        }
    }
}
