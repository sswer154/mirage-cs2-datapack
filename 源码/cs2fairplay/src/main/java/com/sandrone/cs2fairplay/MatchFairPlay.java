package com.sandrone.cs2fairplay;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetCameraPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.network.protocol.game.ServerboundTeleportToEntityPacket;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.ScoreHolder;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingKnockBackEvent;
import net.neoforged.neoforge.event.entity.living.LivingSwapItemsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.Comparator;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class MatchFairPlay {
    private static final ScoreHolder STATE = ScoreHolder.forNameOnly("#state");
    private static final ScoreHolder SOLO = ScoreHolder.forNameOnly("#solo");
    private static final String REQUIREMENT = "正式赛需要兼容的 CS2 Fair Play 模组，且已安装模组须通过准入。";
    private static final ObserverRegistry OBSERVERS = new ObserverRegistry();
    private static final Map<ServerPlayer, Cs2FairPlay.Policy> SENT = new IdentityHashMap<>();
    private static final Map<MinecraftServer, Integer> LAST_PHASE = new java.util.WeakHashMap<>();
    private static ServerPlayer internalCameraViewer;

    private MatchFairPlay() {}

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        var root = Commands.literal("cs2fairplay").requires(source -> source.hasPermission(2))
                .then(ModAdmission.command())
                .then(Commands.literal("clean_blood").executes(ctx -> {
                    var source = ctx.getSource();
                    int cleared = RoundBloodDecals.nearby(source.getLevel(),
                            net.minecraft.core.BlockPos.containing(source.getPosition()));
                    source.sendSuccess(() -> Component.literal("附近已清除 " + cleared + " 层血迹。"), true);
                    return 1;
                }))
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
                .then(Commands.literal("terminal_watch").executes(context -> {
                    var viewer = context.getSource().getPlayerOrException();
                    var seat = pveSeat(viewer);
                    if (!seat.watching() || seat.arena() != SpectatorRules.Arena.TERMINAL) return 0;
                    return watch(viewer, viewer.getCamera() == viewer ? 0 : 1) ? 1 : 0;
                }))
                .then(Commands.literal("watch").executes(context ->
                        watch(context.getSource().getPlayerOrException(), 0) ? 1 : 0));
        InputAuditServer.commands(root);
        event.getDispatcher().register(root);
        event.getDispatcher().register(Commands.literal("cs2watch")
                .then(Commands.literal("stop").executes(context -> {
                    var viewer = context.getSource().getPlayerOrException();
                    if (!isCaster(viewer)) return 0;
                    exitFollow(viewer);
                    return 1;
                }))
                .then(Commands.argument("player", EntityArgument.player()).executes(context ->
                        startCast(context.getSource().getPlayerOrException(), EntityArgument.getPlayer(context, "player")))));
    }

    private static SpectatorRules.Seat pveSeat(ServerPlayer player) {
        var seat = ChallengeMode.spectatorSeat(player);
        if (seat.member()) return seat;
        var tags = player.getTags();
        var terminal = SpectatorRules.terminal(tags.contains("cs2_terminal_member"), tags.contains("cs2_terminal"), player.isSpectator());
        if (terminal.member()) return terminal;
        var raid = SpectatorRules.raid(tags.contains("cs2_raid_member"), tags.contains("cs2_icebreaker"),
                tags.contains("cs2_raid_down"), player.isSpectator());
        if (raid.member()) return raid;
        var rainport = SpectatorRules.rainport(tags.contains("cs2_rainport_member"),
                tags.contains("cs2_rainport_down"), player.isSpectator());
        if (rainport.member()) return rainport;
        return SpectatorRules.hunt(tags.contains("cs2_hunt_member"),
                tags.contains("cs2_hunt_down"), player.isSpectator());
    }

    private static boolean pveRunning(MinecraftServer server, SpectatorRules.Arena requested) {
        for (var member : server.getPlayerList().getPlayers()) {
            var seat = pveSeat(member);
            if (seat.member() && (requested == SpectatorRules.Arena.NONE || seat.arena() == requested)) return true;
        }
        return false;
    }

    static final String PVE_CAST_TAG = "cs2_pve_casting";
    private static final String RAID_CAST_TAG = "cs2_raid_casting";
    private static final String TERMINAL_CAST_TAG = "cs2_terminal_casting";
    private static final String RAINPORT_CAST_TAG = "cs2_rainport_casting";

    static int observerRevision(ServerPlayer viewer) {
        return viewer == null ? 0 : OBSERVERS.revision(viewer.getUUID());
    }

    static String matchId(MinecraftServer server, SpectatorRules.Arena arena) {
        if (arena != SpectatorRules.Arena.NONE) return "pve:" + arena.name();
        if (active(server)) return "bomb";
        if (Deathmatch.inProgress(server)) return "dm";
        return "";
    }

    private static ObserverRegistry.TargetRef toTargetRef(ServerPlayer target) {
        var arena = pveSeat(target).arena();
        return new ObserverRegistry.TargetRef(target.getUUID(), target.getId(), arena,
                matchId(target.getServer(), arena));
    }

    private static boolean watchingPve(MinecraftServer server, ServerPlayer player) {
        var session = OBSERVERS.get(player.getUUID());
        if (session != null && session.isSuspended()) return false;
        var sessionArena = session != null && session.isFollowingCast() ? session.arena : SpectatorRules.Arena.NONE;
        return SpectatorRules.suppressesCompetitiveHud(
                isCaster(player), sessionArena, active(server) || Deathmatch.inProgress(server),
                pveRunning(server, SpectatorRules.Arena.NONE));
    }

    static boolean boardCaster(ServerPlayer player) {
        var session = OBSERVERS.get(player.getUUID());
        return (session == null || !session.isSuspended())
                && team(player).equals("cs2_cast") && isCaster(player) && !watchingPve(player.server, player)
                && score(player.server, player, "cs2_inmatch") != 1 && score(player.server, player, "cs2_dm") != 1;
    }

    private static boolean isCaster(ServerPlayer player) {
        if (!player.isSpectator() || pveSeat(player).member() || Deathmatch.hasParticipant(player)
                || participant(player) || queuedViewer(player)) return false;
        if (team(player).equals("cs2_cast")) return true;
        // Unaffiliated spectators can opt into PvE only. A dead combatant never gains caster privileges.
        return !active(player.server) && !Deathmatch.inProgress(player.server)
                && !ModeOwnership.occupied(player)
                && !ChallengeMode.hasReturn(player)
                && pveRunning(player.server, SpectatorRules.Arena.NONE);
    }

    private static boolean canFollow(ServerPlayer viewer, ServerPlayer target) {
        if (target == viewer || !isCaster(viewer) || !Cs2FairPlay.ready(viewer) || !livingCastParticipant(target))
            return false;
        var session = OBSERVERS.get(viewer.getUUID());
        var targetArena = pveSeat(target).arena();
        if (session != null && session.isFollowingCast()
                && (session.arena != targetArena || !session.matchId.equals(matchId(target.server, targetArena)))) {
            return false;
        }
        return targetArena != SpectatorRules.Arena.NONE || team(viewer).equals("cs2_cast");
    }

    private static boolean isCurrentTargetLegal(ServerPlayer viewer, ObserverSession session) {
        if (session == null || session.targetUuid == null) return false;
        var target = viewer.server.getPlayerList().getPlayer(session.targetUuid);
        return target != null && canFollow(viewer, target);
    }

    private static boolean followPhase(MinecraftServer server) {
        return active(server) || Deathmatch.inProgress(server) || pveRunning(server, SpectatorRules.Arena.NONE);
    }

    private static boolean castParticipant(ServerPlayer target) {
        return participant(target) || Deathmatch.hasParticipant(target) || pveSeat(target).member();
    }

    private static boolean livingCastParticipant(ServerPlayer target) {
        if (!target.isAlive() || target.isSpectator() || target.hasDisconnected()
                || target.getServer().getPlayerList().getPlayer(target.getUUID()) != target) return false;
        var seat = pveSeat(target);
        if (seat.member()) return seat.standing();
        return active(target.server) && livingParticipant(target) || Deathmatch.hasParticipant(target);
    }

    static ServerPlayer pveWatchTarget(ServerPlayer viewer) {
        return viewer.getCamera() instanceof ServerPlayer target && pveSeat(target).standing()
                && isWatchingPlayer(viewer, target) ? target : null;
    }

    // A shared overworld is not a match identity. A free caster receives a HUD only when unambiguous.
    private static SpectatorRules.Arena pveHudArena(MinecraftServer server, ServerPlayer player) {
        if (!isCaster(player)) return SpectatorRules.Arena.NONE;
        var session = OBSERVERS.get(player.getUUID());
        if (session != null && session.isSuspended()) return SpectatorRules.Arena.NONE;
        if (session != null && session.isFollowingCast()) return session.arena;
        if (!team(player).equals("cs2_cast") || active(server) || Deathmatch.inProgress(server))
            return SpectatorRules.Arena.NONE;
        var result = SpectatorRules.Arena.NONE;
        for (var member : server.getPlayerList().getPlayers()) {
            if (member.level() != player.level()) continue;
            var arena = pveSeat(member).arena();
            if (arena == SpectatorRules.Arena.NONE) continue;
            if (result != SpectatorRules.Arena.NONE && result != arena) return SpectatorRules.Arena.NONE;
            result = arena;
        }
        return result;
    }

    static List<ServerPlayer> pveHudViewers(MinecraftServer server, SpectatorRules.Arena arena) {
        return server.getPlayerList().getPlayers().stream()
                .filter(player -> pveHudArena(server, player) == arena).toList();
    }

    static boolean publishesSpectatorFov(ServerPlayer player) {
        return OBSERVERS.isObserved(player.getUUID()) && livingCastParticipant(player)
                && SpectatorFov.supportsSampling(player);
    }

    static void forEachInEyeViewer(ServerPlayer target,
                                   java.util.function.BiConsumer<ServerPlayer, Integer> action) {
        if (target == null || action == null || !publishesSpectatorFov(target)) return;
        var subscriberIds = OBSERVERS.inEyeSubscribers(target.getUUID());
        if (subscriberIds.isEmpty()) return;
        var players = target.server.getPlayerList();
        for (var viewerId : subscriberIds) {
            var viewer = players.getPlayer(viewerId);
            if (viewer == null || viewer == target || !SpectatorFov.supportsView(viewer)
                    || !isWatchingPlayer(viewer, target)) {
                continue;
            }
            int revision = OBSERVERS.revision(viewerId);
            if (revision > 0) action.accept(viewer, revision);
        }
    }

    private static String castReadyFailure(ServerPlayer viewer) {
        // A ready viewer failed the target/seat check, not a separate participant-only policy.
        if (Cs2FairPlay.ready(viewer)) return null;
        return SpectatorRules.castReadyFailure(
                Cs2FairPlay.installed(viewer),
                Cs2FairPlay.versionMatches(viewer),
                Cs2FairPlay.version(),
                ModAdmission.restriction(viewer),
                Cs2FairPlay.hasChannel(viewer, Cs2FairPlay.Policy.TYPE.id()));
    }

    private static String castFollowFailure(ServerPlayer viewer, ServerPlayer target) {
        var session = OBSERVERS.get(viewer.getUUID());
        var targetArena = target == null ? SpectatorRules.Arena.NONE : pveSeat(target).arena();
        boolean arenaMismatch = session != null && session.isFollowingCast()
                && target != null && session.arena != targetArena;
        boolean nonCasterPvp = target != null && targetArena == SpectatorRules.Arena.NONE
                && !team(viewer).equals("cs2_cast");
        return SpectatorRules.castFollowFailure(
                isCaster(viewer),
                viewer.isSpectator(),
                castReadyFailure(viewer),
                followPhase(viewer.getServer()),
                target == viewer,
                target != null && castParticipant(target),
                target != null && livingCastParticipant(target),
                arenaMismatch,
                nonCasterPvp);
    }

    private static int startCast(ServerPlayer viewer, ServerPlayer target) {
        if (!isCaster(viewer) || !Cs2FairPlay.ready(viewer) || !followPhase(viewer.getServer())) {
            viewer.sendSystemMessage(Component.literal(castFollowFailure(viewer, target)));
            return 0;
        }
        if (canFollow(viewer, target)) {
            attachCast(viewer, target);
            return 1;
        }
        if (castParticipant(target) && !livingCastParticipant(target) && skipDeadAndAttach(viewer, target, true)) {
            return 1;
        }
        viewer.sendSystemMessage(Component.literal(castFollowFailure(viewer, target)));
        return 0;
    }

    private static void setCameraInternal(ServerPlayer viewer, Entity target) {
        var previous = internalCameraViewer;
        internalCameraViewer = viewer;
        try {
            viewer.setCamera(target);
        } finally {
            internalCameraViewer = previous;
        }
    }

    private static void attachCast(ServerPlayer viewer, ServerPlayer target) {
        var ref = toTargetRef(target);
        var transition = OBSERVERS.attachInEye(viewer.getUUID(), ObserverSession.Role.CASTER, ref,
                SpectatorFov.supportsView(viewer));
        if (viewer.getCamera() != target) {
            setCameraInternal(viewer, target);
        }
        if (transition.changed()) {
            SpectatorFov.clearViewer(viewer);
        }
        SpectatorFov.update(viewer, target);
        SpectatorFlash.update(viewer, target);
        ChallengeGuns.syncObserver(viewer, target);
        CastBoard.markDirty();
    }

    private static void enterCastWaiting(ServerPlayer viewer) {
        var prev = OBSERVERS.get(viewer.getUUID());
        var arena = prev != null && prev.isFollowingCast() ? prev.arena : SpectatorRules.Arena.NONE;
        var mid = matchId(viewer.getServer(), arena);
        OBSERVERS.enterWaiting(viewer.getUUID(), ObserverSession.Role.CASTER, arena, mid);
        var session = OBSERVERS.get(viewer.getUUID());
        if (viewer.getCamera() != viewer) {
            setCameraInternal(viewer, null);
        }
        SpectatorFov.clearViewer(viewer);
        SpectatorFlash.clear(viewer);
        ChallengeGuns.clearObserver(viewer);
        if (session != null && !session.waitingNotified) {
            session.waitingNotified = true;
            viewer.displayClientMessage(Component.literal(Deathmatch.inProgress(viewer.getServer())
                    ? "当前没有存活参赛者，等待复活（按退出键或 /cs2watch stop 解除跟随）"
                    : "当前没有存活参赛者，等待下一回合…（按退出键或 /cs2watch stop 解除跟随）"), true);
        }
    }

    private static boolean skipDeadAndAttach(ServerPlayer viewer, ServerPlayer deadTarget, boolean announceSkip) {
        var arena = pveSeat(deadTarget).arena();
        if (arena == SpectatorRules.Arena.NONE && !team(viewer).equals("cs2_cast")) return false;
        var session = OBSERVERS.get(viewer.getUUID());
        if (session != null && session.isFollowingCast() && session.arena != arena) return false;
        var targetRef = toTargetRef(deadTarget);
        var candidates = castCandidates(viewer);
        var candidateRefs = candidates.stream().map(MatchFairPlay::toTargetRef).toList();
        var outcome = OBSERVERS.selectExplicit(viewer.getUUID(), ObserverSession.Role.CASTER, targetRef,
                false, true, false, candidateRefs, SpectatorFov.supportsView(viewer));
        if (outcome.mode() == ObserverSession.Mode.WAITING || outcome.target() == null) {
            enterCastWaiting(viewer);
            return true;
        }
        var next = viewer.getServer().getPlayerList().getPlayer(outcome.target().uuid());
        if (next == null) {
            enterCastWaiting(viewer);
            return true;
        }
        attachCast(viewer, next);
        if (announceSkip) {
            viewer.displayClientMessage(Component.literal("目标已阵亡，已自动切换至 " + next.getGameProfile().getName()), true);
        }
        return true;
    }

    private static List<ServerPlayer> castCandidates(ServerPlayer viewer) {
        return viewer.getServer().getPlayerList().getPlayers().stream()
                .filter(target -> canFollow(viewer, target))
                .sorted(Comparator.comparing(ServerPlayer::getUUID)).toList();
    }

    private static ServerPlayer nextAfterUuid(List<ServerPlayer> pool, UUID anchor) {
        for (var candidate : pool) {
            if (candidate.getUUID().compareTo(anchor) > 0) return candidate;
        }
        return pool.getFirst();
    }

    private static void stopCast(ServerPlayer viewer) {
        var session = OBSERVERS.get(viewer.getUUID());
        OBSERVERS.detachToFreeOrRemove(viewer.getUUID(), session != null && session.seatEntered);
        if (viewer.getCamera() != viewer) {
            setCameraInternal(viewer, null);
        }
        SpectatorFov.clearViewer(viewer);
        SpectatorFlash.clear(viewer);
        ChallengeGuns.clearObserver(viewer);
        CastBoard.markDirty();
    }

    private static void finishViewing(ServerPlayer player) {
        BombSpectator.discard(player);
        OBSERVERS.remove(player.getUUID());
        if (player.getCamera() != player) {
            setCameraInternal(player, null);
        }
        SpectatorFov.clearViewer(player);
        SpectatorFlash.clear(player);
        ChallengeGuns.clearObserver(player);
        SENT.remove(player);
        CastBoard.markDirty();
        // A discarded target can already have been cleared on the server only.
        player.connection.send(new net.minecraft.network.protocol.game.ClientboundSetCameraPacket(player));
    }

    static boolean competitiveCaster(ServerPlayer player) {
        return team(player).equals("cs2_cast") && !player.getTags().contains(PVE_CAST_TAG);
    }

    static int returnCast(MinecraftServer server) {
        int returned = 0;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (competitiveCaster(player)) {
                // Keep the caster seat and inventory, but leave spectator controls in the lobby.
                finishViewing(player);
                player.setGameMode(GameType.ADVENTURE);
                player.removeEffect(MobEffects.INVISIBILITY);
                player.removeEffect(MobEffects.NIGHT_VISION);
                server.getCommands().performPrefixedCommand(player.createCommandSourceStack()
                        .withPermission(2).withSuppressedOutput(), "function cs2:util/freeze_unlock");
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
        var participants = online.stream().filter(MatchFairPlay::onTeam).toList();
        if (!admitRoster(source, participants)) return 0;
        Deathmatch.resetPauseScores(source.getServer());
        participants.forEach(Deathmatch::clearTransientStateForBombStart);
        return 1;
    }

    // Only validate the actual roster. Never reset match state or consume readiness here.
    static boolean admitRoster(CommandSourceStack source, List<ServerPlayer> roster) {
        var online = source.getServer().getPlayerList().getPlayers();
        Map<ServerPlayer, String> blocked = new java.util.LinkedHashMap<>();
        for (var player : roster) {
            String reason = admissionRestriction(player);
            if (reason != null) blocked.put(player, reason);
        }
        if (blocked.isEmpty()) return true;
        var starter = source.getEntity();
        var recipients = online.stream().filter(player -> roster.contains(player) || isCaster(player)
                || player == starter || (!(starter instanceof ServerPlayer) && player.hasPermissions(2))).toList();
        for (var entry : blocked.entrySet()) {
            var player = entry.getKey();
            ModAdmission.noteDeniedStart(player, entry.getValue());
            var message = Component.literal("无法开始比赛：" + player.getGameProfile().getName() + " " + entry.getValue())
                    .withStyle(ChatFormatting.RED);
            for (var recipient : recipients) recipient.sendSystemMessage(message);
            if (!(starter instanceof ServerPlayer)) {
                source.getServer().sendSystemMessage(message);
            }
        }
        return false;
    }

    private static int checkFormal(CommandSourceStack source) {
        return checkPlayers(source, source.getServer().getPlayerList().getPlayers().stream()
                .filter(MatchFairPlay::participant).toList());
    }

    private static int checkJoin(CommandSourceStack source, String side) throws CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        MinecraftServer server = source.getServer();
        if (ModeOwnership.occupied(player)) return 0;
        if (formal(server)) return require(player);
        if (!active(server) || server.getPlayerList().getPlayers().stream()
                .noneMatch(p -> p != player && participant(p) && !side.equals(team(p)))) return 1;
        if (require(player) == 0) return 0;
        return checkFormal(source);
    }

    private static int checkPlayers(CommandSourceStack source, List<ServerPlayer> players) {
        var missing = players.stream().filter(p -> admissionRestriction(p) != null).toList();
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

    static int require(ServerPlayer player) {
        String reason = admissionRestriction(player);
        if (reason == null) return 1;
        player.sendSystemMessage(Component.literal(reason));
        return 0;
    }

    static String admissionRestriction(ServerPlayer player) {
        if (ModAdmission.isNextMatchBypassed(player.getServer())) return null;
        if (!Cs2FairPlay.installed(player)) return "未安装 cs2fairplay";
        if (!Cs2FairPlay.versionMatches(player)) return "cs2fairplay 版本与服务器不一致（需要 " + Cs2FairPlay.version() + "）";
        String restriction = ModAdmission.restriction(player);
        if (restriction != null) return restriction;
        if (!ModAdmission.hasMod(player, "phantom_projection")) return "未安装 Phantom Projection（闪光黑屏需要）";
        return Cs2FairPlay.ready(player) ? null : REQUIREMENT;
    }

    private static final Map<UUID, int[]> REBINDS = new java.util.HashMap<>();

    private static void scheduleRebind(ServerPlayer player) {
        if (player.getServer() == null) return;
        REBINDS.put(player.getUUID(), new int[]{player.getServer().getTickCount() + 5, 0, 0});
    }

    private static void processRebinds(ServerTickEvent.Post event) {
        int now = event.getServer().getTickCount();
        var it = REBINDS.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            var player = event.getServer().getPlayerList().getPlayer(entry.getKey());
            if (player == null || player.isRemoved()) { it.remove(); continue; }
            int[] state = entry.getValue();
            if (now < state[0]) continue;
            boolean holdingGun = ProneTaCZ.holdingGun(player);
            if (holdingGun) {
                if (!ProneTaCZ.bound(player)) ProneTaCZ.forceRebind(player);
                if (ProneTaCZ.bound(player)) {
                    it.remove();
                    continue;
                }
                state[1]++;
                state[0] = now + 10;
                if (state[1] >= 3) {
                    ProneTaCZ.nudgeHeldSlot(player);
                    Cs2FairPlay.debug("[rebind] finished player={} bound={} mainhand={}",
                            player.getScoreboardName(), ProneTaCZ.bound(player),
                            BuiltInRegistries.ITEM.getKey(player.getMainHandItem().getItem()));
                    it.remove();
                }
            } else {
                // 复活时手上可能拿着商店/道具，等玩家切回枪械后再重绑。
                state[2] += 5;
                state[0] = now + 5;
                if (state[2] >= 400) {
                    Cs2FairPlay.debug("[rebind] expired player={} mainhand={}",
                            player.getScoreboardName(),
                            BuiltInRegistries.ITEM.getKey(player.getMainHandItem().getItem()));
                    it.remove();
                }
            }
        }
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        var server = event.getServer();
        int currentPhase = score(server, STATE, "cs2_state");
        Integer previousPhase = LAST_PHASE.put(server, currentPhase);
        if (previousPhase != null && previousPhase >= 1 && previousPhase <= 6
                && (currentPhase == 0 || currentPhase == 7)) {
            Deathmatch.resetPauseScores(server);
            for (var p : server.getPlayerList().getPlayers()) {
                resetJoinTriggers(server, p);
                var board = server.getScoreboard();
                if (!onTeam(p)) {
                    setIfPresent(board, p, "cs2_inmatch", 0);
                    setIfPresent(board, p, "cs2_lobby_side", 0);
                    setIfPresent(board, p, "cs2_dm", 0);
                }
            }
        }
        BombMatchTracker.sampleReview(server);
        Deathmatch.sampleReview(server);
        RoundBloodDecals.tickPve(server);
        processRebinds(event);
        var playerList = event.getServer().getPlayerList();
        OBSERVERS.prune(uuid -> playerList.getPlayer(uuid) != null);
        SENT.keySet().removeIf(player -> playerList.getPlayer(player.getUUID()) != player);
        BombSpectator.prune(playerList);
        SpectatorFov.prune(playerList);
        SpectatorFlash.prune(playerList);
        ChallengeGuns.prune(playerList);
        boolean bombActive = active(server);
        boolean dmActive = Deathmatch.inProgress(server);
        ModAdmission.syncMatchState(server, bombActive || dmActive);
        boolean pveActive = pveRunning(server, SpectatorRules.Arena.NONE);
        for (var player : playerList.getPlayers()) {
            var session = OBSERVERS.get(player.getUUID());
            boolean caster = team(player).equals("cs2_cast") && !pveSeat(player).member()
                    && !participant(player) && !Deathmatch.hasParticipant(player);
            boolean castSeat = caster && (bombActive || dmActive || pveActive);
            boolean pveOnly = pveActive && !bombActive && !dmActive;
            // Return only an adventure-mode caster whom this PvE round automatically moved to spectator.
            // A voluntary mode change, an existing spectator or an ordinary guest has no return claim.
            boolean wasAutoPve = session != null && session.autoEnteredPveSpectator;
            if ((!pveOnly || !caster || !player.isSpectator()) && wasAutoPve) {
                session.autoEnteredPveSpectator = false;
                if (caster && !castSeat && player.isSpectator()) {
                    finishViewing(player);
                    player.setGameMode(GameType.ADVENTURE);
                    sendToLobby(player);
                    session = OBSERVERS.get(player.getUUID());
                }
            }
            if (!castSeat) {
                if (session != null) {
                    session.seatEntered = false;
                    if (session.isFreeCaster() || session.isSuspended()) {
                        OBSERVERS.remove(player.getUUID());
                        session = null;
                    }
                }
            } else {
                session = OBSERVERS.getOrCreate(player.getUUID());
                boolean firstTick = !session.seatEntered;
                session.seatEntered = true;
                // Record the seat even if already spectating. Manual changes last until the caster leaves.
                if (player.isAlive() && SpectatorRules.enterCaster(firstTick, player.isSpectator())
                        && (!pveOnly || player.gameMode.getGameModeForPlayer() == GameType.ADVENTURE)) {
                    player.setGameMode(GameType.SPECTATOR);
                    if (pveOnly && player.isSpectator()) session.autoEnteredPveSpectator = true;
                    if (bombActive) {
                        player.addEffect(new MobEffectInstance(MobEffects.NIGHT_VISION, -1, 0, false, false));
                        player.addEffect(new MobEffectInstance(MobEffects.INVISIBILITY, -1, 0, false, false));
                    }
                }
                if (!player.isSpectator()) {
                    if (OBSERVERS.suspend(player.getUUID()).changed()) {
                        if (player.getCamera() != player) setCameraInternal(player, null);
                        SpectatorFov.clearViewer(player);
                        SpectatorFlash.clear(player);
                        ChallengeGuns.clearObserver(player);
                        // CastBoard.tick must see the old frame to send CLEAR exactly once.
                    }
                } else if (session.mode == ObserverSession.Mode.SUSPENDED
                        || session.role == ObserverSession.Role.NONE
                        || session.mode == ObserverSession.Mode.NONE) {
                    OBSERVERS.enterFree(player.getUUID(), SpectatorRules.Arena.NONE,
                            matchId(server, SpectatorRules.Arena.NONE));
                }
            }
            if (isFrozenInPreparation(player)) {
                dampenFrozenMotion(player);
            }
            boolean restricted = restrictsPlayerInput(player);
            boolean pveViewer = pveSeat(player).watching();
            if (pveViewer) {
                OBSERVERS.getOrCreate(player.getUUID()).pveViewerActive = true;
            } else if (session != null && session.pveViewerActive) {
                session.pveViewerActive = false;
                finishViewing(player);
                session = OBSERVERS.get(player.getUUID());
            }
            boolean watching = pveViewer || isTeamViewer(player);
            boolean queued = queuedViewer(player);
            if (watching && player.isAlive() && !player.isSpectator()
                    && state(player.getServer(), "#state", "cs2_state") == 5) {
                player.setGameMode(GameType.SPECTATOR);
            }
            if (watching || queued || BombSpectator.eligible(player)) {
                if (!watch(player, 0) && session != null && session.role != ObserverSession.Role.CASTER) {
                    OBSERVERS.remove(player.getUUID());
                }
            } else {
                if (session != null) session.lobbyWaitNotified = false;
                if (BombSpectator.release(player) && player.isSpectator() && participant(player)
                        && score(player.getServer(), player, "cs2_alive") == 0) sendToLobby(player);
                if (session != null && (session.role == ObserverSession.Role.BOMB_DEAD
                        || session.role == ObserverSession.Role.QUEUED
                        || session.role == ObserverSession.Role.PVE_DEAD)) {
                    OBSERVERS.remove(player.getUUID());
                }
            }
            session = OBSERVERS.get(player.getUUID());
            ServerPlayer castTarget = null;
            if (session != null && session.isFollowingCast()) {
                boolean sessionActive = session.arena == SpectatorRules.Arena.NONE
                        ? bombActive || dmActive : pveRunning(server, session.arena);
                if (!isCaster(player) || !sessionActive || !Cs2FairPlay.ready(player)
                        || !session.matchId.equals(matchId(server, session.arena))) {
                    stopCast(player);
                    session = OBSERVERS.get(player.getUUID());
                } else {
                    ServerPlayer currentTarget = session.targetUuid == null
                            ? null : playerList.getPlayer(session.targetUuid);
                    if (session.mode == ObserverSession.Mode.IN_EYE
                            && currentTarget != null && canFollow(player, currentTarget)) {
                        if (currentTarget.getId() != session.targetEntityId
                                || session.subscribedView != SpectatorFov.supportsView(player)) {
                            attachCast(player, currentTarget);
                        } else if (player.getCamera() != currentTarget) {
                            setCameraInternal(player, currentTarget);
                        }
                        castTarget = currentTarget;
                    } else {
                        // Target died, switched to spectator, or we are waiting across round end / halftime.
                        var pool = castCandidates(player);
                        if (!pool.isEmpty()) {
                            ServerPlayer next = null;
                            if (session.preferredTargetUuid != null) {
                                for (var candidate : pool) {
                                    if (candidate.getUUID().equals(session.preferredTargetUuid)) {
                                        next = candidate;
                                        break;
                                    }
                                }
                            }
                            if (next == null) {
                                UUID anchor = session.targetUuid != null ? session.targetUuid : session.preferredTargetUuid;
                                next = anchor != null ? nextAfterUuid(pool, anchor) : pool.getFirst();
                            }
                            attachCast(player, next);
                            castTarget = next;
                        } else {
                            enterCastWaiting(player);
                        }
                    }
                }
            }
            session = OBSERVERS.get(player.getUUID());
            if (session != null && session.cameraPingDue(
                    player.isSpectator() && player.getCamera() != player, net.minecraft.Util.getMillis())) {
                player.connection.send(new net.minecraft.network.protocol.common.ClientboundPingPacket(
                        server.getTickCount()));
            }
            boolean casting = session != null && session.isFollowingCast();
            boolean pveCast = pveActive && watchingPve(server, player);
            if (pveCast) player.addTag(PVE_CAST_TAG);
            else player.removeTag(PVE_CAST_TAG);
            var hudArena = pveCast ? pveHudArena(server, player) : SpectatorRules.Arena.NONE;
            if (hudArena == SpectatorRules.Arena.RAID) player.addTag(RAID_CAST_TAG);
            else player.removeTag(RAID_CAST_TAG);
            // A free camera with a PvE scoreboard has not opted in to the port's weather.
            if (casting && hudArena == SpectatorRules.Arena.TERMINAL) player.addTag(TERMINAL_CAST_TAG);
            else player.removeTag(TERMINAL_CAST_TAG);
            if (hudArena == SpectatorRules.Arena.RAINPORT) player.addTag(RAINPORT_CAST_TAG);
            else player.removeTag(RAINPORT_CAST_TAG);
            if (Cs2FairPlay.ready(player)) {
                boolean waitingInLobby = session != null && session.lobbyWaitNotified && !player.isSpectator();
                boolean sampleView = publishesSpectatorFov(player);
                if (!sampleView) SpectatorFov.clearSample(player);
                boolean watchingBomb = BombSpectator.watching(player, player.getCamera());
                boolean watchingTeam = (watching || (queued && session != null && session.isActiveInEye()))
                        && player.isSpectator();
                var policy = new Cs2FairPlay.Policy((restricted && (!waitingInLobby || raidInput(player)))
                        || casting || watchingTeam || watchingBomb,
                        watchingTeam || watchingBomb, casting, inPreparation(player),
                        sampleView, watchingBomb, (bombActive || dmActive) && !raidInput(player),
                        pveViewer || pveCast);
                if (!policy.equals(SENT.put(player, policy))) {
                    PacketDistributor.sendToPlayer(player, policy);
                }
                SpectatorFov.outlines(player, dmActive && caster && !pveCast && player.isSpectator()
                        && (session == null || !session.isSuspended()));
                if (player.getCamera() instanceof ServerPlayer target
                        && ((policy.watchingTeam() && validTarget(player, target)) || target == castTarget)) {
                    SpectatorFov.update(player, target);
                    SpectatorFlash.update(player, target);
                    ChallengeGuns.syncObserver(player, target);
                } else {
                    updateOwnFlash(player);
                    SpectatorFov.clearViewer(player);
                    ChallengeGuns.clearObserver(player);
                }
            } else {
                SENT.remove(player);
                SpectatorFov.forget(player);
                ChallengeGuns.clearObserver(player);
                updateOwnFlash(player);
            }
        }
        CastBoard.tick(server);
        if (bombActive || dmActive || OBSERVERS.hasAnySession()) {
            for (var player : playerList.getPlayers()) {
                var s = OBSERVERS.get(player.getUUID());
                boolean competitive = (bombActive || dmActive) && !pveSeat(player).member()
                        && !player.getTags().contains(PVE_CAST_TAG);
                if ((s != null && s.isActiveInEye() && s.subscribedView)
                        || (competitive && ((bombActive && participant(player))
                        || (dmActive && Deathmatch.hasParticipant(player))
                        || (s != null && !s.isSuspended() && s.role != ObserverSession.Role.NONE)))) {
                    NebFlushBridge.flush(player);
                }
            }
        }
    }

    static boolean liveCompetitor(ServerPlayer player) {
        if (player.isFakePlayer() || !player.isAlive() || player.isSpectator() || pveSeat(player).member()) return false;
        var server = player.server;
        if (Deathmatch.inProgress(server)) return Deathmatch.canFight(player);
        int phase = score(server, STATE, "cs2_state");
        return (phase == 3 || phase == 4) && score(server, SOLO, "cs2_counts") == 0 && livingParticipant(player);
    }

    static boolean competitiveOpponents(ServerPlayer shooter, ServerPlayer target) {
        if (shooter == target || shooter.level() != target.level()
                || !liveCompetitor(shooter) || !liveCompetitor(target)) return false;
        if (!Deathmatch.inProgress(shooter.server)) return !team(shooter).equals(team(target));
        int side = Deathmatch.boardSide(shooter);
        return side == 0 || side != Deathmatch.boardSide(target); // Free-for-all has no sides.
    }

    public static boolean highRatePlayerSync(ServerPlayer player) {
        if (player == null || !player.isAlive() || player.isSpectator()) return false;
        var server = player.getServer();
        if (server == null) return false;
        if (Deathmatch.inProgress(server) && Deathmatch.hasParticipant(player)) return true;
        return active(server) && participant(player) && score(server, player, "cs2_alive") == 1;
    }

    private static void updateOwnFlash(ServerPlayer player) {
        if (!player.isSpectator() && player.isAlive()) SpectatorFlash.update(player, player);
        else SpectatorFlash.clear(player);
    }

    public static boolean blocksDeathmatchItemDrop(ServerPlayer player) {
        return Deathmatch.blocksManualDrop(player);
    }

    public static boolean restrictsPlayerInput(ServerPlayer player) {
        if (ModeOwnership.raid(player)) return raidInput(player);
        return Deathmatch.hasParticipant(player) || formal(player.getServer()) && participant(player);
    }

    public static boolean raidInput(ServerPlayer player) {
        return player.isAlive() && !player.isSpectator() && player.getTags().contains("cs2_icebreaker");
    }

    public static boolean inPreparation(ServerPlayer player) {
        return player.isAlive() && !player.isSpectator() && !ModeOwnership.occupied(player)
                && state(player.getServer(), "#state", "cs2_state") == 2;
    }

    public static boolean isFrozenInPreparation(ServerPlayer player) {
        if (!inPreparation(player) || !participant(player)) return false;
        var server = player.getServer();
        return !(state(server, "#solo", "cs2_counts") >= 1
                && state(server, "#train_hold", "cs2_counts") == 1);
    }

    private static void dampenFrozenMotion(ServerPlayer player) {
        Vec3 velocity = player.getDeltaMovement();
        if (velocity.x * velocity.x + velocity.z * velocity.z > 1.0E-6 || velocity.y > 1.0E-4) {
            player.setDeltaMovement(0.0, Math.min(0.0, velocity.y), 0.0);
            player.hurtMarked = true;
            if (player.connection != null) {
                player.connection.send(new ClientboundSetEntityMotionPacket(player));
            }
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onPreparationKnockback(LivingKnockBackEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && isFrozenInPreparation(player)) {
            event.setStrength(0.0F);
            event.setCanceled(true);
            dampenFrozenMotion(player);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onPreparationDamagePre(LivingDamageEvent.Pre event) {
        if (event.getEntity() instanceof ServerPlayer player && isFrozenInPreparation(player)) {
            event.setNewDamage(0.0F);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onPreparationDamagePost(LivingDamageEvent.Post event) {
        if (event.getEntity() instanceof ServerPlayer player && isFrozenInPreparation(player)) {
            dampenFrozenMotion(player);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onPreparationExplosion(ExplosionEvent.Detonate event) {
        event.getAffectedEntities().removeIf(entity ->
                entity instanceof ServerPlayer player && isFrozenInPreparation(player));
    }

    /** 读取友伤倍率（cs2_cfg.friendly，百分数存储；0 关闭，50 为标准 0.5 倍；兼容旧档 1 -> 0.5 倍）。 */
    static float friendlyFireMultiplier(MinecraftServer server) {
        int raw = state(server, "friendly", "cs2_cfg");
        if (raw <= 0) return 0.0F;
        if (raw == 1) return 0.5F;
        return raw / 100.0F;
    }

    private static boolean isTeammateFriendlyFire(ServerPlayer victim, net.minecraft.world.damagesource.DamageSource source) {
        var server = victim.getServer();
        if (server == null || !participant(victim)) return false;
        int phase = state(server, "#state", "cs2_state");
        if (phase != 3 && phase != 4 && phase != 5) return false;
        TaczHitAttribution.Hit gunHit = TaczHitAttribution.peek(victim, source);
        Entity attackerEntity = gunHit != null ? gunHit.attacker()
                : (source.getEntity() != null ? source.getEntity() : source.getDirectEntity());
        if (!(attackerEntity instanceof ServerPlayer attacker) || attacker == victim || !participant(attacker)) {
            return false;
        }
        String victimTeam = team(victim);
        return !victimTeam.isEmpty() && victimTeam.equals(team(attacker));
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onFriendlyFireIncoming(LivingIncomingDamageEvent event) {
        if (event.getEntity() instanceof ServerPlayer victim && isTeammateFriendlyFire(victim, event.getSource())) {
            if (friendlyFireMultiplier(victim.getServer()) <= 0.0F) {
                event.setCanceled(true);
            }
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onFriendlyFireDamagePre(LivingDamageEvent.Pre event) {
        if (event.getEntity() instanceof ServerPlayer victim && isTeammateFriendlyFire(victim, event.getSource())) {
            float mult = friendlyFireMultiplier(victim.getServer());
            event.setNewDamage(mult <= 0.0F ? 0.0F : event.getNewDamage() * mult);
        }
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
                && OBSERVERS.isWatchingInEye(viewer.getUUID(), target.getUUID())
                && (((isTeamViewer(viewer) || queuedViewer(viewer) || pveSeat(viewer).watching())
                            && validTarget(viewer, target))
                        || canFollow(viewer, target));
    }

    static void broadcastGunAction(ServerPlayer actor, String action) {
        byte kind = switch (action) {
            case "fire" -> SpectatorFov.ACTION_FIRE;
            case "reload" -> SpectatorFov.ACTION_RELOAD;
            case "draw" -> SpectatorFov.ACTION_DRAW;
            case "melee" -> SpectatorFov.ACTION_MELEE;
            default -> 0;
        };
        if (kind != 0) broadcastAction(actor, kind);
    }

    public static void broadcastHandSwing(ServerPlayer actor, net.minecraft.world.InteractionHand hand) {
        broadcastAction(actor, hand == net.minecraft.world.InteractionHand.MAIN_HAND
                ? SpectatorFov.ACTION_SWING_MAIN : SpectatorFov.ACTION_SWING_OFF);
    }

    private static void broadcastAction(ServerPlayer actor, byte kind) {
        if (!livingCastParticipant(actor)) return;
        for (var viewer : actor.getServer().getPlayerList().getPlayers()) {
            if (viewer != actor && isWatchingPlayer(viewer, actor)) {
                SpectatorFov.sendAction(viewer, actor, kind);
            }
        }
    }

    @SubscribeEvent
    public static void playerDeath(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer) CastBoard.markDirty();
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void respawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.isEndConquered() || !(event.getEntity() instanceof ServerPlayer player)) return;
        CastBoard.markDirty();
        var server = player.getServer();
        if (active(server) && participant(player)
                && (score(server, player, "cs2_alive") == 0
                    || score(server, player, "cs2_deaths") > score(server, player, "cs2_prev_deaths"))) {
            player.setGameMode(GameType.SPECTATOR);
            return;
        }
        if (ProneTaCZ.holdingGun(player)) ProneTaCZ.forceRebind(player);
        if (!ProneTaCZ.bound(player)) scheduleRebind(player);
    }

    @SubscribeEvent
    public static void login(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        CastBoard.markDirty();
        var server = player.getServer();
        int phase = score(server, STATE, "cs2_state");
        if (phase == 0 || phase == 7) {
            resetJoinTriggers(server, player);
            Deathmatch.cleanupIdlePlayer(player);
            if (!onTeam(player) && (player.getTeam() == null || !Deathmatch.isDeathmatchTeam(player.getTeam().getName()))) {
                var board = server.getScoreboard();
                setIfPresent(board, player, "cs2_inmatch", 0);
                setIfPresent(board, player, "cs2_dm", 0);
                setIfPresent(board, player, "cs2_lobby_side", 0);
                if (player.isAlive() && !Deathmatch.hasPendingReturn(player) && MatchInventory.hasSaved(player)) {
                    MatchInventory.restoreResult(player);
                }
            }
        }
    }

    static void resetJoinTriggers(MinecraftServer server, ServerPlayer player) {
        var board = server.getScoreboard();
        for (String name : List.of("cs2_join_t", "cs2_join_ct")) {
            var objective = board.getObjective(name);
            if (objective == null) continue;
            var info = board.getPlayerScoreInfo(player, objective);
            if (info != null && info.value() != 0) {
                board.resetSinglePlayerScore(player, objective);
                board.getOrCreatePlayerScore(player, objective).unlock();
            }
        }
    }

    private static void setIfPresent(net.minecraft.world.scores.Scoreboard board, ServerPlayer player,
                                     String objectiveName, int value) {
        var objective = board.getObjective(objectiveName);
        if (objective != null) board.getOrCreatePlayerScore(player, objective).set(value);
    }

    @SubscribeEvent
    public static void clonePlayer(PlayerEvent.Clone event) {
        if (event.getOriginal() instanceof ServerPlayer old) {
            OBSERVERS.invalidateTarget(old.getUUID());
            OBSERVERS.remove(old.getUUID());
            SENT.remove(old);
            BombSpectator.discard(old);
            SpectatorFov.forget(old);
            SpectatorFlash.logout(old);
            ChallengeGuns.forgetObserverOnly(old);
            CastBoard.forget(old);
        }
    }

    @SubscribeEvent
    public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            OBSERVERS.invalidateTarget(player.getUUID());
            OBSERVERS.remove(player.getUUID());
            SENT.remove(player);
            player.removeTag(PVE_CAST_TAG);
            player.removeTag(RAID_CAST_TAG);
            player.removeTag(TERMINAL_CAST_TAG);
            player.removeTag(RAINPORT_CAST_TAG);
            REBINDS.remove(player.getUUID());
            ProneTaCZ.forget(player.getUUID());
            BombSpectator.discard(player);
            SpectatorFov.forget(player);
            SpectatorFlash.logout(player);
            ChallengeGuns.forgetObserverOnly(player);
            CastBoard.forget(player);
            CastBoard.markDirty();
        }
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        OBSERVERS.clear();
        SENT.clear();
        LAST_PHASE.remove(event.getServer());
        CastBoard.stop();
        SpectatorFov.stop();
        SpectatorFlash.stop();
        ChallengeGuns.stopServer();
    }

    static boolean watch(ServerPlayer viewer, int direction) {
        if (isCaster(viewer)) return cycleCast(viewer, direction);
        if (!viewer.isAlive() || !viewer.isSpectator()) return false;
        boolean pveViewer = pveSeat(viewer).watching();
        boolean teamWatch = pveViewer || isTeamViewer(viewer) || queuedViewer(viewer);
        boolean bombWatch = BombSpectator.eligible(viewer);
        if (!teamWatch && !bombWatch) return false;
        if (direction != 0 && (viewer.getCamera() == viewer || BombSpectator.target(viewer) != null)) return false;
        var role = pveViewer ? ObserverSession.Role.PVE_DEAD
                : (isTeamViewer(viewer) ? ObserverSession.Role.BOMB_DEAD
                : (queuedViewer(viewer) ? ObserverSession.Role.QUEUED : ObserverSession.Role.BOMB_DEAD));
        var arena = pveViewer ? pveSeat(viewer).arena() : SpectatorRules.Arena.NONE;
        var mid = matchId(viewer.getServer(), arena);
        // Keep a valid same-team target without rebuilding and sorting a candidate list every tick.
        var existing = OBSERVERS.get(viewer.getUUID());
        if (teamWatch && direction == 0 && existing != null && existing.isActiveInEye()
                && viewer.getCamera() instanceof ServerPlayer current
                && current.getUUID().equals(existing.targetUuid) && validTarget(viewer, current)) {
            var status = OBSERVERS.attachInEye(viewer.getUUID(), role, toTargetRef(current), SpectatorFov.supportsView(viewer));
            if (status.changed()) SpectatorFov.clearViewer(viewer);
            return true;
        }
        var candidates = candidates(viewer);
        if (bombWatch && candidates.isEmpty() && BombSpectator.follow(viewer)) {
            OBSERVERS.enterBomb(viewer.getUUID(), mid);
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
            if (pveViewer) {
                // Keep the PvE player in the round while teammates revive or reconnect.
                OBSERVERS.enterWaiting(viewer.getUUID(), role, arena, mid);
                if (viewer.getCamera() != viewer) setCameraInternal(viewer, null);
                return true;
            }
            int phase = state(viewer.getServer(), "#state", "cs2_state");
            if (phase >= 1 && phase <= 3 && !queuedViewer(viewer)) {
                OBSERVERS.enterWaiting(viewer.getUUID(), role, arena, mid);
                if (viewer.getCamera() != viewer) setCameraInternal(viewer, null);
                return true;
            }
            var session = OBSERVERS.getOrCreate(viewer.getUUID());
            if (!session.lobbyWaitNotified) {
                session.lobbyWaitNotified = true;
                OBSERVERS.enterWaiting(viewer.getUUID(), role, arena, mid);
                setCameraInternal(viewer, null);
                boolean inLobby = sendToLobby(viewer);
                String reason = !inLobby ? "等待下一回合。"
                        : queuedViewer(viewer) ? "已在大厅等待下一回合入场。"
                        : "没有存活队友，已返回大厅观战，等待下一回合。";
                viewer.sendSystemMessage(Component.literal(reason));
            }
            return true;
        }
        var refs = candidates.stream().map(MatchFairPlay::toTargetRef).toList();
        var outcome = OBSERVERS.cycle(viewer.getUUID(), role, arena, mid, direction, refs,
                SpectatorFov.supportsView(viewer));
        if (outcome.target() != null) {
            var next = viewer.getServer().getPlayerList().getPlayer(outcome.target().uuid());
            if (next != null) {
                setCameraInternal(viewer, next);
                if (outcome.transition().changed()) SpectatorFov.clearViewer(viewer);
                if (Cs2FairPlay.ready(viewer)) {
                    SpectatorFov.update(viewer, next);
                    SpectatorFlash.update(viewer, next);
                    ChallengeGuns.syncObserver(viewer, next);
                }
            }
        }
        return true;
    }

    private static boolean cycleCast(ServerPlayer viewer, int direction) {
        var session = OBSERVERS.get(viewer.getUUID());
        if (session == null || !session.isFollowingCast() || direction == 0) return false;
        if (!followPhase(viewer.getServer()) || !Cs2FairPlay.ready(viewer)) {
            stopCast(viewer);
            return false;
        }
        var pool = castCandidates(viewer);
        var refs = pool.stream().map(MatchFairPlay::toTargetRef).toList();
        var outcome = OBSERVERS.cycle(viewer.getUUID(), ObserverSession.Role.CASTER,
                session.arena, matchId(viewer.getServer(), session.arena), direction, refs, SpectatorFov.supportsView(viewer));
        if (outcome.mode() == ObserverSession.Mode.WAITING || outcome.target() == null) {
            enterCastWaiting(viewer);
            return true;
        }
        var target = viewer.getServer().getPlayerList().getPlayer(outcome.target().uuid());
        if (target == null) {
            enterCastWaiting(viewer);
            return true;
        }
        if (outcome.transition().changed() || viewer.getCamera() != target) {
            attachCast(viewer, target);
        }
        return true;
    }

    static int cycleIndex(int current, int direction, int size) {
        return ObserverRegistry.cycleIndex(current, direction, size);
    }

    static void exitFollow(ServerPlayer viewer) {
        var session = OBSERVERS.get(viewer.getUUID());
        if (session == null || !session.isFollowingCast() || !isCaster(viewer)) return;
        // The server-side spectator can lag the moving camera by one tick.
        // Only an explicit seat exit or match end should return a caster to the lobby.
        var target = session.targetUuid == null ? null : viewer.server.getPlayerList().getPlayer(session.targetUuid);
        boolean detachHere = Deathmatch.inProgress(viewer.getServer()) && target != null
                && viewer.getCamera() == target && target.serverLevel() == viewer.serverLevel()
                && !target.isRemoved() && !target.hasDisconnected();
        stopCast(viewer);
        if (detachHere) {
            viewer.teleportTo(target.serverLevel(), target.getX(), target.getY(), target.getZ(),
                    target.getYRot(), target.getXRot());
        }
    }

    public static boolean handleCasterTeleport(ServerPlayer viewer, ServerboundTeleportToEntityPacket packet) {
        if (!isCaster(viewer)) return false;
        Entity targetEntity = null;
        for (ServerLevel level : viewer.getServer().getAllLevels()) {
            targetEntity = packet.getEntity(level);
            if (targetEntity != null) break;
        }
        if (targetEntity instanceof ServerPlayer target && castParticipant(target)) {
            startCast(viewer, target);
            return true;
        }
        var session = OBSERVERS.get(viewer.getUUID());
        return session != null && session.isFollowingCast();
    }

    public static boolean allowCamera(ServerPlayer viewer, Entity target) {
        if (internalCameraViewer == viewer) return true;
        var bombTarget = BombSpectator.target(viewer);
        if (bombTarget != null) return target == bombTarget;
        // A PvE restore clears its camera before removing the raid membership tags.
        if ((target == null || target == viewer) && pveSeat(viewer).member()) return true;
        if (isCaster(viewer)) return castCamera(viewer, target);
        var session = OBSERVERS.get(viewer.getUUID());
        if (session != null && session.isFollowingCast()) {
            // Vanilla clears the camera during a voluntary game-mode change, before the next server tick.
            return target == null || target == viewer;
        }
        if (!blocksSpectatorTeleport(viewer)) return true;
        if (target == null || target == viewer) return candidates(viewer).isEmpty();
        return target instanceof ServerPlayer player && validTarget(viewer, player);
    }

    private static boolean castCamera(ServerPlayer viewer, Entity target) {
        var session = OBSERVERS.get(viewer.getUUID());
        if (target == null || target == viewer) {
            if (session != null && session.mode == ObserverSession.Mode.IN_EYE && session.targetUuid != null) {
                if (isCurrentTargetLegal(viewer, session)) {
                    // Block unsolicited vanilla camera clears while the followed target is still alive & legal (#1246).
                    Cs2FairPlay.debug("[observer] blocked unsolicited camera clear viewer={} target={}",
                            viewer.getScoreboardName(), session.targetUuid);
                    return false;
                }
                // Target died or turned invalid; keep the caster session in WAITING so tick() switches seamlessly.
                OBSERVERS.enterWaiting(viewer.getUUID(), ObserverSession.Role.CASTER, session.arena,
                        matchId(viewer.getServer(), session.arena));
                SpectatorFov.clearViewer(viewer);
                SpectatorFlash.clear(viewer);
                ChallengeGuns.clearObserver(viewer);
                return true;
            }
            return true;
        }
        if (!(target instanceof ServerPlayer requested)) return false;
        if (canFollow(viewer, requested)) {
            var transition = OBSERVERS.attachInEye(viewer.getUUID(), ObserverSession.Role.CASTER,
                    toTargetRef(requested), SpectatorFov.supportsView(viewer));
            // This callback runs before setCamera. Send the new view only after the camera has changed.
            if (transition.changed()) {
                SpectatorFov.clearViewer(viewer);
                CastBoard.markDirty();
            }
            return true;
        }
        if (Cs2FairPlay.ready(viewer) && followPhase(viewer.server)
                && castParticipant(requested) && !livingCastParticipant(requested)
                && skipDeadAndAttach(viewer, requested, true)) return false;
        viewer.displayClientMessage(Component.literal(castFollowFailure(viewer, requested)), true);
        return false;
    }

    public static boolean blocksSpectatorTeleport(ServerPlayer viewer) {
        var session = OBSERVERS.get(viewer.getUUID());
        return viewer.isSpectator() && (pveSeat(viewer).member() || isTeamViewer(viewer) || queuedViewer(viewer)
                || (session != null && session.isActiveInEye())
                || BombSpectator.target(viewer) != null);
    }

    private static List<ServerPlayer> candidates(ServerPlayer viewer) {
        return viewer.getServer().getPlayerList().getPlayers().stream()
                .filter(p -> validTarget(viewer, p))
                .sorted(Comparator.comparing(ServerPlayer::getUUID)).toList();
    }

    private static boolean validTarget(ServerPlayer viewer, ServerPlayer target) {
        if (target == viewer || !target.isAlive() || target.hasDisconnected()
                || viewer.server.getPlayerList().getPlayer(target.getUUID()) != target) return false;
        var seat = pveSeat(viewer);
        if (seat.member()) return seat.follows(pveSeat(target));
        return team(viewer).equals(team(target)) && livingParticipant(target);
    }

    private static boolean livingParticipant(ServerPlayer target) {
        return participant(target) && target.isAlive() && !target.isSpectator()
                && score(target.getServer(), target, "cs2_alive") == 1
                && target.getServer().getPlayerList().getPlayer(target.getUUID()) == target;
    }

    private static boolean sendToLobby(ServerPlayer player) {
        // In-round waiting and halftime use the same markers and must retain their camera policy.
        if (!followPhase(player.getServer()) && player.isSpectator() && !isCaster(player)) {
            finishViewing(player);
        }
        String teamLobby = switch (team(player)) {
            case "cs2_t" -> "cs2_lobby_t";
            case "cs2_ct" -> "cs2_lobby_ct";
            default -> null;
        };
        return sendToLobby(player, teamLobby);
    }

    static boolean sendToLobby(ServerPlayer player, String teamLobby) {
        return teamLobby != null && teleportToMarker(player, teamLobby) || teleportToMarker(player, "cs2_lobby");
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

    static boolean matchActive(MinecraftServer server) {
        return active(server) || Deathmatch.inProgress(server);
    }

    static boolean active(MinecraftServer server) {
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
