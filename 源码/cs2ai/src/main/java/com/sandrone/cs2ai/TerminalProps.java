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
import net.minecraft.world.level.block.state.BlockState;

/** Visual shells only. No inventory, collision, saved entities, equipment or drops. */
final class TerminalProps {
    private final TerminalRun run;
    private final ServerLevel level;
    private final Map<String, List<Display.BlockDisplay>> nearby = new HashMap<>();

    private final java.util.Set<String> keys = new java.util.LinkedHashSet<>();

    TerminalProps(TerminalRun run) {
        this.run = run;
        level = run.level;
        keys.addAll(List.of("body", "key1", "key2", "pier_key"));
        keys.addAll(TerminalBriefing.DESKS);
        keys.addAll(run.site.fittings.keySet());
    }

    void tick() {
        for (var key : keys) {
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
            for (var shape : run.site.fittings.getOrDefault(key, List.of())) {
                part(parts, p, shape.state(), shape.x(), shape.y(), shape.z(),
                        shape.width(), shape.height(), shape.depth());
            }
            switch (key) {
                case "body" -> {
                    // The guaranteed key is at the vest of the seated soldier
                    // beside A. Keep the figure on the porch side of the fence.
                    part(parts, p, Blocks.CYAN_TERRACOTTA, .04, .75, .56, .36, .33, .35);
                    part(parts, p, Blocks.BROWN_TERRACOTTA, .07, .76, .51, .30, .18, .22);
                    part(parts, p, Blocks.CYAN_CONCRETE, -.10, .11, .49, .61, .66, .43);
                    part(parts, p, Blocks.GRAY_CONCRETE, -.04, .28, .40, .48, .43, .20);
                    part(parts, p, Blocks.LIGHT_BLUE_TERRACOTTA, -.19, .25, .40, .15, .41, .37);
                    for (double x : new double[]{-.13, .24}) {
                        part(parts, p, Blocks.GRAY_TERRACOTTA, x, .04, -.31, .25, .24, .88);
                        part(parts, p, Blocks.GRAY_CONCRETE, x, .04, -.47, .24, .31, .22);
                    }
                }
                case "key1", "key2" -> {
                    // RUAF colours. Extend along the road, leaving the search point at the vest.
                    part(parts, p, Blocks.CYAN_TERRACOTTA, -.49, .04, .21, .52, .46, .57);
                    part(parts, p, Blocks.BROWN_TERRACOTTA, -.35, .34, .31, .34, .19, .38);
                    part(parts, p, Blocks.CYAN_CONCRETE, .04, .04, .22, .7, .37, .56);
                    part(parts, p, Blocks.GRAY_CONCRETE, .12, .39, .2, .48, .14, .6);
                    part(parts, p, Blocks.LIGHT_BLUE_TERRACOTTA, .04, .06, .79, .74, .2, .17);
                    for (double z : new double[]{.23, .53})
                        part(parts, p, Blocks.GRAY_TERRACOTTA, .74, .04, z, .79, .25, .24);
                }
                case "note1", "note2", "note3", "note4" -> {
                    for (double z : new double[]{.29, .44, .59})
                        part(parts, p, Blocks.GRAY_CONCRETE, .23, 1.064, z, .49, .01, .035);
                    part(parts, p, Blocks.RED_CONCRETE, .7, 1.064, .73, .13, .01, .11);
                }
                case "diagram", "workshop" -> {
                    part(parts, p, Blocks.LIGHT_BLUE_CONCRETE, .25, 1.065, .18, .24, .02, .51);
                    part(parts, p, Blocks.BIRCH_PLANKS, .48, 1.09, .39, .45, .04, .49);
                    part(parts, p, Blocks.RED_CONCRETE, .53, 1.13, .45, .29, .01, .06);
                }
            }
        }
    }

    private void part(List<Display.BlockDisplay> parts, BlockPos at, Block block,
                      double x, double y, double z, double w, double h, double d) {
        part(parts, at, block.defaultBlockState(), x, y, z, w, h, d);
    }

    private void part(List<Display.BlockDisplay> parts, BlockPos at, BlockState state,
                      double x, double y, double z, double w, double h, double d) {
        var display = new Display.BlockDisplay(EntityType.BLOCK_DISPLAY, level) {
            @Override public boolean shouldBeSaved() { return false; }
        };
        var tag = new CompoundTag();
        tag.put("block_state", NbtUtils.writeBlockState(state));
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
