package com.sandrone.cs2fairplay;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import io.netty.buffer.ByteBuf;
import io.netty.util.AttributeKey;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.Consumer;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ConfigurationTask;
import net.neoforged.neoforge.network.configuration.ICustomConfigurationTask;
import net.neoforged.neoforge.network.event.RegisterConfigurationTasksEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

final class ModAdmission {
    static final String FILE = "mod-admission.tsv";
    static final Set<String> RESTRICTED = Set.of(
            "nearbyradar", "xaerominimap", "xaeroplus", "journeymap", "voxelmap", "map_atlases", "antiqueatlas", "taczaim");
    private static final Set<String> BUILT_IN = Set.of("minecraft", "neoforge");
    private static final List<Entry> OFFICIAL_TEAM_RADARS = List.of(
            new Entry("nearbyradar", "2.0.1",
                    "26319f6c6a0d0467d7083c1fbb8e00bc4cc16bf88c2ca76b82b32b3c0a807ef8"),
            new Entry("nearbyradar", "2.1.0",
                    "ce54e74c289f67a4e40fd071137293ea462114cccf1d7ef5a2bfbea61f6dfca6"),
            new Entry("nearbyradar", "2.1.1",
                    "4453bdb8585222dd1ea0b805b44440e1afdd76a9790e8cd89087d98415530d6e"),
            new Entry("nearbyradar", "2.1.2",
                    "b17ee4320fd071b8844e04a1f610e36c8764b2709555bde307167e43c7c56455"));
    private static final Set<String> KNOWN_CHEAT_SHA256 = Set.of(
            "513fd2a026a8c8a5f5cbbad9c13f3d4d21023938660871c479915ab93e7aab08",
            "7cc94b4504dcc08b00bba7d130e8b0f7af02e7135327f8839d141484e77b03f7");
    private static final String CONFIG_FILE = "cs2fairplay-mod-admission.json";
    static final int MAX_CHARS = 24_576;
    static final int MAX_MODS = 256;
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Policy DEFAULT = new Policy(false, Set.of(), Set.of());
    private static final Policy INVALID_POLICY = new Policy(true, Set.of(), Set.of());
    private static final WeakHashMap<MinecraftServer, Policy> POLICIES = new WeakHashMap<>();
    private static final WeakHashMap<MinecraftServer, NextMatchBypass> NEXT_MATCH_BYPASS = new WeakHashMap<>();
    private static final AttributeKey<Manifest> REPORTED = AttributeKey.valueOf("cs2fairplay:mod_manifest");
    private static final AttributeKey<String> DENIED_START = AttributeKey.valueOf("cs2fairplay:denied_start");
    private static final Manifest PENDING = new Manifest("pending", List.of());
    private static final Manifest INVALID = new Manifest("invalid", List.of());
    private static final ConfigurationTask.Type TASK = new ConfigurationTask.Type(id("mod_manifest_task"));

    record Entry(String id, String version, String hash) {}
    record Manifest(String state, List<Entry> mods) {}
    record Decision(String code, Entry entry, int unapproved) {}

    static final class NextMatchBypass {
        enum State { OFF, ARMED, ACTIVE }
        enum SyncEvent { NONE, ACTIVATED, RESTORED }

        private State state = State.OFF;
        private boolean matchActive;

        SyncEvent syncEvent(boolean active) {
            SyncEvent event = SyncEvent.NONE;
            if (!matchActive && active) {
                if (state == State.ARMED) {
                    state = State.ACTIVE;
                    event = SyncEvent.ACTIVATED;
                }
            } else if (matchActive && !active) {
                if (state == State.ACTIVE) {
                    state = State.OFF;
                    event = SyncEvent.RESTORED;
                }
            }
            matchActive = active;
            return event;
        }

        boolean sync(boolean active) {
            return syncEvent(active) == SyncEvent.RESTORED;
        }

        boolean isBypassed() {
            return state == State.ACTIVE || (state == State.ARMED && !matchActive);
        }

        boolean bypassed(boolean active) {
            syncEvent(active);
            return isBypassed();
        }

        State state() {
            return state;
        }

        State arm(boolean active) {
            syncEvent(active);
            if (state == State.OFF) state = State.ARMED;
            return state;
        }

        State cancel(boolean active) {
            syncEvent(active);
            State previous = state;
            state = State.OFF;
            return previous;
        }
    }

    record Policy(boolean strict, Set<String> approvedSha256, Set<String> deniedSha256) {
        boolean valid() {
            return approvedSha256 != null && deniedSha256 != null
                    && approvedSha256.stream().allMatch(ModAdmission::validHash)
                    && deniedSha256.stream().allMatch(ModAdmission::validHash);
        }

        String fingerprint() {
            var canonical = "v3:" + OFFICIAL_TEAM_RADARS + ":" + strict + ":" + approvedSha256.stream().sorted().toList()
                    + ":" + deniedSha256.stream().sorted().toList();
            return HexFormat.of().formatHex(sha256().digest(canonical.getBytes(StandardCharsets.UTF_8)));
        }
    }

    private ModAdmission() {}

    static void register(PayloadRegistrar protocol) {
        protocol.configurationToClient(Request.TYPE, Request.CODEC, (request, ctx) -> ModManifestClient.reply(ctx));
        protocol.configurationToServer(Response.TYPE, Response.CODEC, ModAdmission::receive);
    }

    static void configure(RegisterConfigurationTasksEvent event) {
        var listener = event.getListener();
        if (NetworkRegistry.hasChannel(listener, Request.TYPE.id()) && NetworkRegistry.hasChannel(listener, Response.TYPE.id())) {
            listener.getConnection().channel().attr(REPORTED).set(PENDING);
            event.register(new ICustomConfigurationTask() {
                @Override
                public Type type() { return TASK; }

                @Override
                public void run(Consumer<CustomPacketPayload> sender) { sender.accept(new Request()); }
            });
        }
    }

    private static void receive(Response response, IPayloadContext context) {
        var attribute = context.connection().channel().attr(REPORTED);
        if (attribute.get() != PENDING) return;
        if (!attribute.compareAndSet(PENDING, parse(response.text()))) return;
        context.finishCurrentTask(TASK);
    }

    static Manifest parse(String text) {
        if (text == null || text.isEmpty() || text.length() > MAX_CHARS) return INVALID;
        String[] lines = text.split("\\n", -1);
        if (lines.length > MAX_MODS) return INVALID;
        var ids = new HashSet<String>();
        var entries = new ArrayList<Entry>();
        for (String line : lines) {
            String[] fields = line.split("\\t", -1);
            if (fields.length != 3 || !fields[0].matches("[a-z][a-z0-9_]{1,63}")
                    || fields[1].isEmpty() || fields[1].length() > 96
                    || fields[1].chars().anyMatch(c -> c < 32 || c > 126)
                    || (!fields[2].equals("-") && !validHash(fields[2]))
                    || !ids.add(fields[0])) return INVALID;
            entries.add(new Entry(fields[0], fields[1], fields[2]));
        }
        return ids.contains(Cs2FairPlay.MOD_ID) ? new Manifest("reported", List.copyOf(entries)) : INVALID;
    }

    static boolean isOfficialTeamRadar(Entry entry) {
        return OFFICIAL_TEAM_RADARS.contains(entry);
    }

    static Decision decision(Policy policy, Manifest manifest) {
        if (policy == INVALID_POLICY) return new Decision("policy_error", null, 0);
        if (manifest == null || manifest == PENDING) return new Decision("missing", null, 0);
        if (manifest == INVALID) return new Decision("invalid", null, 0);
        int unapproved = 0;
        Entry firstUnapproved = null;
        for (var entry : manifest.mods()) {
            boolean officialTeamRadar = isOfficialTeamRadar(entry);
            if (KNOWN_CHEAT_SHA256.contains(entry.hash()) || policy.deniedSha256().contains(entry.hash())
                    || (RESTRICTED.contains(entry.id()) && !officialTeamRadar)) {
                return new Decision("denied", entry, unapproved);
            }
            if (!officialTeamRadar && !BUILT_IN.contains(entry.id()) && !policy.approvedSha256().contains(entry.hash())) {
                if (firstUnapproved == null) firstUnapproved = entry;
                unapproved++;
            }
        }
        return policy.strict() && firstUnapproved != null
                ? new Decision("unapproved", firstUnapproved, unapproved)
                : new Decision("accepted", null, unapproved);
    }

    static boolean hasMod(ServerPlayer player, String modId) {
        var manifest = reported(player);
        return manifest != null && manifest != PENDING && manifest != INVALID
                && manifest.mods().stream().anyMatch(entry -> entry.id().equals(modId));
    }

    private static Manifest reported(ServerPlayer player) {
        var connection = player.connection == null ? null : player.connection.getConnection();
        return connection == null || connection.channel() == null ? null : connection.channel().attr(REPORTED).get();
    }

    static String restriction(ServerPlayer player) {
        var result = decision(policy(player.getServer()), reported(player));
        return switch (result.code()) {
            case "accepted" -> null;
            case "denied" -> "正式赛禁用的模组 " + result.entry().id();
            case "unapproved" -> "模组尚未获批准 " + result.entry().id() + " " + result.entry().version();
            case "invalid" -> "客户端模组清单无效或超出上报上限";
            case "policy_error" -> "服务器模组准入策略无效，请联系管理员";
            default -> "尚未收到客户端模组清单，请重新连接";
        };
    }

    static void noteDeniedStart(ServerPlayer player, String reason) {
        var connection = player.connection == null ? null : player.connection.getConnection();
        if (connection == null || connection.channel() == null) return;
        var previous = connection.channel().attr(DENIED_START).getAndSet(reason);
        if (!reason.equals(previous)) {
            Cs2FairPlay.LOGGER.info("CS2 match admission denied for {} ({}): {}",
                    player.getScoreboardName(), player.getUUID(), reason);
        }
    }

    static void record(AuditJournal journal, ServerPlayer player, int tick, int round) {
        var policy = policy(player.getServer());
        var manifest = reported(player);
        var result = decision(policy, manifest);
        String playerKey = AuditCompare.filePlayerId(player.getGameProfile().getName()) + " " + player.getUUID();
        boolean bypassed = isNextMatchBypassed(player.getServer());
        journal.write(tick, round, "admission", playerKey + " " + result.code() + " strict=" + policy.strict()
                + " policy_sha256=" + policy.fingerprint() + " unapproved=" + result.unapproved()
                + (bypassed ? " bypass=true" : ""));
        if (manifest != null && result.code().equals("denied")) {
            journal.write(tick, round, "restriction", playerKey + " " + result.entry().id());
        }
        if (manifest != null) {
            for (var entry : manifest.mods()) {
                journal.write(tick, round, "client_reported_mod", playerKey + " " + entry.id() + "\t"
                        + entry.version() + "\t" + entry.hash());
            }
        }
        journal.flush();
    }

    static LiteralArgumentBuilder<CommandSourceStack> command() {
        return Commands.literal("admission").requires(source -> source.hasPermission(3))
                .then(Commands.literal("reload").executes(c -> reload(c.getSource())))
                .then(Commands.literal("inspect").then(Commands.argument("player", EntityArgument.player())
                        .executes(c -> inspect(c.getSource(), EntityArgument.getPlayer(c, "player")))))
                .then(Commands.literal("skip_next")
                        .executes(c -> skipNextOn(c.getSource()))
                        .then(Commands.literal("on").executes(c -> skipNextOn(c.getSource())))
                        .then(Commands.literal("off").executes(c -> skipNextOff(c.getSource())))
                        .then(Commands.literal("status").executes(c -> skipNextStatus(c.getSource()))));
    }

    private static NextMatchBypass bypass(MinecraftServer server) {
        return NEXT_MATCH_BYPASS.computeIfAbsent(server, ignored -> new NextMatchBypass());
    }

    static void syncMatchState(MinecraftServer server, boolean active) {
        if (server == null) return;
        var event = bypass(server).syncEvent(active);
        if (event == NextMatchBypass.SyncEvent.ACTIVATED) {
            Cs2FairPlay.LOGGER.info("CS2 mod admission bypass activated for current match.");
        } else if (event == NextMatchBypass.SyncEvent.RESTORED) {
            Cs2FairPlay.LOGGER.info("CS2 mod admission bypass ended after match; checks restored.");
            var message = Component.literal("本场比赛已结束，模组校验已自动恢复开启。");
            for (var player : server.getPlayerList().getPlayers()) {
                if (player.hasPermissions(3)) player.sendSystemMessage(message);
            }
        }
    }

    static boolean isNextMatchBypassed(MinecraftServer server) {
        if (server == null) return false;
        syncMatchState(server, MatchFairPlay.matchActive(server));
        return bypass(server).isBypassed();
    }

    static void stopped(MinecraftServer server) {
        NEXT_MATCH_BYPASS.remove(server);
        POLICIES.remove(server);
    }

    private static int skipNextOn(CommandSourceStack source) {
        var server = source.getServer();
        boolean active = MatchFairPlay.matchActive(server);
        syncMatchState(server, active);
        var state = bypass(server).arm(active);
        String msg;
        if (state == NextMatchBypass.State.ACTIVE) {
            msg = "当前比赛已处于跳过模组校验状态，本场结束后将自动恢复。";
        } else if (active) {
            msg = "已预约关闭下一场比赛的模组校验（当前进行中的比赛不受影响，下一场结束后自动恢复）。";
        } else {
            msg = "已关闭下一场比赛的模组校验（比赛结束后将自动恢复）。";
        }
        source.sendSuccess(() -> Component.literal(msg), true);
        Cs2FairPlay.LOGGER.info("CS2 mod admission skip_next enabled by {}: state={}, matchActive={}",
                source.getTextName(), state, active);
        return 1;
    }

    private static int skipNextOff(CommandSourceStack source) {
        var server = source.getServer();
        boolean active = MatchFairPlay.matchActive(server);
        syncMatchState(server, active);
        var previous = bypass(server).cancel(active);
        String msg = switch (previous) {
            case OFF -> "当前未预约或启用模组校验跳过。";
            case ARMED -> "已取消下一场比赛的模组校验跳过预约，恢复正常校验。";
            case ACTIVE -> "已立即关闭当前比赛的模组校验跳过，后续入场与校验已恢复正常。";
        };
        source.sendSuccess(() -> Component.literal(msg), true);
        if (previous != NextMatchBypass.State.OFF) {
            Cs2FairPlay.LOGGER.info("CS2 mod admission skip_next cancelled by {}: previous={}",
                    source.getTextName(), previous);
        }
        return 1;
    }

    private static int skipNextStatus(CommandSourceStack source) {
        var server = source.getServer();
        boolean active = MatchFairPlay.matchActive(server);
        syncMatchState(server, active);
        var state = bypass(server).state();
        String msg = switch (state) {
            case OFF -> "模组校验状态：正常开启。";
            case ARMED -> active
                    ? "模组校验状态：已预约跳过下一场（当前进行中的比赛仍正常校验）。"
                    : "模组校验状态：已预约跳过下一场（赛前检查已放行，本场结束后自动恢复）。";
            case ACTIVE -> "模组校验状态：当前比赛正在跳过校验（本场结束后自动恢复）。";
        };
        source.sendSuccess(() -> Component.literal(msg), false);
        return 1;
    }

    private static int inspect(CommandSourceStack source, ServerPlayer player) {
        var policy = policy(source.getServer());
        var manifest = reported(player);
        var result = decision(policy, manifest);
        source.sendSuccess(() -> Component.literal(player.getScoreboardName() + " · " + result.code()
                + " · 清单未审批 " + result.unapproved() + " 项 · 严格模式 " + policy.strict()), false);
        if (manifest != null) {
            for (var entry : manifest.mods().stream().filter(e -> !BUILT_IN.contains(e.id())).limit(30).toList()) {
                source.sendSuccess(() -> Component.literal(entry.id() + " " + entry.version() + " " + entry.hash()), false);
            }
            if (manifest.mods().size() > 32) source.sendSuccess(() -> Component.literal("完整清单保存到场次审计目录。"), false);
        }
        return 1;
    }

    private static int reload(CommandSourceStack source) {
        if (MatchFairPlay.formal(source.getServer())) {
            source.sendFailure(Component.literal("请在正式赛之间重新加载准入规则。"));
            return 0;
        }
        try {
            var next = load();
            POLICIES.put(source.getServer(), next);
            source.sendSuccess(() -> Component.literal("模组准入规则已重载 · 严格模式 " + next.strict()), false);
            return 1;
        } catch (IOException | RuntimeException error) {
            source.sendFailure(Component.literal("无法读取 " + CONFIG_FILE + "，使用上次有效配置。"));
            Cs2FairPlay.LOGGER.warn("Could not reload CS2 mod admission policy", error);
            return 0;
        }
    }

    static void starting(net.neoforged.neoforge.event.server.ServerStartingEvent event) {
        policy(event.getServer());
    }

    private static Policy policy(MinecraftServer server) {
        return POLICIES.computeIfAbsent(server, key -> {
            try {
                return load();
            } catch (IOException | RuntimeException error) {
                Cs2FairPlay.LOGGER.warn("Could not load CS2 mod admission policy", error);
                return INVALID_POLICY;
            }
        });
    }

    private static Policy load() throws IOException {
        Path file = Cs2ConfigLayout.prepare(CONFIG_FILE);
        if (Files.notExists(file)) Files.writeString(file, JSON.toJson(DEFAULT));
        var next = JSON.fromJson(Files.readString(file), Policy.class);
        if (next == null || !next.valid()) throw new IOException("Invalid mod admission policy");
        return next;
    }

    private static boolean validHash(String hash) { return hash != null && hash.matches("[a-f0-9]{64}"); }

    static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }

    private static ResourceLocation id(String name) { return ResourceLocation.fromNamespaceAndPath(Cs2FairPlay.MOD_ID, name); }

    record Request() implements CustomPacketPayload {
        static final Type<Request> TYPE = new Type<>(id("mod_manifest_request_v1"));
        static final StreamCodec<ByteBuf, Request> CODEC = StreamCodec.unit(new Request());
        public Type<Request> type() { return TYPE; }
    }

    record Response(String text) implements CustomPacketPayload {
        static final Type<Response> TYPE = new Type<>(id("mod_manifest_response_v1"));
        static final StreamCodec<ByteBuf, Response> CODEC = ByteBufCodecs.stringUtf8(MAX_CHARS).map(Response::new, Response::text);
        public Type<Response> type() { return TYPE; }
    }
}
