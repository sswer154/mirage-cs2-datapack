package com.sandrone.cs2ai;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

/** Visual shells only. No inventory, collision, saved entities, equipment or drops. */
final class TerminalProps {
    private final TerminalRun run;
    private final ServerLevel level;
    private final Map<String, List<Display.BlockDisplay>> nearby = new HashMap<>();

    TerminalProps(TerminalRun run) {
        this.run = run;
        level = run.level;
    }

    void tick() {
        for (var key : List.of("body", "key1", "key2", "gear", "card", "pier_key")) {
            var p = run.site.point(key);
            var old = nearby.get(key);
            boolean wanted = level.hasChunkAt(p) && run.campaign.roster().stream().anyMatch(s ->
                    s.standing() && s.player.distanceToSqr(p.getCenter()) < 40 * 40)
                    && (!key.equals("pier_key") || run.mission.reached(TerminalMission.Step.PIER));
            if (old != null && wanted && old.stream().allMatch(Display::isAlive)) continue;
            if (old != null) nearby.remove(key).forEach(Display::discard);
            if (!wanted) continue;
            var parts = new ArrayList<Display.BlockDisplay>();
            nearby.put(key, parts);
            switch (key) {
                case "key1", "key2", "body" -> {
                    // RUAF colours. Extend along the road, leaving the search point at the vest.
                    part(parts, p, Blocks.CYAN_TERRACOTTA, -.49, .04, .21, .52, .46, .57);
                    part(parts, p, Blocks.BROWN_TERRACOTTA, -.35, .34, .31, .34, .19, .38);
                    part(parts, p, Blocks.CYAN_CONCRETE, .04, .04, .22, .7, .37, .56);
                    part(parts, p, Blocks.GRAY_CONCRETE, .12, .39, .2, .48, .14, .6);
                    part(parts, p, Blocks.LIGHT_BLUE_TERRACOTTA, .04, .06, .79, .74, .2, .17);
                    for (double z : new double[]{.23, .53})
                        part(parts, p, Blocks.GRAY_TERRACOTTA, .74, .04, z, .79, .25, .24);
                }
                case "gear" -> {
                    for (int i = 1; i <= 10; i++) {
                        var q = run.site.point("locker" + i);
                        double z = i <= 6 ? 1 : -.07;
                        part(parts, q, Blocks.CYAN_TERRACOTTA, .035, .02, z, .93, 1.95, .07);
                        part(parts, q, Blocks.IRON_BLOCK, .77, .85, i <= 6 ? 1.07 : -.12, .09, .31, .05);
                    }
                }
                case "card" -> {
                    part(parts, p, Blocks.GREEN_TERRACOTTA, -.31, 1, .08, 1.62, .22, .83);
                    part(parts, p, Blocks.GREEN_TERRACOTTA, -.31, 1.22, .83, 1.62, .61, .09);
                    part(parts, p, Blocks.BLACK_CONCRETE, -.21, 1.22, .15, 1.42, .04, .57);
                }
                case "pier_key" -> {
                    part(parts, p, Blocks.POLISHED_DEEPSLATE, -.01, -.01, -.01, 1.02, 1.3, 1.02);
                    part(parts, p, Blocks.IRON_BLOCK, 1.01, .04, .04, .05, 1.18, .92);
                    part(parts, p, Blocks.BLACK_CONCRETE, 1.06, .45, .21, .1, .34, .2);
                }
            }
        }
    }

    private void part(List<Display.BlockDisplay> parts, BlockPos at, Block block,
                      double x, double y, double z, double w, double h, double d) {
        var display = new Display.BlockDisplay(EntityType.BLOCK_DISPLAY, level) {
            @Override public boolean shouldBeSaved() { return false; }
        };
        var tag = new CompoundTag();
        tag.put("block_state", NbtUtils.writeBlockState(block.defaultBlockState()));
        var matrix = new ListTag();
        for (double f : new double[]{w, 0, 0, 0, 0, h, 0, 0, 0, 0, d, 0, 0, 0, 0, 1})
            matrix.add(FloatTag.valueOf((float) f));
        tag.put("transformation", matrix);
        display.load(tag);
        display.setPos(at.getX() + x, at.getY() + y, at.getZ() + z);
        display.setInvulnerable(true);
        display.addTag("cs2_terminal_prop");
        if (level.addFreshEntity(display)) parts.add(display);
    }

    void clear() {
        nearby.values().forEach(parts -> parts.forEach(Display::discard));
        nearby.clear();
    }
}
