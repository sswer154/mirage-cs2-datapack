package com.sandrone.cs2ai;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

final class RegionEditor {
    private static final String TOOL = "cs2_region_editor";
    private static final String PREVIEW_TOOL = "cs2_map_preview";
    private final Map<UUID, Selection> selections = new HashMap<>();

    private record Selection(ResourceKey<Level> level, BlockPos first, BlockPos second, int token) {}
    private record Access(Method snapshot, Method preview, Method add, Method permission) {}

    private static final class Bridge {
        static final Access ACCESS = find();

        private static Access find() {
            if (!net.neoforged.fml.ModList.get().isLoaded("cs2shop")) return null;
            try {
                var type = Class.forName("com.sandrone.cs2shop.RegionEditorAccess");
                return new Access(type.getMethod("snapshot", ServerPlayer.class),
                        type.getMethod("preview", ServerPlayer.class, String.class),
                        type.getMethod("add", ServerPlayer.class, String.class, String.class, boolean.class,
                                BlockPos.class, BlockPos.class), type.getMethod("canEdit", ServerPlayer.class));
            } catch (ReflectiveOperationException | LinkageError unavailable) {
                return null;
            }
        }
    }

    void register() {
        var bus = NeoForge.EVENT_BUS;
        bus.addListener(this::commands);
        bus.addListener(this::clickBlock);
        bus.addListener(this::clickAir);
        bus.addListener((PlayerEvent.PlayerLoggedOutEvent event) -> selections.remove(event.getEntity().getUUID()));
        bus.addListener((PlayerEvent.PlayerChangedDimensionEvent event) -> selections.remove(event.getEntity().getUUID()));
        bus.addListener((ServerStoppingEvent event) -> selections.clear());
    }

    private void commands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("cs2region").requires(source -> source.hasPermission(2))
                .then(Commands.literal("tool").executes(ctx -> give(ctx.getSource().getPlayerOrException(), false)))
                .then(Commands.literal("preview").executes(ctx -> give(ctx.getSource().getPlayerOrException(), true))));
    }

    private static int give(ServerPlayer player, boolean preview) {
        if (snapshot(player) == null) return 0;
        player.getInventory().placeItemBackInInventory(toolStack(preview));
        return 1;
    }

    static ItemStack toolStack(boolean preview) {
        var stack = new ItemStack(preview ? Items.PAPER : Items.BLAZE_ROD);
        var tag = new CompoundTag();
        tag.putBoolean(preview ? PREVIEW_TOOL : TOOL, true);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        stack.set(DataComponents.CUSTOM_NAME, Component.literal(preview ? "CS2 地图预览工具" : "CS2 区域选择工具"));
        return stack;
    }

    private static boolean tool(ItemStack stack) {
        var tag = stack.get(DataComponents.CUSTOM_DATA);
        return stack.is(Items.BLAZE_ROD) && tag != null && tag.copyTag().getBoolean(TOOL);
    }

    static boolean previewTool(ItemStack stack) {
        var tag = stack.get(DataComponents.CUSTOM_DATA);
        return stack.is(Items.PAPER) && tag != null && tag.copyTag().getBoolean(PREVIEW_TOOL);
    }

    private void clickBlock(PlayerInteractEvent.RightClickBlock event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || event.getHand() != InteractionHand.MAIN_HAND
                || !(tool(event.getItemStack()) || previewTool(event.getItemStack())) || !canEdit(player)) return;
        event.setCancellationResult(InteractionResult.SUCCESS);
        event.setCanceled(true);
        var data = snapshot(player);
        if (data == null) return;
        if (player.isShiftKeyDown() || previewTool(event.getItemStack())) {
            open(player, data);
            return;
        }
        var previous = selections.get(player.getUUID());
        var point = event.getPos().immutable();
        var level = player.serverLevel().dimension();
        boolean newSelection = previous == null || previous.level() != level || previous.second() != null;
        var selection = newSelection ? new Selection(level, point, null, 0)
                : new Selection(level, previous.first(), point, player.getRandom().nextInt(1, Integer.MAX_VALUE));
        selections.put(player.getUUID(), selection);
        say(player, newSelection ? "已选第一个角，右键选择对角。" : "区域已选定，蹲下右键打开编辑器。");
    }

    private void clickAir(PlayerInteractEvent.RightClickItem event) {
        if (event.getEntity() instanceof ServerPlayer player && event.getHand() == InteractionHand.MAIN_HAND
                && (previewTool(event.getItemStack()) || tool(event.getItemStack()) && player.isShiftKeyDown()) && canEdit(player)) {
            event.setCanceled(true);
            var data = snapshot(player);
            if (data != null) open(player, data);
        }
    }

    private void open(ServerPlayer player, CompoundTag data) {
        if (player.connection == null || !NetworkRegistry.hasChannel(player.connection, RegionEditorWire.Open.TYPE.id())) {
            say(player, "请安装支持地图编辑的 CS2 AI 客户端。");
            return;
        }
        var selected = selections.get(player.getUUID());
        data.putBoolean("preview_only", previewTool(player.getMainHandItem()));
        if (!data.getBoolean("preview_only") && selected != null && selected.second() != null && selected.level() == player.serverLevel().dimension()) {
            data.putInt("token", selected.token());
            data.putLong("first", selected.first().asLong());
            data.putLong("second", selected.second().asLong());
        }
        PacketDistributor.sendToPlayer(player, new RegionEditorWire.Open(data));
    }

    void preview(ServerPlayer player, String map) {
        if (Bridge.ACCESS == null || !(tool(player.getMainHandItem()) || previewTool(player.getMainHandItem())) || player.connection == null
                || !NetworkRegistry.hasChannel(player.connection, RegionEditorWire.Open.TYPE.id())) return;
        try {
            var preview = (CompoundTag) Bridge.ACCESS.preview().invoke(null, player, map);
            if (preview == null) return;
            addBotPreview(player, map, preview);
            PacketDistributor.sendToPlayer(player, new RegionEditorWire.Open(preview));
        } catch (ReflectiveOperationException error) {
            com.mojang.logging.LogUtils.getLogger().warn("Could not preview map regions", error);
        }
    }

    private static void addBotPreview(ServerPlayer player, String map, CompoundTag preview) {
        var boxes = preview.getList("boxes", net.minecraft.nbt.Tag.TAG_COMPOUND);
        var segments = new net.minecraft.nbt.ListTag();
        var placements = player.server.getCommandStorage().get(BotAuthoring.STORAGE).getCompound("placements");
        String dimension = preview.getString("preview_dimension");
        for (String id : placements.getAllKeys().stream().sorted().toList()) {
            var placement = placements.getCompound(id);
            if (!map.equals(placement.getString("map"))) continue;
            for (String kind : java.util.List.of("spawns", "path")) {
                net.minecraft.world.phys.Vec3 previous = null;
                for (var value : placement.getList(kind, net.minecraft.nbt.Tag.TAG_COMPOUND)) {
                    if (boxes.size() >= 1024) break;
                    var row = (CompoundTag) value;
                    if (!dimension.equals(row.getString("dimension"))) {
                        previous = null;
                        continue;
                    }
                    var point = net.minecraft.world.phys.Vec3.atBottomCenterOf(BlockPos.of(row.getLong("pos"))).add(0, .12, 0);
                    boolean spawn = kind.equals("spawns");
                    var marker = new CompoundTag();
                    marker.putDouble("x", point.x - .16);
                    marker.putDouble("y", point.y);
                    marker.putDouble("z", point.z - .16);
                    marker.putDouble("endX", point.x + .16);
                    marker.putDouble("endY", point.y + .3);
                    marker.putDouble("endZ", point.z + .16);
                    marker.putInt("role", spawn ? 4 : 5);
                    boxes.add(marker);
                    var from = spawn ? point : previous;
                    var to = spawn ? point.add(net.minecraft.world.phys.Vec3.directionFromRotation(0, row.getFloat("yaw")).scale(.7)) : point;
                    if (from != null && from.distanceToSqr(to) > 0) {
                        var segment = new CompoundTag();
                        segment.putDouble("x", from.x);
                        segment.putDouble("y", from.y);
                        segment.putDouble("z", from.z);
                        segment.putDouble("endX", to.x);
                        segment.putDouble("endY", to.y);
                        segment.putDouble("endZ", to.z);
                        segment.putBoolean("spawn", spawn);
                        segments.add(segment);
                    }
                    previous = point;
                }
            }
        }
        preview.put("boxes", boxes);
        preview.put("segments", segments);
    }

    void save(ServerPlayer player, RegionEditorWire.Save request) {
        var selected = selections.get(player.getUUID());
        if (selected == null || selected.second() == null || selected.token() != request.revision()
                || selected.level() != player.serverLevel().dimension() || !tool(player.getMainHandItem())
                || Bridge.ACCESS == null) return;
        try {
            boolean saved = (boolean) Bridge.ACCESS.add().invoke(null, player, request.map(), request.name().strip(),
                    request.boundary(), selected.first(), selected.second());
            if (saved) {
                selections.remove(player.getUUID());
                var refresh = snapshot(player);
                if (refresh != null) open(player, refresh);
            }
            say(player, saved ? "地图区域已保存。" : "保存失败，请检查地图、权限、区域名称和数量。");
        } catch (ReflectiveOperationException error) {
            com.mojang.logging.LogUtils.getLogger().warn("Could not save a map region", error);
            say(player, "地图区域无法保存，请检查服务端日志。");
        }
    }

    static CompoundTag mapPreview(ServerPlayer player, String key) {
        if (Bridge.ACCESS == null) return null;
        try {
            return (CompoundTag) Bridge.ACCESS.preview().invoke(null, player, key);
        } catch (ReflectiveOperationException error) {
            com.mojang.logging.LogUtils.getLogger().warn("Could not read editable map regions", error);
            return null;
        }
    }

    static boolean canEdit(ServerPlayer player) {
        if (Bridge.ACCESS == null) return false;
        try {
            return (boolean) Bridge.ACCESS.permission().invoke(null, player);
        } catch (ReflectiveOperationException unavailable) {
            return false;
        }
    }

    static CompoundTag snapshot(ServerPlayer player) {
        if (Bridge.ACCESS == null) {
            say(player, "服务器缺少支持区域编辑的 CS2 商店模组。");
            return null;
        }
        try {
            var result = (CompoundTag) Bridge.ACCESS.snapshot().invoke(null, player);
            if (result == null) say(player, "仅有地图编辑权限的玩家可在未开赛时操作。");
            return result;
        } catch (ReflectiveOperationException error) {
            com.mojang.logging.LogUtils.getLogger().warn("Could not open the map region editor", error);
            return null;
        }
    }

    private static final java.util.Map<ServerPlayer,String> FEEDBACK = new java.util.WeakHashMap<>();

    static String feedback(ServerPlayer player) {
        String message = FEEDBACK.remove(player);
        return message == null ? "" : message;
    }

    static void say(ServerPlayer player, String message) {
        FEEDBACK.put(player,message);
        player.displayClientMessage(Component.literal(message), true);
    }
}
