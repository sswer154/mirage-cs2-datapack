package com.sandrone.cs2pve.hunt;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.ClickEvent;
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
    private static final HuntQueue lobby = new HuntQueue();

    public static HuntSession active() { return active != null && !active.isEnded() ? active : null; }

    public static void clearAll(String reason) {
        if (active != null) {
            active.close(reason);
            active = null;
        }
        lobby.clear();
    }

    public static void onServerStopping() {
        clearAll("§7[猎场] 服务器停止，未完成返还的背包会在下次登录时恢复。");
    }

    public static void onLogout(ServerPlayer p) {
        lobby.leave(p.getUUID());
        var session = active();
        if (session != null && session.hasMember(p.getUUID())) session.leave(p);
    }

    public static void onLogin(ServerPlayer p) {
        if (!HuntReturn.pending(p)) return;
        var session = active();
        if (session != null && session.hasMember(p.getUUID())) session.leave(p);
        else HuntReturn.restore(p);
    }

    static Component action(String label, String command) {
        return Component.literal(label).withStyle(style -> style.withClickEvent(
                new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/cs2hunt " + command)));
    }

    private static String mapName(String id) {
        var map = HuntLoader.map(id);
        return map == null || "whitebox_test".equals(id) ? "猎场" : map.name();
    }

    public static void register(RegisterCommandsEvent event) {
        LiteralArgumentBuilder<CommandSourceStack> root = Commands.literal("cs2hunt")
                .executes(ctx -> ok(ctx.getSource(),
                        "§6[猎场] §fjoin <地图> [难度] · spec <firepower|medic|cryo> · prepare 大厅准备 · start 出发\nready 进图集结 · frenzy · shop · trap <id> · vote <retry|quit> · leave · status · records"));

        HuntDeployment.register(root);
        // Staging is held in the queue, not on the player. Include it before
        // a different inventory owner can claim the same player.
        root.then(Commands.literal("seat_free").requires(src -> src.hasPermission(2)).executes(ctx -> {
            UUID id = ctx.getSource().getPlayerOrException().getUUID();
            var session = active();
            return lobby.members.contains(id) || session != null && session.hasMember(id) ? 0 : 1;
        }));

        root.then(Commands.literal("join")
                .then(Commands.argument("map", StringArgumentType.word())
                        .suggests((ctx, b) -> SharedSuggestionProvider.suggest(HuntLoader.mapIds().stream()
                                .filter(id -> HuntMapDef.canSelect(id, ctx.getSource().hasPermission(2))), b))
                        .executes(ctx -> join(ctx.getSource(), StringArgumentType.getString(ctx, "map"), "normal"))
                        .then(Commands.argument("difficulty", StringArgumentType.word())
                                .suggests((ctx, b) -> SharedSuggestionProvider.suggest(DIFFS, b))
                                .executes(ctx -> join(ctx.getSource(),
                                        StringArgumentType.getString(ctx, "map"),
                                        StringArgumentType.getString(ctx, "difficulty"))))));

        // Explicit opt-in keeps a standalone command-only party compatible.
        root.then(Commands.literal("enlist").then(Commands.argument("difficulty", StringArgumentType.word())
                .executes(ctx -> join(ctx.getSource(), HuntDeployment.METRO,
                        StringArgumentType.getString(ctx, "difficulty"), true))));
        root.then(Commands.literal("prepare").executes(ctx -> {
            var src = ctx.getSource();
            var id = src.getPlayerOrException().getUUID();
            if (active() != null || !HuntDeployment.METRO.equals(lobbyMapId) || !lobby.members.contains(id))
                return fail(src, "请先加入 0号封锁线 小队。");
            return ok(src, lobby.toggle(id) ? "§a[猎场] 已准备出发。" : "§e[猎场] 已取消准备。");
        }));
        root.then(Commands.literal("leave").executes(ctx -> leave(ctx.getSource())));

        root.then(Commands.literal("spec")
                .then(Commands.argument("spec", StringArgumentType.word())
                        .suggests((ctx, b) -> SharedSuggestionProvider.suggest(SPECS, b))
                        .executes(ctx -> {
                            ServerPlayer p = ctx.getSource().getPlayerOrException();
                            HuntFrenzySpec spec = HuntFrenzySpec.parse(StringArgumentType.getString(ctx, "spec"));
                            if (active() != null) return fail(ctx.getSource(), "请在开局前选择专精。");
                            lobby.choose(p.getUUID(), spec);
                            return ok(ctx.getSource(), "§a[狂热] 已选择专精「" + spec.label + "」：" + spec.summary());
                        })));

        root.then(Commands.literal("start").executes(ctx -> start(ctx.getSource())));

        root.then(Commands.literal("ready").executes(ctx -> {
            ServerPlayer p = ctx.getSource().getPlayerOrException();
            var session = active();
            if (session == null || !session.isCombatant(p)) return fail(ctx.getSource(), "当前不能确认。");
            return session.ready(p) ? 1 : 0;
        }));

        root.then(Commands.literal("frenzy").executes(ctx -> {
            ServerPlayer p = ctx.getSource().getPlayerOrException();
            var s = active();
            if (s == null || !s.isCombatant(p)) return fail(ctx.getSource(), "当前不能使用狂热。");
            return s.activateFrenzy(p) ? 1 : fail(ctx.getSource(), "狂热能量不足或技能正在生效。");
        }));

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
                        .suggests((ctx, b) -> SharedSuggestionProvider.suggest(
                                active() == null ? List.<String>of() : active().traps.trapIds(), b))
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
                            if (s == null || !s.isCombatant(ctx.getSource().getPlayerOrException())) {
                                return fail(ctx.getSource(), "当前不能选择路线。");
                            }
                            return s.chooseBranch(StringArgumentType.getString(ctx, "stageId")) ? 1
                                    : fail(ctx.getSource(), "当前阶段没有这条分支。");
                        })));

        root.then(Commands.literal("status").executes(ctx -> {
            HuntSession s = active();
            if (s == null) {
                if (lobby.members.isEmpty()) return ok(ctx.getSource(), "当前没有猎场队伍。");
                return ok(ctx.getSource(), "§7[猎场] " + lobby.members.size() + "/4 人 · "
                        + mapName(lobbyMapId) + "（" + lobbyDiff.label + "）");
            }
            return ok(ctx.getSource(), "§6[猎场] §f" + s.map.name() + " | 阶段 "
                    + s.graph.indexOfCurrent() + "/" + s.graph.totalStages()
                    + " | " + s.objectiveText() + (s.horde.activeCount() > 0 ? " · 场上敌人 " + s.horde.activeCount() : ""));
        }));

        root.then(Commands.literal("records").executes(ctx -> {
            java.util.Map<String, HuntRecords.RecordEntry> all;
            try {
                all = HuntRecords.readForDisplay();
            } catch (IllegalStateException unavailable) {
                return fail(ctx.getSource(), "通关纪录暂时无法读取，请稍后再试。");
            }
            if (all.isEmpty()) return ok(ctx.getSource(), "§7[猎场] 暂无通关纪录。");
            for (var r : all.values()) {
                ctx.getSource().sendSuccess(() -> Component.literal(
                        "§e" + mapName(r.mapId()) + " [" + HuntDifficulty.parse(r.difficulty()).label + "] §a" + r.rank()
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
                                    String target = StringArgumentType.getString(ctx, "stageId");
                                    if (s.map.stages().stream().noneMatch(stage -> stage.id().equals(target))) {
                                        return fail(ctx.getSource(), "未知阶段 " + target);
                                    }
                                    s.debugJumpStage(target);
                                    return s.isEnded() ? 0 : 1;
                                })))
                .then(Commands.literal("boss")
                        .then(Commands.argument("bossId", StringArgumentType.word())
                                .executes(ctx -> {
                                    HuntSession s = active();
                                    if (s == null) return fail(ctx.getSource(), "请先 /cs2hunt start 开局。");
                                    String boss = StringArgumentType.getString(ctx, "bossId");
                                    if (!s.map.bosses().containsKey(boss)) return fail(ctx.getSource(), "未知首领 " + boss);
                                    s.debugSpawnBoss(boss);
                                    return 1;
                                })))
                .then(Commands.literal("preview")
                        .executes(ctx -> preview(ctx.getSource(), lobbyMapId))
                        .then(Commands.argument("mapId", StringArgumentType.word())
                                .suggests((ctx, b) -> SharedSuggestionProvider.suggest(HuntLoader.mapIds().stream()
                                        .filter(id -> HuntMapDef.canSelect(id, ctx.getSource().hasPermission(2))), b))
                                .executes(ctx -> preview(ctx.getSource(), StringArgumentType.getString(ctx, "mapId")))))
                .then(Commands.literal("stop").executes(ctx -> {
                    clearAll("§e[猎场] 本局已由管理员中止。");
                    return 1;
                })));

        event.getDispatcher().register(root);
    }

    private static void adviseClient(ServerPlayer p, String mapId) {
        if (HuntDeployment.METRO.equals(mapId) && HuntBossWire.connected(p)
                && !p.connection.hasChannel(HuntBossWire.PosePayload.TYPE)) {
            p.sendSystemMessage(Component.literal("§e[0 号封锁线] 可能缺少首领模型和技能预警。"
                    + "可继续参赛，建议使用更新器更新后重启游戏。"));
        }
    }

    /** Optional server-to-server API. Only immutable-by-copy vanilla data crosses the module boundary. */
    public static CompoundTag lobbyView(CommandSourceStack src) {
        var view = new CompoundTag();
        var session = active();
        boolean busy = session != null || !lobby.members.isEmpty();
        boolean other = busy && !HuntDeployment.METRO.equals(session != null ? session.map.id() : lobbyMapId);
        view.putBoolean("loaded", HuntLoader.map(HuntDeployment.METRO) != null);
        view.putBoolean("bound", HuntDeployment.bound(src));
        view.putBoolean("other", other);
        view.putBoolean("active", session != null);
        if (other) return view;
        if (busy) view.putString("difficulty", (session != null ? session.difficulty : lobbyDiff).id);
        var members = new ListTag();
        if (session != null) {
            for (var p : session.onlineMembers()) {
                members.add(member(p.getUUID(), session.stateOf(p.getUUID()).spec, false));
            }
        } else {
            for (var id : lobby.members) members.add(member(id, lobby.specs.get(id), lobby.isReady(id)));
        }
        view.put("members", members);
        for (var spec : HuntFrenzySpec.values()) {
            view.putString(spec.id, spec.label);
            view.putString(spec.id + "_info", spec.summary());
        }
        return view;
    }

    private static CompoundTag member(UUID id, HuntFrenzySpec spec, boolean ready) {
        var m = new CompoundTag();
        m.putUUID("id", id);
        m.putString("spec", spec.id);
        m.putBoolean("ready", ready);
        return m;
    }

    private static int join(CommandSourceStack src, String mapId, String diffStr) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        return join(src, mapId, diffStr, false);
    }

    private static int join(CommandSourceStack src, String mapId, String diffStr, boolean fromMenu)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        if (active() != null) return fail(src, "当前已有猎场对局正在进行。");
        HuntMapDef def = HuntLoader.map(mapId);
        if (def == null) return fail(src, "未找到地图：" + mapId);
        if (!HuntMapDef.canSelect(def.id(), src.hasPermission(2))) {
            return fail(src, "该地图仅限管理员选择。可用 /cs2hunt join metro_zero normal 加入《0号封锁线》。");
        }
        ServerPlayer p = src.getPlayerOrException();
        if (!DIFFS.contains(diffStr)) return fail(src, "请指定 normal、hard 或 hell。");
        if (!lobby.members.isEmpty() && (!lobbyMapId.equals(mapId) || lobbyDiff != HuntDifficulty.parse(diffStr))) {
            return fail(src, "现有队伍已选择 " + mapName(lobbyMapId) + "（" + lobbyDiff.label + "），请勿中途切换。");
        }
        if (HuntReturn.pending(p)) return fail(src, "上局返还尚未完成，请先 /cs2hunt leave。");
        var dispatcher = p.server.getCommands().getDispatcher();
        var control = dispatcher.getRoot().getChild("cs2lobby");
        if (control != null && control.getChild("can_hunt") != null
                && dispatcher.execute("cs2lobby can_hunt", p.createCommandSourceStack().withPermission(2).withSuppressedOutput()) != 1)
            return fail(src, "请先退出其他队伍，再加入猎场。");
        if (!HuntReturn.canEnter(p)) return fail(src, "请先结束其他对局、关闭外部容器并检查背包。");
        if (fromMenu && !HuntDeployment.bound(src)) return fail(src, "0号封锁线 尚未绑定，请联系管理员。");
        boolean added = !lobby.members.contains(p.getUUID());
        if (!lobby.join(p.getUUID(), fromMenu)) return fail(src, "猎场小队已满（4/4）。");
        lobbyMapId = mapId;
        lobbyDiff = HuntDifficulty.parse(diffStr);
        if (added) adviseClient(p, mapId);
        return ok(src, "§a[猎场] 已加入 " + def.name() + "（" + lobbyDiff.label + "） "
                + lobby.members.size() + "/4，" + (lobby.requiresReady() ? "请从大厅或用 /cs2hunt prepare 准备出发。"
                : "用 /cs2hunt spec 选择狂热专精，/cs2hunt start 出击。"));
    }

    private static int leave(CommandSourceStack src) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer p = src.getPlayerOrException();
        lobby.leave(p.getUUID());
        HuntSession s = active();
        if (s != null && s.hasMember(p.getUUID())) s.leave(p);
        else if (HuntReturn.pending(p)) HuntReturn.restore(p);
        if (HuntReturn.pending(p)) return fail(src, "已退出，原背包尚未返还，请稍后重试。");
        return ok(src, "§7[猎场] 已离开队伍。");
    }

    private static int start(CommandSourceStack src) {
        if (active() != null) return fail(src, "已有进行中的猎场对局。");
        if (!src.hasPermission(2) && (!(src.getEntity() instanceof ServerPlayer initiator)
                || !lobby.members.contains(initiator.getUUID()))) return fail(src, "只有队员或管理员可发起本局。");
        HuntMapDef def = HuntLoader.map(lobbyMapId);
        if (def == null) return fail(src, "猎场地图暂不可用，请联系管理员。");
        List<ServerPlayer> squad = new ArrayList<>();
        for (UUID id : lobby.members) {
            ServerPlayer p = src.getServer().getPlayerList().getPlayer(id);
            if (p != null) squad.add(p);
        }
        if (squad.isEmpty()) return fail(src, "队伍为空，请先 /cs2hunt join <map>。");
        if (squad.size() != lobby.members.size()) return fail(src, "有队员离线，请检查队伍。");
        if (!lobby.canStart()) return fail(src, "队伍尚未全员准备，请通过大厅或 /cs2hunt prepare 确认。");
        var site = HuntDeployment.resolve(src, def);
        if (site == null) return 0;
        ServerLevel level = site.level();
        BlockPos anchor = site.anchor();
        HuntSession s = new HuntSession(src.getServer(), level, def, lobbyDiff, anchor, squad, lobby.specs);
        active = s; // Actors spawned in begin() must already be visible to members.
        boolean started = false;
        try {
            started = s.begin();
            if (!started) return fail(src, "启动猎场失败，请检查地图和队员状态。");
        } finally {
            if (!started) {
                active = null;
                s.close("");
            }
        }
        for (var p : squad) adviseClient(p, def.id());
        lobby.clear();
        return 1;
    }

    private static int vote(CommandSourceStack src, boolean retry) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        HuntSession s = active();
        if (s == null || !s.checkpoint.isVoting()) return fail(src, "当前没有团灭投票。");
        ServerPlayer p = src.getPlayerOrException();
        if (!s.hasMember(p.getUUID())) return fail(src, "只有本局队员可以投票。");
        if (retry && !s.difficulty.canRetry(s.checkpoint.retriesUsed())) return fail(src, "重试次数已用尽。");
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
