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
            return dimension.equals(player.serverLevel().dimension().location().toString()) && region.contains(player.position());
        }
    }

    private record Area(String dimension, AABB bounds) {
        boolean contains(ServerLevel level, Vec3 point) {
            return dimension.equals(level.dimension().location().toString()) && bounds.contains(point);
        }
    }

    private record DoorPosition(ServerLevel level, BlockPos pos) {}

    private record Pending(CompoundTag member, int at, int failures) {}

    private static final class Encounter {
        final String name;
        final String id;
        final Area spawnArea;
        final Area patrolArea;
        final Area chaseArea;
        final ExpeditionPlan.Reinforcements policy;
        final List<CompoundTag> members;
        final Map<TrainingBot, CompoundTag> live = new LinkedHashMap<>();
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
            replacements = policy.replacements();
        }

        void activate(int now) {
            if (activated) return;
            activated = true;
            for (var member : members) pending.add(new Pending(member, now, 0));
        }

        boolean cleared() {
            return activated && live.isEmpty() && pending.isEmpty();
        }

        void stopReplacements() {
            replacements = 0;
            pending.removeIf(p -> p.member.getBoolean("reinforcement"));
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

    private String addTrigger(String map, String id, CompoundTag row, CompoundTag groups, CompoundTag placements, CompoundTag regions) {
        String group = row.getString("group");
        String action = row.getString("action");
        if (action.equals("activate_group") || action.equals("stop_group")) {
            if (!map.equals(groups.getCompound(group).getString("map"))) return "小队引用失效：" + row.getString("name");
            if (action.equals("activate_group") && !encounters.containsKey(group)) {
                var members = placements.getAllKeys().stream().sorted().map(placements::getCompound)
                        .filter(p -> map.equals(p.getString("map")) && group.equals(p.getString("group"))).map(CompoundTag::copy).toList();
                var settings = groups.getCompound(group);
                if (List.of("spawn_area", "patrol_area", "chase_area").stream().map(settings::getString)
                        .anyMatch(area -> !area.isEmpty() && !regions.contains(area))) return "小队区域引用失效：" + settings.getString("name");
                var encounter = new Encounter(group, settings, regions, members);
                if (members.isEmpty() || members.size() > 64 || !encounter.policy.valid()) return "小队成员或补员参数无效：" + encounter.name;
                encounters.put(group, encounter);
            }
        } else if (!Set.of("evacuate", "update_task", "open_door", "unlock_container").contains(action)) return "未知交互动作：" + action;
        var region = row.contains("region") ? regions.getCompound(row.getString("region")) : null;
        if (region != null ? region.isEmpty() : !row.contains("point") || row.getString("dimension").isBlank()) {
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
            var half = state.getValue(net.minecraft.world.level.block.DoorBlock.HALF);
            return trigger.point.equals(half == net.minecraft.world.level.block.state.properties.DoubleBlockHalf.LOWER ? clicked.above() : clicked.below());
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
        if (trigger.action.equals("activate_group")) encounter.activate(player.server.getTickCount());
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
        if (state.getBlock() instanceof net.minecraft.world.level.block.DoorBlock door) {
            changedDoors.putIfAbsent(new DoorPosition(level, point), state);
            door.setOpen(null, level, state, point, true);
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
                    var member = entry.getValue().copy();
                    member.putBoolean("reinforcement", true);
                    encounter.pending.add(new Pending(member, now + encounter.policy.delay(), 0));
                    encounter.replacements--;
                }
                iterator.remove();
            }
        }
        int remaining = MAX_LIVE - encounters.values().stream().mapToInt(group -> group.live.size()).sum();
        for (var encounter : encounters.values()) {
            if (remaining <= 0 || encounter.live.size() >= encounter.policy.simultaneous()) continue;
            var next = encounter.pending.stream().filter(item -> item.at <= now).findFirst().orElse(null);
            if (next == null) continue;
            encounter.pending.remove(next);
            var bot = spawn(server, encounter, next.member);
            if (bot == null) {
                if (next.failures + 1 >= SPAWN_RETRY_LIMIT) {
                    finish(server, "failed", "小队「" + encounter.name + "」的生成点均不可用");
                    return false;
                }
                encounter.pending.addLast(new Pending(next.member, now + 20, next.failures + 1));
            } else {
                encounter.live.put(bot, next.member);
                remaining--;
            }
        }
        return true;
    }

    private static Area area(CompoundTag regions, String id) {
        if (id.isEmpty()) return null;
        var box = regions.getCompound(id);
        return new Area(box.getString("dimension"), new AABB(box.getDouble("x"), box.getDouble("y"), box.getDouble("z"),
                box.getDouble("endX"), box.getDouble("endY"), box.getDouble("endZ")));
    }

    private TrainingBot spawn(MinecraftServer server, Encounter encounter, CompoundTag member) {
        for (var value : member.getList("spawns", Tag.TAG_COMPOUND)) {
            var point = (CompoundTag) value;
            var dimension = ResourceLocation.tryParse(point.getString("dimension"));
            if (dimension == null) continue;
            var level = server.getLevel(ResourceKey.create(Registries.DIMENSION, dimension));
            var pos = BlockPos.of(point.getLong("pos"));
            if (level == null || !level.isPositionEntityTicking(pos)) continue;
            var center = Vec3.atBottomCenterOf(pos);
            if (encounter.spawnArea != null && !encounter.spawnArea.contains(level, center)
                    || encounter.chaseArea != null && !encounter.chaseArea.contains(level, center)) continue;
            if (encounters.values().stream().flatMap(group -> group.live.keySet().stream())
                    .anyMatch(bot -> bot.level() == level && bot.distanceToSqr(center) < 1)) continue;
            var source = server.createCommandSourceStack().withLevel(level)
                    .withRotation(new Vec2(0, point.getFloat("yaw"))).withSuppressedOutput();
            var bot = spawner.make(source, center, BotAuthoring.Setup.read(member.getCompound("setup")));
            if (bot == null) continue;
            bot.expeditionGroup = encounter.id;
            bot.supplyContainers = () -> triggers.stream()
                    .filter(trigger -> trigger.used && trigger.action.equals("unlock_container")
                            && trigger.point != null && dimension.toString().equals(trigger.dimension))
                    .map(trigger -> trigger.point).distinct().toList();
            int index = encounter.members.indexOf(member);
            var role = switch (Math.floorMod(index, 4)) {
                case 0 -> BotBrain.SquadRole.LEADER;
                case 1 -> BotBrain.SquadRole.ASSAULT;
                case 2 -> BotBrain.SquadRole.SUPPORT;
                default -> BotBrain.SquadRole.SNIPER;
            };
            bot.brain.setSquadRole(role);
            bot.brain.setPatrolReturns(member.getBoolean("patrol_return"));
            if (encounter.chaseArea != null) bot.brain.setExpeditionBounds(encounter.chaseArea.bounds);
            for (var raw : member.getList("path", Tag.TAG_COMPOUND)) {
                var row = (CompoundTag) raw;
                if (dimension.toString().equals(row.getString("dimension"))) {
                    var patrol = Vec3.atBottomCenterOf(BlockPos.of(row.getLong("pos")));
                    if (encounter.patrolArea == null || encounter.patrolArea.contains(level, patrol)) bot.brain.addPoint(patrol, false);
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

    private static int score(MinecraftServer server, net.minecraft.world.scores.ScoreHolder who, String name) {
        var board = server.getScoreboard();
        var objective = board.getObjective(name);
        var info = objective == null ? null : board.getPlayerScoreInfo(who, objective);
        return info == null ? 0 : info.value();
    }

    private void finish(MinecraftServer server, String outcome, String reason) {
        var result = new CompoundTag();
        result.putString("result", outcome);
        if (!reason.isEmpty()) result.putString("reason", reason);
        server.getCommandStorage().set(STATUS, result);
        if (active && !reason.isEmpty()) for (var player : server.getPlayerList().getPlayers()) {
            if (participating(player)) player.sendSystemMessage(net.minecraft.network.chat.Component.literal(reason));
        }
        clean();
    }

    private void clean() {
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