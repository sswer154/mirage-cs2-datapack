package com.sandrone.cs2shop;

import java.io.IOException;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

final class MapBoundaryTool {
    private static final String TOOL = "cs2_map_boundary";
    private static final Map<ServerPlayer, Draft> DRAFTS = new WeakHashMap<>();
    private record Draft(String map, UUID token, BlockPos first, String dimension) {}

    static void register(RegisterCommandsEvent event) {
        var root = Commands.literal("cs2maptool");
        for (int direction : new int[]{-1, 1}) root.then(Commands.literal(direction < 0 ? "previous" : "next").executes(ctx -> {
            var player = ctx.getSource().getPlayerOrException();
            if (!player.isShiftKeyDown() || !LobbyMapEditor.canEdit(player)) return 0;
            return cycle(player, direction) || MapPolygonTool.cycle(player, direction) ? 1 : 0;
        }));
        event.getDispatcher().register(root);
    }

    static int give(ServerPlayer player, String map) {
        if (!LobbyMapEditor.canEdit(player)) return LobbyMapEditor.denied(player);
        UUID token = UUID.randomUUID();
        var stack = new ItemStack(Items.GOLDEN_HOE);
        var tag = new CompoundTag();
        tag.putUUID(TOOL, token);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        stack.set(DataComponents.CUSTOM_NAME, Component.literal("地图范围选点工具"));
        DRAFTS.put(player, new Draft(map, token, null, ""));
        player.closeContainer();
        player.getInventory().placeItemBackInInventory(stack);
        return say(player, "左键第一点，右键第二点；蹲下滚轮切换地图。", 1);
    }

    static void left(PlayerInteractEvent.LeftClickBlock event) {
        if (!(event.getEntity() instanceof ServerPlayer player)
                || event.getAction() != PlayerInteractEvent.LeftClickBlock.Action.START) return;
        var draft = current(player);
        if (draft == null) return;
        event.setCanceled(true);
        String dimension = player.serverLevel().dimension().location().toString();
        DRAFTS.put(player, new Draft(draft.map, draft.token, event.getPos().immutable(), dimension));
        say(player, draft.map + " 第一角 " + event.getPos().toShortString(), 1);
    }

    static void right(PlayerInteractEvent.RightClickBlock event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || event.getHand() != InteractionHand.MAIN_HAND) return;
        var draft = current(player);
        if (draft == null) return;
        event.setCancellationResult(InteractionResult.SUCCESS);
        event.setCanceled(true);
        var level = player.serverLevel();
        var pos = event.getPos();
        if (draft.first == null || !draft.dimension.equals(level.dimension().location().toString())) {
            say(player, "请先在这个维度左键选择第一点。", 0);
            return;
        }
        var a = draft.first;
        var region = new LobbyMaps.Region("map-boundary", "地图范围", draft.dimension, true,
                Math.min(a.getX(),pos.getX()), Math.min(a.getY(),pos.getY()), Math.min(a.getZ(),pos.getZ()),
                Math.max(a.getX(),pos.getX()), Math.max(a.getY(),pos.getY()), Math.max(a.getZ(),pos.getZ()));
        String map = save(player, draft.map, region);
        if (map != null) DRAFTS.put(player, new Draft(map, draft.token, null, ""));
    }

    static String save(ServerPlayer player, String map, LobbyMaps.Region region) {
        try {
            String result = LobbyMaps.saveBoundary(player, map, region);
            if (result != null) say(player, result + " · 范围 " + (region.maxX() - region.minX() + 1) + "×"
                    + (region.maxY() - region.minY() + 1) + "×" + (region.maxZ() - region.minZ() + 1), 1);
            return result;
        } catch (IOException | IllegalArgumentException rejected) {
            say(player, "未保存范围：" + rejected.getMessage(), 0);
            return null;
        }
    }

    private static boolean cycle(ServerPlayer player, int direction) {
        var draft = current(player);
        if (draft == null) return false;
        var maps = LobbyMaps.all(player.server).keySet().stream().sorted().toList();
        if (maps.isEmpty()) return false;
        String next = maps.get(Math.floorMod(maps.indexOf(draft.map) + direction, maps.size()));
        DRAFTS.put(player, new Draft(next, draft.token, null, ""));
        say(player, "已选择地图 " + next, 1);
        return true;
    }

    static void heldPreview(ServerPlayer player) {
        var draft = current(player);
        if (draft == null) return;
        var map = LobbyMaps.all(player.server).get(draft.map);
        if (map == null) return;
        var r = LobbyMaps.boundary(map);
        if (r == null || !r.dimension().equals(player.serverLevel().dimension().location().toString())) return;
        double x = r.minX(), y = r.minY(), z = r.minZ(), X = r.maxX()+1d, Y = r.maxY()+1d, Z = r.maxZ()+1d;
        var floor = java.util.List.of(new Vec3(x,y,z),new Vec3(X,y,z),new Vec3(X,y,Z),new Vec3(x,y,Z));
        var ceiling = floor.stream().map(v -> new Vec3(v.x,Y,v.z)).toList();
        MapPolygonTool.outline(player, floor, true);
        MapPolygonTool.outline(player, ceiling, true);
        for (int i=0;i<4;i++) MapPolygonTool.line(player, floor.get(i),ceiling.get(i));
    }

    private static Draft current(ServerPlayer player) {
        if (!LobbyMapEditor.canEdit(player)) return null;
        var draft = DRAFTS.get(player);
        var data = player.getMainHandItem().get(DataComponents.CUSTOM_DATA);
        if (draft == null || data == null) return null;
        var tag = data.copyTag();
        return tag.hasUUID(TOOL) && tag.getUUID(TOOL).equals(draft.token) ? draft : null;
    }

    private static int say(ServerPlayer player, String text, int result) {
        player.displayClientMessage(Component.literal(text), true);
        return result;
    }
}
