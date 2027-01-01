package com.sandrone.cs2ai;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.IntegerProperty;

/** Pick models once at map binding. No mod classes, material NBT or placed mod blocks. */
final class TerminalFittings {
    private TerminalFittings() {}

    record Part(BlockState state, double x, double y, double z, double width, double height, double depth) {}

    static Map<String, List<Part>> parse(JsonObject scenes) {
        var result = new LinkedHashMap<String, List<Part>>();
        int total = 0;
        for (var scene : scenes.entrySet()) {
            var parts = new ArrayList<Part>();
            int budget = 0;
            for (var entry : scene.getValue().getAsJsonArray()) {
                if (entry.isJsonArray()) {
                    parts.add(read(entry.getAsJsonArray(), false, null));
                    budget++;
                } else {
                    var style = entry.getAsJsonObject();
                    String facing = style.has("facing") ? style.get("facing").getAsString() : null;
                    Part model = read(style.getAsJsonArray("model"), true, facing);
                    if (model != null && style.has("form")) model = select(model, style.get("form").getAsInt());
                    var fallback = style.getAsJsonArray("fallback");
                    // Count the larger alternative even on a fully modded server.
                    budget += Math.max(1, fallback.size());
                    if (model != null) parts.add(model);
                    for (var row : fallback) {
                        var plain = read(row.getAsJsonArray(), false, null);
                        if (model == null) parts.add(plain);
                    }
                }
                if (budget > 96) throw new IllegalArgumentException("终点站局部布景过多");
            }
            total += budget;
            if (total > 640) throw new IllegalArgumentException("终点站布景总数过多");
            if (!parts.isEmpty()) result.put(scene.getKey(), List.copyOf(parts));
        }
        return Collections.unmodifiableMap(result);
    }

    // Yuushya uses the same block for spare jugs and inverted dispenser bottles.
    // If an installed version cannot represent the requested shape, use the
    // vanilla geometry, just as we would when the block is missing.
    private static Part select(Part part, int form) {
        var state = part.state();
        if (!(state.getBlock().getStateDefinition().getProperty("form") instanceof IntegerProperty property)
                || !property.getPossibleValues().contains(form)) return null;
        return new Part(state.setValue(property, form), part.x(), part.y(), part.z(),
                part.width(), part.height(), part.depth());
    }

    private static Part read(JsonArray row, boolean optional, String facing) {
        if (row.size() != 7) throw new IllegalArgumentException("终点站布景格式错误");
        var id = ResourceLocation.parse(row.get(0).getAsString());
        if (optional ? !id.getNamespace().equals("yuushya") && !id.getNamespace().equals("create")
                : !id.getNamespace().equals("minecraft"))
            throw new IllegalArgumentException("终点站布景来源无效 " + id);
        double[] a = new double[6];
        for (int i = 0; i < a.length; i++) {
            int n = row.get(i + 1).getAsInt();
            if (i < 3 ? n < -256 || n > 256 : n < 1 || n > 128)
                throw new IllegalArgumentException("终点站布景尺寸超出范围");
            a[i] = n / 16.0;
        }
        var direction = facing == null ? null : Direction.byName(facing);
        if (facing != null && (direction == null || direction.getAxis().isVertical()))
            throw new IllegalArgumentException("终点站布景朝向无效 " + facing);
        var block = BuiltInRegistries.BLOCK.getOptional(id);
        if (block.isEmpty() && optional) return null;
        var state = block.orElseThrow().defaultBlockState();
        if (optional && (state.hasBlockEntity() || state.getRenderShape() != RenderShape.MODEL)) return null;
        if (direction != null) {
            var property = BlockStateProperties.HORIZONTAL_FACING;
            if (!state.hasProperty(property)) return null;
            state = state.setValue(property, direction);
        }
        return new Part(state, a[0], a[1], a[2], a[3], a[4], a[5]);
    }
}
