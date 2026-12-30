package com.sandrone.cs2ai;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/** Only replace a registered, vacant raid supply point. No hard dependency on the furniture mod. */
final class RaidCache {
    static final ResourceLocation CRATE = ResourceLocation.parse("refurbished_furniture:acacia_crate");

    private RaidCache() {}

    static BlockState target(BlockState fallback) {
        if (!fallback.is(Blocks.BARREL)) throw new IllegalArgumentException("Invalid cache fallback");
        return BuiltInRegistries.BLOCK.getOptional(CRATE).map(b -> b.defaultBlockState())
                .filter(BlockState::hasBlockEntity).orElse(fallback);
    }

    static boolean type(BlockState state) {
        return state.is(Blocks.BARREL) || CRATE.equals(BuiltInRegistries.BLOCK.getKey(state.getBlock()));
    }

    static void vacant(ServerLevel level, BarrelBlockEntity barrel) {
        // getPersistentData() creates an empty NeoForgeData tag even when only read.
        // Preflight and the saved original must not acquire that tag.
        var saved = barrel.saveWithoutMetadata(level.registryAccess());
        var data = saved.getCompound("NeoForgeData");
        if (barrel.getLootTable() != null || !barrel.isEmpty() || data.contains(RaidStageLayout.OWNER)
                || data.contains("cs2ai_cabin_barrel") || saved.contains("Lock"))
            throw RaidStagePlan.problem(barrel.getBlockPos(), "补给桶已有物品、锁、战利品表或待恢复标记");
    }

    static void close(ServerLevel level, RandomizableContainerBlockEntity box) {
        for (var viewer : level.players()) {
            if (viewer.containerMenu instanceof ChestMenu menu && menu.getContainer() == box) viewer.closeContainer();
        }
    }

    static void journal(CompoundTag cell, BlockState target, UUID match) {
        cell.putString(RaidStageLayout.TARGET, BuiltInRegistries.BLOCK.getKey(target.getBlock()).toString());
        cell.putUUID(RaidStageLayout.OWNER, match);
    }

    static void place(ServerLevel level, BlockPos pos, BlockState target, UUID match) {
        var original = level.getBlockEntity(pos);
        if (original instanceof BarrelBlockEntity barrel) {
            close(level, barrel);
            vacant(level, barrel);
        } else if (original != null) throw RaidStagePlan.problem(pos, "补给点已被占用");
        RaidWorld.write(level, pos, target);
        if (!(level.getBlockEntity(pos) instanceof RandomizableContainerBlockEntity box) || !type(box.getBlockState()))
            throw RaidStagePlan.problem(pos, "未能生成补给箱");
        box.getPersistentData().putUUID(RaidStageLayout.OWNER, match);
        box.setChanged();
        if (box.getContainerSize() != 27 || box.getLootTable() != null || !box.isEmpty())
            throw RaidStagePlan.problem(pos, "补给箱必须为空且为 27 格");
    }

    static RandomizableContainerBlockEntity owned(ServerLevel level, BlockPos pos, UUID match) {
        if (match == null || !level.hasChunkAt(pos)
                || !(level.getBlockEntity(pos) instanceof RandomizableContainerBlockEntity box)
                || !type(box.getBlockState()) || box.getContainerSize() != 27 || box.getLootTable() != null) return null;
        var data = box.getPersistentData();
        return data.hasUUID(RaidStageLayout.OWNER) && match.equals(data.getUUID(RaidStageLayout.OWNER)) ? box : null;
    }
}
