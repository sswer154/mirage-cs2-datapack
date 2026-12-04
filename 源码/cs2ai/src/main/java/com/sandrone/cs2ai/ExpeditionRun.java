package com.sandrone.cs2ai;

import com.mojang.brigadier.arguments.StringArgumentType;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

final class ExpeditionRun {
    static final ResourceLocation STATUS = ResourceLocation.fromNamespaceAndPath("cs2ai", "expedition_status");
    static final String BOT = "cs2_expedition_bot";
    private static final int HOLD_TICKS = 100;
    private final BotAuthoring.Spawner spawner;
    private final List<TrainingBot> spawned = new ArrayList<>();
    private final Set<String> activated = new HashSet<>();
    private final List<Trigger> triggers = new ArrayList<>();
    private CompoundTag placements;
    private boolean prepared;
    private boolean active;
    private int startTick;
    private int evacAt;

    private record Trigger(String name, String action, String group, String dimension, BlockPos point, AABB region) {}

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
        event.getDispatcher().register(Commands.literal("cs2expedition").requires(s -> s.hasPermission(2) && s.getEntity() == null)
                .then(Commands.literal("prepare").then(Commands.argument("map", StringArgumentType.word()).executes(ctx ->
                        prepare(ctx.getSource().getServer(), StringArgumentType.getString(ctx, "map"))))));
    }

    private int prepare(MinecraftServer server, String map) {
        if (active || prepared) return 0;
        var layout = server.getCommandStorage().get(BotAuthoring.STORAGE);
        var records = layout.getCompound("interactions");
        placements = layout.getCompound("placements").copy();
        var groups = layout.getCompound("groups");
        CompoundTag regions;
        try {
            var api = Class.forName("com.sandrone.cs2shop.RegionEditorAccess");
            regions = (CompoundTag) api.getMethod("runtimeRegions", MinecraftServer.class, String.class)
                    .invoke(null, server, map);
        } catch (ReflectiveOperationException | LinkageError unavailable) {
            return 0;
        }
        if (regions == null) return 0;
        for (String id : records.getAllKeys()) {
            var row = records.getCompound(id);
            if (!map.equals(row.getString("map"))) continue;
            String action = row.getString("action");
            String group = row.getString("group");
            if (action.equals("activate_group")) {
                if (!map.equals(groups.getCompound(group).getString("map")) || members(group).isEmpty()) return invalid();
            } else if (!action.equals("evacuate") || !row.contains("region")) return invalid();

            if (row.contains("region")) {
                var region = regions.getCompound(row.getString("region"));
                if (region.isEmpty()) return invalid();
                var bounds = new AABB(region.getDouble("x"), region.getDouble("y"), region.getDouble("z"),
                        region.getDouble("endX"), region.getDouble("endY"), region.getDouble("endZ"));
                triggers.add(new Trigger(row.getString("name"), action, group, region.getString("dimension"), null, bounds));
            } else if (row.contains("point") && !row.getString("dimension").isBlank()) {
                triggers.add(new Trigger(row.getString("name"), action, group, row.getString("dimension"),
                        BlockPos.of(row.getLong("point")), null));
            } else return invalid();
        }
        if (triggers.stream().noneMatch(t -> t.action.equals("evacuate"))
                || triggers.stream().noneMatch(t -> t.action.equals("activate_group"))) return invalid();
        server.getCommandStorage().set(STATUS, new CompoundTag());
        prepared = true;
        startTick = server.getTickCount();
        return 1;
    }

    private int invalid() {
        clean();
        return 0;
    }

    private List<CompoundTag> members(String group) {
        return placements.getAllKeys().stream().sorted().map(placements::getCompound)
                .filter(row -> group.equals(row.getString("group"))).toList();
    }

    private void interact(PlayerInteractEvent.RightClickBlock event) {
        if (!active || event.getHand() != InteractionHand.MAIN_HAND
                || !(event.getEntity() instanceof ServerPlayer player) || !participating(player)) return;
        String dimension = player.serverLevel().dimension().location().toString();
        for (var trigger : triggers) {
            if (trigger.point != null && trigger.dimension.equals(dimension) && trigger.point.equals(event.getPos())) {
                activate(player, trigger);
                return;
            }
        }
    }

    private void activate(ServerPlayer player, Trigger trigger) {
        if (!trigger.action.equals("activate_group") || !activated.add(trigger.group)) return;
        var members = members(trigger.group);
        if (members.size() > 16 || spawned.stream().filter(TrainingBot::isAlive).count() + members.size() > 16) {
            finish(player.server, "failed");
            return;
        }
        for (var member : members) {
            TrainingBot next = null;
            for (var value : member.getList("spawns", Tag.TAG_COMPOUND)) {
                var point = (CompoundTag) value;
                if (!point.getString("dimension").equals(player.serverLevel().dimension().location().toString())) continue;
                var pos = BlockPos.of(point.getLong("pos"));
                if (!player.serverLevel().isPositionEntityTicking(pos)
                        || spawned.stream().anyMatch(bot -> bot.isAlive() && bot.distanceToSqr(Vec3.atBottomCenterOf(pos)) < 1)) continue;
                var source = player.server.createCommandSourceStack().withLevel(player.serverLevel())
                        .withRotation(new net.minecraft.world.phys.Vec2(0, point.getFloat("yaw"))).withSuppressedOutput();
                next = spawner.make(source, Vec3.atBottomCenterOf(pos), BotAuthoring.Setup.read(member.getCompound("setup")));
                if (next != null) break;
            }
            if (next == null) {
                finish(player.server, "failed");
                return;
            }
            spawned.add(next);
            for (var raw : member.getList("path", Tag.TAG_COMPOUND)) {
                var point = (CompoundTag) raw;
                if (point.getString("dimension").equals(player.serverLevel().dimension().location().toString())) {
                    next.brain.addPoint(Vec3.atBottomCenterOf(BlockPos.of(point.getLong("pos"))), false);
                }
            }
        }
    }

    private void tick(ServerTickEvent.Post event) {
        var server = event.getServer();
        if (!prepared && !active) return;
        if (!inPhase(server)) {
            if (active || server.getTickCount() - startTick > 2) clean();
            return;
        }
        active = true;
        var players = server.getPlayerList().getPlayers().stream().filter(ExpeditionRun::participating).toList();
        for (var trigger : triggers) {
            if (!active) return;
            if (trigger.region != null && trigger.action.equals("activate_group")) {
                for (var player : players) {
                    if (inside(player, trigger)) {
                        activate(player, trigger);
                        if (!active) return;
                        break;
                    }
                }
            }
        }
        if (!active) return;
        boolean cleared = triggers.stream().filter(t -> t.action.equals("activate_group"))
                .allMatch(t -> activated.contains(t.group)) && spawned.stream().noneMatch(TrainingBot::isAlive);
        boolean evacuating = cleared && !players.isEmpty() && triggers.stream().filter(t -> t.action.equals("evacuate"))
                .anyMatch(t -> players.stream().allMatch(player -> inside(player, t)));
        if (!evacuating) evacAt = 0;
        else if (evacAt == 0) evacAt = server.getTickCount() + HOLD_TICKS;
        else if (server.getTickCount() >= evacAt) {
            finish(server, "success");
            return;
        }
        if (server.getTickCount() % 20 == 0) {
            String text = evacuating ? "撤离倒计时 " + ((evacAt - server.getTickCount() + 19) / 20)
                    : cleared ? "小队已清除 · 前往撤离区" : "探索地图并清除已配置的守卫";
            for (var player : players) RegionEditor.say(player, text);
        }
    }

    private static boolean inside(ServerPlayer player, Trigger trigger) {
        return player.serverLevel().dimension().location().toString().equals(trigger.dimension) && trigger.region.contains(player.position());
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

    private void finish(MinecraftServer server, String outcome) {
        var result = new CompoundTag();
        result.putString("result", outcome);
        server.getCommandStorage().set(STATUS, result);
        clean();
    }

    private void clean() {
        spawned.forEach(TrainingBot::discard);
        spawned.clear();
        activated.clear();
        triggers.clear();
        active = false;
        prepared = false;
        evacAt = 0;
    }
}
