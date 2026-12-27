package com.sandrone.cs2pve.hunt;

import com.sandrone.cs2coopmodels.Cs2CoopModels;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

/** Temporary physical shutters. No fill commands, persistent chunk forcing or writes outside the declared air. */
final class HuntGates {
    private record Gate(String stage, boolean entry, BlockPos min, BlockPos max) {}
    private record Change(BlockState original, BlockState placed) {}

    private final ServerLevel level;
    private final List<Gate> gates = new ArrayList<>();
    private final Map<BlockPos, Change> changes = new LinkedHashMap<>();

    HuntGates(ServerLevel level, HuntMapDef map, BlockPos anchor) {
        this.level = level;
        for (var stage : map.stages()) {
            for (var box : stage.gates()) add(stage.id(), false, box, map.anchorOrigin(), anchor);
            for (var box : stage.entryGates()) add(stage.id(), true, box, map.anchorOrigin(), anchor);
        }
    }

    private void add(String id, boolean entry, HuntMapDef.Box box, HuntMapDef.Vec3i origin, BlockPos anchor) {
        var min = box.min().sub(origin);
        var max = box.max().sub(origin);
        gates.add(new Gate(id, entry, anchor.offset(min.x(), min.y(), min.z()),
                anchor.offset(max.x(), max.y(), max.z())));
    }

    static String check(ServerLevel level, HuntMapDef map, BlockPos anchor) {
        return new HuntGates(level, map, anchor).validate(null);
    }

    private boolean loaded(BlockPos pos) {
        if (!level.isInWorldBounds(pos) || !level.getWorldBorder().isWithinBounds(pos)) return false;
        if (!level.isLoaded(pos)) level.getChunk(pos);
        return level.isLoaded(pos);
    }

    private String validate(HuntRoute route) {
        for (Gate gate : gates) {
            if (route != null && route.cleared(gate.stage())) continue;
            AABB area = AABB.encapsulatingFullBlocks(gate.min(), gate.max());
            if (level.players().stream().anyMatch(p -> !p.isSpectator() && area.intersects(p.getBoundingBox()))) {
                return gate.stage() + " 的闸门区域内有玩家";
            }
            for (var pos : BlockPos.betweenClosed(gate.min(), gate.max())) {
                if (!loaded(pos)) return "闸门超界或区块不可用 " + pos.toShortString();
                var state = level.getBlockState(pos);
                Change old = changes.get(pos);
                if (old != null && old.placed().equals(state)) continue;
                if (!(state.is(Blocks.AIR) || state.is(Blocks.CAVE_AIR)) || level.getBlockEntity(pos) != null) {
                    return gate.stage() + " 的闸门位置非空气 " + pos.toShortString();
                }
            }
        }
        return null;
    }

    /** Preflight *all* slabs before the first write. Called on start, jump and retry only. */
    void install(HuntRoute route) {
        String error = validate(route);
        if (error != null) throw new IllegalStateException(error);
        for (Gate gate : gates) {
            if (route.cleared(gate.stage())) {
                open(gate);
                continue;
            }
            for (var cursor : BlockPos.betweenClosed(gate.min(), gate.max())) {
                BlockPos pos = cursor.immutable();
                var old = level.getBlockState(pos);
                var change = changes.get(pos);
                if (change != null && old.equals(change.placed())) continue;
                var block = pos.getY() == gate.min().getY() + 1 ? Blocks.YELLOW_CONCRETE : Blocks.GRAY_CONCRETE;
                boolean edge = gate.min().getX() == gate.max().getX()
                        ? pos.getZ() == gate.min().getZ() || pos.getZ() == gate.max().getZ()
                        : pos.getX() == gate.min().getX() || pos.getX() == gate.max().getX();
                if (edge && pos.getY() == gate.max().getY()) block = Blocks.SHROOMLIGHT;
                var placed = block.defaultBlockState();
                changes.put(pos, new Change(old, placed));
                if (!level.setBlock(pos, placed, Block.UPDATE_CLIENTS) || !level.getBlockState(pos).equals(placed)) {
                    throw new IllegalStateException("闸门放置失败 " + pos.toShortString());
                }
            }
        }
    }

    void release(String stage, boolean entry) {
        for (Gate gate : gates) {
            if (gate.stage().equals(stage) && gate.entry() == entry) open(gate);
        }
    }

    private void open(Gate gate) {
        for (var pos : BlockPos.betweenClosed(gate.min(), gate.max())) restore(pos.immutable());
    }

    private void restore(BlockPos pos) {
        Change change = changes.get(pos);
        if (change == null) return;
        // Gates can be several hundred blocks behind the last player by now.
        if (!level.isLoaded(pos)) level.getChunk(pos);
        if (level.getBlockState(pos).equals(change.placed())
                && !level.setBlock(pos, change.original(), Block.UPDATE_CLIENTS)) {
            throw new IllegalStateException("闸门复原失败 " + pos.toShortString());
        }
        changes.remove(pos);
    }

    void clear() {
        for (var pos : List.copyOf(changes.keySet())) {
            try {
                restore(pos);
            } catch (RuntimeException e) {
                Cs2CoopModels.LOGGER.error("[cs2hunt] Unable to restore gate at {}", pos, e);
            }
        }
    }
}
