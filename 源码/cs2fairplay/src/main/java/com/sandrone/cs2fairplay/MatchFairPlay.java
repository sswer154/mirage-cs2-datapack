package com.sandrone.cs2fairplay;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetCameraPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.scores.ScoreHolder;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.living.LivingSwapItemsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.Comparator;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class MatchFairPlay {
    private static final ScoreHolder STATE = ScoreHolder.forNameOnly("#state");
    private static final ScoreHolder SOLO = ScoreHolder.forNameOnly("#solo");
    private static final String REQUIREMENT = "正式赛需要兼容的 CS2 Fair Play 模组，并禁用小地图及雷达模组。";
    private static final Set<ServerPlayer> WAITING = Collections.newSetFromMap(new IdentityHashMap<>());
    private static final Map<ServerPlayer, Cs2FairPlay.Policy> SENT = new IdentityHashMap<>();
    private static final Map<ServerPlayer, ServerPlayer> CAST_TARGETS = new IdentityHashMap<>();

    private MatchFairPlay() {}

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        var root = Commands.literal("cs2fairplay").requires(source -> source.hasPermission(2))
                .then(Commands.literal("ready").executes(context -> require(context.getSource().getPlayerOrException())))
                .then(Commands.literal("check_start").executes(context -> checkStart(context.getSource())))
        .then(Commands.literal("footsteps_all")
                .then(Commands.literal("on").executes(context -> setFootsteps(context, true))
                        .then(Commands.argument("players", EntityArgument.players())
                                .executes(context -> setFootsteps(context, true))))
                .then(Commands.literal("off").executes(context -> setFootsteps(context, false))
                        .then(Commands.argument("players", EntityArgument.players())
                                .executes(context -> setFootsteps(context, false)))))
                .then(Commands.literal("check_formal").executes(context -> checkFormal(context.getSource())))
                .then(Commands.literal("join_t").executes(context -> checkJoin(context.getSource(), "cs2_t")))
                .then(Commands.literal("join_ct").executes(context -> checkJoin(context.getSource(), "cs2_ct")))
                .then(Commands.literal("lobby").executes(context ->
                        sendToLobby(context.getSource().getPlayerOrException()) ? 1 : 0))
                .then(Commands.literal("return_cast").executes(context -> returnCast(context.getSource().getServer())))
                .then(Commands.literal("detach_cast").executes(context -> {
                    var viewer = context.getSource().getPlayerOrException();
                    if (!team(viewer).equals("cs2_cast")) return 0;
                    stopCast(viewer);
                    return 1;
                }))
                .then(Commands.literal("watch").executes(context ->
                        watch(context.getSource().getPlayerOrException(), 0) ? 1 : 0));
        InputAuditServer.commands(root);
        event.getDispatcher().register(root);
        event.getDispatcher().register(Commands.literal("cs2watch")
                .then(Commands.literal("stop").executes(context -> {
                    var viewer = context.getSource().getPlayerOrException();
                    if (!isCaster(viewer)) return 0;
                    stopCast(viewer);
                    return 1;
                }))
                .then(Commands.argument("player", EntityArgument.player()).executes(context ->
                        startCast(context.getSource().getPlayerOrException(), EntityArgument.getPlayer(context, "player")))));
    }

    private static boolean isCaster(ServerPlayer player) {
        return player.isSpectator() && team(player).equals("cs2_cast");
    }

    private static boolean canFollow(ServerPlayer viewer, ServerPlayer target) {
        return isCaster(viewer) && followPhase(viewer.getServer()) && Cs2FairPlay.ready(viewer)
                && livingParticipant(target);
    }

    private static boolean followPhase(MinecraftServer server) {
        int phase = score(server, STATE, "cs2_state");
        return phase >= 2 && phase <= 4;
    }

    static boolean publishesSpectatorFov(ServerPlayer player) {
        return active(player.getServer()) && livingParticipant(player);
    }

    private static int startCast(ServerPlayer viewer, ServerPlayer target) {
        if (!canFollow(viewer, target)) {
            viewer.sendSystemMessage(Component.literal("请使用服务端同版的公平模组，并选择本回合存活的参赛者。"));
            return 0;
        }
        viewer.setCamera(target);
        return 1;
    }

    private static void stopCast(ServerPlayer viewer) {
        CAST_TARGETS.remove(viewer);
        viewer.setCamera(null);
        SpectatorFov.clearViewer(viewer);
    }

    private static int returnCast(MinecraftServer server) {
        int returned = 0;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (team(player).equals("cs2_cast")) {
                stopCast(player);
                if (sendToLobby(player)) returned++;
            }
        }
        return returned;
    }

    private static int setFootsteps(CommandContext<CommandSourceStack> context, boolean on)
            throws CommandSyntaxException {
        java.util.Collection<ServerPlayer> targets;
        try {
            targets = EntityArgument.getPlayers(context, "players");
        } catch (IllegalArgumentException e) {
            ServerPlayer self = context.getSource().getPlayer();
            if (self == null) return 0;
            targets = List.of(self);
        }
        for (ServerPlayer target : targets) ServerFootsteps.allow(target, on);
        String names = targets.stream().map(ServerPlayer::getScoreboardName).reduce((a, b) -> a + ", " + b).orElse("");
        context.getSource().sendSuccess(() -> Component.literal(
                (on ? "已开启 " : "已关闭 ") + names + " 的塔科夫脚步"), true);
        return targets.size();
    }

    private static int checkStart(CommandSourceStack source) {
        var online = source.getServer().getPlayerList().getPlayers();
        var blocked = online.stream().filter(MatchFairPlay::onTeam).filter(player -> !Cs2FairPlay.ready(player)).toList();
        if (blocked.isEmpty()) return 1;
        var starter = source.getEntity();
        var recipients = online.stream().filter(player -> onTeam(player) || isCaster(player)
                || player == starter || (!(starter instanceof ServerPlayer) && player.hasPermissions(2))).toList();
        for (var player : blocked) {
            String reason;
            if (!Cs2FairPlay.installed(player)) {
                reason = "未安装 cs2fairplay";
            } else if (!Cs2FairPlay.versionMatches(player)) {
                reason = "cs2fairplay 版本与服务器不一致（需要 " + Cs2FairPlay.version() + "）";
            } else {
                reason = "未通过 cs2fairplay 公平校验，请禁用受限地图模组";
            }
            var message = Component.literal("无法开始比赛：" + player.getGameProfile().getName() + " " + reason)
                    .withStyle(ChatFormatting.RED);
            // A menu or command block can call the function without a player command source.
            for (var recipient : recipients) recipient.sendSystemMessage(message);
            if (!(starter instanceof ServerPlayer)) {
                source.getServer().sendSystemMessage(message);
            }
        }
        return 0;
    }

    private static int checkFormal(CommandSourceStack source) {
        return checkPlayers(source, source.getServer().getPlayerList().getPlayers().stream()
                .filter(MatchFairPlay::participant).toList());
    }

    private static int checkJoin(CommandSourceStack source, String side) throws CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        MinecraftServer server = source.getServer();
        if (formal(server)) return require(player);
        if (!active(server) || server.getPlayerList().getPlayers().stream()
                .noneMatch(p -> p != player && participant(p) && !side.equals(team(p)))) return 1;
        if (require(player) == 0) return 0;
        return checkFormal(source);
    }

    private static int checkPlayers(CommandSourceStack source, List<ServerPlayer> players) {
        var missing = players.stream().filter(p -> !Cs2FairPlay.ready(p)).toList();
        if (missing.isEmpty()) return 1;
        // The caller may retry the check every tick from the automatic training transition.
        if (!source.isSilent() || source.getServer().getTickCount() % 40 == 0) {
            for (var player : missing) {
                player.displayClientMessage(Component.literal(REQUIREMENT), true);
            }
        }
        if (!source.isSilent()) {
            String names = String.join("、", missing.stream().map(ServerPlayer::getScoreboardName).toList());
            source.sendFailure(Component.literal("未满足正式赛要求：" + names));
        }
        return 0;
    }

    private static int require(ServerPlayer player) {
        if (Cs2FairPlay.ready(player)) return 1;
        player.sendSystemMessage(Component.literal(REQUIREMENT));
        return 0;
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        var playerList = event.getServer().getPlayerList();
        WAITING.removeIf(player -> playerList.getPlayer(player.getUUID()) != player);
        SENT.keySet().removeIf(player -> playerList.getPlayer(player.getUUID()) != player);
        CAST_TARGETS.keySet().removeIf(player -> playerList.getPlayer(player.getUUID()) != player);
        BombSpectator.prune(playerList);
        for (var player : playerList.getPlayers()) {
            boolean restricted = restrictsPlayerInput(player);
            boolean watching = isTeamViewer(player);
            if (watching || queuedViewer(player) || BombSpectator.eligible(player)) {
                watch(player, 0);
            } else {
                WAITING.remove(player);
                if (BombSpectator.release(player) && player.isSpectator() && participant(player)
                        && score(player.getServer(), player, "cs2_alive") == 0) sendToLobby(player);
            }
            var castTarget = CAST_TARGETS.get(player);
            if (castTarget != null && (player.getCamera() != castTarget || !canFollow(player, castTarget))) {
                stopCast(player);
                castTarget = null;
            }
            boolean casting = castTarget != null;
            if (Cs2FairPlay.ready(player)) {
                boolean waitingInLobby = WAITING.contains(player) && !player.isSpectator();
                boolean sampleView = publishesSpectatorFov(player);
                if (!sampleView) SpectatorFov.clearSample(player);
                boolean watchingBomb = BombSpectator.watching(player, player.getCamera());
                boolean watchingTeam = watching && player.isSpectator();
                var policy = new Cs2FairPlay.Policy((restricted && !waitingInLobby)
                        || casting || watchingTeam || watchingBomb,
                        watchingTeam || watchingBomb, casting, inPreparation(player),
                        sampleView, watchingBomb);
                if (!policy.equals(SENT.put(player, policy))) {
                    PacketDistributor.sendToPlayer(player, policy);
                }
                if (player.getCamera() instanceof ServerPlayer target
                        && ((policy.watchingTeam() && validTarget(player, target)) || target == castTarget)) {
                    SpectatorFov.update(player, target);
                    SpectatorFlash.update(player, target);
                } else {
                    SpectatorFlash.clear(player);
                    SpectatorFov.clearViewer(player);
                }
            } else {
                SENT.remove(player);
                SpectatorFov.forget(player);
                SpectatorFlash.logout(player);
            }
        }
    }

    public static boolean restrictsPlayerInput(ServerPlayer player) {
        return formal(player.getServer()) && participant(player);
    }

    public static boolean inPreparation(ServerPlayer player) {
        return player.isAlive() && !player.isSpectator()
                && state(player.getServer(), "#state", "cs2_state") == 2;
    }

    @SubscribeEvent
    public static void swapHands(LivingSwapItemsEvent.Hands event) {
        if (event.getEntity() instanceof ServerPlayer player && restrictsPlayerInput(player)
                && (!inPreparation(player) || !AmmoBoxSwap.allowed(player.getMainHandItem(), player.getOffhandItem()))) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void startTracking(PlayerEvent.StartTracking event) {
        var target = event.getTarget();
        if (event.getEntity() instanceof ServerPlayer viewer && (BombSpectator.watching(viewer, target)
                || target instanceof ServerPlayer targetPlayer && isWatchingPlayer(viewer, targetPlayer))) {
            // Vanilla ignores an early camera packet if the target has not spawned on the client yet.
            viewer.connection.send(new ClientboundSetCameraPacket(target));
        }
    }

    public static boolean isWatchingPlayer(ServerPlayer viewer, ServerPlayer target) {
        return viewer.isSpectator() && viewer.getCamera() == target
                && ((isTeamViewer(viewer) && validTarget(viewer, target))
                        || (CAST_TARGETS.get(viewer) == target && canFollow(viewer, target)));
    }

    @SubscribeEvent
    public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            WAITING.remove(player);
            SENT.remove(player);
            CAST_TARGETS.remove(player);
            BombSpectator.discard(player);
            SpectatorFov.forget(player);
            SpectatorFlash.logout(player);
        }
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        WAITING.clear();
        SENT.clear();
        CAST_TARGETS.clear();
        BombSpectator.stop();
        SpectatorFov.stop();
        SpectatorFlash.stop();
    }

    static boolean watch(ServerPlayer viewer, int direction) {
        if (isCaster(viewer)) return cycleCast(viewer, direction);
        if (!viewer.isSpectator()) return false;
        boolean teamWatch = isTeamViewer(viewer) || queuedViewer(viewer);
        boolean bombWatch = BombSpectator.eligible(viewer);
        if (!teamWatch && !bombWatch) return false;
        if (direction != 0 && (viewer.getCamera() == viewer || BombSpectator.target(viewer) != null)) return false;
        var candidates = candidates(viewer);
        if (bombWatch && candidates.isEmpty() && BombSpectator.follow(viewer)) {
            WAITING.remove(viewer);
            return true;
        }
        boolean wasWatchingBomb = BombSpectator.release(viewer);
        if (!teamWatch) {
            if (wasWatchingBomb) {
                if (candidates.isEmpty()) sendToLobby(viewer);
                else viewer.setCamera(candidates.getFirst());
            }
            return false;
        }
        if (candidates.isEmpty()) {
            if (WAITING.add(viewer)) {
                viewer.setCamera(null);
                if (sendToLobby(viewer) && isTeamViewer(viewer)) {
                    // Keep normal lobby movement without allowing spectator flight back into the arena.
                    viewer.setGameMode(GameType.ADVENTURE);
                }
                String reason = queuedViewer(viewer) ? "已在大厅等待下一回合入场。"
                        : "没有存活队友，已返回大厅等待下一回合。";
                viewer.sendSystemMessage(Component.literal(reason));
            }
            return true;
        }
        WAITING.remove(viewer);
        int current = candidates.indexOf(viewer.getCamera());
        if (direction != 0 || current < 0) {
            int index = cycleIndex(current, direction, candidates.size());
            viewer.setCamera(candidates.get(index));
        }
        return true;
    }

    private static boolean cycleCast(ServerPlayer viewer, int direction) {
        var current = CAST_TARGETS.get(viewer);
        if (current == null || viewer.getCamera() != current || direction == 0) return false;
        var pool = viewer.getServer().getPlayerList().getPlayers().stream()
                .filter(target -> canFollow(viewer, target))
                .sorted(Comparator.comparing(ServerPlayer::getUUID)).toList();
        if (pool.isEmpty()) return false;
        var target = pool.get(cycleIndex(pool.indexOf(current), direction, pool.size()));
        if (target != current) viewer.setCamera(target);
        return true;
    }

    static int cycleIndex(int current, int direction, int size) {
        if (current < 0) return direction < 0 ? size - 1 : 0;
        return Math.floorMod(current + direction, size);
    }

    static void exitFollow(ServerPlayer viewer) {
        if (isCaster(viewer) && CAST_TARGETS.get(viewer) == viewer.getCamera()) {
            stopCast(viewer);
        }
    }

    public static boolean allowCamera(ServerPlayer viewer, Entity target) {
        var bombTarget = BombSpectator.target(viewer);
        if (bombTarget != null) return target == bombTarget;
        if (isCaster(viewer)) return castCamera(viewer, target);
        var castTarget = CAST_TARGETS.get(viewer);
        if (castTarget != null) return target == castTarget;
        if (!blocksSpectatorTeleport(viewer)) return true;
        if (target == null || target == viewer) return candidates(viewer).isEmpty();
        return target instanceof ServerPlayer player && validTarget(viewer, player);
    }

    private static boolean castCamera(ServerPlayer viewer, Entity target) {
        if (target == null || target == viewer) {
            CAST_TARGETS.remove(viewer);
            SpectatorFov.clearViewer(viewer);
            return true;
        }
        if (target instanceof ServerPlayer player) {
            if (canFollow(viewer, player)) {
                var previous = CAST_TARGETS.put(viewer, player);
                if (previous != player) {
                    viewer.sendSystemMessage(Component.literal("正在跟随 " + player.getGameProfile().getName()
                            + "。也可使用 /cs2watch stop 退出。"));
                }
                return true;
            }
            viewer.displayClientMessage(Component.literal(!Cs2FairPlay.ready(viewer)
                    ? "附身需要使用与服务端同版的公平模组。"
                    : "只能附身本回合存活的参赛者"), true);
        }
        return false;
    }

    public static boolean blocksSpectatorTeleport(ServerPlayer viewer) {
        return viewer.isSpectator() && (isTeamViewer(viewer) || queuedViewer(viewer) || CAST_TARGETS.containsKey(viewer)
                || BombSpectator.target(viewer) != null);
    }

    private static List<ServerPlayer> candidates(ServerPlayer viewer) {
        return viewer.getServer().getPlayerList().getPlayers().stream()
                .filter(p -> validTarget(viewer, p))
                .sorted(Comparator.comparing(ServerPlayer::getUUID)).toList();
    }

    private static boolean validTarget(ServerPlayer viewer, ServerPlayer target) {
        return target != viewer && team(viewer).equals(team(target)) && livingParticipant(target);
    }

    private static boolean livingParticipant(ServerPlayer target) {
        return participant(target) && target.isAlive() && !target.isSpectator()
                && score(target.getServer(), target, "cs2_alive") == 1
                && target.getServer().getPlayerList().getPlayer(target.getUUID()) == target;
    }

    private static boolean sendToLobby(ServerPlayer player) {
        String teamLobby = switch (team(player)) {
            case "cs2_t" -> "cs2_lobby_t";
            case "cs2_ct" -> "cs2_lobby_ct";
            default -> null;
        };
        if (teamLobby != null && teleportToMarker(player, teamLobby)) return true;
        return teleportToMarker(player, "cs2_lobby");
    }

    private static boolean teleportToMarker(ServerPlayer player, String tag) {
        for (ServerLevel level : player.getServer().getAllLevels()) {
            var points = level.getEntities(EntityType.MARKER, p -> p.getTags().contains(tag));
            if (!points.isEmpty()) {
                var point = points.getFirst();
                player.teleportTo(level, point.getX(), point.getY(), point.getZ(), point.getYRot(), point.getXRot());
                return true;
            }
        }
        return false;
    }

    private static boolean isTeamViewer(ServerPlayer player) {
        MinecraftServer server = player.getServer();
        if (!active(server) || !participant(player) || score(server, player, "cs2_alive") != 0) return false;
        int mode = score(server, SOLO, "cs2_counts");
        return mode == 0 || ((mode == 1 || mode == 2) && Cs2FairPlay.ready(player));
    }

    private static boolean queuedViewer(ServerPlayer player) {
        int queued = score(player.getServer(), player, "cs2_queued_team");
        return formal(player.getServer()) && !participant(player) && (queued == 1 || queued == 2);
    }

    static boolean participant(ServerPlayer player) {
        return onTeam(player) && score(player.getServer(), player, "cs2_inmatch") == 1;
    }

    static boolean onTeam(ServerPlayer player) {
        String side = team(player);
        return side.equals("cs2_t") || side.equals("cs2_ct");
    }

    private static String team(ServerPlayer player) {
        return player.getTeam() == null ? "" : player.getTeam().getName();
    }

    static boolean formal(MinecraftServer server) {
        return active(server) && score(server, SOLO, "cs2_counts") == 0;
    }

    private static boolean active(MinecraftServer server) {
        int phase = score(server, STATE, "cs2_state");
        return phase >= 1 && phase <= 6;
    }

    static int score(MinecraftServer server, ScoreHolder holder, String objectiveName) {
        var board = server.getScoreboard();
        var objective = board.getObjective(objectiveName);
        var value = objective == null ? null : board.getPlayerScoreInfo(holder, objective);
        return value == null ? 0 : value.value();
    }

    static int state(MinecraftServer server, String holder, String objective) {
        return score(server, ScoreHolder.forNameOnly(holder), objective);
    }
}
