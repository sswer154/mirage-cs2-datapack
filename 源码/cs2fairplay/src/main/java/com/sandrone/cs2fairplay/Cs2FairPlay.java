package com.sandrone.cs2fairplay;

import com.mojang.logging.LogUtils;
import org.slf4j.Logger;

import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

import org.apache.maven.artifact.versioning.DefaultArtifactVersion;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;

@Mod(Cs2FairPlay.MOD_ID)
public final class Cs2FairPlay {
    public static final Logger LOGGER = LogUtils.getLogger();
    public static final String MOD_ID = "cs2fairplay";
    private static final TypeMarker INSTALLED = TypeMarker.named("installed");
    private static final net.neoforged.neoforge.common.ModConfigSpec CONFIG;
    private static final net.neoforged.neoforge.common.ModConfigSpec.BooleanValue DEBUG;
    private static final net.neoforged.neoforge.common.ModConfigSpec.IntValue DEATHMATCH_BLOOD_SECONDS;

    static {
        var builder = new net.neoforged.neoforge.common.ModConfigSpec.Builder();
        DEBUG = builder.comment("Log TaCZ shot and rebind diagnostics.").define("debug", false);
        DEATHMATCH_BLOOD_SECONDS = builder.comment("Seconds before a deathmatch blood decal is cleaned.")
                .defineInRange("deathmatchBloodSeconds", 45, 5, 300);
        CONFIG = builder.build();
    }

    static int deathmatchBloodTicks() {
        return (CONFIG.isLoaded() ? DEATHMATCH_BLOOD_SECONDS.get() : 45) * 20;
    }

    public static void debug(String pattern, Object... args) {
        if (CONFIG.isLoaded() && DEBUG.get()) LOGGER.info(pattern, args);
    }

    public Cs2FairPlay(IEventBus modBus, net.neoforged.fml.ModContainer container) {
        container.registerConfig(net.neoforged.fml.config.ModConfig.Type.COMMON, CONFIG,
                Cs2ConfigLayout.relativePath("cs2fairplay-common.toml"));
        modBus.addListener(this::registerPayloads);
        modBus.addListener(ModAdmission::configure);
        NeoForge.EVENT_BUS.addListener(ModAdmission::starting);
        MatchState.register(modBus);
        ChallengeGuns.register(modBus);
        local.cs2radar.TeamRadar.register(modBus);
        NeoForge.EVENT_BUS.register(MatchFairPlay.class);
        NeoForge.EVENT_BUS.register(MatchAudit.class);
        NeoForge.EVENT_BUS.register(InputAuditServer.class);
        NeoForge.EVENT_BUS.register(ServerFootsteps.class);
        NeoForge.EVENT_BUS.register(SilentWalkServer.class);
        NeoForge.EVENT_BUS.register(FootstepDistanceConfig.class);
        NeoForge.EVENT_BUS.register(DirectMemoryMonitor.class);
        TaCZAuditEvents.register();
        NeoForge.EVENT_BUS.addListener(LobbyBook::commands);
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.server.ServerStoppingEvent event) ->
                RoundBloodDecals.stop(event.getServer()));
        if (ModList.get().isLoaded("cmagic")) {
            NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.level.ChunkEvent.Load event) -> {
                if (event.getLevel() instanceof net.minecraft.server.level.ServerLevel level
                        && event.getChunk() instanceof net.minecraft.world.level.chunk.LevelChunk chunk) {
                    var server = level.getServer();
                    server.tell(new net.minecraft.server.TickTask(server.getTickCount(),
                            () -> RoundBloodDecals.loaded(chunk, level)));
                }
            });
        }
        if (FMLEnvironment.dist == Dist.CLIENT) {
            RadarToggle.register(modBus, container);
            FairPlayClient.register(modBus);
            SilentWalkClient.register(modBus);
            SpectatorGunRenderer.register();
            NeoForge.EVENT_BUS.register(InputAuditClient.class);
            NeoForge.EVENT_BUS.register(ProneClient.class);
        }
    }

    private void registerPayloads(RegisterPayloadHandlersEvent event) {
        var markers = event.registrar("1").optional();
        var current = VersionMarker.CURRENT;
        markers.playToServer(INSTALLED.type(), StreamCodec.unit(INSTALLED), (payload, context) -> {});
        markers.playToServer(current.type(), StreamCodec.unit(current), (payload, context) -> {});
        Taser.registerPayload(markers);
        ProneWire.register(markers);
        SilentWalkWire.register(markers);
        ChallengeGuns.registerPayload(markers);
        ChallengeHud.register(markers);
        TaCZShotClock.register(markers);
        LobbyBook.register(markers);
        ModAdmission.register(markers);

        if (FMLEnvironment.dist == Dist.DEDICATED_SERVER || ModList.get().getModContainerById("cs2footsteps")
                .filter(mod -> footstepsCompatible(mod.getModInfo().getVersion().toString())).isPresent()) {
            FootstepWire.register(markers);
        }

        if (FMLEnvironment.dist == Dist.DEDICATED_SERVER || ModList.get().getModContainerById("cs2footsteps")
                .filter(mod -> mod.getModInfo().getVersion().compareTo(new DefaultArtifactVersion("0.1.33")) >= 0)
                .isPresent()) {
            FootstepWire.registerDistances(markers);
        }

        // Advertise the competitive channel only when local map mods pass the stock policy.
        if (FMLEnvironment.dist == Dist.CLIENT && ModManifestClient.hasRestrictedMod()) {
            return;
        }
        var protocol = event.registrar("3").optional();
        SpectatorFov.register(protocol);
        CastBoard.register(protocol);
        SpectatorFlash.register(protocol);
        AuditWire.register(event.registrar("1").optional());
        protocol.playToClient(Policy.TYPE, Policy.CODEC, (payload, context) ->
                FairPlayClient.applyPolicy(payload.firstPerson(), payload.watchingTeam(), payload.watchingCast(),
                        payload.preparation(), payload.sampleView(), payload.watchingBomb(), payload.matchActive(), payload.pveView()));
        protocol.playToServer(CycleTarget.TYPE, CycleTarget.CODEC, (payload, context) -> {
            if (context.player() instanceof ServerPlayer player && ready(player)) {
                MatchFairPlay.watch(player, payload.previous() ? -1 : 1);
            }
        });
        protocol.playToServer(ExitFollow.TYPE, ExitFollow.CODEC, (payload, context) -> {
            if (context.player() instanceof ServerPlayer player && ready(player)) {
                MatchFairPlay.exitFollow(player);
            }
        });
    }

    static boolean ready(ServerPlayer player) {
        return hasChannel(player, Policy.TYPE.id()) && versionMatches(player);
    }

    private static final java.util.regex.Pattern FOOTSTEP_VERSION = java.util.regex.Pattern.compile(
            "(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)"
                    + "(?:-([0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*))?(?:\\+[0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*)?");

    /** The 0.1.2 release is the minimum. Build metadata does not affect precedence. */
    static boolean footstepsCompatible(String version) {
        if (version == null) return false;
        var parsed = FOOTSTEP_VERSION.matcher(version);
        if (!parsed.matches()) return false;
        String prerelease = parsed.group(4);
        if (prerelease != null) {
            for (var identifier : prerelease.split("\\.")) if (identifier.matches("0[0-9]+")) return false;
        }
        if (!parsed.group(1).equals("0")) return true;
        String minor = parsed.group(2);
        if (!minor.equals("1")) return !minor.equals("0");
        String patch = parsed.group(3);
        return patch.length() > 1 || patch.charAt(0) > '2' || patch.equals("2") && prerelease == null;
    }

    static boolean supportsFootsteps(ServerPlayer player) {
        // Fake players may have a listener but no underlying Netty channel.
        return player.connection != null && player.connection.getConnection().channel() != null
                && hasChannel(player, FootstepWire.Policy.TYPE.id());
    }

    static boolean installed(ServerPlayer player) {
        // Clients predating the version check may only advertise the old policy channel.
        return hasChannel(player, INSTALLED.type().id()) || hasChannel(player, Policy.TYPE.id());
    }

    static boolean versionMatches(ServerPlayer player) {
        return hasChannel(player, VersionMarker.CURRENT.type().id());
    }

    static String version() {
        return VersionMarker.VERSION;
    }

    static boolean hasChannel(ServerPlayer player, ResourceLocation id) {
        return player.connection != null && NetworkRegistry.hasChannel(player.connection, id);
    }

    // Distinct optional IDs let a different version still connect to the lobby.
    // Keep the admission marker in sync with the packaged mod, including patch releases.
    private static final class VersionMarker {
        private static final String VERSION = ModList.get().getModContainerById(MOD_ID)
                .orElseThrow().getModInfo().getVersion().toString();
        private static final TypeMarker CURRENT = TypeMarker.named("version/"
                + HexFormat.of().formatHex(VERSION.getBytes(StandardCharsets.UTF_8)));
    }

    private record TypeMarker(Type<TypeMarker> type) implements CustomPacketPayload {
        private static TypeMarker named(String name) {
            return new TypeMarker(new Type<>(ResourceLocation.fromNamespaceAndPath(MOD_ID, name)));
        }
    }

    public record Policy(boolean firstPerson, boolean watchingTeam, boolean watchingCast, boolean preparation,
                         boolean sampleView, boolean watchingBomb, boolean matchActive, boolean pveView) implements CustomPacketPayload {
        static final Type<Policy> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(MOD_ID, "policy_v8"));
        static final StreamCodec<io.netty.buffer.ByteBuf, Policy> CODEC = ByteBufCodecs.BYTE.map(
                flags -> new Policy((flags & 1) != 0, (flags & 2) != 0, (flags & 4) != 0,
                        (flags & 8) != 0, (flags & 16) != 0, (flags & 32) != 0, (flags & 64) != 0, (flags & 128) != 0),
                policy -> (byte) ((policy.firstPerson ? 1 : 0)
                        | (policy.watchingTeam ? 2 : 0)
                        | (policy.watchingCast ? 4 : 0)
                        | (policy.preparation ? 8 : 0)
                        | (policy.sampleView ? 16 : 0)
                        | (policy.watchingBomb ? 32 : 0)
                        | (policy.matchActive ? 64 : 0)
                        | (policy.pveView ? 128 : 0)));

        @Override
        public Type<Policy> type() {
            return TYPE;
        }
    }

    public record ExitFollow() implements CustomPacketPayload {
        static final Type<ExitFollow> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(MOD_ID, "exit_follow_v1"));
        static final StreamCodec<io.netty.buffer.ByteBuf, ExitFollow> CODEC =
                StreamCodec.unit(new ExitFollow());

        @Override
        public Type<ExitFollow> type() {
            return TYPE;
        }
    }

    public record CycleTarget(boolean previous) implements CustomPacketPayload {
        static final Type<CycleTarget> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(MOD_ID, "cycle_target_v3"));
        static final StreamCodec<io.netty.buffer.ByteBuf, CycleTarget> CODEC =
                ByteBufCodecs.BOOL.map(CycleTarget::new, CycleTarget::previous);

        @Override
        public Type<CycleTarget> type() {
            return TYPE;
        }
    }
}
