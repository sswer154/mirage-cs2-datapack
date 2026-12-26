package com.sandrone.cs2pve.hunt;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/** Brigadier command suite: /cs2hunt join/leave/spec/start/shop/trap/vote/status/records + debug. */
public final class HuntCommands {
    private static final List<String> DIFFS = List.of("normal", "hard", "hell");
    private static final List<String> SPECS = List.of("firepower", "medic", "cryo");

    private static HuntSession active;
    private static String lobbyMapId = "whitebox_test";
    private static HuntDifficulty lobbyDiff = HuntDifficulty.NORMAL;
    private static final List<UUID> lobby = new ArrayList<>();
    private static final Map<UUID, HuntFrenzySpec> chosenSpecs = new LinkedHashMap<>();

    public static HuntSession active() { return active != null && !active.isEnded() ? active : null; }

    public static void clearAll(String reason) {
        if (active != null) {
            active.close(reason);
            active = null;
        }
        lobby.clear();
    }

    public static void register(RegisterCommandsEvent event) {
        LiteralArgumentBuilder<CommandSourceStack> root = Commands.literal("cs2hunt")
                .executes(ctx -> ok(ctx.getSource(),
                        "§6[猎场] §fjoin <map> [diff] | spec <firepower|medic|cryo> | start | shop | trap <id> | vote <retry|quit> | leave | records"));

        root.then(Commands.literal("join")
                .then(Commands.argument("map", StringArgumentType.word())
                        .suggests((ctx, b) -> SharedSuggestionProvider.suggest(HuntLoader.mapIds(), b))
                        .executes(ctx -> join(ctx.getSource(), StringArgumentType.getString(ctx, "map"), "normal"))
                        .then(Commands.argument("difficulty", StringArgumentType.word())
                                .suggests((ctx, b) -> SharedSuggestionProvider.suggest(DIFFS, b))
                                .executes(ctx -> join(ctx.getSource(),
                                        StringArgumentType.getString(ctx, "map"),
                                        StringArgumentType.getString(ctx, "difficulty"))))));

        root.then(Commands.literal("leave").executes(ctx -> leave(ctx.getSource())));

        root.then(Commands.literal("spec")
                .then(Commands.argument("spec", StringArgumentType.word())
                        .suggests((ctx, b) -> SharedSuggestionProvider.suggest(SPECS, b))
                        .executes(ctx -> {
                            ServerPlayer p = ctx.getSource().getPlayerOrException();
                            HuntFrenzySpec spec = HuntFrenzySpec.parse(StringArgumentType.getString(ctx, "spec"));
                            chosenSpecs.put(p.getUUID(), spec);
                            HuntSession s = active();
                            if (s != null && s.stateOf(p.getUUID()) != null) {
                                s.stateOf(p.getUUID()).spec = spec;
                            }
                            return ok(ctx.getSource(), "§a[狂热] 已选择专精「" + spec.label + "」：" + spec.summary());
                        })));

        root.then(Commands.literal("start").executes(ctx -> start(ctx.getSource())));

        root.then(Commands.literal("shop").executes(ctx -> {
            ServerPlayer p = ctx.getSource().getPlayerOrException();
            HuntSession s = active();
            if (s == null || !s.hasMember(p.getUUID())) return fail(ctx.getSource(), "当前不在猎场对局中。");
            if (!s.isInSafehouse(p)) return fail(ctx.getSource(), "请前往安全屋或检查点后再打开商店。");
            HuntShop.open(p, s.stateOf(p.getUUID()), s, false);
            return 1;
        }));

        root.then(Commands.literal("trap")
                .then(Commands.argument("id", StringArgumentType.word())
                        .executes(ctx -> {
                            ServerPlayer p = ctx.getSource().getPlayerOrException();
                            HuntSession s = active();
                            if (s == null || !s.hasMember(p.getUUID())) return fail(ctx.getSource(), "当前不在猎场对局中。");
                            boolean ok = s.traps.activate(s.level, p, s.stateOf(p.getUUID()),
                                    StringArgumentType.getString(ctx, "id"), s);
                            return ok ? 1 : 0;
                        })));

        root.then(Commands.literal("vote")
                .then(Commands.literal("retry").executes(ctx -> vote(ctx.getSource(), true)))
                .then(Commands.literal("quit").executes(ctx -> vote(ctx.getSource(), false))));

        root.then(Commands.literal("branch")
                .then(Commands.argument("stageId", StringArgumentType.word())
                        .executes(ctx -> {
                            HuntSession s = active();
                            if (s == null) return fail(ctx.getSource(), "当前没有进行中的猎场。");
                            s.chooseBranch(StringArgumentType.getString(ctx, "stageId"));
                            return 1;
                        })));

        root.then(Commands.literal("status").executes(ctx -> {
            HuntSession s = active();
            if (s == null) {
                return ok(ctx.getSource(), "§7[猎场] 准备队列 " + lobby.size() + "/4 | 地图: "
                        + lobbyMapId + "（" + lobbyDiff.label + "）");
            }
            return ok(ctx.getSource(), "§6[猎场] §f" + s.map.name() + " | 阶段 "
                    + s.graph.indexOfCurrent() + "/" + s.graph.totalStages()
                    + " | 活跃怪 " + s.horde.activeCount() + "（替补 " + s.horde.reserveCount() + "）");
        }));

        root.then(Commands.literal("records").executes(ctx -> {
            var all = HuntRecords.all();
            if (all.isEmpty()) return ok(ctx.getSource(), "§7[猎场] 暂无通关纪录。");
            for (var r : all.values()) {
                ctx.getSource().sendSuccess(() -> Component.literal(
                        "§e" + r.mapId() + " [" + r.difficulty() + "] §a" + r.rank()
                                + " §f分:" + r.bestScore() + " 最快:" + r.bestTimeSeconds() + "s 通关:" + r.clears()), false);
            }
            return 1;
        }));

        root.then(Commands.literal("debug").requires(s -> s.hasPermission(2))
                .then(Commands.literal("stage")
                        .then(Commands.argument("stageId", StringArgumentType.word())
                                .executes(ctx -> {
                                    HuntSession s = active();
                                    if (s == null) return fail(ctx.getSource(), "请先 /cs2hunt start 开局。");
                                    s.debugJumpStage(StringArgumentType.getString(ctx, "stageId"));
                                    return 1;
                                })))
                .then(Commands.literal("boss")
                        .then(Commands.argument("bossId", StringArgumentType.word())
                                .executes(ctx -> {
                                    HuntSession s = active();
                                    if (s == null) return fail(ctx.getSource(), "请先 /cs2hunt start 开局。");
                                    s.debugSpawnBoss(StringArgumentType.getString(ctx, "bossId"));
                                    return 1;
                                })))
                .then(Commands.literal("preview")
                        .executes(ctx -> preview(ctx.getSource(), lobbyMapId))
                        .then(Commands.argument("mapId", StringArgumentType.word())
                                .suggests((ctx, b) -> SharedSuggestionProvider.suggest(HuntLoader.mapIds(), b))
                                .executes(ctx -> preview(ctx.getSource(), StringArgumentType.getString(ctx, "mapId")))))
                .then(Commands.literal("stop").executes(ctx -> {
                    clearAll("§e[调试] 管理员已中止猎场对局。");
                    return 1;
                })));

        event.getDispatcher().register(root);
    }

    private static int join(CommandSourceStack src, String mapId, String diffStr) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        if (active() != null) return fail(src, "当前已有猎场对局正在进行。");
        HuntMapDef def = HuntLoader.map(mapId);
        if (def == null) return fail(src, "未找到地图：" + mapId + "（已加载：" + HuntLoader.mapIds() + "）");
        ServerPlayer p = src.getPlayerOrException();
        lobbyMapId = mapId;
        lobbyDiff = HuntDifficulty.parse(diffStr);
        if (!lobby.contains(p.getUUID())) {
            if (lobby.size() >= 4) return fail(src, "猎场小队已满（4/4）。");
            lobby.add(p.getUUID());
        }
        chosenSpecs.putIfAbsent(p.getUUID(), HuntFrenzySpec.FIREPOWER);
        return ok(src, "§a[猎场] 已加入 " + def.name() + "（" + lobbyDiff.label + "） "
                + lobby.size() + "/4，用 /cs2hunt spec 选择狂热专精，/cs2hunt start 出击。");
    }

    private static int leave(CommandSourceStack src) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer p = src.getPlayerOrException();
        lobby.remove(p.getUUID());
        HuntSession s = active();
        if (s != null && s.hasMember(p.getUUID())) {
            HuntFairPlayBridge.clearGunModifier(p);
            HuntFairPlayBridge.restoreInventory(p);
            p.removeTag(HuntSession.MEMBER_TAG);
            p.removeTag(HuntSession.DOWN_TAG);
            p.getPersistentData().remove(HuntSession.ENTRY_INV_KEY);
        }
        return ok(src, "§7[猎场] 已离开队伍。");
    }

    private static int start(CommandSourceStack src) {
        if (active() != null) return fail(src, "已有进行中的猎场对局。");
        HuntMapDef def = HuntLoader.map(lobbyMapId);
        if (def == null) return fail(src, "地图未加载：" + lobbyMapId);
        List<ServerPlayer> squad = new ArrayList<>();
        for (UUID id : lobby) {
            ServerPlayer p = src.getServer().getPlayerList().getPlayer(id);
            if (p != null) squad.add(p);
        }
        if (squad.isEmpty()) return fail(src, "队伍为空，请先 /cs2hunt join <map>。");
        ServerLevel level = src.getLevel();
        BlockPos anchor = BlockPos.containing(src.getPosition());
        HuntSession s = new HuntSession(src.getServer(), level, def, lobbyDiff, anchor, squad, chosenSpecs);
        if (!s.begin()) return fail(src, "启动猎场失败，请检查日志。");
        active = s;
        lobby.clear();
        return 1;
    }

    private static int vote(CommandSourceStack src, boolean retry) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        HuntSession s = active();
        if (s == null || !s.checkpoint.isVoting()) return fail(src, "当前没有团灭投票。");
        ServerPlayer p = src.getPlayerOrException();
        s.checkpoint.vote(p.getUUID(), retry);
        return ok(src, "§e[投票] 已投「" + (retry ? "检查点重试" : "退出") + "」。");
    }

    private static int preview(CommandSourceStack src, String mapId) {
        HuntMapDef def = HuntLoader.map(mapId);
        if (def == null) return fail(src, "未知地图：" + mapId);
        ServerLevel level = src.getLevel();
        HuntMapDef.Vec3i anchor = new HuntMapDef.Vec3i(
                BlockPos.containing(src.getPosition()).getX(),
                BlockPos.containing(src.getPosition()).getY(),
                BlockPos.containing(src.getPosition()).getZ());
        for (var d : def.destructibles()) {
            HuntMapDef.Vec3i p = d.pos().resolve(def.anchorOrigin(), anchor);
            level.sendParticles(ParticleTypes.FLAME, p.x() + 0.5, p.y() + 1.0, p.z() + 0.5, 10, 0.3, 0.6, 0.3, 0.02);
        }
        for (var s : def.stages()) {
            for (var pt : s.portals()) {
                HuntMapDef.Vec3i p = pt.pos().resolve(def.anchorOrigin(), anchor);
                level.sendParticles(ParticleTypes.PORTAL, p.x() + 0.5, p.y() + 1.0, p.z() + 0.5, 10, 0.3, 0.6, 0.3, 0.02);
            }
        }
        return ok(src, "§d[预览] 已用粒子标注 " + def.name() + " 的 " + def.destructibles().size()
                + " 个目标与 " + def.stages().size() + " 个阶段刷怪口。");
    }

    private static int ok(CommandSourceStack src, String msg) {
        src.sendSuccess(() -> Component.literal(msg), false);
        return 1;
    }

    private static int fail(CommandSourceStack src, String msg) {
        src.sendFailure(Component.literal(msg));
        return 0;
    }

    private HuntCommands() {}
}
