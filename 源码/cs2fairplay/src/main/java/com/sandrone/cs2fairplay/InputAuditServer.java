package com.sandrone.cs2fairplay;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.logging.LogUtils;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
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
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

public final class InputAuditServer {
    private static final int FINISHED_LIMIT = 8;
    private static final long MAX_EVIDENCE_BYTES = 16L * 1024 * 1024;
    private static final String EVIDENCE_SUFFIX = ".client-received.tsv";
    private static final Map<UUID, Match> FINISHED = new LinkedHashMap<>();
    private static boolean uploadEnabled;
    private static VisibilityStudy.Mode visibilityMode = VisibilityStudy.Mode.OFF;
    private static Match active;
    private static Match pendingReview;

    static Path directory(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve("cs2fairplay-audit");
    }

    static final class Match {
        final UUID id = UUID.randomUUID();
        final Path path;
        final String name;
        boolean upload;
        final int start;
        int lastRound = -1;
        boolean lastCombat;
        VisibilityStudy visibility;
        AuditJournal admission;
        final Map<UUID, PlayerLog> players = new HashMap<>();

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
            name = day + "-" + minute + "-场次" + String.format(Locale.ROOT, "%03d", sequence);
            path = Files.createDirectory(directory.resolve(name));
            upload = uploadEnabled;
            start = server.getTickCount();
            Files.createDirectories(path);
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
    }

    private static int set(CommandSourceStack source, boolean on) {
        uploadEnabled = on;
        if (active != null && active.upload != on) {
            active.upload = on;
            var message = Component.literal("本场比赛已" + (on ? "开启" : "关闭") + "记录");
            for (var player : source.getServer().getPlayerList().getPlayers()) {
                if (MatchFairPlay.participant(player)) player.sendSystemMessage(message);
            }
            sync(source.getServer());
        }
        return status(source);
    }

    private static int status(CommandSourceStack source) {
        String current = active == null ? "当前无正式赛" : "当前比赛客户端记录和上传" + (active.upload ? "开启" : "关闭");
        source.sendSuccess(() -> Component.literal(current + "，下一场客户端记录和上传" + (uploadEnabled ? "开启" : "关闭")
                + "。正式赛反作弊记录始终开启。"), false);
        return uploadEnabled ? 1 : 0;
    }

    private static void begin(MinecraftServer server) {
        if (active != null || !MatchFairPlay.formal(server)
                || server.getPlayerList().getPlayers().stream().noneMatch(MatchFairPlay::participant)) return;
        pendingReview = null;
        try {
            active = new Match(server);
            try {
                active.admission = new AuditJournal(active.path.resolve(ModAdmission.FILE), 4L * 1024 * 1024);
            } catch (IOException error) {
                Cs2FairPlay.LOGGER.warn("Could not open CS2 mod admission journal", error);
            }
            if (visibilityMode != VisibilityStudy.Mode.OFF) {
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

    static int setVisibilityStudy(CommandSourceStack source, VisibilityStudy.Mode mode) {
        var server = source.getServer();
        if (mode != VisibilityStudy.Mode.OFF && (active != null || MatchFairPlay.formal(server))) {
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
        var server = event.getServer();
        if (active == null) {
            if (MatchFairPlay.formal(server)) begin(server);
            if (active == null) return;
        }
        if (!MatchFairPlay.formal(server)) {
            finish(server);
            return;
        }
        int tick = active.tick(server);
        int round = round(server);
        boolean combat = BombMatchTracker.reviewCombat(server);
        if (tick % 40 == 0 || active.lastRound != round || active.lastCombat != combat) sync(server);
        if (active.visibility != null) active.visibility.tick(server, tick, round, combat);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!MatchFairPlay.participant(player)) continue;
            var recorded = active.players.get(player.getUUID());
            if (recorded == null || recorded.connection != player) attach(server, player);
            recorded = active.players.get(player.getUUID());
            if (recorded != null && recorded.evidence != null) {
                recorded.evidence.check(tick, round);
                if (tick % 40 == 0) recorded.evidence.flush();
            }
            if (recorded == null || recorded.journal == null || player.isSpectator()) continue;
            if (tick % 5 == 0) {
                recorded.journal.write(tick, round(server), "move", sample(player));
            }
            int slot = player.getInventory().selected;
            if (recorded.slot != slot) {
                recorded.slot = slot;
                recorded.journal.write(tick, round(server), "slot", Integer.toString(slot));
            }
            if (tick % 40 == 0) recorded.journal.flush();
        }
        for (PlayerLog log : active.players.values()) {
            if (log.connection != null && !MatchFairPlay.participant(log.connection)) {
                closePlayer(server, active, log);
            }
        }
    }

    static String sample(net.minecraft.world.entity.player.Player player) {
        return player.getX() + "," + player.getY() + "," + player.getZ() + "," + player.getYRot() + "," + player.getXRot();
    }

    private static int round(MinecraftServer server) {
        return MatchFairPlay.state(server, "#round", "cs2_round");
    }

    private static boolean channel(ServerPlayer player, net.minecraft.network.protocol.common.custom.CustomPacketPayload.Type<?> type) {
        return player.connection != null && NetworkRegistry.hasChannel(player.connection, type.id());
    }

    private static void sync(MinecraftServer server) {
        active.lastRound = round(server);
        active.lastCombat = BombMatchTracker.reviewCombat(server);
        for (var player : server.getPlayerList().getPlayers()) {
            if (MatchFairPlay.participant(player)) attach(server, player);
        }
    }

    private static void attach(MinecraftServer server, ServerPlayer player) {
        var match = active;
        var id = player.getUUID();
        var log = match.players.computeIfAbsent(id, key -> new PlayerLog(player));
        if (log.connection != player) {
            if (log.journal != null) log.journal.close();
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
        if (active == null || !MatchFairPlay.participant(player)) return;
        var log = active.players.get(player.getUUID());
        if (log != null && log.connection == player && log.evidence != null && evidenceChannel(player)) {
            var server = player.getServer();
            log.evidence.receive(batch, active.tick(server), round(server), sample(player));
        }
    }

    @SubscribeEvent
    public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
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
        closeEvidence(server, match, log);
        log.connection = null;
        log.slot = -1;
    }

    private static void finish(MinecraftServer server) {
        var match = active;
        if (match == null) return;
        active = null;
        pendingReview = match;
        if (match.admission != null) {
            match.admission.close();
            match.admission = null;
        }
        if (match.visibility != null) {
            match.visibility.finish(match.tick(server), true);
            match.visibility = null;
        }
        if (match.upload) {
            FINISHED.put(match.id, match);
            if (FINISHED.size() > FINISHED_LIMIT) FINISHED.remove(FINISHED.keySet().iterator().next());
        }
        for (var entry : match.players.entrySet()) {
            UUID id = entry.getKey();
            PlayerLog log = entry.getValue();
            if (log.journal != null) log.journal.close();
            log.journal = null;
            closeEvidence(server, match, log);
            log.connection = null;
            writeStatus(match, id, log.playerId, match.upload ? "status=awaiting_client" : "status=upload_disabled");
            var player = server.getPlayerList().getPlayer(id);
            if (player != null && channel(player, AuditWire.Finish.TYPE)) {
                PacketDistributor.sendToPlayer(player, new AuditWire.Finish(match.id, match.name, match.upload));
            }
        }
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        if (active != null) {
            if (active.admission != null) active.admission.close();
            if (active.visibility != null) active.visibility.finish(active.tick(event.getServer()), false);
            for (var log : active.players.values()) {
                if (log.journal != null) log.journal.close();
                if (log.evidence != null) log.evidence.close(active.tick(event.getServer()), round(event.getServer()));
            }
        }
        active = null;
        FINISHED.clear();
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
        return match != null ? match : active != null ? active : new Match(server);
    }

    public static void action(ServerPlayer player, String kind, String data) {
        if (active == null || !MatchFairPlay.participant(player) || player.isSpectator()) return;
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
