package com.sandrone.cs2ai;

import com.tacz.guns.api.TimelessAPI;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

final class BotAuthoring {
    private static final String TOOL = "cs2_bot_editor_tool";
    static final ResourceLocation STORAGE = ResourceLocation.fromNamespaceAndPath("cs2ai", "map_authoring");

    record Setup(String name, BotProfile profile, int health, int armor, ResourceLocation weapon,
                 String difficultyId, CompoundTag loadouts, String equipment, String skin, int backpackCapacity) {
        Setup(String name, BotProfile profile, int health, int armor, ResourceLocation weapon) {
            this(name, profile, health, armor, weapon, "", new CompoundTag(), "", "", -1);
        }

        Setup withEquipment(CompoundTag loadouts, String equipment) {
            return new Setup(name, profile, health, armor, weapon, difficultyId, loadouts, equipment, skin, backpackCapacity);
        }
        Setup withSkin(String skin) {
            return new Setup(name, profile, health, armor, weapon, difficultyId, loadouts, equipment, skin, backpackCapacity);
        }
        Setup withBackpackCapacity(int capacity) {
            return new Setup(name, profile, health, armor, weapon, difficultyId, loadouts, equipment, skin, capacity);
        }
        int effectiveCapacity() {
            int capacity = backpackCapacity < 0 ? BotLoadout.defaultCapacity(profile.ordinal()) : backpackCapacity;
            return Math.max(capacity, BotLoadout.occupiedCapacity(loadouts));
        }
        static final int DEFAULT_HEALTH = 20;

        static Setup defaults() {
            return new Setup("默认 Bot", BotProfile.NORMAL, DEFAULT_HEALTH, 0, null);
        }
        static Setup read(CompoundTag data) {
            return new Setup(data.getString("name"), BotProfile.values()[Math.clamp(data.getInt("difficulty"), 0, 3)],
                    data.contains("health", Tag.TAG_ANY_NUMERIC)
                            ? Math.clamp(data.getInt("health"), 1, 1024) : DEFAULT_HEALTH,
                    data.contains("armor_points")
                            ? Math.clamp(data.getInt("armor_points"), 0, 30) : legacyArmor(data.getInt("armor")),
                    data.getString("weapon").isEmpty() ? null : ResourceLocation.tryParse(data.getString("weapon")),
                    data.getString("difficulty_id"), data.getCompound("loadouts").copy(), data.getString("equipment"), data.getString("skin"), data.contains("backpack_capacity", Tag.TAG_INT)
                            ? Math.clamp(data.getInt("backpack_capacity"), 0, BotLoadout.MAX_BACKPACK) : -1);
        }

        static int legacyArmor(int armor) {
            return armor <= 0 ? 0 : armor == 1 ? 11 : 20;
        }
        CompoundTag write() {
            var data = new CompoundTag();
            data.putString("name", name);
            data.putInt("difficulty", profile.ordinal());
            data.putInt("health", health);
            data.putInt("armor_points", armor);
            data.putString("difficulty_id", difficultyId);
            data.put("loadouts", loadouts.copy());
            data.putString("equipment", equipment);
            data.putString("skin", skin);
            if (backpackCapacity >= 0) data.putInt("backpack_capacity", backpackCapacity);
            if (weapon != null) data.putString("weapon", weapon.toString());
            return data;
        }
    }

    @FunctionalInterface
    interface Spawner {
        TrainingBot make(CommandSourceStack source, Vec3 position, Setup setup);
    }

    private static final class Session {
        Setup setup = Setup.defaults();
        TrainingBot preview;
        Setup spawnedSetup;
        TrialReplay replay;
        UUID placement;
        CompoundTag openedPlacement;
        boolean pointsPage;
        PointEdit pointEdit;
        String map = "";
        int token;
        ListTag trialRoute = new ListTag();
        int nextWaypoint;
        int pathDeadline;
        boolean running;
    }

    private record TrialReplay(String dimension, Vec3 start, float yaw, Setup setup, ListTag route, long seed) {}
    private record GroupReplay(String dimension, List<CompoundTag> members, long seed) {}

    private record PointEdit(UUID placement, String kind, int index, boolean insert, CompoundTag baseline) {}

    private static final int MAX_TRIAL_GROUP = 8;
    private final Map<UUID, List<Session>> groupTrials = new HashMap<>();
    private final Map<UUID, GroupReplay> groupReplays = new HashMap<>();
    private final Map<UUID, Session> sessions = new HashMap<>();
    private final Spawner spawner;
    private final java.util.function.Consumer<TrainingBot> skinChanged;

    private final Map<UUID, ExpeditionRun> simulations = new HashMap<>();
    private final Spawner previewSpawner;
    private final BotWork previewWork;

    BotAuthoring(Spawner spawner, java.util.function.Consumer<TrainingBot> skinChanged,
                 Spawner previewSpawner, BotWork previewWork) {
        this.previewSpawner = previewSpawner;
        this.previewWork = previewWork;
        this.spawner = spawner;
        this.skinChanged = skinChanged;
    }

    void register() {
        var bus = NeoForge.EVENT_BUS;
        bus.addListener(this::commands);
        bus.addListener(this::block);
        bus.addListener(this::air);
        bus.addListener(this::entity);
        bus.addListener(this::tick);
        bus.addListener((PlayerEvent.PlayerLoggedOutEvent event) -> removeSession(event.getEntity().getUUID()));
        bus.addListener((PlayerEvent.PlayerChangedDimensionEvent event) -> removeSession(event.getEntity().getUUID()));
        bus.addListener((ServerStoppingEvent event) -> {
            sessions.values().forEach(BotAuthoring::clear);
            sessions.clear();
            groupTrials.values().forEach(group -> group.forEach(BotAuthoring::clear));
            groupTrials.clear();
            simulations.values().forEach(ExpeditionRun::endPreview);
            simulations.clear();
            groupReplays.clear();
        });
    }

    private void commands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("cs2bottools").requires(source -> source.hasPermission(2))
                .executes(ctx -> {
                    var player = ctx.getSource().getPlayerOrException();
                    if (RegionEditor.snapshot(player) == null) return 0;
                    for (var tool : toolStacks()) player.getInventory().placeItemBackInInventory(tool);
                    return 1;
                }).then(Commands.literal("edit").executes(ctx -> {
                    var player = ctx.getSource().getPlayerOrException();
                    if (!RegionEditor.canEdit(player)) return 0;
                    open(player);
                    return 1;
                })));
    }

    static List<ItemStack> toolStacks() {
        return List.of(
                toolStack(1, new ItemStack(Items.CARVED_PUMPKIN), "召唤测试 Bot"),
                toolStack(2, new ItemStack(Items.RECOVERY_COMPASS), "设置 Bot 生成点"),
                toolStack(3, new ItemStack(Items.STICK), "设置 Bot 巡逻路径"));
    }

    private static ItemStack toolStack(int tool, ItemStack stack, String title) {
        var tag = new CompoundTag();
        tag.putInt(TOOL, tool);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        stack.set(DataComponents.CUSTOM_NAME, Component.literal(title));
        if (tool == 1) stack.set(DataComponents.LORE, new net.minecraft.world.item.component.ItemLore(
                List.of(Component.literal("测试实体会在退出服务器时清除；请保存需要保留的布置。"))));
        return stack;
    }

    private static int tool(ItemStack stack) {
        var data = stack.get(DataComponents.CUSTOM_DATA);
        return data == null ? 0 : data.copyTag().getInt(TOOL);
    }

    private void air(PlayerInteractEvent.RightClickItem event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || event.getHand() != InteractionHand.MAIN_HAND
                || tool(event.getItemStack()) != 1 || !player.isShiftKeyDown() || !RegionEditor.canEdit(player)) return;
        event.setCanceled(true);
        open(player);
    }

    private void block(PlayerInteractEvent.RightClickBlock event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || event.getHand() != InteractionHand.MAIN_HAND) return;
        int tool = tool(event.getItemStack());
        if (tool == 0 || !RegionEditor.canEdit(player)) return;
        event.setCancellationResult(InteractionResult.SUCCESS);
        event.setCanceled(true);
        if (tool == 1 && player.isShiftKeyDown()) {
            open(player);
            return;
        }
        var session = sessions.computeIfAbsent(player.getUUID(), key -> new Session());
        var point = event.getPos().relative(event.getFace());
        if (tool == 1) {
            spawn(player, session, Vec3.atBottomCenterOf(point), player.getYRot());
        } else if (session.placement == null || session.map.isBlank()) {
            RegionEditor.say(player, "先选地图，再右键测试 Bot 绑定布置。");
        } else {
            addPoint(player, session, point, tool == 2 ? "spawns" : "path");
        }
    }

    private void entity(PlayerInteractEvent.EntityInteract event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || event.getHand() != InteractionHand.MAIN_HAND
                || !(event.getTarget() instanceof TrainingBot bot) || !bot.getTags().contains("cs2_editor_bot")) return;
        event.setCancellationResult(InteractionResult.SUCCESS);
        event.setCanceled(true);
        if (RegionEditor.snapshot(player) == null) return;
        var session = sessions.get(player.getUUID());
        if (session == null || session.preview != bot) {
            RegionEditor.say(player, "这是另一位编辑者的测试 Bot。");
            return;
        }
        int tool = tool(event.getItemStack());
        if (tool == 2 || tool == 3) {
            if (session.map.isBlank()) {
                RegionEditor.say(player, "先用召唤工具选择地图。");
                return;
            }
            if (session.placement == null) session.placement = UUID.randomUUID();
            RegionEditor.say(player, tool == 2 ? "已绑定，右键地面追加生成点。" : "已绑定，右键地面追加巡逻点。");
        } else {
            open(player);
        }
    }

    private void open(ServerPlayer player) {
        var data = RegionEditor.snapshot(player);
        if (data == null) return;
        if (player.connection == null || !NetworkRegistry.hasChannel(player.connection, BotEditorWire.Open.TYPE.id())) {
            RegionEditor.say(player, "请安装支持 Bot 编辑器的 CS2 AI 客户端。");
            return;
        }
        var session = sessions.computeIfAbsent(player.getUUID(), key -> new Session());
        session.token = player.getRandom().nextInt(1, Integer.MAX_VALUE);
        data.putInt("token", session.token);
        data.putString("map", session.map);
        data.putString("feedback", RegionEditor.feedback(player));
        data.put("setup", session.setup.write());
        data.putInt("backpack_size", session.setup.effectiveCapacity());
        data.putBoolean("can_replay", session.replay != null || groupReplays.containsKey(player.getUUID()));
        var difficulties = player.server.getCommandStorage().get(STORAGE).getCompound("difficulties");
        data.put("difficulties", difficulties.copy());
        data.putString("lobby_difficulty", player.server.getCommandStorage().get(STORAGE).getString("lobby_difficulty"));
        var presets = new ListTag();
        var storage = player.server.getCommandStorage().get(STORAGE);
        var skins = storage.getCompound("skins");
        data.put("skins", skins.copy());
        var selectedSkin = skins.getCompound(session.setup.skin());
        data.putByteArray("skin_png", BotSkins.read(player.server, selectedSkin));
        data.putBoolean("skin_slim", selectedSkin.getBoolean("slim"));
        var names = storage.getCompound("presets");
        names.getAllKeys().stream().sorted().forEach(name -> presets.add(names.getCompound(name).copy()));
        data.put("presets", presets);
        data.put("placements", recordsForMap(storage.getCompound("placements"), session.map));
        data.put("groups", recordsForMap(storage.getCompound("groups"), session.map));
        if (session.placement != null) {
            data.putString("placement", session.placement.toString());
            var placement = storage.getCompound("placements").getCompound(session.placement.toString());
            session.openedPlacement = placement.copy();
            data.putString("group", placement.getString("group"));
            data.putInt("spawns", placement.getList("spawns", Tag.TAG_COMPOUND).size());
            data.putInt("path", placement.getList("path", Tag.TAG_COMPOUND).size());
            data.putBoolean("points_page", session.pointsPage);
            if (session.pointsPage) {
                data.put("spawn_points", placement.getList("spawns", Tag.TAG_COMPOUND).copy());
                data.put("route_points", placement.getList("path", Tag.TAG_COMPOUND).copy());
                data.putBoolean("patrol_return", placement.getBoolean("patrol_return"));
            }
        }
        PacketDistributor.sendToPlayer(player, new BotEditorWire.Open(data));
    }

    void edit(ServerPlayer player, BotEditorWire.Edit request) {
        var session = sessions.get(player.getUUID());
        if (session == null || session.token != request.token()) return;
        var snapshot = RegionEditor.snapshot(player);
        if (snapshot == null) return;
        session.token = 0;
        if (!request.map().isEmpty() && snapshot.getList("maps", Tag.TAG_COMPOUND).stream().map(t -> (CompoundTag) t)
                .noneMatch(row -> row.getString("key").equals(request.map()))) {
            RegionEditor.say(player, "地图已失效，请重新选择。");
            open(player);
            return;
        }
        if (!session.map.equals(request.map())) {
            clearGroup(player.getUUID());
            groupReplays.remove(player.getUUID());
            session.replay = null;
            session.trialRoute.clear();
            session.map = request.map();
            session.placement = null;
            session.pointsPage = false;
            session.pointEdit = null;
            session.running = false;
            if (session.preview != null) {
                session.preview.getNavigation().stop();
                session.preview.setNoAi(true);
            }
        }
        switch (request.action()) {
            case 0, 1, 5, 12 -> apply(player, session, request);
            case 2 -> startTrial(player, session);
            case 3 -> reset(player, session);
            case 4 -> {
                clear(session);
                clearGroup(player.getUUID());
            }
            case 6 -> createGroup(player, session, request.name());
            case 7 -> membership(player, session, request.name());
            case 8 -> loadPlacement(player, session, request.name());
            case 9 -> editRoute(player, session, request.name());
            case 10 -> selectMap(player, session);
            case 11 -> previewGroup(player, session, request.name());
            case 13 -> {
                if (session.preview != null && session.running) stopTrial(player, session, "已停止试跑。");
                clearGroup(player.getUUID());
            }
            case 14 -> session.pointsPage = !session.pointsPage && session.placement != null;
            case 15 -> editPoint(player, session, request.name());
            case 17, 18, 19, 20, 29, 30, 32 -> equipment(player, session, request);
            case 31 -> changeBackpackCapacity(player, session, request.options());
            case 33 -> replayTrial(player, session);
            case 21, 22, 23, 24 -> difficulty(player, request);
            case 26, 27, 28 -> appearance(player, session, request);
            case 25 -> {
                var preset = player.server.getCommandStorage().get(STORAGE).getCompound("presets").getCompound(request.name());
                if (!preset.isEmpty()) session.setup = Setup.read(preset);
            }
            default -> { }
        }
        if (request.action() != 15 || session.pointEdit == null) open(player);
    }

    private void selectMap(ServerPlayer player, Session session) {
        RegionEditor.say(player, session.map.isEmpty() ? "已退出地图布置。" : "已选择地图 " + session.map);
    }

    private static ListTag recordsForMap(CompoundTag source, String map) {
        var records = new ListTag();
        if (map.isEmpty()) return records;
        source.getAllKeys().stream().sorted().filter(id -> map.equals(source.getCompound(id).getString("map")))
                .forEach(id -> {
                    var record = source.getCompound(id).copy();
                    record.remove("spawns");
                    record.remove("path");
                    record.putString("id", id);
                    records.add(record);
                });
        return records;
    }

    private static void createGroup(ServerPlayer player, Session session, String raw) {
        String name = raw.strip();
        if (session.map.isEmpty() || name.isEmpty() || name.codePoints().anyMatch(Character::isISOControl)) {
            RegionEditor.say(player, "请先选择地图并填写小队名称。");
            return;
        }
        var root = player.server.getCommandStorage().get(STORAGE).copy();
        var groups = root.getCompound("groups");
        if (groups.size() >= 128 || groups.getAllKeys().stream().map(groups::getCompound).anyMatch(
                group -> session.map.equals(group.getString("map")) && name.equals(group.getString("name")))) {
            RegionEditor.say(player, "小队名称重复或达到数量上限。");
            return;
        }
        var group = new CompoundTag();
        group.putString("map", session.map);
        group.putString("name", name);
        groups.put(UUID.randomUUID().toString(), group);
        root.put("groups", groups);
        player.server.getCommandStorage().set(STORAGE, root);
        RegionEditor.say(player, "已创建小队 " + name + "。");
    }

    private static void membership(ServerPlayer player, Session session, String id) {
        if (session.placement == null || session.map.isEmpty()) {
            RegionEditor.say(player, "请先打开一份已保存的 Bot 布置。");
            return;
        }
        var root = player.server.getCommandStorage().get(STORAGE).copy();
        var group = root.getCompound("groups").getCompound(id);
        if (!id.isEmpty() && !session.map.equals(group.getString("map"))) return;
        var placements = root.getCompound("placements");
        var placement = placements.getCompound(session.placement.toString());
        if (!session.map.equals(placement.getString("map"))) return;
        if (id.isEmpty()) placement.remove("group");
        else placement.putString("group", id);
        root.put("placements", placements);
        player.server.getCommandStorage().set(STORAGE, root);
        RegionEditor.say(player, id.isEmpty() ? "已移出小队，Bot 布置保留。" : "已加入小队 " + group.getString("name") + "。");
    }

    private static void loadPlacement(ServerPlayer player, Session session, String id) {
        var placement = player.server.getCommandStorage().get(STORAGE).getCompound("placements").getCompound(id);
        if (session.map.isEmpty() || !session.map.equals(placement.getString("map"))) return;
        try {
            var placementId = UUID.fromString(id);
            clear(session);
            session.placement = placementId;
            session.setup = Setup.read(placement.getCompound("setup"));
            RegionEditor.say(player, "已打开保存的布置，用重置生成从登记点召唤。");
        } catch (IllegalArgumentException ignored) {}
    }

    private static void editRoute(ServerPlayer player, Session session, String action) {
        if (session.placement == null || session.running) return;
        var root = player.server.getCommandStorage().get(STORAGE).copy();
        var placements = root.getCompound("placements");
        var placement = placements.getCompound(session.placement.toString());
        if (!session.map.equals(placement.getString("map"))) return;
        var points = placement.getList("path", Tag.TAG_COMPOUND);
        if (action.equals("undo") && !points.isEmpty()) points.removeLast();
        else if (action.equals("reverse")) java.util.Collections.reverse(points);
        else return;
        placement.put("path", points);
        root.put("placements", placements);
        player.server.getCommandStorage().set(STORAGE, root);
    }

    private static void editPoint(ServerPlayer player, Session session, String request) {
        session.pointEdit = null;
        if (!session.pointsPage || session.placement == null || session.openedPlacement == null) return;
        var storage = player.server.getCommandStorage();
        var root = storage.get(STORAGE).copy();
        var placement = root.getCompound("placements").getCompound(session.placement.toString());
        if (!session.map.equals(placement.getString("map")) || !session.openedPlacement.equals(placement)) {
            RegionEditor.say(player, "布置有变动，请重新选择要编辑的点。");
            return;
        }
        if (request.equals("return")) {
            placement.putBoolean("patrol_return", !placement.getBoolean("patrol_return"));
            storage.set(STORAGE, root);
            return;
        }
        var parts = request.split(":", -1);
        if (parts.length != 3 || !java.util.Set.of("spawns", "path").contains(parts[0])) return;
        String kind = parts[0];
        int index;
        try {
            index = Integer.parseInt(parts[1]);
        } catch (NumberFormatException invalid) {
            return;
        }
        var list = placement.getList(kind, Tag.TAG_COMPOUND);
        if (index < 0 || index >= list.size()) return;
        switch (parts[2]) {
            case "locate" -> {
                var row = list.getCompound(index);
                String dimension = row.getString("dimension");
                RegionEditor.say(player, dimension + " · " + BlockPos.of(row.getLong("pos")).toShortString());
                return;
            }
            case "move", "insert" -> {
                if (parts[2].equals("insert") && list.size() >= 64) return;
                session.pointEdit = new PointEdit(session.placement, kind, index, parts[2].equals("insert"), placement.copy());
                RegionEditor.say(player, "打开快捷栏中的对应布点工具，右键新位置。");
                return;
            }
            case "delete" -> list.remove(index);
            case "up" -> {
                if (index == 0) return;
                java.util.Collections.swap(list, index, index - 1);
            }
            case "down" -> {
                if (index + 1 >= list.size()) return;
                java.util.Collections.swap(list, index, index + 1);
            }
            default -> { return; }
        }
        placement.put(kind, list);
        storage.set(STORAGE, root);
    }

    private void apply(ServerPlayer player, Session session, BotEditorWire.Edit request) {
        String name = request.name().strip();
        String weapon = request.weapon().strip();
        var id = weapon.isEmpty() ? null : ResourceLocation.tryParse(weapon);
        if (name.isEmpty() || name.codePoints().anyMatch(Character::isISOControl) || request.difficulty() < 0
                || request.difficulty() >= BotProfile.values().length || request.health() < 1 || request.health() > 1024
                || request.armor() < 0 || request.armor() > 30 || (!weapon.isEmpty()
                && (id == null || TimelessAPI.getCommonGunIndex(id).isEmpty()))) {
            RegionEditor.say(player, "方案无效，请核对名称、血量、护甲和枪械 ID。");
            return;
        }
        String difficultyId = request.options().getString("difficulty_id");
        if (!difficultyId.isEmpty() && !player.server.getCommandStorage().get(STORAGE)
                .getCompound("difficulties").contains(difficultyId)) {
            RegionEditor.say(player, "所选自定义难度已删除。");
            return;
        }
        String equipment = session.setup.equipment();
        if (equipment.isEmpty() && session.setup.loadouts().contains("当前")) equipment = "当前";
        var setup = new Setup(name, BotProfile.values()[request.difficulty()], request.health(), request.armor(), id,
                difficultyId, session.setup.loadouts(), equipment, session.setup.skin(), session.setup.backpackCapacity());
        if (request.action() == 1) {
            var root = player.server.getCommandStorage().get(STORAGE).copy();
            var presets = root.getCompound("presets");
            if (presets.contains(name) || presets.size() >= 128) {
                RegionEditor.say(player, "方案名称已存在或达到数量上限。请使用新名称另存。");
                return;
            }
            presets.put(name, setup.write());
            root.put("presets", presets);
            player.server.getCommandStorage().set(STORAGE, root);
        }
        if (request.action() == 12 && !savePlacementSetup(player, session, setup)) return;
        if (request.action() == 5 && session.preview != null && session.preview.isAlive()
                && !spawn(player, session, session.preview.position(), session.preview.getYRot(), setup)) return;
        session.setup = setup;
        RegionEditor.say(player, switch (request.action()) {
            case 1 -> "方案已另存。";
            case 12 -> "已保存 Bot 布置方案。";
            default -> "方案已选用。";
        });
    }

    private void appearance(ServerPlayer player, Session session, BotEditorWire.Edit request) {
        var storage = player.server.getCommandStorage();
        var root = storage.get(STORAGE).copy();
        var skins = root.getCompound("skins");
        String name = request.name().strip();
        if (request.action() == 26) {
            byte[] data = request.options().getByteArray("png");
            if (!validLabel(name) || skins.contains(name) || skins.size() >= 32 || !BotSkins.valid(data)) {
                RegionEditor.say(player, "需使用唯一名称且 PNG 为 64×64 或 64×32，最多 32 KiB。");
                return;
            }
            var info = new CompoundTag();
            try {
                info.putString("file", BotSkins.put(player.server, data));
            } catch (java.io.IOException error) {
                RegionEditor.say(player, "无法写入世界的皮肤目录。");
                return;
            }
            info.putBoolean("slim", request.options().getBoolean("slim") && data[23] == 64);
            skins.put(name, info);
            session.setup = session.setup.withSkin(name);
        } else if (request.action() == 27) {
            if (!name.isEmpty() && !skins.contains(name)) return;
            session.setup = session.setup.withSkin(name);
        } else {
            BotSkins.delete(player.server, skins.getCompound(name));
            skins.remove(name);
            if (name.equals(session.setup.skin())) session.setup = session.setup.withSkin("");
        }
        root.put("skins", skins);
        storage.set(STORAGE, root);
        var preview = session.preview;
        if (preview != null && preview.isAlive() && !session.running) {
            var skin = skins.getCompound(session.setup.skin());
            preview.skinPng = BotSkins.read(player.server, skin);
            preview.slimSkin = skin.getBoolean("slim");
            skinChanged.accept(preview);
        }
        RegionEditor.say(player, "皮肤设置已更新。");
    }

    private static boolean validLabel(String name) {
        return !name.isBlank() && name.length() <= 48 && name.codePoints().noneMatch(Character::isISOControl);
    }

    private static void difficulty(ServerPlayer player, BotEditorWire.Edit request) {
        var storage = player.server.getCommandStorage();
        var root = storage.get(STORAGE).copy();
        var profiles = root.getCompound("difficulties");
        String name = request.name().strip(), from = request.options().getString("source");
        switch (request.action()) {
            case 21 -> {
                if (!validLabel(name) || (!profiles.contains(name) && profiles.size() >= 64)) {
                    RegionEditor.say(player, "难度名称无效或数量已达上限。");
                    return;
                }
                profiles.put(name, BotDifficulty.validated(request.options().getCompound("values")));
            }
            case 22 -> {
                if (!profiles.contains(name)) return;
                profiles.remove(name);
                if (root.getString("lobby_difficulty").equals(name)) root.remove("lobby_difficulty");
            }
            case 23 -> {
                if (!validLabel(name) || profiles.contains(name) || !profiles.contains(from)) return;
                profiles.put(name, profiles.getCompound(from).copy());
                profiles.remove(from);
                if (root.getString("lobby_difficulty").equals(from)) root.putString("lobby_difficulty", name);
                for (var collection : List.of("presets", "placements")) {
                    var rows = root.getCompound(collection);
                    for (String key : rows.getAllKeys()) {
                        var row = rows.getCompound(key);
                        var setup = collection.equals("presets") ? row : row.getCompound("setup");
                        if (setup.getString("difficulty_id").equals(from)) setup.putString("difficulty_id", name);
                    }
                }
            }
            case 24 -> {
                if (!name.isEmpty() && !profiles.contains(name)) return;
                root.putString("lobby_difficulty", name);
            }
            default -> { return; }
        }
        root.put("difficulties", profiles);
        storage.set(STORAGE, root);
        RegionEditor.say(player, "难度设置已保存。");
    }

    private static void changeBackpackCapacity(ServerPlayer player, Session session, CompoundTag options) {
        if (!options.contains("capacity", Tag.TAG_INT)) return;
        int capacity = options.getInt("capacity");
        int occupied = BotLoadout.occupiedCapacity(session.setup.loadouts());
        if (capacity < -1 || capacity > BotLoadout.MAX_BACKPACK) {
            RegionEditor.say(player, "背包容量需要在 0–" + BotLoadout.MAX_BACKPACK + " 格之间。");
            return;
        }
        if (capacity >= 0 && capacity < occupied) {
            RegionEditor.say(player, "请先清空各装备预设中超出目标容量的物品。");
            return;
        }
        session.setup = session.setup.withBackpackCapacity(capacity);
        RegionEditor.say(player, "当前方案背包容量为 " + session.setup.effectiveCapacity() + " 格，可另存方案或保存布置。");
    }

    static ItemStack readInventorySelection(HolderLookup.Provider registry, net.minecraft.world.entity.player.Inventory inventory,
                                            CompoundTag options) {
        if (!options.contains("inventory_slot", Tag.TAG_INT) || !options.contains("fingerprint", Tag.TAG_INT)) return ItemStack.EMPTY;
        int index = options.getInt("inventory_slot");
        if (index < 0 || index >= inventory.items.size()) return ItemStack.EMPTY;
        var stack = inventory.getItem(index);
        return !stack.isEmpty() && BotLoadout.fingerprint(registry, stack) == options.getInt("fingerprint")
                ? stack : ItemStack.EMPTY;
    }

    private static void equipment(ServerPlayer player, Session session, BotEditorWire.Edit request) {
        var sets = session.setup.loadouts().copy();
        String name = request.name().strip();
        String current = session.setup.equipment();
        String from = request.options().getString("source");
        switch (request.action()) {
            case 29 -> {
                String slot = request.options().getString("slot");
                if (!validLabel(name) || !BotLoadout.validSlot(slot, session.setup.effectiveCapacity())
                        || !sets.contains(name) && sets.size() >= 16) {
                    RegionEditor.say(player, "装备预设名称或槽位无效，或已达数量上限。");
                    return;
                }
                var stack = readInventorySelection(player.registryAccess(), player.getInventory(), request.options());
                if (stack.isEmpty()) {
                    RegionEditor.say(player, "选中的背包物品已变化，请重新选择。");
                    return;
                }
                boolean gunSlot = BotLoadout.gunSlot(slot);
                if (gunSlot && !validEquipment(player.registryAccess(), stack)) {
                    RegionEditor.say(player, "武器格需要选择有效的 TaCZ 枪械。");
                    return;
                }
                var saved = (CompoundTag) stack.copyWithCount(gunSlot ? 1 : Math.min(stack.getCount(), stack.getMaxStackSize()))
                        .save(player.registryAccess());
                if (saved.toString().length() > 8192) {
                    RegionEditor.say(player, "物品数据过大。");
                    return;
                }
                var slots = BotLoadout.slots(sets.getCompound(name));
                slots.put(slot, saved);
                if (slots.toString().length() > Math.max(16384, session.setup.effectiveCapacity() * 2048)) {
                    RegionEditor.say(player, "该装备方案的数据过大。");
                    return;
                }
                sets.put(name, slots);
            }
            case 32 -> {
                String slot = request.options().getString("slot");
                if (!validLabel(name) || !BotLoadout.validSlot(slot, session.setup.effectiveCapacity())
                        || !sets.contains(name) && sets.size() >= 16) {
                    RegionEditor.say(player, "装备预设名称或槽位无效，或已达数量上限。");
                    return;
                }
                boolean gunSlot = BotLoadout.gunSlot(slot);
                ItemStack stack;
                if (gunSlot) {
                    var gunId = ResourceLocation.tryParse(request.options().getString("gun"));
                    if (gunId == null || TimelessAPI.getCommonGunIndex(gunId).isEmpty()) {
                        RegionEditor.say(player, "武器格需要选择有效的 TaCZ 枪械。");
                        return;
                    }
                    stack = com.tacz.guns.api.item.builder.GunItemBuilder.create()
                            .setId(gunId).build(player.registryAccess());
                } else {
                    var itemId = ResourceLocation.tryParse(request.options().getString("item"));
                    var item = itemId == null ? null
                            : net.minecraft.core.registries.BuiltInRegistries.ITEM.get(itemId);
                    if (item == null || item == Items.AIR) {
                        RegionEditor.say(player, "物品不存在。");
                        return;
                    }
                    stack = new ItemStack(item, Math.clamp(request.options().getInt("count"), 1, 64));
                    if (!validEquipment(player.registryAccess(), stack) && BotLoadout.gunSlot(slot)) {
                        RegionEditor.say(player, "武器格需要选择有效的 TaCZ 枪械。");
                        return;
                    }
                }
                var saved = (CompoundTag) stack.copyWithCount(gunSlot ? 1 : Math.min(stack.getCount(), stack.getMaxStackSize()))
                        .save(player.registryAccess());
                if (saved.toString().length() > 8192) {
                    RegionEditor.say(player, "物品数据过大。");
                    return;
                }
                var slots = BotLoadout.slots(sets.getCompound(name));
                slots.put(slot, saved);
                if (slots.toString().length() > Math.max(16384, session.setup.effectiveCapacity() * 2048)) {
                    RegionEditor.say(player, "该装备方案的数据过大。");
                    return;
                }
                sets.put(name, slots);
            }
            case 30 -> {
                String slot = request.options().getString("slot");
                if (!sets.contains(name) || !BotLoadout.validSlot(slot, session.setup.effectiveCapacity())) return;
                var slots = BotLoadout.slots(sets.getCompound(name));
                slots.remove(slot);
                sets.put(name, slots);
            }
            case 17 -> {
                if (!sets.contains(name)) return;
                sets.remove(name);
                if (current.equals(name)) current = "";
            }
            case 18 -> {
                if (!name.isEmpty() && !sets.contains(name)) return;
                current = name;
            }
            case 19, 20 -> {
                if (!validLabel(name) || sets.contains(name) || !sets.contains(from) || request.action() == 20 && sets.size() >= 16) return;
                sets.put(name, sets.getCompound(from).copy());
                if (request.action() == 19) {
                    sets.remove(from);
                    if (current.equals(from)) current = name;
                }
            }
            default -> { return; }
        }
        int dataSize = sets.toString().length();
        if (dataSize > 262144 && dataSize > session.setup.loadouts().toString().length()) {
            RegionEditor.say(player, "装备预设的总数据过大。");
            return;
        }
        session.setup = session.setup.withEquipment(sets, current);
        RegionEditor.say(player, "装备预设已更新，可通过另存方案或保存布置持久化。");
    }

    static boolean validEquipment(net.minecraft.core.HolderLookup.Provider registry, ItemStack stack) {
        var gun = com.tacz.guns.api.item.IGun.getIGunOrNull(stack);
        if (gun == null || TimelessAPI.getCommonGunIndex(gun.getGunId(stack)).isEmpty()) return false;
        for (var slot : com.tacz.guns.api.item.attachment.AttachmentType.values()) {
            var attachment = gun.getAttachmentTag(stack, slot);
            if (attachment == null || attachment.isEmpty()) continue;
            var id = gun.getAttachmentId(stack, slot);
            if (id == null || TimelessAPI.getCommonAttachmentIndex(id).isEmpty()
                    || gun.getAttachment(registry, stack, slot).isEmpty()) return false;
        }
        return true;
    }

    private static boolean savePlacementSetup(ServerPlayer player, Session session, Setup setup) {
        if (session.placement == null || session.openedPlacement == null) {
            RegionEditor.say(player, "请先打开已保存的 Bot 布置。");
            return false;
        }
        var storage = player.server.getCommandStorage();
        var layout = storage.get(STORAGE).copy();
        var placements = layout.getCompound("placements");
        var placement = placements.getCompound(session.placement.toString());
        if (!session.map.equals(placement.getString("map")) || !placement.equals(session.openedPlacement)) {
            RegionEditor.say(player, "布置已发生变化，当前编辑未保存。请重新打开后再提交。");
            return false;
        }
        placement.put("setup", setup.write());
        storage.set(STORAGE, layout);
        return true;
    }

    private boolean spawn(ServerPlayer player, Session session, Vec3 pos, float yaw) {
        return spawn(player, session, pos, yaw, session.setup);
    }

    private boolean spawn(ServerPlayer player, Session session, Vec3 pos, float yaw, Setup setup) {
        var source = player.createCommandSourceStack().withRotation(new net.minecraft.world.phys.Vec2(0, yaw));
        var next = spawner.make(source, pos, setup);
        if (next == null) return false;
        clear(session);
        session.preview = next;
        session.spawnedSetup = Setup.read(setup.write());
        return true;
    }

    private void addPoint(ServerPlayer player, Session session, BlockPos point, String kind) {
        var level = player.serverLevel();
        if (level.isOutsideBuildHeight(point) || !level.getWorldBorder().isWithinBounds(point)) return;
        var root = player.server.getCommandStorage().get(STORAGE).copy();
        var placements = root.getCompound("placements");
        var key = session.placement.toString();
        var placement = placements.getCompound(key);
        if (placement.isEmpty() && placements.size() >= 512) {
            RegionEditor.say(player, "地图 Bot 布置已达上限。");
            return;
        }
        var points = placement.getList(kind, Tag.TAG_COMPOUND);
        var edit = session.pointEdit;
        if (edit != null && (!edit.placement.equals(session.placement) || !edit.baseline.equals(placement))) {
            session.pointEdit = null;
            RegionEditor.say(player, "布置已变更，请重新选择要编辑的点。");
            return;
        }
        if (edit != null && !edit.kind.equals(kind)) {
            RegionEditor.say(player, "请使用与待编辑点位对应的布点工具。");
            return;
        }
        if (points.size() >= 64 && (edit == null || edit.insert)) {
            RegionEditor.say(player, "点位已达上限。");
            return;
        }
        var row = new CompoundTag();
        row.putLong("pos", point.asLong());
        row.putFloat("yaw", player.getYRot());
        row.putString("dimension", level.dimension().location().toString());
        for (int index = 0; index < points.size(); index++) {
            if (edit != null && !edit.insert && edit.index == index) continue;
            var existing = points.getCompound(index);
            if (existing.getLong("pos") == row.getLong("pos")
                    && existing.getString("dimension").equals(row.getString("dimension"))) {
                RegionEditor.say(player, "这个点位已经存在。");
                return;
            }
        }
        if (edit == null) points.add(row);
        else if (edit.insert) points.add(edit.index + 1, row);
        else points.set(edit.index, row);
        session.pointEdit = null;
        placement.putString("map", session.map);
        if (!placement.contains("setup")) placement.put("setup", session.setup.write());
        placement.put(kind, points);
        placements.put(key, placement);
        root.put("placements", placements);
        player.server.getCommandStorage().set(STORAGE, root);
        RegionEditor.say(player, "已保存第 " + points.size() + " 个" + (kind.equals("spawns") ? "生成点。" : "巡逻点。"));
    }

    private static ListTag points(ServerPlayer player, Session session, String kind) {
        if (session.placement == null) return new ListTag();
        return player.server.getCommandStorage().get(STORAGE).getCompound("placements")
                .getCompound(session.placement.toString()).getList(kind, Tag.TAG_COMPOUND);
    }

    private void startTrial(ServerPlayer player, Session session) {
        var route = points(player, session, "path");
        if (session.preview == null || !session.preview.isAlive() || route.isEmpty()) {
            RegionEditor.say(player, "请先召唤测试 Bot 并添加巡逻点。");
            return;
        }
        groupReplays.remove(player.getUUID());
        clearGroup(player.getUUID());
        session.replay = new TrialReplay(player.serverLevel().dimension().location().toString(),
                session.preview.position(), session.preview.getYRot(),
                Setup.read(session.spawnedSetup.write()), route.copy(), player.getRandom().nextLong());
        runTrial(player, session, session.replay);
        RegionEditor.say(player, "已开始试跑巡逻路线。");
    }

    private static void runTrial(ServerPlayer player, Session session, TrialReplay replay) {
        session.trialRoute = replay.route().copy();
        session.preview.brain.setTrialSeed(replay.seed(), player.server.getTickCount());
        session.preview.getNavigation().stop();
        session.preview.setNoAi(false);
        session.nextWaypoint = 0;
        session.pathDeadline = 0;
        session.running = true;
    }

    private void replayTrial(ServerPlayer player, Session session) {
        var dimension = player.serverLevel().dimension().location().toString();
        var group = groupReplays.get(player.getUUID());
        if (group != null && dimension.equals(group.dimension())) {
            RegionEditor.say(player, spawnGroupPreview(player, group.members(), group.seed()));
            return;
        }
        var trial = session.replay;
        if (trial == null || !dimension.equals(trial.dimension())
                || !player.serverLevel().hasChunkAt(BlockPos.containing(trial.start()))) {
            RegionEditor.say(player, "当前维度没有可复跑的试跑场景，或原起点区块未加载。");
            return;
        }
        if (!spawn(player, session, trial.start(), trial.yaw(), trial.setup())) return;
        runTrial(player, session, trial);
        RegionEditor.say(player, "已从原起点按原方案、路线及种子复跑。");
    }

    private void reset(ServerPlayer player, Session session) {
        for (var value : points(player, session, "spawns")) {
            var point = (CompoundTag) value;
            if (!point.getString("dimension").equals(player.serverLevel().dimension().location().toString())) continue;
            if (spawn(player, session, Vec3.atBottomCenterOf(BlockPos.of(point.getLong("pos"))), point.getFloat("yaw"))) return;
        }
        RegionEditor.say(player, "没有可用的已登记生成点。");
    }

    private void previewGroup(ServerPlayer player, Session session, String id) {
        RegionEditor.say(player, tryGroupPreview(player, session.map, java.util.Set.of(id)));
    }

    String tryGroupPreview(ServerPlayer player, String map, java.util.Set<String> groupIds) {
        if (!RegionEditor.canEdit(player)) return "当前无法试跑。";
        var storage = player.server.getCommandStorage().get(STORAGE);
        var groups = storage.getCompound("groups");
        if (map.isEmpty() || groupIds.isEmpty() || groupIds.stream().anyMatch(id -> !map.equals(groups.getCompound(id).getString("map")))) {
            return "请在当前地图选择要试跑的小队。";
        }
        var placements = storage.getCompound("placements");
        var members = placements.getAllKeys().stream().sorted().map(placements::getCompound)
                .filter(p -> map.equals(p.getString("map")) && groupIds.contains(p.getString("group"))).toList();
        if (members.isEmpty()) return "所选小队没有布置成员。";
        if (members.size() > MAX_TRIAL_GROUP) return "一次试跑最多支持 " + MAX_TRIAL_GROUP + " 名 Bot。";
        var replay = new GroupReplay(player.serverLevel().dimension().location().toString(),
                members.stream().map(CompoundTag::copy).toList(), player.getRandom().nextLong());
        groupReplays.put(player.getUUID(), replay);
        return spawnGroupPreview(player, replay.members(), replay.seed());
    }

    private String spawnGroupPreview(ServerPlayer player, List<CompoundTag> members, long seed) {
        clearGroup(player.getUUID());
        var previews = new java.util.ArrayList<Session>();
        var skipped = new java.util.LinkedHashMap<String, Integer>();
        var level = player.serverLevel();
        String dimension = level.dimension().location().toString();
        var random = net.minecraft.util.RandomSource.create(seed);
        for (var member : members) {
            long memberSeed = random.nextLong();
            TrainingBot bot = null;
            for (var raw : member.getList("spawns", Tag.TAG_COMPOUND)) {
                var point = (CompoundTag) raw;
                if (!dimension.equals(point.getString("dimension"))) {
                    skipped.merge("维度不同", 1, Integer::sum);
                    continue;
                }
                var block = BlockPos.of(point.getLong("pos"));
                var pos = Vec3.atBottomCenterOf(block);
                if (!level.hasChunkAt(block)) {
                    skipped.merge("区块未加载", 1, Integer::sum);
                    continue;
                }
                if (previews.stream().anyMatch(existing -> existing.preview.distanceToSqr(pos) < 1)) {
                    skipped.merge("生成点被占用", 1, Integer::sum);
                    continue;
                }
                var source = player.createCommandSourceStack().withRotation(new net.minecraft.world.phys.Vec2(0, point.getFloat("yaw")))
                        .withSuppressedOutput();
                bot = spawner.make(source, pos, Setup.read(member.getCompound("setup")));
                if (bot != null) break;
                skipped.merge("空间或装备无效", 1, Integer::sum);
            }
            if (bot != null) {
                var trial = new Session();
                trial.preview = bot;
                bot.brain.setTrialSeed(memberSeed, player.server.getTickCount());
                trial.trialRoute = member.getList("path", Tag.TAG_COMPOUND).copy();
                trial.running = !trial.trialRoute.isEmpty();
                if (trial.running) bot.setNoAi(false);
                previews.add(trial);
            }
            else if (member.getList("spawns", Tag.TAG_COMPOUND).isEmpty()) skipped.merge("未设置生成点", 1, Integer::sum);
        }
        if (!previews.isEmpty()) groupTrials.put(player.getUUID(), previews);
        String details = skipped.entrySet().stream().map(row -> row.getKey() + " " + row.getValue())
                .collect(java.util.stream.Collectors.joining("，"));
        return "试跑已生成 " + previews.size() + "/" + members.size() + " 名 Bot" + (details.isEmpty() ? "。" : " · " + details);
    }

    void changeTrialMap(ServerPlayer player, String map) {
        var current = simulations.get(player.getUUID());
        if (current != null && !current.previewMap().equals(map)) clearGroup(player.getUUID());
    }

    String previewControl(ServerPlayer player, String map, String op, String id) {
        var sim = simulations.get(player.getUUID());
        if (sim == null || !sim.previewMap().equals(map) || !RegionEditor.canEdit(player)
                || ExpeditionRun.inPhase(player.server)) return "请先启动本地图的模拟";
        return op.equals("status") ? sim.previewStatus() : sim.control(op, id);
    }

    String simulateGroup(ServerPlayer player, String map, java.util.Set<String> ids, String phase) {
        if (!RegionEditor.canEdit(player) || map.isEmpty() || ids.isEmpty() && phase.isEmpty() || ExpeditionRun.inPhase(player.server))
            return "当前无法模拟。";
        var simulation = new ExpeditionRun(previewSpawner);
        String error = simulation.simulate(player, map, ids, player.getRandom().nextLong(), phase);
        if (!error.isEmpty()) return error;
        clearGroup(player.getUUID());
        groupReplays.remove(player.getUUID());
        simulations.put(player.getUUID(), simulation);
        return "开始模拟小队生成、职责、巡逻与补员。点击清理试跑结束。";
    }

    void clearGroup(UUID owner) {
        var simulation = simulations.remove(owner);
        if (simulation != null) simulation.endPreview();
        var previous = groupTrials.remove(owner);
        if (previous != null) previous.forEach(BotAuthoring::clear);
    }

    private void tick(ServerTickEvent.Post event) {
        if (!simulations.isEmpty()) {
            previewWork.startTick();
            simulations.values().removeIf(simulation -> {
                if (simulation.previewTick(event.getServer().getTickCount())) return false;
                simulation.endPreview();
                return true;
            });
        }
        groupTrials.entrySet().removeIf(entry -> {
            var player = event.getServer().getPlayerList().getPlayer(entry.getKey());
            if (player != null && RegionEditor.canEdit(player)) {
                for (var trial : entry.getValue()) tickPreview(player, trial);
                return false;
            }
            entry.getValue().forEach(BotAuthoring::clear);
            return true;
        });
        for (var entry : sessions.entrySet()) {
            var session = entry.getValue();
            if (session.preview == null) continue;
            var player = event.getServer().getPlayerList().getPlayer(entry.getKey());
            if (player == null || !RegionEditor.canEdit(player)) clear(session);
            else tickPreview(player, session);
        }
    }

    private static void tickPreview(ServerPlayer player, Session session) {
        if (session.preview == null) return;
        if (!session.preview.isAlive()) {
            clear(session);
            return;
        }
        session.preview.keepEditorChunk();
        if (RegionEditor.canEdit(player)) advanceTrial(player, session);
        else if (session.running) stopTrial(player, session, "已暂停编辑器试跑，测试 Bot 保留。");
    }

    private static void advanceTrial(ServerPlayer player, Session session) {
        if (!session.running || !session.preview.isAlive()) return;
        int now = player.server.getTickCount();
        session.preview.brain.sampleTrialSteps(now);
        if (session.pathDeadline != 0 && !session.preview.getNavigation().isDone() && now < session.pathDeadline) return;
        var route = session.trialRoute;
        if (session.pathDeadline != 0 && (now >= session.pathDeadline
                || session.preview.distanceToSqr(Vec3.atBottomCenterOf(BlockPos.of(route.getCompound(session.nextWaypoint - 1)
                        .getLong("pos")))) > 4)) {
            stopTrial(player, session, "未能到达第 " + session.nextWaypoint + " 个巡逻点。");
            return;
        }
        if (session.nextWaypoint >= route.size()) {
            stopTrial(player, session, "巡逻试跑已完成。");
            return;
        }
        var point = route.getCompound(session.nextWaypoint++);
        var pos = BlockPos.of(point.getLong("pos"));
        if (!point.getString("dimension").equals(player.serverLevel().dimension().location().toString())
                || !player.serverLevel().hasChunkAt(pos)
                || !session.preview.getNavigation().moveTo(pos.getX() + .5, pos.getY(), pos.getZ() + .5, 1)) {
            stopTrial(player, session, "第 " + session.nextWaypoint + " 个巡逻点不可达。");
        } else session.pathDeadline = now + 200;
    }

    private static void stopTrial(ServerPlayer player, Session session, String message) {
        session.running = false;
        session.preview.getNavigation().stop();
        session.preview.setNoAi(true);
        RegionEditor.say(player, message);
    }

    private void removeSession(UUID id) {
        clearGroup(id);
        groupReplays.remove(id);
        var session = sessions.remove(id);
        if (session != null) clear(session);
    }

    private static void clear(Session session) {
        if (session.preview != null) session.preview.discard();
        session.preview = null;
        session.running = false;
    }
}
