package com.sandrone.cs2ai;

import java.util.Comparator;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

final class BotSupply {
    private final BotBrain brain;
    private final TrainingBot bot;
    private final ServerLevel level;
    private int nextSupplyScan;
    private BlockPos supplyContainer;
    private Vec3 supplyApproach;
    private net.minecraft.world.entity.item.ItemEntity supply;

    BotSupply(BotBrain brain, TrainingBot bot, ServerLevel level) {
        this.brain = brain;
        this.bot = bot;
        this.level = level;
    }

    void cancel() {
        supply = null;
        supplyContainer = null;
        supplyApproach = null;
    }

    boolean seek(int now) {
        if (bot.mode != TrainingBot.Mode.EXPEDITION) return false;
        if (supply == null || !bot.wantsSupply(supply) || !brain.inArea(supply.position())) {
            supply = null;
            if (now < nextSupplyScan) return seekContainerSupply(now);
            nextSupplyScan = now + 30;
            supply = level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, bot.getBoundingBox().inflate(8),
                            item -> brain.inArea(item.position()) && bot.wantsSupply(item))
                    .stream().sorted(Comparator.comparingDouble(bot::distanceToSqr))
                    .limit(4).filter(item -> brain.walkable(item.position())).findFirst().orElse(null);
        }
        if (supply == null) return seekContainerSupply(now);
        if (bot.takeSupply(supply)) {
            brain.trace(now, "resupply", "item_collected", supply.position());
            supply = null;
            brain.stop();
        } else brain.moveAndWatch(supply.position(), now);
        return true;
    }

    private boolean seekContainerSupply(int now) {
        if (supplyContainer == null && now + 30 == nextSupplyScan) {
            for (var pos : bot.supplyContainers.get().stream()
                    .filter(pos -> brain.inArea(Vec3.atCenterOf(pos)) && bot.distanceToSqr(Vec3.atCenterOf(pos)) <= 64)
                    .sorted(Comparator.comparingDouble(pos -> bot.distanceToSqr(Vec3.atCenterOf(pos)))).toList()) {
                var container = usableSupplyContainer(pos);
                if (container == null || findSupplySlot(container) < 0) continue;
                for (var direction : Direction.Plane.HORIZONTAL) {
                    var approach = Vec3.atBottomCenterOf(pos.relative(direction));
                    boolean nearby = bot.distanceToSqr(Vec3.atCenterOf(pos)) <= 4
                            && brain.blocksClear(bot.getEyePosition(), approach.add(0, 1, 0));
                    if (nearby || brain.walkable(approach)) {
                        supplyContainer = pos;
                        supplyApproach = approach;
                        break;
                    }
                }
                if (supplyContainer != null) break;
            }
        }
        if (supplyContainer == null) return false;
        var container = usableSupplyContainer(supplyContainer);
        int slot = container == null ? -1 : findSupplySlot(container);
        if (slot < 0 || !bot.supplyContainers.get().contains(supplyContainer)) {
            supplyContainer = null;
            supplyApproach = null;
            return false;
        }
        if (bot.distanceToSqr(Vec3.atCenterOf(supplyContainer)) > 4
                || !brain.blocksClear(bot.getEyePosition(), supplyApproach.add(0, 1, 0))) {
            brain.moveAndWatch(supplyApproach, now);
            return true;
        }
        var item = container.getItem(slot).copy();
        if (bot.takeSupply(item)) {
            container.setItem(slot, item.isEmpty() ? net.minecraft.world.item.ItemStack.EMPTY : item);
            container.setChanged();
            brain.trace(now, "resupply", "container_collected", Vec3.atCenterOf(supplyContainer));
        }
        supplyContainer = null;
        supplyApproach = null;
        brain.stop();
        return true;
    }

    private net.minecraft.world.Container usableSupplyContainer(BlockPos pos) {
        if (!level.hasChunkAt(pos) || !(level.getBlockEntity(pos)
                instanceof net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity container)) return null;
        if (!(container instanceof net.minecraft.world.level.block.entity.ChestBlockEntity
                || container instanceof net.minecraft.world.level.block.entity.BarrelBlockEntity
                || RaidLoop.managedSupply(bot, pos))
                || container.getLootTable() != null || container.saveWithoutMetadata(level.registryAccess()).contains("Lock")) return null;
        return container;
    }

    private int findSupplySlot(net.minecraft.world.Container container) {
        for (int i = 0; i < container.getContainerSize(); i++) {
            if (bot.wantsSupply(container.getItem(i))) return i;
        }
        return -1;
    }

}
