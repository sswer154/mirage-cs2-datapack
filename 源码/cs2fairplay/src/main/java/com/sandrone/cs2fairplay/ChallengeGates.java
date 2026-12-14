package com.sandrone.cs2fairplay;

import com.sandrone.cs2fairplay.Deathmatch.Spawn;
import com.sandrone.cs2fairplay.GateRules.Region;
import com.sandrone.cs2fairplay.GateRules.Trigger;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

/** One server-thread session. The registry of active games stays in ChallengeMode. */
public final class ChallengeGates {
    private final String map;
    private final ServerLevel level;
    private final GateRules rules;
    private final BlockPos offset;
    private final boolean active;
    private final boolean teleport;
    private final Map<Region, List<BlockPos>> panels = new LinkedHashMap<>();
    private final Locks locked = new Locks();
    private final Set<Trigger> opened = new HashSet<>();
    private final Map<UUID, Integer> warnings = new HashMap<>();
    private static final DustParticleOptions GREEN = new DustParticleOptions(new Vector3f(0.14f, 1f, 0.42f), 1f);

    ChallengeGates(String map, String mode, Spawn start, Function<String, List<Spawn>> points, Set<Integer> relays) {
        this.map = map;
        this.level = start == null ? null : start.level();
        var config = GateRules.get(map);
        active = config != null && config.modes().contains(mode);
        teleport = GateRules.teleport(config, mode);
        BlockPos registered = null;
        if (config != null && config.anchorOrigin() != null && (active || mode.isEmpty())) {
            registered = points.apply(config.anchorRole()).stream().filter(p -> p.level() == level)
                    .map(p -> BlockPos.containing(p.position())).findFirst().orElse(null);
        }
        offset = config == null ? BlockPos.ZERO : config.offset(registered);
        rules = active ? config.resolve(offset, relays) : config;
    }

    boolean teleportOnStage() {
        return teleport;
    }

    // Index the positions actually written, never the original cuboids or the entire journal.
    static final class Locks {
        private final Set<BlockPos> cells = new HashSet<>();

        void add(BlockPos pos) { cells.add(pos.immutable()); }
        void release(List<BlockPos> group) { group.forEach(cells::remove); }
        boolean contains(BlockPos pos) { return cells.contains(pos); }
        int size() { return cells.size(); }
    }

    public static boolean protectedBlock(ServerLevel level, BlockPos pos) {
        var gates = ChallengeMode.currentGates(level.getServer());
        return gates != null && gates.level == level && gates.locked.contains(pos);
    }

    private static BlockState pane(Region gate) {
        boolean x = gate.alongX();
        return Blocks.RED_STAINED_GLASS_PANE.defaultBlockState()
                .setValue(BlockStateProperties.EAST, x).setValue(BlockStateProperties.WEST, x)
                .setValue(BlockStateProperties.NORTH, !x).setValue(BlockStateProperties.SOUTH, !x);
    }

    boolean install() {
        if (!active) return true;
        try {
            var originals = new LinkedHashMap<BlockPos, BlockState>();
            for (var gate : rules.gates()) {
                if (!level.isInWorldBounds(gate.min()) || !level.isInWorldBounds(gate.max()))
                    throw new IllegalArgumentException("Gate outside world: " + gate.id());
                var cells = new ArrayList<BlockPos>();
                for (var cursor : BlockPos.betweenClosed(gate.min(), gate.max())) {
                    var state = level.getBlockState(cursor);
                    if (!state.is(Blocks.AIR) && !state.is(Blocks.CAVE_AIR)) continue;
                    var pos = cursor.immutable();
                    originals.put(pos, state);
                    cells.add(pos);
                }
                panels.put(gate, List.copyOf(cells));
            }
            if (!originals.isEmpty() && !GateSnapshots.begin(level, originals)) return false;
            for (var entry : panels.entrySet()) {
                var state = pane(entry.getKey());
                for (var pos : entry.getValue()) {
                    if (level.getBlockState(pos) != originals.get(pos)
                            || !level.setBlock(pos, state, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE))
                        throw new IllegalStateException("Failed to install gate at " + pos);
                    locked.add(pos);
                }
            }
            return true;
        } catch (RuntimeException problem) {
            Cs2FairPlay.LOGGER.error("Cannot install challenge gates for {}", map, problem);
            GateSnapshots.restoreAll(level.getServer());
            return false;
        }
    }

    boolean unlock(Trigger signal, Consumer<String> announce) {
        if (!active || opened.contains(signal)) return true;
        var group = rules.gates().stream().filter(g -> g.unlock().equals(signal)).toList();
        if (group.isEmpty() && rules.zones().stream().noneMatch(z -> z.unlock().equals(signal))) return true;
        var cells = group.stream().flatMap(g -> panels.get(g).stream()).toList();
        if (!cells.isEmpty() && !GateSnapshots.restore(level, cells)) return false;
        locked.release(cells);
        opened.add(signal);
        for (var gate : group) {
            var center = BlockPos.containing(Vec3.atCenterOf(gate.min()).lerp(Vec3.atCenterOf(gate.max()), 0.5));
            level.playSound(null, center, SoundEvents.IRON_DOOR_OPEN, SoundSource.BLOCKS, 1.5f, 0.75f);
            level.playSound(null, center, SoundEvents.PISTON_CONTRACT, SoundSource.BLOCKS, 1f, 1.2f);
            for (var pos : panels.get(gate))
                level.sendParticles(GREEN, pos.getX()+0.5, pos.getY()+0.5, pos.getZ()+0.5, 2, 0.2, 0.35, 0.2, 0.03);
        }
        if (!group.isEmpty()) announce.accept("§a门禁已解除 · "
                + String.join("、", group.stream().map(Region::name).toList()));
        return true;
    }

    void tick(int now, List<ServerPlayer> standing, List<Spawn> starts) {
        if (!active || now % 4 != 0) return;
        for (var p : standing) {
            if (p.level() != level || !rules.blocked(p.blockPosition(), opened)) continue;
            var safe = starts.stream().filter(s -> s.level() == level
                    && !rules.blocked(BlockPos.containing(s.position()), opened)).findFirst();
            if (safe.isEmpty()) continue;
            var v = safe.get().position();
            p.stopRiding();
            p.teleportTo(level, v.x, v.y, v.z, p.getYRot(), p.getXRot());
            p.setDeltaMovement(Vec3.ZERO);
            p.resetFallDistance();
            if (now >= warnings.getOrDefault(p.getUUID(), 0)) {
                p.sendSystemMessage(Component.literal("§c该区域尚未解锁，请先完成当前防线与同步终端"));
                warnings.put(p.getUUID(), now + 60);
            }
        }
        if (now % 20 != 0 || locked.size() == 0) return;
        panels.forEach((gate, cells) -> {
            if (cells.isEmpty() || opened.contains(gate.unlock())) return;
            // A neighboring block update can disconnect a pane end. Do not load distant chunks.
            var expected = pane(gate);
            for (var cell : cells) {
                if (!level.hasChunkAt(cell)) continue;
                var state = level.getBlockState(cell);
                if (state.is(Blocks.RED_STAINED_GLASS_PANE) && state != expected)
                    level.setBlock(cell, expected, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            }
            var pos = cells.get(Math.floorMod(now / 20, cells.size()));
            if (level.hasChunkAt(pos))
                level.sendParticles(DustParticleOptions.REDSTONE, pos.getX()+0.5, pos.getY()+0.5, pos.getZ()+0.5,
                        3, gate.alongX() ? 0.7 : 0.08, 0.45, gate.alongX() ? 0.08 : 0.7, 0);
        });
    }

    void status(Consumer<String> output) {
        output.accept("地图 " + map + " · 门禁 " + (rules == null ? "未配置" : active ? "本局启用" : "已加载，未启用")
                + " · 偏移 " + offset.toShortString() + " · 锁定 " + locked.size() + " 格");
        if (rules == null) return;
        output.accept("模式 " + String.join(", ", rules.modes()) + " · 锚点 "
                + (rules.anchorOrigin() == null ? "绝对坐标" : rules.anchorRole())
                + " · 转场 " + (rules.teleportOnStage() ? "传送" : "徒步"));
        for (var gate : rules.gates()) {
            String state = !active ? "未放置" : opened.contains(gate.unlock()) ? "已开" : "锁定 " + panels.get(gate).size() + " 格";
            output.accept(gate.id() + " · " + gate.name() + " · " + gate.unlock() + " · " + state);
        }
    }
}
