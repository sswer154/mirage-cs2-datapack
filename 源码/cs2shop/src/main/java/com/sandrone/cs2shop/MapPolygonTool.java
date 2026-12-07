package com.sandrone.cs2shop;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

final class MapPolygonTool {
    private static final Map<ServerPlayer, Draft> DRAFTS = new WeakHashMap<>();
    private static final double EPS = 1e-7;
    private record Draft(String key, int index, LobbyMaps.Point point, java.util.UUID token, List<Vec3> nodes) {}

    static int give(ServerPlayer player, String key, int index, LobbyMaps.Point point) {
        if (!LobbyMapEditor.canEdit(player)) return LobbyMapEditor.denied(player);
        var token = java.util.UUID.randomUUID();
        var stack = new ItemStack(Items.BLAZE_ROD);
        var tag = new CompoundTag();
        tag.putUUID("cs2_point_polygon", token);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        stack.set(DataComponents.CUSTOM_NAME, Component.literal("包点描边工具"));
        DRAFTS.put(player, new Draft(key, index, point, token, new ArrayList<>()));
        player.closeContainer();
        player.getInventory().placeItemBackInInventory(stack);
        return LobbyMaps.reply(player.createCommandSourceStack(),
                "右键添加或删除已选顶点。蹲下右键闭合，蹲下滚轮切换包点。", 1);
    }

    static void click(PlayerInteractEvent.RightClickBlock event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || event.getHand() != InteractionHand.MAIN_HAND) return;
        var draft = current(player, event.getItemStack());
        if (draft == null) return;
        event.setCancellationResult(InteractionResult.SUCCESS);
        event.setCanceled(true);
        if (!draft.point.dimension().equals(player.serverLevel().dimension().location().toString())) {
            say(player, "请回到包点所在维度。");
            return;
        }
        if (player.isShiftKeyDown()) {
            save(player, draft);
            return;
        }
        var hit = event.getHitVec().getLocation();
        var vertex = new Vec3(Math.rint(hit.x * 4) / 4, hit.y, Math.rint(hit.z * 4) / 4);
        if (draft.nodes.size() >= 32 || Math.abs(vertex.x - draft.point.x()) > 64
                || Math.abs(vertex.y - draft.point.y()) > 60 || Math.abs(vertex.z - draft.point.z()) > 64) {
            say(player, "最多 32 个顶点，每个顶点须靠近原包点。");
            return;
        }
        if (draft.nodes.removeIf(p -> p.x == vertex.x && p.z == vertex.z)) {
            outline(player, draft.nodes, false);
            say(player, "已移除命中的草稿顶点，剩余 " + draft.nodes.size() + " 点。");
            return;
        }
        if (draft.nodes.isEmpty() && removeSavedVertex(player, draft, vertex)) return;
        draft.nodes.add(vertex);
        outline(player, draft.nodes, false);
        say(player, "已选 " + draft.nodes.size() + " 个顶点。");
    }

    static void air(PlayerInteractEvent.RightClickItem event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || event.getHand() != InteractionHand.MAIN_HAND
                || !player.isShiftKeyDown()) return;
        var draft = current(player, event.getItemStack());
        if (draft == null) return;
        event.setCanceled(true);
        if (!draft.nodes.isEmpty()) draft.nodes.removeLast();
        outline(player, draft.nodes, false);
        say(player, "已撤销，剩余 " + draft.nodes.size() + " 点。");
    }

    static boolean cycle(ServerPlayer player, int direction) {
        var draft = current(player, player.getMainHandItem());
        if (draft == null) return false;
        var map = LobbyMaps.all(player.server).get(draft.key);
        if (map == null) return false;
        var indexes = java.util.stream.IntStream.range(0, map.points().size())
                .filter(i -> map.points().get(i).role().matches("site_[ab]")).boxed().toList();
        if (indexes.isEmpty()) return false;
        int index = indexes.get(Math.floorMod(indexes.indexOf(draft.index) + direction, indexes.size()));
        var point = map.points().get(index);
        DRAFTS.put(player, new Draft(draft.key, index, point, draft.token, new ArrayList<>()));
        say(player, "已选择 " + point.role() + " · 点位 " + (index + 1));
        return true;
    }

    static void heldPreview(ServerPlayer player) {
        if (LobbyMenu.state(player.server) == 8) return;
        var draft = current(player, player.getMainHandItem());
        if (draft == null) return;
        var map = LobbyMaps.all(player.server).get(draft.key);
        if (map == null) return;
        var scoped = LobbyMaps.forMode(map, LobbyMenu.Mode.BOMB, LobbyMenu.submode(player.server));
        scoped.points().stream().filter(point -> point.role().matches("site_[ab]")
                && point.level(player.server) == player.serverLevel()
                && player.distanceToSqr(point.x(), point.y(), point.z()) < 96 * 96)
                .limit(8).forEach(point -> MapPointRanges.preview(player, point, false));
        if (draft.point.level(player.server) == player.serverLevel()) outline(player, draft.nodes, false);
    }

    private static boolean removeSavedVertex(ServerPlayer player, Draft draft, Vec3 hit) {
        var range = draft.point.range();
        if (range == null || !range.shape().equals("polygon")) return false;
        var vertices = new ArrayList<>(range.vertices());
        if (!vertices.removeIf(v -> Math.abs(draft.point.x() + v.x() - hit.x) < .24
                && Math.abs(draft.point.z() + v.z() - hit.z) < .24)) return false;
        if (!LobbyMaps.canDelete(player)) {
            say(player, "仅白名单管理员可删除已保存顶点。");
            return true;
        }
        if (!valid(vertices)) {
            say(player, "删除后无法形成有效包点，请重新描边。");
            return true;
        }
        var next = new LobbyMaps.PointRange("polygon", range.x(), range.y(), range.z(), range.offsetY(), vertices);
        if (MapPointRanges.set(player, draft.key, draft.index, draft.point, next) == 1) {
            DRAFTS.put(player, new Draft(draft.key, draft.index, draft.point.withRange(next), draft.token, new ArrayList<>()));
            say(player, "已删除命中的保存顶点。");
        }
        return true;
    }

    private static Draft current(ServerPlayer player, ItemStack stack) {
        if (!LobbyMapEditor.canEdit(player) || !stack.is(Items.BLAZE_ROD)) return null;
        var data = stack.get(DataComponents.CUSTOM_DATA);
        var draft = DRAFTS.get(player);
        if (data == null || draft == null) return null;
        var tag = data.copyTag();
        return tag.hasUUID("cs2_point_polygon") && draft.token.equals(tag.getUUID("cs2_point_polygon")) ? draft : null;
    }

    private static void save(ServerPlayer player, Draft draft) {
        var vertices = draft.nodes.stream().map(node -> new LobbyMaps.Vertex(node.x - draft.point.x(), node.z - draft.point.z())).toList();
        if (!valid(vertices)) {
            say(player, "需要 3–32 个顶点，边线不能交叉或重叠。");
            return;
        }
        double minY = draft.nodes.stream().mapToDouble(Vec3::y).min().orElseThrow();
        double maxY = draft.nodes.stream().mapToDouble(Vec3::y).max().orElseThrow() + 3;
        double x = Math.max(.25, vertices.stream().mapToDouble(v -> Math.abs(v.x())).max().orElseThrow());
        double z = Math.max(.25, vertices.stream().mapToDouble(v -> Math.abs(v.z())).max().orElseThrow());
        var range = new LobbyMaps.PointRange("polygon", x, (maxY - minY) / 2, z,
                (minY + maxY) / 2 - draft.point.y(), vertices);
        if (MapPointRanges.set(player, draft.key, draft.index, draft.point, range) != 1) return;
        DRAFTS.put(player, new Draft(draft.key, draft.index, draft.point.withRange(range), draft.token, new ArrayList<>()));
        MapPointRanges.preview(player, draft.point.withRange(range));
    }

    static boolean valid(List<LobbyMaps.Vertex> vertices) {
        int n = vertices.size();
        if (n < 3 || n > 32 || vertices.stream().distinct().count() != n) return false;
        double area = 0;
        for (int i = 0; i < n; i++) {
            var a = vertices.get(i);
            var b = vertices.get((i + 1) % n);
            if (!Double.isFinite(a.x()) || !Double.isFinite(a.z()) || Math.abs(a.x()) > 64 || Math.abs(a.z()) > 64) return false;
            area += a.x() * b.z() - b.x() * a.z();
            var prior = vertices.get(Math.floorMod(i - 1, n));
            if (onSegment(prior, a, b) || onSegment(a, b, prior)) return false;
            for (int j = i + 2; j < n; j++) {
                if (i == 0 && j == n - 1) continue;
                var c = vertices.get(j);
                var d = vertices.get((j + 1) % n);
                if (intersects(a, b, c, d)) return false;
            }
        }
        return Math.abs(area) > EPS;
    }

    static boolean contains(List<LobbyMaps.Vertex> vertices, double x, double z) {
        boolean inside = false;
        var point = new LobbyMaps.Vertex(x, z);
        for (int i = 0, j = vertices.size() - 1; i < vertices.size(); j = i++) {
            var a = vertices.get(j);
            var b = vertices.get(i);
            if (onSegment(a, b, point)) return true;
            if ((a.z() > z) != (b.z() > z) && x < (b.x() - a.x()) * (z - a.z()) / (b.z() - a.z()) + a.x()) inside = !inside;
        }
        return inside;
    }

    private static double cross(LobbyMaps.Vertex a, LobbyMaps.Vertex b, LobbyMaps.Vertex p) {
        return (b.x() - a.x()) * (p.z() - a.z()) - (b.z() - a.z()) * (p.x() - a.x());
    }

    private static boolean onSegment(LobbyMaps.Vertex a, LobbyMaps.Vertex b, LobbyMaps.Vertex p) {
        return Math.abs(cross(a, b, p)) <= EPS
                && p.x() >= Math.min(a.x(), b.x()) - EPS && p.x() <= Math.max(a.x(), b.x()) + EPS
                && p.z() >= Math.min(a.z(), b.z()) - EPS && p.z() <= Math.max(a.z(), b.z()) + EPS;
    }

    private static boolean intersects(LobbyMaps.Vertex a, LobbyMaps.Vertex b, LobbyMaps.Vertex c, LobbyMaps.Vertex d) {
        if (onSegment(a, b, c) || onSegment(a, b, d) || onSegment(c, d, a) || onSegment(c, d, b)) return true;
        return cross(a, b, c) * cross(a, b, d) < 0 && cross(c, d, a) * cross(c, d, b) < 0;
    }

    static void outline(ServerPlayer player, List<Vec3> nodes, boolean closed) {
        for (int i = 1; i < nodes.size(); i++) line(player, nodes.get(i - 1), nodes.get(i));
        if (closed && nodes.size() > 2) line(player, nodes.getLast(), nodes.getFirst());
    }

    static void line(ServerPlayer player, Vec3 start, Vec3 end) {
        int count = Math.clamp((int)(start.distanceTo(end) * 2), 1, 40);
        for (int i = 0; i <= count; i++) {
            var p = start.lerp(end, (double)i / count);
            player.serverLevel().sendParticles(player, ParticleTypes.END_ROD, true, p.x, p.y + .06, p.z, 1, 0, 0, 0, 0);
        }
    }

    private static void say(ServerPlayer player, String message) {
        player.displayClientMessage(Component.literal(message), true);
    }
}