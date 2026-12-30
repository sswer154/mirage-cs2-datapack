package com.sandrone.cs2ai;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BlastFurnaceBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

/** Same read-only validation for the admin command and the actual start, before any world writes. */
final class RaidStageLayout {
    static final String TARGET = "stageTarget", OWNER = "cs2ai_stage_owner";
    private static final Set<String> SOLIDS = Set.of("blue_concrete", "blue_ice", "chiseled_tuff_bricks",
            "gold_block", "iron_block", "packed_ice", "polished_blackstone", "sea_lantern",
            "waxed_chiseled_copper", "waxed_cut_copper", "waxed_oxidized_cut_copper", "yellow_concrete",
            "white_concrete", "verdant_froglight", "waxed_copper_bulb", "cartography_table",
            "smooth_quartz", "gray_concrete", "light_gray_concrete", "spruce_planks", "polished_andesite");
    private final RaidStagePlan plan;
    private final Map<BlockPos, BlockState> targets = new LinkedHashMap<>();

    private static String name(BlockState state) {
        return BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
    }

    private static BlockState parse(BlockPos p, RaidStagePlan.Cell cell) {
        String text = cell.state();
        if (text == null || text.length() > 160 || text.contains("{")) throw RaidStagePlan.problem(p, "无效方块");
        try {
            var state = BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK.asLookup(), text, false).blockState();
            String key = name(state);
            if (cell.cache()) return RaidCache.target(state);
            if ((key.startsWith("minecraft:") && SOLIDS.contains(key.substring(10)))
                    || (state.is(Blocks.AIR) && cell.label().equals("旧楼梯门"))
                    || (state.is(Blocks.BLAST_FURNACE) && !cell.label().equals("scene") && cell.gate() == null)
                    || (state.getBlock() instanceof DoorBlock && text.contains("half=")
                        && Set.of("minecraft:waxed_copper_door", "minecraft:birch_door", "minecraft:iron_door").contains(key)))
                return state;
        } catch (CommandSyntaxException invalid) {
            throw RaidStagePlan.problem(p, "方块配置无效 " + text);
        }
        throw RaidStagePlan.problem(p, "未允许的布置方块 " + text);
    }

    static void landmarks(ServerLevel level, RaidStagePlan plan) {
        for (var entry : plan.anchors.entrySet()) {
            var p = entry.getKey();
            if (!level.getWorldBorder().isWithinBounds(p) || level.isOutsideBuildHeight(p))
                throw RaidStagePlan.problem(p, "地标在世界边界外");
            String found = name(level.getBlockState(p));
            String expected = entry.getValue();
            if (!found.equals(expected) && !found.equals("minecraft:" + expected))
                throw RaidStagePlan.problem(p, "破冰船地标不符，检查平移和船体。期望 " + expected + "，现场 " + found);
        }
    }

    RaidStageLayout(ServerLevel level, RaidStagePlan plan) {
        this.plan = plan;
        plan.cells.forEach((p, cell) -> targets.put(p, parse(p, cell)));
        targets.forEach((p, target) -> validate(level, p, target));
    }

    private void validate(ServerLevel level, BlockPos p, BlockState target) {
        if (!level.getWorldBorder().isWithinBounds(p) || level.isOutsideBuildHeight(p))
            throw RaidStagePlan.problem(p, "布置点在世界边界外");
        var actual = level.getBlockState(p);
        if (!actual.getFluidState().isEmpty() || actual.getDestroySpeed(level, p) < 0
                || actual.is(Blocks.NETHER_PORTAL) || actual.is(Blocks.END_PORTAL_FRAME))
            throw RaidStagePlan.problem(p, "受保护方块 " + name(actual));
        var entity = level.getBlockEntity(p);
        if (entity != null || actual.hasBlockEntity()) {
            if (entity instanceof BarrelBlockEntity barrel && plan.cells.get(p).cache()) {
                RaidCache.vacant(level, barrel);
            } else if (entity instanceof BlastFurnaceBlockEntity stove && target.is(Blocks.BLAST_FURNACE)
                    && stove.isEmpty() && !stove.saveWithoutMetadata(level.registryAccess()).getCompound("NeoForgeData").contains(OWNER)) {
                // A matching existing task furnace stays exactly as built, including orientation and NBT.
            } else throw RaidStagePlan.problem(p, "不可覆盖方块实体 " + name(actual));
        }
        if (actual.getBlock() instanceof DoorBlock) {
            var other = actual.getValue(DoorBlock.HALF) == DoubleBlockHalf.LOWER ? p.above() : p.below();
            if (!targets.containsKey(other) && level.getBlockState(other).is(actual.getBlock()))
                throw RaidStagePlan.problem(p, "原门跨出登记范围");
        }
        if (target.getBlock() instanceof DoorBlock) {
            var foot = target.getValue(DoorBlock.HALF) == DoubleBlockHalf.LOWER ? p : p.below();
            var lower = targets.get(foot);
            var upper = targets.get(foot.above());
            if (lower == null || upper == null || !RaidGateLayout.pair(lower, upper)
                    || !level.getBlockState(foot.below()).isFaceSturdy(level, foot.below(), Direction.UP)
                    || level.hasNeighborSignal(p)) throw RaidStagePlan.problem(p, "门扇不完整、缺地板或有红石供电");
        }
    }

    Set<BlockPos> positions() { return targets.keySet(); }

    List<String> report(ServerLevel level) {
        return targets.entrySet().stream().map(e -> {
            var p = e.getKey();
            var current = level.getBlockState(p);
            var target = e.getValue();
            var cell = plan.cells.get(p);
            String intended = cell.cache() && !target.is(Blocks.BARREL) ? name(target) : cell.state();
            return cell.label() + " " + p.toShortString() + " · " + name(current)
                    + (existingStove(current, target) ? "（保留）" : current == target ? "（就位）" : " → " + intended);
        }).toList();
    }

    private static boolean existingStove(BlockState current, BlockState target) {
        return target.is(Blocks.BLAST_FURNACE) && current.is(Blocks.BLAST_FURNACE);
    }

    ListTag snapshot(ServerLevel level, UUID match) {
        var entries = new ListTag();
        targets.forEach((p, state) -> {
            if (existingStove(level.getBlockState(p), state)) return;
            var cell = plan.cells.get(p);
            if (cell.cache() && level.getBlockEntity(p) instanceof BarrelBlockEntity box) RaidCache.close(level, box);
            var data = RaidWorld.cell(level, p);
            if (cell.gate() != null) data.putString("gate", cell.gate());
            if (cell.lintel()) data.putBoolean("lintel", true);
            data.putString(TARGET, name(state));
            if (state.hasBlockEntity()) data.putUUID(OWNER, match);
            if (level.getBlockEntity(p) instanceof BarrelBlockEntity barrel) {
                data.put("barrel", barrel.saveWithoutMetadata(level.registryAccess()));
            }
            entries.add(data);
        });
        return entries;
    }

    void apply(ServerLevel level, UUID match) {
        targets.forEach((p, target) -> {
            if (existingStove(level.getBlockState(p), target)) return;
            if (plan.cells.get(p).cache()) {
                RaidCache.place(level, p, target, match);
                return;
            }
            RaidWorld.write(level, p, target);
            if (target.hasBlockEntity()) {
                var owner = level.getBlockEntity(p);
                if (owner == null) throw RaidStagePlan.problem(p, "未能生成布置容器");
                owner.getPersistentData().putUUID(OWNER, match);
                owner.setChanged();
            }
        });
    }

    // Independent of the next pack. A later replacement container never inherits this run's ownership.
    static boolean matches(CompoundTag entry, BlockState current) {
        if (!entry.contains(TARGET)) return true;
        if (entry.contains("gate") && current.isAir() && !entry.getBoolean("lintel")) return true;
        return name(current).equals(entry.getString(TARGET));
    }

    static boolean beforeRestore(ServerLevel level, CompoundTag data, BlockPos pos) {
        if (!data.contains(TARGET)) return true;
        if (!matches(data, level.getBlockState(pos))) return false;
        if (!data.hasUUID(OWNER)) return level.getBlockEntity(pos) == null;
        var entity = level.getBlockEntity(pos);
        if (!(entity instanceof Container container)) return false;
        var owner = entity.saveWithoutMetadata(level.registryAccess()).getCompound("NeoForgeData");
        if (!owner.hasUUID(OWNER) || !data.getUUID(OWNER).equals(owner.getUUID(OWNER))) return false;
        if (entity instanceof RandomizableContainerBlockEntity box) RaidCache.close(level, box);
        container.clearContent();
        entity.getPersistentData().remove(OWNER);
        entity.setChanged();
        return true;
    }
}
