package com.sandrone.cs2ai;

import com.mojang.brigadier.arguments.StringArgumentType;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

final class ExpeditionRun {
    static final ResourceLocation STATUS = ResourceLocation.fromNamespaceAndPath("cs2ai", "expedition_status");
    static final String BOT = "cs2_expedition_bot";
    private static final int MAX_LIVE = 16;
    private static final int SPAWN_RETRY_LIMIT = 5;
    private final BotAuthoring.Spawner spawner;
    private final Map<String, Encounter> encounters = new LinkedHashMap<>();
    private final List<Trigger> triggers = new ArrayList<>();
    private final Set<String> flags = new HashSet<>();
    private final Map<DoorPosition, net.minecraft.world.level.block.state.BlockState> changedDoors = new LinkedHashMap<>();
    private CompoundTag phases = new CompoundTag();
    private String phase = "";
    private boolean prepared;
    private boolean active;
    private int startTick;
    private int evacAt;
    private String evacuation = "";

    private static final class Trigger {
        final String id;
        final String name;
        final String action;
        final String group;
        final String dimension;
        final BlockPos point;
        final AABB region;
        final ExpeditionPlan.Rule rule;
        final Set<UUID> inside = new HashSet<>();
        int armedAt = -1;
        boolean used;

        Trigger(String id, CompoundTag row, CompoundTag region) {
            this.id = id;
            name = row.getString("name");
            action = row.getString("action");
            group = row.getString("group");
            rule = ExpeditionPlan.Rule.read(row);
            dimension = region == null ? row.getString("dimension") : region.getString("dimension");
            point = region == null ? BlockPos.of(row.getLong("point")) : null;
            this.region = region == null ? null : new AABB(region.getDouble("x"), region.getDouble("y"), region.getDouble("z"),
                    region.getDouble("endX"), region.getDouble("endY"), region.getDouble("endZ"));
        }

        boolean contains(ServerPlayer player) {
            return dimension.equals(player.serverLevel().dimension().location().toString()) && containsFeet(region, player.position());
        }
    }

    // Editor boxes include the selected blocks. A one-block-thick selection made by clicking
    // the floor has an exclusive upper Y precisely equal to the walking player's feet.
    static boolean containsFeet(AABB box, Vec3 feet) {
        return box.contains(feet) || box.getYsize() == 1 && feet.y == box.maxY
                && box.contains(feet.x, Math.nextDown(feet.y), feet.z);
    }

    private record Area(String dimension, AABB bounds) {
        boolean contains(ServerLevel level, Vec3 point) {
            return dimension.equals(level.dimension().location().toString()) && containsFeet(bounds, point);
        }
    }

    private record DoorPosition(ServerLevel level, BlockPos pos) {}

    private record Pending(int slot, int at, int failures, boolean reinforcement) {}

    private static final class Encounter {
        final String name;
        final String id;
        final Area spawnArea;
        final Area patrolArea;
        final Area chaseArea;
        final ExpeditionPlan.Reinforcements policy;
        final List<CompoundTag> members;
        final boolean succession;
        int leader = -1;
        boolean appointed;
        String organizedPhase;
        boolean rosterChanged = true;

        BotBrain.SquadRole role(int slot) {
            String fixed = members.get(slot).getCompound("policy").getString("role");
            for (var value : BotBrain.SquadRole.values()) if (value.name().equals(fixed)) return value;
            if (slot == 0 && members.stream().noneMatch(m ->
                    m.getCompound("policy").getString("role").equals("LEADER"))) return BotBrain.SquadRole.LEADER;
            return switch (slot % 4) {
                case 2 -> BotBrain.SquadRole.SUPPORT;
                case 3 -> BotBrain.SquadRole.SNIPER;
                default -> BotBrain.SquadRole.ASSAULT;
            };
        }

        void organize(String phase) {
            if (!rosterChanged && phase.equals(organizedPhase)) return;
            organizedPhase = phase;
            rosterChanged = false;
            if (!live.containsValue(leader)) {
                leader = live.values().stream().filter(i -> role(i) == BotBrain.SquadRole.LEADER)
                        .findFirst().orElse(-1);
                if (leader < 0 && appointed && succession && !live.isEmpty())
                    leader = live.values().stream().min(Integer::compare).orElseThrow();
            }
            if (leader >= 0) appointed = true;
            for (var entry : live.entrySet()) {
                var unit = entry.getKey();
                int slot = entry.getValue();
                var preferred = role(slot);
                unit.brain.setSquadRole(slot == leader ? BotBrain.SquadRole.LEADER
                        : preferred == BotBrain.SquadRole.LEADER ? BotBrain.SquadRole.ASSAULT : preferred);
                unit.expeditionPhase = phase;
                unit.escort = null;
                var policy = unit.expeditionPolicy;
                if (!policy.enabled(phase) || !policy.task().equals("escort") && policy.guard().isEmpty()
                        && !policy.identity().equals("guard")) continue;
                for (var peer : live.entrySet()) {
                    if (peer.getKey() == unit) continue;
                    boolean match = !policy.guard().isEmpty()
                            ? policy.guard().equals(members.get(peer.getValue()).getString("placement_id"))
                            : policy.identity().equals("guard") ? peer.getKey().expeditionPolicy.identity().equals("boss")
                            : peer.getValue() == leader;
                    if (match) { unit.escort = peer.getKey(); break; }
                }
            }
        }
        final Map<TrainingBot, Integer> live = new LinkedHashMap<>();
        final ArrayDeque<Pending> pending = new ArrayDeque<>();
        boolean activated;
        int replacements;

        Encounter(String id, CompoundTag settings, CompoundTag regions, List<CompoundTag> members) {
            this.id = id;
            spawnArea = area(regions, settings.getString("spawn_area"));
            patrolArea = area(regions, settings.getString("patrol_area"));
            chaseArea = area(regions, settings.getString("chase_area"));
            name = settings.getString("name");
            policy = ExpeditionPlan.Reinforcements.read(settings);
            this.members = members;
            succession = !settings.getString("succession").equals("off");
            replacements = policy.replacements();
        }

        void activate(int now) {
            if (activated) return;
            activated = true;
            for (int i = 0; i < members.size(); i++) pending.add(new Pending(i, now, 0, false));
        }

        boolean cleared() {
            return activated && live.isEmpty() && pending.isEmpty();
        }

        void stopReplacements() {
            replacements = 0;
            pending.removeIf(Pending::reinforcement);
        }
    }

    ExpeditionRun(BotAuthoring.Spawner spawner) {
        this.spawner = spawner;
    }

    void register() {
        var bus = NeoForge.EVENT_BUS;
        bus.addListener(this::commands);
        bus.addListener(this::interact);
        bus.addListener(this::tick);
        bus.addListener((net.neoforged.neoforge.event.tick.EntityTickEvent.Pre e) -> {
            if (e.getEntity() instanceof TrainingBot bot && bot.getTags().contains(BOT)
                    && bot.getServer() != null && paused(bot.getServer())) e.setCanceled(true);
        });
        bus.addListener((ServerStoppingEvent event) -> clean());
    }

    private void commands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("cs2expedition").requires(s -> s.hasPermission(2))
                .then(Commands.literal("prepare").requires(s -> s.getEntity() == null)
                        .then(Commands.argument("map", StringArgumentType.word()).executes(ctx ->
                                prepare(ctx.getSource().getServer(), StringArgumentType.getString(ctx, "map"))))));
    }

    private int prepare(MinecraftServer server, String map) {
        if (active || prepared) return 0;
        var layout = server.getCommandStorage().get(BotAuthoring.STORAGE);
        var records = ExpeditionPlan.interactions(layout, map, false);
        var placements = layout.getCompound("placements");
        var groups = layout.getCompound("groups");
        phases = ExpeditionPlan.phases(layout, map).copy();
        CompoundTag regions = runtimeRegions(server, map);
        if (regions == null) return invalid(server, "当前地图没有启用探索模式");
        var configured = new LinkedHashMap<String, CompoundTag>();
        for (String id : records.getAllKeys().stream().sorted().toList()) {
            var row = records.getCompound(id);
            if (!map.equals(row.getString("map"))) continue;
            String reason = addTrigger(map, id, row, groups, placements, regions);
            if (!reason.isEmpty()) return invalid(server, reason);
            configured.put(id, row);
        }
        if (triggers.stream().noneMatch(t -> t.action.equals("evacuate"))) return invalid(server, "缺少撤离区域");
        boolean legacy = phases.isEmpty() && triggers.stream().allMatch(t -> t.rule.equals(ExpeditionPlan.Rule.read(new CompoundTag())));
        if (legacy && encounters.isEmpty()) return invalid(server, "缺少小队触发");
        String graphError = ExpeditionPlan.validateGraph(phases, configured);
        if (!graphError.isEmpty()) return invalid(server, graphError);
        phase = ExpeditionPlan.initialPhase(phases);
        server.getCommandStorage().set(STATUS, new CompoundTag());
        prepared = true;
        startTick = server.getTickCount();
        return 1;
    }

    private String addEncounter(String map, String group, CompoundTag groups, CompoundTag placements, CompoundTag regions) {
        if (!map.equals(groups.getCompound(group).getString("map"))) return "所选小队不属于当前地图";
        var settings = groups.getCompound(group);
        var members = placements.getAllKeys().stream().sorted().filter(id -> {
            var p = placements.getCompound(id);
            return map.equals(p.getString("map")) && group.equals(p.getString("group"));
        }).map(id -> {
            var member = placements.getCompound(id).copy();
            member.putString("placement_id", id);
            // Group defaults plus placement overrides. Unconfigured expeditions use the original brain.
            var raid = settings.getCompound("raid").copy();
            raid.merge(member.getCompound("raid"));
            if (!raid.isEmpty()) member.put("raid", raid);
            member.put("policy", settings.getCompound("members").getCompound(id).copy());
            return member;
        }).toList();
        if (List.of("spawn_area", "patrol_area", "chase_area").stream().map(settings::getString)
                .anyMatch(area -> !area.isEmpty() && !regions.contains(area))) return "小队区域引用失效：" + settings.getString("name");
        for (var member : members) {
            if (!member.contains("raid")) continue;
            var raid = member.getCompound("raid");
            if (!RaidCombat.validZone(raid.getString("zoneId")) || BotRole.parse(raid.getString("botRole")) == null)
                return "破冰船兵种或区域无效：" + member.getString("placement_id");
        }
        var encounter = new Encounter(group, settings, regions, members);
        if (members.isEmpty() || members.size() > 64 || !encounter.policy.valid()) return "小队成员或补员参数无效：" + encounter.name;
        encounters.put(group, encounter);
        return "";
    }

    private String addTrigger(String map, String id, CompoundTag row, CompoundTag groups, CompoundTag placements, CompoundTag regions) {
        String group = row.getString("group");
        String action = row.getString("action");
        if (action.equals("activate_group") || action.equals("stop_group")) {
            if (!map.equals(groups.getCompound(group).getString("map"))) return "小队引用失效：" + row.getString("name");
            if (action.equals("activate_group") && !encounters.containsKey(group)) {
                String error = addEncounter(map, group, groups, placements, regions);
                if (!error.isEmpty()) return error;
            }
        } else if (!Set.of("evacuate", "update_task", "open_door", "unlock_container").contains(action)) return "未知交互动作：" + action;
        var region = !row.getString("region").isBlank() ? regions.getCompound(row.getString("region")) : null;
        if (region != null ? region.getString("dimension").isBlank() || region.getDouble("endX") <= region.getDouble("x")
                || region.getDouble("endY") <= region.getDouble("y") || region.getDouble("endZ") <= region.getDouble("z")
                : !row.contains("point") || row.getString("dimension").isBlank()) {
            return "交互位置无效：" + row.getString("name");
        }
        var trigger = new Trigger(id, row, region);
        if (!ExpeditionPlan.validRule(trigger.rule, phases, groups, map, region != null, action.equals("evacuate"))
                || (action.equals("open_door") || action.equals("unlock_container")) && trigger.point == null) return "交互条件无效：" + trigger.name;
        triggers.add(trigger);
        return "";
    }

    static CompoundTag runtimeRegions(MinecraftServer server, String map) {
        try {
            var api = Class.forName("com.sandrone.cs2shop.RegionEditorAccess");
            return (CompoundTag) api.getMethod("runtimeRegions", MinecraftServer.class, String.class).invoke(null, server, map);
        } catch (ReflectiveOperationException | LinkageError unavailable) {
            return null;
        }
    }

    private int invalid(MinecraftServer server, String reason) {
        finish(server, "invalid", reason);
        return 0;
    }

    private boolean eligible(Trigger trigger) {
        var rule = trigger.rule;
        var required = encounters.get(rule.cleared());
        return !trigger.used && (rule.phase().isEmpty() || phase.equals(rule.phase()))
                && (rule.requires().isEmpty() || flags.contains(rule.requires()))
                && (rule.cleared().isEmpty() || required != null && required.cleared());
    }

    private void interact(PlayerInteractEvent.RightClickBlock event) {
        if (!active || !(event.getEntity() instanceof ServerPlayer player) || !participating(player)) return;
        String dimension = player.serverLevel().dimension().location().toString();
        var here = triggers.stream().filter(t -> t.point != null && t.dimension.equals(dimension)
                && matchesBlock(player.serverLevel(), event.getPos(), t)).toList();
        if (here.isEmpty()) return;
        if (event.getHand() == InteractionHand.MAIN_HAND) {
            var next = here.stream().filter(t -> !t.rule.event().equals("auto")).filter(this::eligible).findFirst();
            if (next.isPresent()) activate(player, next.get());
            else if (here.stream().noneMatch(t -> t.used)) RegionEditor.say(player, "交互条件尚未满足。");
        }
        if (here.stream().anyMatch(t -> t.action.equals("open_door"))
                || here.stream().anyMatch(t -> t.action.equals("unlock_container"))
                        && here.stream().noneMatch(t -> t.action.equals("unlock_container") && t.used)) {
            event.setCancellationResult(net.minecraft.world.InteractionResult.SUCCESS);
            event.setCanceled(true);
        }
    }

    private static boolean matchesBlock(ServerLevel level, BlockPos clicked, Trigger trigger) {
        if (trigger.point.equals(clicked)) return true;
        if (!trigger.action.equals("open_door") && !trigger.action.equals("unlock_container")) return false;
        var state = level.getBlockState(clicked);
        if (trigger.action.equals("open_door") && state.getBlock() instanceof net.minecraft.world.level.block.DoorBlock) {
            var lower = RaidDoors.lowerPos(clicked, state);
            var partner = RaidDoors.linkedLeaf(level, lower, level.getBlockState(lower));
            return trigger.point.equals(lower) || trigger.point.equals(lower.above())
                    || partner != null && (trigger.point.equals(partner) || trigger.point.equals(partner.above()));
        }
        if (trigger.action.equals("unlock_container") && state.getBlock() instanceof net.minecraft.world.level.block.ChestBlock
                && state.getValue(net.minecraft.world.level.block.ChestBlock.TYPE) != net.minecraft.world.level.block.state.properties.ChestType.SINGLE) {
            return trigger.point.equals(clicked.relative(net.minecraft.world.level.block.ChestBlock.getConnectedDirection(state)));
        }
        return false;
    }

    private void activate(ServerPlayer player, Trigger trigger) {
        if (!eligible(trigger)) return;
        var targetDimension = ResourceLocation.tryParse(trigger.dimension);
        var targetLevel = targetDimension == null ? null : player.server.getLevel(ResourceKey.create(Registries.DIMENSION, targetDimension));
        if (trigger.action.equals("open_door") && (targetLevel == null || !targetLevel.hasChunkAt(trigger.point)
                || !openDoor(targetLevel, trigger.point))) {
            if (!trigger.rule.event().equals("auto")) RegionEditor.say(player, "门或活板门未加载或已被移除。");
            return;
        }
        if (trigger.action.equals("unlock_container") && (targetLevel == null || !targetLevel.hasChunkAt(trigger.point)
                || !(targetLevel.getBlockEntity(trigger.point) instanceof net.minecraft.world.Container))) {
            if (!trigger.rule.event().equals("auto")) RegionEditor.say(player, "容器未加载或已被移除。");
            return;
        }
        trigger.used = true;
        var encounter = encounters.get(trigger.group);
        if (trigger.action.equals("activate_group")) encounter.activate(gameTick(player.server));
        if (trigger.action.equals("stop_group") && encounter != null) encounter.stopReplacements();
        if (!trigger.rule.sets().isEmpty()) flags.add(trigger.rule.sets());
        if (!trigger.rule.next().isEmpty() && !phase.equals(trigger.rule.next())) {
            phase = trigger.rule.next();
            for (var other : triggers) {
                other.inside.clear();
                other.armedAt = -1;
            }
            evacuation = "";
        }
        RegionEditor.say(player, "已执行 " + trigger.name);
    }

    private boolean openDoor(ServerLevel level, BlockPos point) {
        var state = level.getBlockState(point);
        if (state.getBlock() instanceof net.minecraft.world.level.block.DoorBlock) {
            var lower = RaidDoors.lowerPos(point, state);
            var partner = RaidDoors.linkedLeaf(level, lower, level.getBlockState(lower));
            var leaves = partner == null ? List.of(lower) : List.of(lower, partner);
            for (var leaf : leaves) {
                var base = level.getBlockState(leaf);
                if (!RaidGateLayout.pair(base, level.getBlockState(leaf.above()))) return false;
                changedDoors.putIfAbsent(new DoorPosition(level, leaf), base);
            }
            for (var leaf : leaves) {
                var base = level.getBlockState(leaf);
                ((net.minecraft.world.level.block.DoorBlock) base.getBlock()).setOpen(null, level, base, leaf, true);
                if (!level.getBlockState(leaf).getValue(net.minecraft.world.level.block.DoorBlock.OPEN)
                        || !level.getBlockState(leaf.above()).getValue(net.minecraft.world.level.block.DoorBlock.OPEN)) return false;
            }
        }
        else if (state.getBlock() instanceof net.minecraft.world.level.block.TrapDoorBlock) {
            changedDoors.putIfAbsent(new DoorPosition(level, point), state);
            level.setBlock(point, state.setValue(net.minecraft.world.level.block.TrapDoorBlock.OPEN, true), 3);
        } else return false;
        return true;
    }

    private void tick(ServerTickEvent.Post event) {
        var server = event.getServer();
        if (!prepared && !active) return;
        int now = server.getTickCount();
        if (!inPhase(server)) {
            if (active || now - startTick > 2) clean();
            return;
        }
        if (paused(server)) return;
        now = gameTick(server);
        active = true;
        var players = server.getPlayerList().getPlayers().stream().filter(ExpeditionRun::participating).toList();
        for (var trigger : triggers) {
            if (trigger.action.equals("evacuate") || !eligible(trigger)) continue;
            if (trigger.rule.event().equals("auto")) {
                if (!players.isEmpty() && now % 20 == 0) activate(players.getFirst(), trigger);
                continue;
            }
            if (trigger.region == null) continue;
            var inside = players.stream().filter(trigger::contains).toList();
            var current = new HashSet<UUID>();
            for (var player : inside) current.add(player.getUUID());
            boolean enough = inside.size() >= trigger.rule.players();
            ServerPlayer activator = switch (trigger.rule.event()) {
                case "leave" -> players.stream().filter(p -> trigger.inside.contains(p.getUUID()) && !current.contains(p.getUUID()))
                        .filter(p -> trigger.inside.size() >= trigger.rule.players()).findFirst().orElse(null);
                case "hold" -> {
                    if (!enough) trigger.armedAt = -1;
                    else if (trigger.armedAt < 0) trigger.armedAt = now + trigger.rule.hold();
                    yield enough && now >= trigger.armedAt ? inside.getFirst() : null;
                }
                case "enter" -> enough && !trigger.inside.containsAll(current) ? inside.getFirst() : null;
                default -> enough ? inside.getFirst() : null;
            };
            trigger.inside.clear();
            trigger.inside.addAll(current);
            if (activator != null) activate(activator, trigger);
        }
        if (!updateEncounters(server, now)) return;
        updateEvacuation(server, players, now);
    }

    private boolean updateEncounters(MinecraftServer server, int now) {
        for (var encounter : encounters.values()) {
            var iterator = encounter.live.entrySet().iterator();
            while (iterator.hasNext()) {
                var entry = iterator.next();
                if (entry.getKey().isAlive()) continue;
                if (encounter.replacements > 0) {
                    encounter.pending.add(new Pending(entry.getValue(), now + encounter.policy.delay(), 0, true));
                    encounter.replacements--;
                }
                encounter.rosterChanged = true;
                iterator.remove();
            }
        }
        int remaining = MAX_LIVE - encounters.values().stream().mapToInt(group -> group.live.size()).sum();
        for (var encounter : encounters.values()) {
            if (remaining <= 0 || encounter.live.size() >= encounter.policy.simultaneous()) continue;
            var next = encounter.pending.stream().filter(item -> item.at <= now).findFirst().orElse(null);
            if (next == null) continue;
            encounter.pending.remove(next);
            var bot = spawn(server, encounter, next.slot);
            if (bot == null) {
                if (next.failures + 1 >= SPAWN_RETRY_LIMIT) {
                    finish(server, "failed", "小队「" + encounter.name + "」的生成点均不可用");
                    return false;
                }
                encounter.pending.addLast(new Pending(next.slot, now + 20, next.failures + 1, next.reinforcement));
            } else {
                encounter.live.put(bot, next.slot);
                encounter.rosterChanged = true;
                remaining--;
            }
        }
        for (var group : encounters.values()) group.organize(phase);
        return true;
    }

    private static Area area(CompoundTag regions, String id) {
        if (id.isEmpty()) return null;
        var box = regions.getCompound(id);
        var bounds = new AABB(box.getDouble("x"), box.getDouble("y"), box.getDouble("z"),
                box.getDouble("endX"), box.getDouble("endY"), box.getDouble("endZ"));
        // Bot path bounds use AABB.contains directly. Match the floor-contact rule used to spawn.
        if (bounds.getYsize() == 1) bounds = bounds.expandTowards(0, Math.ulp(bounds.maxY), 0);
        return new Area(box.getString("dimension"), bounds);
    }

    private TrainingBot spawn(MinecraftServer server, Encounter encounter, int index) {
        var member = encounter.members.get(index);
        for (var value : member.getList("spawns", Tag.TAG_COMPOUND)) {
            var point = (CompoundTag) value;
            var dimension = ResourceLocation.tryParse(point.getString("dimension"));
            if (dimension == null) continue;
            var level = server.getLevel(ResourceKey.create(Registries.DIMENSION, dimension));
            var pos = BlockPos.of(point.getLong("pos"));
            if (level == null || !level.isPositionEntityTicking(pos)
                    || observer != null && level != observer.serverLevel()) {
                skipped("跳过未激活或异维度生成点 " + pos.toShortString());
                continue;
            }
            var center = Vec3.atBottomCenterOf(pos);
            if (encounter.spawnArea != null && !encounter.spawnArea.contains(level, center)
                    || encounter.chaseArea != null && !encounter.chaseArea.contains(level, center)) {
                skipped("生成点超出生成区或追击区 " + pos.toShortString());
                continue;
            }
            if (encounters.values().stream().flatMap(group -> group.live.keySet().stream())
                    .anyMatch(bot -> bot.level() == level && bot.distanceToSqr(center) < 1)) {
                skipped("生成点已占用 " + pos.toShortString());
                continue;
            }
            var source = server.createCommandSourceStack().withLevel(level)
                    .withRotation(new Vec2(0, point.getFloat("yaw"))).withSuppressedOutput();
            var bot = spawner.make(source, center, BotAuthoring.Setup.read(member.getCompound("setup")));
            if (bot == null) {
                skipped("生成失败，检查空间和装备 " + pos.toShortString());
                continue;
            }
            if (encounter.spawnArea != null && !encounter.spawnArea.contains(level, bot.position())
                    || encounter.chaseArea != null && !encounter.chaseArea.contains(level, bot.position())) {
                skipped("避让后超出生成区或追击区 " + pos.toShortString());
                bot.discard();
                continue;
            }
            if (observer != null) {
                bot.mode = TrainingBot.Mode.EXPEDITION;
                bot.brain.setTrialSeed(previewSeed ^ ((long) encounter.id.hashCode() << 32) ^ index, server.getTickCount());
                bot.setNoAi(false);
            }
            bot.expeditionGroup = encounter.id;
            if (observer == null && member.contains("raid")) {
                int players = (int) server.getPlayerList().getPlayers().stream().filter(ExpeditionRun::participating).count();
                bot.configureRaid(member.getCompound("raid"), players);
                raidServer = server;
            }
            bot.supplyContainers = () -> triggers.stream()
                    .filter(trigger -> trigger.used && trigger.action.equals("unlock_container")
                            && trigger.point != null && dimension.toString().equals(trigger.dimension))
                    .map(trigger -> trigger.point).distinct().toList();
            bot.expeditionPolicy = BotPolicy.read(member.getCompound("policy"));
            var role = encounter.role(index);
            bot.brain.setSquadRole(role);
            if (observer != null) RegionEditor.say(observer, encounter.name + " #" + bot.getId() + " · " + role);
            bot.brain.setPatrolReturns(member.getBoolean("patrol_return"));
            if (encounter.chaseArea != null) bot.brain.setExpeditionBounds(encounter.chaseArea.bounds);
            for (var raw : member.getList("path", Tag.TAG_COMPOUND)) {
                var row = (CompoundTag) raw;
                if (dimension.toString().equals(row.getString("dimension"))) {
                    var patrol = Vec3.atBottomCenterOf(BlockPos.of(row.getLong("pos")));
                    if ((encounter.patrolArea != null && !encounter.patrolArea.contains(level, patrol))
                            || !bot.brain.addPoint(patrol, false)) skipped("巡逻点超出区域或不可用 " + patrol);
                } else {
                    skipped("跳过异维度巡逻点 " + BlockPos.of(row.getLong("pos")).toShortString());
                }
            }
            return bot;
        }
        return null;
    }

    private void updateEvacuation(MinecraftServer server, List<ServerPlayer> players, int now) {
        var available = triggers.stream().filter(t -> t.action.equals("evacuate") && eligible(t))
                .filter(t -> legacyEvacuationAllowed(t) && players.size() >= t.rule.players())
                .filter(t -> players.stream().allMatch(t::contains)).toList();
        var selected = available.stream().filter(t -> t.id.equals(evacuation)).findFirst()
                .orElse(available.isEmpty() ? null : available.getFirst());
        if (selected == null) evacuation = "";
        else if (!selected.id.equals(evacuation)) {
            evacuation = selected.id;
            evacAt = now + (selected.rule.hold() > 0 ? selected.rule.hold() : 100);
        } else if (now >= evacAt) {
            finish(server, "success", "");
            return;
        }
        if (now % 20 == 0) {
            String hint = phases.getCompound(phase).getString("hint");
            String hud = selected == null ? hint.isBlank() ? "探索地图并完成撤离条件" : hint
                    : "撤离倒计时 " + ((evacAt - now + 19) / 20);
            for (var player : players) RegionEditor.say(player, hud);
        }
    }

    private boolean legacyEvacuationAllowed(Trigger trigger) {
        return !phases.isEmpty() || !trigger.rule.cleared().isEmpty() || !trigger.rule.requires().isEmpty()
                || encounters.values().stream().allMatch(Encounter::cleared);
    }

    static boolean participating(ServerPlayer player) {
        return player.isAlive() && !player.isSpectator() && score(player.server, player, "cs2_pve") == 1;
    }

    static boolean inPhase(MinecraftServer server) {
        return score(server, net.minecraft.world.scores.ScoreHolder.forNameOnly("#state"), "cs2_state") == 9;
    }

    static boolean paused(MinecraftServer server) {
        return score(server, net.minecraft.world.scores.ScoreHolder.forNameOnly("#exp_paused"), "cs2_pve") == 1
                && inPhase(server);
    }

    private static int gameTick(MinecraftServer server) {
        return server.getTickCount() - score(server,
                net.minecraft.world.scores.ScoreHolder.forNameOnly("#exp_skipped"), "cs2_pve");
    }

    private static int score(MinecraftServer server, net.minecraft.world.scores.ScoreHolder who, String name) {
        var board = server.getScoreboard();
        var objective = board.getObjective(name);
        var info = objective == null ? null : board.getPlayerScoreInfo(who, objective);
        return info == null ? 0 : info.value();
    }

    // An editor simulation owns its queues and entities. Never write the live expedition status.
    private ServerPlayer observer;
    private long previewSeed;
    private String previewMap;

    String previewMap() { return previewMap; }
    private final Set<String> notices = new HashSet<>();

    private void skipped(String reason) {
        if (observer != null && notices.add(reason)) RegionEditor.say(observer, reason);
    }

    private TrialClock clock = new TrialClock();
    private String initialPhase;
    private Set<String> initialGroups;
    private CompoundTag scenario;
    private CompoundTag previewRegions;

    String simulate(ServerPlayer player, String map, Set<String> ids, long seed, String selectedPhase) {
        observer = player;
        previewSeed = seed;
        previewMap = map;
        scenario = player.server.getCommandStorage().get(BotAuthoring.STORAGE).copy();
        previewRegions = runtimeRegions(player.server, map);
        if (previewRegions == null) return "缺少探索区域配置。";
        previewRegions = previewRegions.copy();
        var defined = ExpeditionPlan.phases(scenario, map);
        if (!selectedPhase.isEmpty() && !defined.contains(selectedPhase)) return "阶段已失效";
        initialPhase = selectedPhase.isEmpty() ? ExpeditionPlan.initialPhase(defined) : selectedPhase;
        initialGroups = Set.copyOf(ids);
        return resetPreview();
    }

    private String resetPreview() {
        clean();
        notices.clear();
        clock = new TrialClock();
        phase = initialPhase;
        phases = ExpeditionPlan.phases(scenario, previewMap);
        var rows = ExpeditionPlan.interactions(scenario, previewMap, false);
        for (String id : rows.getAllKeys().stream().sorted().toList()) {
            var row = rows.getCompound(id);
            if (!previewMap.equals(row.getString("map"))) continue;
            String error = addTrigger(previewMap, id, row, scenario.getCompound("groups"),
                    scenario.getCompound("placements"), previewRegions);
            if (!error.isEmpty()) return error;
        }
        for (String id : initialGroups.stream().sorted().toList()) {
            String error = activatePreview(id);
            if (!error.isEmpty()) return error;
        }
        return "";
    }

    private String activatePreview(String id) {
        if (!encounters.containsKey(id)) {
            String error = addEncounter(previewMap, id, scenario.getCompound("groups"),
                    scenario.getCompound("placements"), previewRegions);
            if (!error.isEmpty()) return error;
        }
        encounters.get(id).activate(clock.tick);
        return "";
    }

    // Simulate logical effects only. No world edits, rewards or live match commands.
    private void applyPreview(Trigger t) {
        if (!eligible(t) || t.action.equals("evacuate")) return;
        if (t.action.equals("activate_group")) encounters.get(t.group).activate(clock.tick);
        if (t.action.equals("stop_group") && encounters.containsKey(t.group)) encounters.get(t.group).stopReplacements();
        if (!t.rule.sets().isEmpty()) flags.add(t.rule.sets());
        if (!t.rule.next().isEmpty()) phase = t.rule.next();
        t.used = true;
    }

    String control(String op, String id) {
        switch (op) {
            case "pause" -> clock.pause(true);
            case "resume" -> clock.pause(false);
            case "step" -> clock.single();
            case "skip" -> {
                int deadline = encounters.values().stream().flatMap(e -> e.pending.stream())
                        .mapToInt(Pending::at).filter(at -> at > clock.tick).min().orElse(Integer.MAX_VALUE);
                if (triggers.stream().anyMatch(t -> t.rule.event().equals("auto") && eligible(t)))
                    deadline = Math.min(deadline, clock.tick + 20 - clock.tick % 20);
                if (deadline == Integer.MAX_VALUE) return "没有待处理的等待事件";
                clock.skip(deadline);
            }
            case "reset" -> {
                String error = resetPreview();
                if (!error.isEmpty()) return error;
            }
            case "group" -> {
                String error = activatePreview(id);
                if (!error.isEmpty()) return error;
            }
            case "trigger" -> {
                var t = triggers.stream().filter(row -> row.id.equals(id)).findFirst().orElse(null);
                if (t == null || !eligible(t) || t.action.equals("evacuate")) return "交互不可用或已经触发";
                applyPreview(t);
            }
            case "inspect" -> {
                RegionEditor.say(observer, "任务标记 " + flags);
                for (var t : triggers) if (t.action.equals("evacuate"))
                    RegionEditor.say(observer, t.name + " 前置满足=" + eligible(t) + " 阶段=" + t.rule.phase()
                            + " 标记=" + t.rule.requires() + " 清除=" + t.rule.cleared() + " 人数=" + t.rule.players()
                            + " 等待=" + (t.rule.hold() > 0 ? t.rule.hold() : 100) + "t");
            }
            default -> { return "未知模拟操作"; }
        }
        return previewStatus();
    }

    String previewStatus() {
        return (clock.paused ? "暂停" : "运行") + " " + clock.tick + "t · " + phases.getCompound(phase).getString("name")
                + " · 标记 " + flags.size();
    }

    boolean previewTick(int now) {
        if (!RegionEditor.canEdit(observer) || inPhase(observer.server)) return false;
        boolean advance = clock.advance();
        if (advance) {
            if (clock.tick % 20 == 0) for (var t : triggers)
                if (t.rule.event().equals("auto")) applyPreview(t);
            if (!updateEncounters(observer.server, clock.tick)) return false;
        }
        for (var encounter : encounters.values()) {
            for (var bot : encounter.live.keySet()) {
                bot.keepEditorChunk();
                bot.setNoAi(!advance);
                bot.setNoGravity(!advance);
                if (advance) bot.brain.simulatePatrol(clock.tick);
                else bot.setDeltaMovement(Vec3.ZERO);
            }
        }
        return true;
    }

    void endPreview() {
        if (observer != null) clean();
        observer = null;
    }

    private void finish(MinecraftServer server, String outcome, String reason) {
        if (observer != null) {
            RegionEditor.say(observer, "模拟停止：" + reason);
            return;
        }
        var result = new CompoundTag();
        result.putString("result", outcome);
        if (!reason.isEmpty()) result.putString("reason", reason);
        server.getCommandStorage().set(STATUS, result);
        if (active && !reason.isEmpty()) for (var player : server.getPlayerList().getPlayers()) {
            if (participating(player)) player.sendSystemMessage(net.minecraft.network.chat.Component.literal(reason));
        }
        clean();
    }

    private MinecraftServer raidServer;

    private void clean() {
        if (raidServer != null) {
            CorpseLoot.clear(raidServer);
            for (var level : raidServer.getAllLevels()) com.sandrone.cs2grenade.GrenadeManager.clearRaid(level);
            raidServer = null;
        }
        changedDoors.forEach((target, initial) -> {
            if (!target.level.hasChunkAt(target.pos)) return;
            var current = target.level.getBlockState(target.pos);
            if (!current.is(initial.getBlock())) return;
            if (current.getBlock() instanceof net.minecraft.world.level.block.DoorBlock door) {
                door.setOpen(null, target.level, current, target.pos,
                        initial.getValue(net.minecraft.world.level.block.DoorBlock.OPEN));
            } else if (current.getBlock() instanceof net.minecraft.world.level.block.TrapDoorBlock) {
                target.level.setBlock(target.pos, current.setValue(net.minecraft.world.level.block.TrapDoorBlock.OPEN,
                        initial.getValue(net.minecraft.world.level.block.TrapDoorBlock.OPEN)), 3);
            }
        });
        changedDoors.clear();
        for (var encounter : encounters.values()) encounter.live.keySet().forEach(TrainingBot::discard);
        encounters.clear();
        triggers.clear();
        flags.clear();
        phase = "";
        phases = new CompoundTag();
        active = false;
        prepared = false;
        evacuation = "";
    }
}