package com.sandrone.cs2fairplay;

import com.google.gson.Gson;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.logging.LogUtils;
import net.minecraft.Util;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.neoforged.neoforge.event.server.ServerStartingEvent;

public final class InputAuditServer {
    private static final int FINISHED_LIMIT = 8;
    private static final Gson AIM_JSON = new Gson();
    private static final long MAX_EVIDENCE_BYTES = 16L * 1024 * 1024;
    private static final String EVIDENCE_SUFFIX = ".client-received.tsv";
    private static final Map<UUID, Match> FINISHED = new LinkedHashMap<>();
    private static boolean uploadEnabled;
    private static VisibilityStudy.Mode visibilityMode = VisibilityStudy.Mode.FILTER;
    private static Match active;
    private static Match pendingReview;
    private static final List<Match> PENDING_SEALS = new ArrayList<>();
    private static final Map<UUID, Long> LAST_PLAYER_REPORT_MS = new HashMap<>();
    private static long lastTickNanoTime;
    private static double lastTickDurationMs = 50.0;

    static Path directory(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve("cs2fairplay-audit");
    }

    static final class Match {
        final UUID id = UUID.randomUUID();
        final Path path;
        final Path anchors;
        final boolean sealReserved;
        final String name;
        boolean upload;
        final int start;
        int lastRound = -1;
        boolean lastCombat;
        VisibilityStudy visibility;
        AuditJournal admission;
        final Map<UUID, PlayerLog> players = new HashMap<>();
        final Map<UUID, Integer> lastGunFire = new HashMap<>();
        final ShootTimeline timeline = new ShootTimeline();
        final ReviewScreening screening = new ReviewScreening();
        final java.util.Set<Integer> screenedHitBullets = new java.util.HashSet<>();

        Match(MinecraftServer server) throws IOException {
            Path directory = directory(server);
            Files.createDirectories(directory);
            var time = LocalDateTime.now();
            String day = time.format(DateTimeFormatter.BASIC_ISO_DATE);
            String minute = time.format(DateTimeFormatter.ofPattern("HHmm", Locale.ROOT));
            int sequence;
            try (var matches = Files.list(directory)) {
                sequence = matches.map(p -> p.getFileName().toString())
                        .filter(n -> n.startsWith(day + "-") && AuditWire.validName(n))
                        .mapToInt(n -> Integer.parseInt(n.substring(n.lastIndexOf("场次") + 2))).max().orElse(0) + 1;
            }
            anchors = AuditIntegrity.anchors(server);
            String label;
            do {
                label = day + "-" + minute + "-场次" + String.format(Locale.ROOT, "%03d", sequence++);
            } while (Files.exists(AuditIntegrity.anchor(anchors, label)));
            name = label;
            path = Files.createDirectory(directory.resolve(name));
            boolean reserved = false;
            try {
                AuditIntegrity.reserve(anchors, name);
                reserved = true;
            } catch (IOException error) {
                Cs2FairPlay.LOGGER.warn("Could not reserve CS2 audit seal for {}", name, error);
            }
            sealReserved = reserved;
            upload = uploadEnabled;
            start = server.getTickCount();
        }

        int tick(MinecraftServer server) { return server.getTickCount() - start; }

        java.util.List<String> evidenceFiles() {
            return players.entrySet().stream()
                    .map(entry -> AuditCompare.file(path, entry.getKey(), entry.getValue().playerId, EVIDENCE_SUFFIX))
                    .filter(Files::isRegularFile).map(file -> file.getFileName().toString()).sorted().toList();
        }
    }

    private static final class PlayerLog {
        final String playerId;

        PlayerLog(ServerPlayer player) {
            playerId = AuditCompare.filePlayerId(player.getGameProfile().getName());
        }

        AuditJournal journal;
        AuditJournal aimJournal;
        boolean aimJournalUnavailable;
        final AimTrace aim = new AimTrace();
        EvidenceReceipt evidence;
        int slot = -1;
        ByteArrayOutputStream partial;
        int total;
        boolean comparing;
        boolean complete;
        ServerPlayer connection;
    }

    private InputAuditServer() {}

    static void commands(LiteralArgumentBuilder<CommandSourceStack> root) {
        root.then(Commands.literal("audit")
                .then(Commands.literal("on").executes(c -> set(c.getSource(), true)))
                .then(Commands.literal("off").executes(c -> set(c.getSource(), false)))
                .then(Commands.literal("status").executes(c -> status(c.getSource()))));
    }

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        var node = Commands.literal("cs2audit_lifecycle").requires(s -> s.hasPermission(2))
                .then(Commands.literal("begin").executes(c -> {
                    begin(c.getSource().getServer());
                    return 1;
                })).then(Commands.literal("finish").executes(c -> {
                    finish(c.getSource().getServer());
                    return 1;
                }));
        event.getDispatcher().register(node);
        // Write-only report command for formal match participants (#591); cannot read any review materials.
        event.getDispatcher().register(Commands.literal("cs2report")
                .then(Commands.argument("target", EntityArgument.player())
                        .executes(c -> submitPlayerReport(c.getSource(), EntityArgument.getPlayer(c, "target"), ""))
                        .then(Commands.argument("reason", StringArgumentType.greedyString())
                                .executes(c -> submitPlayerReport(c.getSource(), EntityArgument.getPlayer(c, "target"),
                                        StringArgumentType.getString(c, "reason"))))));
    }

    static boolean auditSessionActive(MinecraftServer server) {
        return server != null && (MatchFairPlay.formal(server) || Deathmatch.isAuditActive(server));
    }

    static boolean auditCombat(MinecraftServer server) {
        if (server == null) return false;
        if (MatchFairPlay.formal(server)) return BombMatchTracker.reviewCombat(server);
        return Deathmatch.isAuditCombat(server);
    }

    static boolean auditParticipant(ServerPlayer player) {
        return player != null && (MatchFairPlay.participant(player) || Deathmatch.hasParticipant(player));
    }

    static boolean hasActiveSession() {
        return active != null;
    }

    static boolean hasPendingReview() {
        return pendingReview != null;
    }

    private static int set(CommandSourceStack source, boolean on) {
        uploadEnabled = on;
        if (active != null && active.upload != on) {
            active.upload = on;
            var message = Component.literal("本场比赛已" + (on ? "开启" : "关闭") + "记录");
            for (var player : source.getServer().getPlayerList().getPlayers()) {
                if (auditParticipant(player)) player.sendSystemMessage(message);
            }
            sync(source.getServer());
        }
        return status(source);
    }

    private static int status(CommandSourceStack source) {
        String current = active == null ? "当前无正式赛" : "当前比赛客户端记录和上传" + (active.upload ? "开启" : "关闭");
        source.sendSuccess(() -> Component.literal(current + "，下一场客户端记录和上传" + (uploadEnabled ? "开启" : "关闭")
                + "。正式赛及死斗模式反作弊记录始终开启。"), false);
        return uploadEnabled ? 1 : 0;
    }

    static void begin(MinecraftServer server) {
        if (active != null || !auditSessionActive(server)
                || server.getPlayerList().getPlayers().stream().noneMatch(InputAuditServer::auditParticipant)) return;
        pendingReview = null;
        try {
            active = new Match(server);
            try {
                active.admission = new AuditJournal(active.path.resolve(ModAdmission.FILE), 4L * 1024 * 1024);
            } catch (IOException error) {
                Cs2FairPlay.LOGGER.warn("Could not open CS2 mod admission journal", error);
            }
            if (MatchFairPlay.formal(server) && visibilityMode != VisibilityStudy.Mode.OFF) {
                try {
                    active.visibility = new VisibilityStudy(active.path, visibilityMode);
                } catch (IOException error) {
                    Cs2FairPlay.LOGGER.warn("Could not start CS2 visibility study", error);
                }
            }
            sync(server);
        } catch (IOException e) {
            LogUtils.getLogger().error("Could not create CS2 input audit", e);
        }
    }

    private static final java.nio.file.Path CONFIG_PATH = Cs2ConfigLayout.prepare("cs2fairplay-visibility.json");

    private static java.nio.file.Path visibilityConfig() {
        return CONFIG_PATH;
    }

    @SubscribeEvent
    public static void practiceTargetJoined(net.neoforged.neoforge.event.entity.EntityJoinLevelEvent event) {
        LagCompensation.targetJoined(event.getEntity());
    }

    @SubscribeEvent
    public static void practiceTargetLeft(net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent event) {
        LagCompensation.targetLeft(event.getEntity());
    }

    @SubscribeEvent
    public static void starting(ServerStartingEvent event) {
        visibilityMode = loadVisibilityMode();
        LagCompensation.loadConfig();
        MatchReview.loadConfig();
        event.getServer().sendSystemMessage(Component.literal(
                "可见性过滤默认值：" + (visibilityMode == VisibilityStudy.Mode.FILTER ? "开启" : "关闭")));
    }

    private static VisibilityStudy.Mode loadVisibilityMode() {
        try {
            var path = visibilityConfig();
            if (!java.nio.file.Files.isRegularFile(path)) return VisibilityStudy.Mode.FILTER;
            var json = JsonParser.parseString(java.nio.file.Files.readString(path)).getAsJsonObject();
            boolean filter = !json.has("filter") || json.get("filter").getAsBoolean();
            return filter ? VisibilityStudy.Mode.FILTER : VisibilityStudy.Mode.OFF;
        } catch (Exception error) {
            Cs2FairPlay.LOGGER.warn("Could not read visibility config; defaulting to filter", error);
            return VisibilityStudy.Mode.FILTER;
        }
    }

    private static void saveVisibilityMode(VisibilityStudy.Mode mode) {
        try {
            var json = new JsonObject();
            json.addProperty("filter", mode == VisibilityStudy.Mode.FILTER);
            java.nio.file.Files.createDirectories(visibilityConfig().getParent());
            java.nio.file.Files.writeString(visibilityConfig(), json.toString());
        } catch (Exception error) {
            Cs2FairPlay.LOGGER.warn("Could not save visibility config", error);
        }
    }

    static int setVisibilityStudy(CommandSourceStack source, VisibilityStudy.Mode mode) {
        var server = source.getServer();
        if (mode != VisibilityStudy.Mode.OFF && (active != null || auditSessionActive(server))) {
            source.sendFailure(Component.literal("请在比赛之间开启可见性试验。"));
            return 0;
        }
        if (mode == VisibilityStudy.Mode.OFF && active != null && active.visibility != null) {
            if (active.visibility.mode() == VisibilityStudy.Mode.FILTER && !source.hasPermission(4)) {
                source.sendFailure(Component.literal("关闭实体同步过滤需要 4 级权限。"));
                return 0;
            }
            active.visibility.finish(active.tick(server), true);
            active.visibility = null;
        }
        visibilityMode = mode;
        saveVisibilityMode(mode);
        visibilityStudyStatus(source);
        return 1;
    }

    static int visibilityStudyStatus(CommandSourceStack source) {
        String current = active == null ? "当前无正式赛"
                : "本场 " + modeName(active.visibility == null ? VisibilityStudy.Mode.OFF : active.visibility.mode());
        source.sendSuccess(() -> Component.literal("可见性试验 · " + current + " · 后续正式赛 " + modeName(visibilityMode)), false);
        return visibilityMode == VisibilityStudy.Mode.OFF ? 0 : 1;
    }

    private static String modeName(VisibilityStudy.Mode mode) {
        return switch (mode) {
            case OFF -> "关闭";
            case SHADOW -> "旁路记录";
            case FILTER -> "实验性过滤";
        };
    }

    public static boolean blockVisibility(ServerPlayer viewer, ServerPlayer target) {
        var match = active;
        if (match == null || match.visibility == null || !match.visibility.blocks(viewer, target)) return false;
        var server = viewer.getServer();
        return server != null && MatchFairPlay.formal(server) && BombMatchTracker.reviewCombat(server);
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        long nowNanos = System.nanoTime();
        if (lastTickNanoTime != 0L) {
            lastTickDurationMs = (nowNanos - lastTickNanoTime) / 1_000_000.0;
        }
        lastTickNanoTime = nowNanos;
        sealPending(false);
        var server = event.getServer();
        LagCompensation.recordTick(server);
        if (active == null) {
            if (auditSessionActive(server)) begin(server);
            if (active == null) return;
        }
        if (!auditSessionActive(server)) {
            finish(server);
            return;
        }
        int tick = active.tick(server);
        int round = round(server);
        boolean combat = auditCombat(server);
        active.timeline.tick(server.getTickCount());
        if (tick % 40 == 0 || active.lastRound != round || active.lastCombat != combat) sync(server);
        if (active.visibility != null) active.visibility.tick(server, tick, round, combat);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!auditParticipant(player)) continue;
            var recorded = active.players.get(player.getUUID());
            if (recorded == null || recorded.connection != player) attach(server, player);
            recorded = active.players.get(player.getUUID());
            if (recorded != null && recorded.evidence != null) {
                recorded.evidence.check(tick, round);
                if (tick % 40 == 0) recorded.evidence.flush();
            }
            if (recorded == null) continue;
            if (combat && activePlayer(player)) {
                recorded.aim.sample(player.level(), player.position(), round, tick, player.getYRot(), player.getXRot());
                if (tick % 5 == 0) active.screening.sampleMovement(player, server.getTickCount());
            } else {
                recorded.aim.reset();
            }
            if (tick % 40 == 0 && recorded.aimJournal != null) recorded.aimJournal.flush();
            if (recorded.journal == null || player.isSpectator()) continue;
            if (tick % 5 == 0) {
                recorded.journal.write(tick, round, "move", sample(player));
            }
            int slot = player.getInventory().selected;
            if (recorded.slot != slot) {
                recorded.slot = slot;
                recorded.journal.write(tick, round, "slot", Integer.toString(slot));
            }
            if (tick % 40 == 0) recorded.journal.flush();
        }
        for (PlayerLog log : active.players.values()) {
            if (log.connection != null && !auditParticipant(log.connection)) {
                closePlayer(server, active, log);
            }
        }
    }

    static String sample(net.minecraft.world.entity.player.Player player) {
        return player.getX() + "," + player.getY() + "," + player.getZ() + "," + player.getYRot() + "," + player.getXRot();
    }

    private static int round(MinecraftServer server) {
        if (Deathmatch.isAuditActive(server)) return 1;
        return MatchFairPlay.state(server, "#round", "cs2_round");
    }

    private static boolean channel(ServerPlayer player, net.minecraft.network.protocol.common.custom.CustomPacketPayload.Type<?> type) {
        return player.connection != null && NetworkRegistry.hasChannel(player.connection, type.id());
    }

    private static void sync(MinecraftServer server) {
        active.lastRound = round(server);
        active.lastCombat = auditCombat(server);
        for (var player : server.getPlayerList().getPlayers()) {
            if (auditParticipant(player)) attach(server, player);
        }
    }

    private static void attach(MinecraftServer server, ServerPlayer player) {
        var match = active;
        var id = player.getUUID();
        var log = match.players.computeIfAbsent(id, key -> new PlayerLog(player));
        if (log.connection != player) {
            if (log.journal != null) log.journal.close();
            closeAim(log);
            closeEvidence(server, match, log);
            log.connection = player;
            if (match.admission != null) ModAdmission.record(match.admission, player, match.tick(server), round(server));
            try {
                log.journal = new AuditJournal(AuditCompare.file(match.path, id, log.playerId, ".server.tsv"));
                log.journal.write(match.tick(server), round(server), "session", "enter");
            } catch (IOException e) {
                log.journal = null;
                LogUtils.getLogger().warn("Could not open CS2 server input audit", e);
            }
            try {
                var journal = new AuditJournal(AuditCompare.file(match.path, id, log.playerId, EVIDENCE_SUFFIX), MAX_EVIDENCE_BYTES);
                log.evidence = new EvidenceReceipt(journal, match.tick(server), round(server), evidenceChannel(player));
            } catch (IOException error) {
                LogUtils.getLogger().warn("Could not open CS2 client evidence receipt for {}", id, error);
            }
            player.sendSystemMessage(Component.literal("本场比赛已" + (match.upload ? "开启" : "关闭") + "记录"));
        }
        if (channel(player, AuditWire.Clock.TYPE)) {
            PacketDistributor.sendToPlayer(player, new AuditWire.Clock(match.id, match.name, match.tick(server), round(server), match.upload));
        }
        if (log.evidence != null && evidenceChannel(player)) {
            PacketDistributor.sendToPlayer(player, new AuditWire.EvidenceSession(match.id, log.evidence.token,
                    match.name, match.tick(server), round(server), match.lastCombat));
        }
    }

    private static boolean evidenceChannel(ServerPlayer player) {
        return channel(player, AuditWire.EvidenceSession.TYPE) && channel(player, AuditWire.EvidenceEnd.TYPE)
                && channel(player, AuditWire.EvidenceBatch.TYPE);
    }

    static void evidence(ServerPlayer player, AuditWire.EvidenceBatch batch) {
        if (active == null || !auditParticipant(player)) return;
        var log = active.players.get(player.getUUID());
        if (log != null && log.connection == player && log.evidence != null && evidenceChannel(player)) {
            var server = player.getServer();
            log.evidence.receive(batch, active.tick(server), round(server), sample(player));
        }
    }

    @SubscribeEvent
    public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            LagCompensation.forget(player);
            if (active != null) {
                var log = active.players.get(player.getUUID());
                if (log != null && log.connection == player) closePlayer(player.getServer(), active, log);
            }
            for (var match : FINISHED.values()) {
                var log = match.players.get(player.getUUID());
                if (log != null) log.partial = null;
            }
        }
    }

    @SubscribeEvent
    public static void login(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer loggedIn) {
            HitClaim.sync(loggedIn);
        }
        if (event.getEntity() instanceof ServerPlayer player && channel(player, AuditWire.Finish.TYPE)) {
            for (var match : FINISHED.values()) {
                var log = match.players.get(player.getUUID());
                if (match.upload && log != null) {
                    if (log.complete && channel(player, AuditWire.Ack.TYPE)) {
                        PacketDistributor.sendToPlayer(player, new AuditWire.Finish(match.id, match.name, true));
                        PacketDistributor.sendToPlayer(player, new AuditWire.Ack(match.id));
                    } else if (!log.comparing) {
                        PacketDistributor.sendToPlayer(player, new AuditWire.Finish(match.id, match.name, true));
                    }
                }
            }
        }
    }

    private static void closeEvidence(MinecraftServer server, Match match, PlayerLog log) {
        if (log.evidence == null) return;
        if (log.connection != null && channel(log.connection, AuditWire.EvidenceEnd.TYPE)) {
            PacketDistributor.sendToPlayer(log.connection, new AuditWire.EvidenceEnd(log.evidence.token));
        }
        log.evidence.close(match.tick(server), round(server));
        log.evidence = null;
    }

    private static void closePlayer(MinecraftServer server, Match match, PlayerLog log) {
        if (log.journal != null) {
            log.journal.close();
            log.journal = null;
        }
        if (log.connection != null && channel(log.connection, AuditWire.Finish.TYPE)) {
            PacketDistributor.sendToPlayer(log.connection, new AuditWire.Finish(match.id, match.name, false));
        }
        closeAim(log);
        closeEvidence(server, match, log);
        log.connection = null;
        log.slot = -1;
    }

    static void finish(MinecraftServer server) {
        var match = active;
        if (match == null) return;
        active = null;
        pendingReview = match;
        PENDING_SEALS.add(match);
        if (match.admission != null) {
            match.admission.close();
            match.admission = null;
        }
        if (match.visibility != null) {
            match.visibility.finish(match.tick(server), true);
            match.visibility = null;
        }
        match.timeline.tick(server.getTickCount() + 100);
        match.timeline.write(match.path, match.start);
        match.screening.write(match.path, match.start, MatchReview.loadConfig());
        if (match.upload) {
            FINISHED.put(match.id, match);
            if (FINISHED.size() > FINISHED_LIMIT) FINISHED.remove(FINISHED.keySet().iterator().next());
        }
        for (var entry : match.players.entrySet()) {
            UUID id = entry.getKey();
            PlayerLog log = entry.getValue();
            if (log.journal != null) log.journal.close();
            log.journal = null;
            closeAim(log);
            closeEvidence(server, match, log);
            log.connection = null;
            writeStatus(match, id, log.playerId, match.upload ? "status=awaiting_client" : "status=upload_disabled");
            var player = server.getPlayerList().getPlayer(id);
            if (player != null && channel(player, AuditWire.Finish.TYPE)) {
                PacketDistributor.sendToPlayer(player, new AuditWire.Finish(match.id, match.name, match.upload));
            }
        }
    }

    private static void sealPending(boolean synchronous) {
        for (var match : PENDING_SEALS) {
            if (!match.sealReserved) continue;
            Runnable seal = () -> {
                try {
                    AuditIntegrity.seal(match.anchors, match.path);
                } catch (IOException | GeneralSecurityException | RuntimeException error) {
                    Cs2FairPlay.LOGGER.warn("Could not finalize CS2 audit seal for {}", match.name, error);
                }
            };
            if (synchronous) seal.run();
            else Util.ioPool().execute(seal);
        }
        PENDING_SEALS.clear();
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        sealPending(true);
        if (active != null) {
            if (active.admission != null) active.admission.close();
            if (active.visibility != null) active.visibility.finish(active.tick(event.getServer()), false);
            active.timeline.tick(event.getServer().getTickCount() + 100);
            active.timeline.write(active.path, active.start);
            active.screening.write(active.path, active.start, MatchReview.loadConfig());
            for (var log : active.players.values()) {
                if (log.journal != null) log.journal.close();
                closeAim(log);
                if (log.evidence != null) log.evidence.close(active.tick(event.getServer()), round(event.getServer()));
            }
        }
        active = null;
        FINISHED.clear();
        LAST_PLAYER_REPORT_MS.clear();
        LagCompensation.clear();
        lastTickNanoTime = 0L;
        pendingReview = null;
        uploadEnabled = false;
        visibilityMode = VisibilityStudy.Mode.OFF;
    }

    static void discardPendingReview() {
        pendingReview = null;
    }

    static Match takeReviewMatch(MinecraftServer server) throws IOException {
        var match = pendingReview;
        pendingReview = null;
        if (match != null) return match;
        if (active != null) return active;
        match = new Match(server);
        PENDING_SEALS.add(match);
        return match;
    }

    private static boolean activePlayer(ServerPlayer player) {
        if (!player.isAlive() || player.isSpectator()) return false;
        if (Deathmatch.hasParticipant(player)) return true;
        return MatchFairPlay.score(player.getServer(), player, "cs2_alive") == 1;
    }

    static void acceptedGunShot(ServerPlayer player, String weapon) {
        var log = aimLog(player);
        var server = player.getServer();
        double peak = -1.0;
        if (log != null && server != null) {
            int tick = active.tick(server);
            int round = round(server);
            var shot = log.aim.shot(player.level(), player.position(), round, tick, player.getYRot(), player.getXRot(),
                    weapon, player.connection == null ? -1 : player.connection.latency());
            if (shot != null) {
                peak = shot.peakTurnDegrees();
                writeAim(player, log, tick, round, "shot", AIM_JSON.toJson(shot));
            }
        }
        if (active != null && server != null && auditParticipant(player) && !player.isSpectator()) {
            active.timeline.onAcceptedShotLink(player.getUUID(), player.getScoreboardName(),
                    round(server), active.tick(server), server.getTickCount(), weapon, peak,
                    rtt(player), lastTickDurationMs, avgMsptMs(server));
        }
    }

    public static void onShootRequest(ServerPlayer player) {
        var server = player.getServer();
        if (active == null || server == null || !auditParticipant(player) || player.isSpectator()) return;
        active.timeline.onShootRequest(player.getUUID(), player.getScoreboardName(),
                round(server), active.tick(server), server.getTickCount(),
                heldGunId(player.getMainHandItem()), rtt(player), lastTickDurationMs, avgMsptMs(server));
    }

    public static void onShootValidation(ServerPlayer player, boolean accepted, String reason) {
        var server = player.getServer();
        if (active == null || server == null || !auditParticipant(player) || player.isSpectator()) return;
        active.timeline.onShootValidation(player.getUUID(), player.getScoreboardName(),
                round(server), active.tick(server), server.getTickCount(),
                heldGunId(player.getMainHandItem()), accepted, reason,
                rtt(player), lastTickDurationMs, avgMsptMs(server));
    }

    static void onShootProjectileSpawned(ServerPlayer shooter, int bulletEntityId, String gunId) {
        var server = shooter.getServer();
        if (active == null || server == null || !auditParticipant(shooter) || shooter.isSpectator()) return;
        active.timeline.onProjectileSpawned(shooter.getUUID(), shooter.getScoreboardName(), bulletEntityId,
                round(server), active.tick(server), server.getTickCount(), gunId,
                rtt(shooter), lastTickDurationMs, avgMsptMs(server));
    }

    static void onShootHitObserved(ServerPlayer shooter, ServerPlayer victim, int bulletEntityId,
                                   String gunId, boolean headshot) {
        var server = shooter.getServer();
        var lagComp = LagCompensation.consumeForBullet(bulletEntityId);
        if (active == null || server == null || !auditParticipant(shooter) || shooter.isSpectator()) return;
        active.timeline.onHitObserved(shooter.getUUID(), shooter.getScoreboardName(), victim.getScoreboardName(),
                bulletEntityId, headshot, round(server), active.tick(server), server.getTickCount(), gunId,
                rtt(shooter), lastTickDurationMs, avgMsptMs(server), lagComp);
    }

    static void onShootDamageSettled(ServerPlayer shooter, ServerPlayer victim, int bulletEntityId,
                                     String gunId, float damage, boolean headshot) {
        var server = shooter.getServer();
        if (active == null || server == null || !auditParticipant(shooter) || shooter.isSpectator()) return;
        int auditTick = active.tick(server);
        int gameTick = server.getTickCount();
        int round = round(server);
        double avgMspt = avgMsptMs(server);
        active.timeline.onDamageSettled(shooter.getUUID(), shooter.getScoreboardName(), victim.getScoreboardName(),
                bulletEntityId, damage, headshot, round, auditTick, gameTick, gunId,
                rtt(shooter), lastTickDurationMs, avgMspt);
        if (auditCombat(server) && active.screenedHitBullets.add(bulletEntityId)) {
            if (active.screenedHitBullets.size() > 512) active.screenedHitBullets.clear();
            var log = active.players.get(shooter.getUUID());
            List<AimTrace.Frame> frames = log == null ? List.of() : log.aim.recentFrames();
            double peak = log == null ? -1.0 : log.aim.recentPeakTurnDegrees(auditTick, 12);
            active.screening.recordGunHit(server, shooter, victim, auditTick, gameTick, round, gunId,
                    damage, headshot, peak, frames, lastTickDurationMs, avgMspt,
                    active.timeline.recentSummary(shooter.getUUID()), MatchReview.loadConfig());
        }
    }

    static void onOccludedEpisode(MinecraftServer server, ServerPlayer viewer, ServerPlayer target,
                                  OccludedTracking.Episode episode, MatchReview.Config config) {
        if (active == null) return;
        var log = active.players.get(viewer.getUUID());
        List<AimTrace.Frame> frames = log == null ? List.of() : log.aim.recentFrames();
        active.screening.recordOccludedEpisode(server, viewer, target, episode, active.start,
                round(server), lastTickDurationMs, avgMsptMs(server), frames,
                active.timeline.recentSummary(viewer.getUUID()), config);
    }

    static int submitReport(CommandSourceStack source, ServerPlayer subject, String reason, boolean maintainer) {
        var server = source.getServer();
        if (active == null || !auditSessionActive(server)) {
            source.sendFailure(Component.literal("当前没有进行中的正式比赛或死斗，无法登记复核标记。"));
            return 0;
        }
        if (!auditParticipant(subject)) {
            source.sendFailure(Component.literal("只能标记本场参赛玩家。"));
            return 0;
        }
        String reporter = source.getTextName();
        var log = active.players.get(subject.getUUID());
        List<AimTrace.Frame> frames = log == null ? List.of() : log.aim.recentFrames();
        int auditTick = active.tick(server);
        int round = round(server);
        boolean ok = active.screening.recordManualReport(server, subject, reporter, reason,
                auditTick, server.getTickCount(), round, lastTickDurationMs, avgMsptMs(server),
                frames, active.timeline.recentSummary(subject.getUUID()), MatchReview.loadConfig());
        if (!ok) {
            source.sendFailure(Component.literal("本场举报标记数量已达上限。"));
            return 0;
        }
        if (maintainer) {
            source.sendSuccess(() -> Component.literal("已登记人工复核标记：" + active.name
                    + " · 第 " + round + " 回合 · 审计 tick " + auditTick + " · 目标 " + subject.getScoreboardName()
                    + "（仅用于赛后人工复核，不触发自动处罚）。"), false);
        } else {
            source.sendSuccess(() -> Component.literal("已收到你对 " + subject.getScoreboardName()
                    + " 的举报（第 " + round + " 回合），将在赛后由维护者人工复核。"), false);
        }
        return 1;
    }

    private static int submitPlayerReport(CommandSourceStack source, ServerPlayer subject, String reason) {
        ServerPlayer reporter = source.getPlayer();
        if (reporter == null) return submitReport(source, subject, reason, source.hasPermission(2));
        if (!auditParticipant(reporter) && !source.hasPermission(2)) {
            source.sendFailure(Component.literal("仅正式赛参赛玩家或维护者可提交举报。"));
            return 0;
        }
        if (reporter == subject && !source.hasPermission(2)) {
            source.sendFailure(Component.literal("不能举报自己。"));
            return 0;
        }
        long now = Util.getMillis();
        Long last = LAST_PLAYER_REPORT_MS.get(reporter.getUUID());
        if (!source.hasPermission(2) && last != null && now - last < 30_000L) {
            source.sendFailure(Component.literal("举报过于频繁，请 30 秒后再试。"));
            return 0;
        }
        int res = submitReport(source, subject, reason, source.hasPermission(2));
        if (res > 0) LAST_PLAYER_REPORT_MS.put(reporter.getUUID(), now);
        return res;
    }

    private static int rtt(ServerPlayer player) {
        return player.connection == null ? -1 : player.connection.latency();
    }

    private static double avgMsptMs(MinecraftServer server) {
        return server.getAverageTickTimeNanos() / 1_000_000.0;
    }

    private static String heldGunId(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return "unknown";
        var data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) return "unknown";
        String id = data.copyTag().getString("GunId");
        return id.isEmpty() ? "unknown" : id;
    }

    static void confirmedGunHit(ServerPlayer player, ServerPlayer victim, float damage) {
        if (!Float.isFinite(damage)) return;
        var log = aimLog(player);
        if (log == null) return;
        var server = player.getServer();
        writeAim(player, log, active.tick(server), round(server), "hit",
                AIM_JSON.toJson(new AimTrace.Hit(victim.getScoreboardName(), damage)));
    }

    private static PlayerLog aimLog(ServerPlayer player) {
        var server = player.getServer();
        if (active == null || server == null || !auditSessionActive(server) || !auditCombat(server)
                || !auditParticipant(player) || player.isSpectator()) return null;
        var log = active.players.get(player.getUUID());
        return log == null || log.connection != player ? null : log;
    }

    private static void writeAim(ServerPlayer player, PlayerLog log, int tick, int round, String kind, String data) {
        if (log.aimJournalUnavailable) return;
        try {
            if (log.aimJournal == null) {
                log.aimJournal = new AuditJournal(AuditCompare.file(active.path, player.getUUID(),
                        log.playerId, AimTrace.FILE_SUFFIX));
            }
            log.aimJournal.write(tick, round, kind, data);
        } catch (IOException error) {
            log.aimJournalUnavailable = true;
            Cs2FairPlay.LOGGER.warn("Could not open CS2 server aim journal for {}", log.playerId, error);
        }
    }

    private static void closeAim(PlayerLog log) {
        if (log.aimJournal != null) log.aimJournal.close();
        log.aimJournal = null;
        log.aimJournalUnavailable = false;
        log.aim.reset();
    }

    static OccludedTracking.Context observation(ServerPlayer viewer, ServerPlayer target, int tick) {
        var match = active;
        if (match == null) return null;
        String tracking = blockVisibility(viewer, target) ? "filtered"
                : viewer.serverLevel().getChunkSource().chunkMap.getPlayersWatching(target).contains(viewer)
                        ? "tracked" : "not_tracked";
        Integer fire = match.lastGunFire.get(target.getUUID());
        return new OccludedTracking.Context(tick, round(viewer.getServer()), tracking, viewer.getYRot(),
                viewer.getXRot(), viewer.connection == null ? -1 : viewer.connection.latency(),
                fire != null && tick - fire <= 40 ? fire : null);
    }

    public static void action(ServerPlayer player, String kind, String data) {
        if (active == null || !auditParticipant(player) || player.isSpectator()) return;
        if (kind.equals("fire")) {
            int gameTick = player.getServer().getTickCount();
            active.lastGunFire.put(player.getUUID(), gameTick);
            active.screening.recordGunshot(player, gameTick);
            if (active.visibility != null) active.visibility.onGunFire(player);
        }
        var log = active.players.get(player.getUUID());
        if (log != null && log.journal != null) {
            log.journal.write(active.tick(player.getServer()), round(player.getServer()), kind, data);
        }
    }

    static void upload(ServerPlayer player, AuditWire.Part part) {
        Match match = FINISHED.get(part.match());
        if (match == null || !match.upload || !channel(player, AuditWire.Ack.TYPE)) return;
        PlayerLog log = match.players.get(player.getUUID());
        if (log == null || log.comparing) return;
        if (log.complete) {
            PacketDistributor.sendToPlayer(player, new AuditWire.Ack(match.id));
            return;
        }
        if (part.total() <= 0 || part.total() > AuditWire.MAX_FILE || part.bytes().length == 0
                || part.offset() < 0 || part.bytes().length > part.total() - part.offset()) return;
        if (part.offset() == 0) {
            log.partial = new ByteArrayOutputStream();
            log.total = part.total();
        }
        if (log.partial == null || log.total != part.total() || log.partial.size() != part.offset()) return;
        log.partial.writeBytes(part.bytes());
        if (log.partial.size() != log.total) return;
        byte[] bytes = log.partial.toByteArray();
        log.partial = null;
        log.comparing = true;
        UUID id = player.getUUID();
        MinecraftServer server = player.getServer();
        CompletableFuture.supplyAsync(() -> AuditCompare.save(match.path, id, log.playerId, bytes)).thenAccept(ok -> server.execute(() -> {
            log.comparing = false;
            log.complete = ok;
            ServerPlayer connected = server.getPlayerList().getPlayer(id);
            if (ok && connected != null && channel(connected, AuditWire.Ack.TYPE)) {
                PacketDistributor.sendToPlayer(connected, new AuditWire.Ack(match.id));
            }
        }));
    }

    private static void writeStatus(Match match, UUID id, String playerId, String status) {
        try {
            Files.writeString(AuditCompare.file(match.path, id, playerId, ".review.txt"), status + "\n");
        } catch (IOException e) {
            LogUtils.getLogger().warn("Could not write CS2 audit status for {}", id, e);
        }
    }
}
