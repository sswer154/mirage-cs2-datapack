package com.sandrone.cs2ai;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntUnaryOperator;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Run-local search results. No tradable credential or cached progress in player NBT. */
final class TerminalSearch {
    private record Pocket(String group, int slot) {}
    private final Pocket pocket;
    private Vec3 drop;
    private boolean card;

    TerminalSearch(List<TerminalSite.Group> groups, int percent, IntUnaryOperator roll) {
        var candidates = new ArrayList<Pocket>();
        for (var group : groups) {
            if (!group.side().equals("fox") || group.index() != 2
                    || !(group.id().equals("armory") || group.id().equals("armory_east"))) continue;
            // Slot zero leads the team. Only an escort can have the optional card.
            for (int i = 1; i < group.spawn().size(); i++) candidates.add(new Pocket(group.id(), i));
        }
        pocket = !candidates.isEmpty() && roll.applyAsInt(100) < percent
                ? candidates.get(roll.applyAsInt(candidates.size())) : null;
    }

    void fallen(String group, int slot, Vec3 feet) {
        if (!card && drop == null && pocket != null && pocket.group.equals(group) && pocket.slot == slot)
            drop = feet;
    }

    BlockPos drop() { return drop == null ? null : BlockPos.containing(drop); }
    // Preserve the actual foot height and sub-block location on stairs
    // and half slabs. The sprite and the pickup ray share one position.
    Vec3 sprite() { return drop.add(0, .48, 0); }
    boolean hasCard() { return card; }

    void collect() {
        card = true;
        drop = null;
    }

    boolean canSearch(ServerPlayer player, BlockPos clicked) {
        var cell = drop();
        if (cell == null || clicked != null && !clicked.equals(cell.below()) && !clicked.equals(cell)) return false;
        var point = sprite();
        if (point.distanceToSqr(player.position()) > (clicked == null ? 4 : 10.5625)) return false;
        return player.level().clip(new ClipContext(player.getEyePosition(), point, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, player)).getType() == HitResult.Type.MISS;
    }

    static List<String> failures(int party, IntUnaryOperator roll) {
        if (party < 1 || party > 3) throw new IllegalArgumentException("队伍人数应为 1 至 3");
        var pool = new ArrayList<>(List.of("ep1", "ep2", "ep3", "ep4", "ep5"));
        var selected = new ArrayList<String>();
        for (int i = 0; i < (party == 3 ? 2 : 1); i++) selected.add(pool.remove(roll.applyAsInt(pool.size())));
        return selected;
    }
}
