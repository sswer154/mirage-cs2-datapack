package com.sandrone.cs2ai;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

final class InteractionAuthoring {
    private static final String TOOL = "cs2_interaction_editor";
    private final Map<UUID, Draft> editors = new HashMap<>();
    private static final class Draft {
        String map = "";
        String dimension = "";
        BlockPos point;
        int token;
    }

    void register() {
        var bus = NeoForge.EVENT_BUS;
        bus.addListener(this::toolCommand);
        bus.addListener(this::block);
        bus.addListener(this::air);
        bus.addListener((PlayerEvent.PlayerLoggedOutEvent event) -> editors.remove(event.getEntity().getUUID()));
        bus.addListener((PlayerEvent.PlayerChangedDimensionEvent event) -> editors.remove(event.getEntity().getUUID()));
        bus.addListener((ServerStoppingEvent event) -> editors.clear());
    }

    private void toolCommand(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("cs2interaction").requires(source -> source.hasPermission(2))
                .then(Commands.literal("tool").executes(context -> {
                    var player = context.getSource().getPlayerOrException();
                    if (!RegionEditor.canEdit(player)) return 0;
                    player.getInventory().placeItemBackInInventory(toolStack());
                    return 1;
                })));
    }

    static ItemStack toolStack() {
        var item = new ItemStack(Items.TRIPWIRE_HOOK);
        var mark = new CompoundTag();
        mark.putBoolean(TOOL, true);
        item.set(DataComponents.CUSTOM_DATA, CustomData.of(mark));
        item.set(DataComponents.CUSTOM_NAME, Component.literal("CS2 玩家交互工具"));
        return item;
    }

    private static boolean tool(ItemStack item) {
        var tag = item.get(DataComponents.CUSTOM_DATA);
        return item.is(Items.TRIPWIRE_HOOK) && tag != null && tag.copyTag().getBoolean(TOOL);
    }

    private void block(PlayerInteractEvent.RightClickBlock event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || event.getHand() != InteractionHand.MAIN_HAND
                || !tool(event.getItemStack()) || !RegionEditor.canEdit(player)) return;
        event.setCancellationResult(InteractionResult.SUCCESS);
        event.setCanceled(true);
        var draft = editors.computeIfAbsent(player.getUUID(), key -> new Draft());
        if (player.isShiftKeyDown()) open(player, draft);
        else {
            draft.point = event.getPos().immutable();
            draft.dimension = player.serverLevel().dimension().location().toString();
            RegionEditor.say(player, "已选交互点，蹲下右键配置。");
        }
    }

    private void air(PlayerInteractEvent.RightClickItem event) {
        if (event.getEntity() instanceof ServerPlayer player && event.getHand() == InteractionHand.MAIN_HAND
                && tool(event.getItemStack()) && player.isShiftKeyDown() && RegionEditor.canEdit(player)) {
            event.setCanceled(true);
            open(player, editors.computeIfAbsent(player.getUUID(), key -> new Draft()));
        }
    }

    private void open(ServerPlayer player, Draft draft) {
        open(player, draft, "", null);
    }

    private void open(ServerPlayer player, Draft draft, String message, InteractionWire.Edit retained) {
        var result = RegionEditor.snapshot(player);
        if (result == null) return;
        if (player.connection == null || !NetworkRegistry.hasChannel(player.connection, InteractionWire.Open.TYPE.id())) {
            RegionEditor.say(player, "请安装支持玩家交互编辑的 CS2 AI 客户端。");
            return;
        }
        draft.token = player.getRandom().nextInt(1, Integer.MAX_VALUE);
        result.putInt("token", draft.token);
        result.putString("map", draft.map);
        if (draft.point != null) result.putLong("point", draft.point.asLong());
        var regionData = draft.map.isEmpty() ? null : RegionEditor.mapPreview(player, draft.map);
        var regions = new ListTag();
        if (regionData != null) {
            for (var value : regionData.getList("boxes", Tag.TAG_COMPOUND)) {
                var row = (CompoundTag) value;
                if (row.contains("region_id")) regions.add(row);
            }
        }
        result.put("regions", regions);
        result.put("groups", groups(player, draft.map));
        result.putString("message", message);
        if (retained != null) {
            result.putString("draft_name", retained.name());
            result.putString("draft_target", retained.target());
            result.putString("draft_group", retained.group());
            result.putInt("draft_action", retained.action());
        }
        PacketDistributor.sendToPlayer(player, new InteractionWire.Open(result));
    }

    private static ListTag groups(ServerPlayer player, String map) {
        var all = player.server.getCommandStorage().get(BotAuthoring.STORAGE).getCompound("groups");
        var rows = new ListTag();
        all.getAllKeys().stream().sorted().forEach(id -> {
            var value = all.getCompound(id);
            if (!map.equals(value.getString("map"))) return;
            var row = value.copy();
            row.putString("id", id);
            rows.add(row);
        });
        return rows;
    }

    void edit(ServerPlayer player, InteractionWire.Edit request) {
        var draft = editors.get(player.getUUID());
        if (draft == null || draft.token != request.token() || !tool(player.getMainHandItem())
                || !RegionEditor.canEdit(player)) return;
        draft.token = 0;
        var map = RegionEditor.mapPreview(player, request.map());
        if (map == null) {
            open(player, draft, "请选择仍存在的地图。", request.action() == 0 ? null : request);
            return;
        }
        draft.map = request.map();
        if (request.action() == 0) {
            open(player, draft);
            return;
        }
        String error = save(player, draft, request, map);
        if (error.isEmpty()) open(player, draft, "已保存交互布置 " + request.name().strip() + "。", null);
        else open(player, draft, error, request);
    }

    private static String save(ServerPlayer player, Draft draft, InteractionWire.Edit request, CompoundTag map) {
        String name = request.name().strip();
        boolean evacuation = request.action() == 2;
        boolean task = request.action() == 3;
        boolean door = request.action() == 4;
        boolean point = request.target().isEmpty();
        if ((request.action() != 1 && !evacuation && !task && !door) || name.isBlank() || name.codePoints().anyMatch(Character::isISOControl)) {
            return "请填写有效的交互名称。";
        }
        var regions = ExpeditionRun.runtimeRegions(player.server, draft.map);
        if (regions == null) return "请先启用合作 PvE 的地图探索子模式，再保存交互。";
        if (!point && !regions.contains(request.target())) return "区域已失效，请刷新后重选。";
        if (door) {
            if (!point || draft.point == null || !player.serverLevel().hasChunkAt(draft.point)
                    || !draft.dimension.equals(player.level().dimension().location().toString())) return "请在本维度选中门的单点。";
            var block = player.level().getBlockState(draft.point).getBlock();
            if (!(block instanceof net.minecraft.world.level.block.DoorBlock)
                    && !(block instanceof net.minecraft.world.level.block.TrapDoorBlock)) return "请直接选中门或活板门。";
        }
        if (point ? evacuation || draft.point == null
                : map.getList("boxes", Tag.TAG_COMPOUND).stream().map(t -> (CompoundTag)t)
                        .noneMatch(row -> request.target().equals(row.getString("region_id")))) {
            return "请选择有效区域，或重新绑定一个交互点。";
        }
        if (!evacuation && !task && !door && groups(player, draft.map).stream().map(t -> (CompoundTag)t)
                .noneMatch(row -> request.group().equals(row.getString("id")))) {
            return "请先为当前地图创建并选择一个小队。";
        }
        var root = player.server.getCommandStorage().get(BotAuthoring.STORAGE).copy();
        var records = root.getCompound("interactions");
        if (records.size() >= 256 || records.getAllKeys().stream().map(records::getCompound)
                .anyMatch(row -> draft.map.equals(row.getString("map")) && name.equals(row.getString("name")))) {
            return "交互名称重复或数量已达上限。";
        }
        var row = new CompoundTag();
        row.putString("map", draft.map);
        row.putString("name", name);
        row.putString("action", evacuation ? "evacuate" : task ? "update_task" : door ? "open_door" : "activate_group");
        row.putString("group", request.action() == 1 ? request.group() : "");
        if (!evacuation) row.putString("event", point ? "click" : "enter");
        if (point) {
            row.putLong("point", draft.point.asLong());
            row.putString("dimension", draft.dimension);
        } else row.putString("region", request.target());
        String id = UUID.randomUUID().toString();
        records.put(id, row);
        root.put("interactions", records);
        ExpeditionPlan.writeInteraction(root, draft.map, id, row);
        player.server.getCommandStorage().set(BotAuthoring.STORAGE, root);
        return "";
    }
}
