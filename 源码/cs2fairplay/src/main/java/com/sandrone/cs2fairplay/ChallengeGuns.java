package com.sandrone.cs2fairplay;

import io.netty.buffer.ByteBuf;
import java.util.IdentityHashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

public final class ChallengeGuns {
    // Transient, per entity and per logical side. Never saved, cloned into playerdata or written to an item.
    private static final DeferredRegister<AttachmentType<?>> ATTACHMENTS =
            DeferredRegister.create(NeoForgeRegistries.Keys.ATTACHMENT_TYPES, Cs2FairPlay.MOD_ID);
    private static final DeferredHolder<AttachmentType<?>, AttachmentType<State>> CURRENT =
            ATTACHMENTS.register("challenge_guns", () -> AttachmentType.builder(
                    () -> new State(ChallengeGunRules.NONE)).build());
    private static final Map<ServerPlayer, ObservedUpdateV3> OBSERVED_SENT = new IdentityHashMap<>();
    private static int observedTargetId = -1;
    private static ChallengeGunRules observedRules = ChallengeGunRules.NONE;
    private static boolean available;

    static final class State {
        final ChallengeGunRules rules;
        ResourceLocation gun;
        int slot = -1;
        Runnable restoreCache;

        State(ChallengeGunRules rules) { this.rules = rules; }

        void restore() {
            if (restoreCache == null) return;
            restoreCache.run();
            restoreCache = null;
        }
    }

    private ChallengeGuns() {}

    static void register(IEventBus bus) {
        ATTACHMENTS.register(bus);
        available = ModList.get().isLoaded("tacz");
        if (available) {
            ChallengeGunTaCZ.register();
            NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedOutEvent event) -> {
                if (event.getEntity() instanceof ServerPlayer player) {
                    forgetObserverOnly(player);
                    PveGunModifier.forget(player);
                }
                forget(event.getEntity());
            });
            NeoForge.EVENT_BUS.addListener((PlayerEvent.Clone event) -> {
                if (event.getOriginal() instanceof ServerPlayer player) {
                    forgetObserverOnly(player);
                    PveGunModifier.forget(player);
                }
            });
            NeoForge.EVENT_BUS.addListener((ServerStoppingEvent event) -> PveGunModifier.clearServer(event.getServer()));
        }
    }

    static void registerPayload(PayloadRegistrar protocol) {
        protocol.playToClient(Update.TYPE, Update.CODEC, (payload, context) -> {
            Player player = context.player();
            if (player.level().isClientSide()) install(player, payload.rules());
        });
        protocol.playToClient(ObservedUpdate.TYPE, ObservedUpdate.CODEC, (payload, context) -> {
            if (context.player().level().isClientSide()) acceptObserved(payload.targetId(), payload.rules());
        });
        protocol.playToClient(UpdateV2.TYPE, UpdateV2.CODEC, (payload, context) -> {
            Player player = context.player();
            if (player.level().isClientSide()) install(player, payload.rules());
        });
        protocol.playToClient(ObservedUpdateV2.TYPE, ObservedUpdateV2.CODEC, (payload, context) -> {
            if (context.player().level().isClientSide()) acceptObserved(payload.targetId(), payload.rules());
        });
        protocol.playToClient(UpdateV3.TYPE, UpdateV3.CODEC, (payload, context) -> {
            Player player = context.player();
            if (player.level().isClientSide()) install(player, payload.rules());
        });
        protocol.playToClient(ObservedUpdateV3.TYPE, ObservedUpdateV3.CODEC, (payload, context) -> {
            if (context.player().level().isClientSide()) acceptObserved(payload.targetId(), payload.rules());
        });
    }

    private static void acceptObserved(int targetId, ChallengeGunRules rules) {
        var mc = Minecraft.getInstance();
        int previous = observedTargetId;
        if (mc.level != null && previous >= 0 && previous != targetId
                && mc.level.getEntity(previous) instanceof Player oldTarget && oldTarget != mc.player) {
            install(oldTarget, ChallengeGunRules.NONE);
        }
        observedTargetId = targetId;
        observedRules = rules;
        if (mc.level != null && observedTargetId >= 0
                && mc.level.getEntity(observedTargetId) instanceof Player target && target != mc.player) {
            install(target, observedRules);
        }
    }

    static void clearObservedClient() {
        var mc = Minecraft.getInstance();
        if (mc.level != null && observedTargetId >= 0
                && mc.level.getEntity(observedTargetId) instanceof Player target && target != mc.player) {
            install(target, ChallengeGunRules.NONE);
        }
        observedTargetId = -1;
        observedRules = ChallengeGunRules.NONE;
    }

    static void syncObserver(ServerPlayer viewer, ServerPlayer target) {
        if (!available || viewer == null || target == null) return;
        var next = new ObservedUpdateV3(target.getId(), rules(target));
        if (next.equals(OBSERVED_SENT.get(viewer))) return;
        if (hasChannel(viewer, ObservedUpdateV3.TYPE.id())) {
            OBSERVED_SENT.put(viewer, next);
            PacketDistributor.sendToPlayer(viewer, next);
        } else if (hasChannel(viewer, ObservedUpdateV2.TYPE.id())) {
            OBSERVED_SENT.put(viewer, next);
            PacketDistributor.sendToPlayer(viewer, new ObservedUpdateV2(next.targetId(), next.rules()));
        } else if (hasChannel(viewer, ObservedUpdate.TYPE.id())) {
            OBSERVED_SENT.put(viewer, next);
            PacketDistributor.sendToPlayer(viewer, new ObservedUpdate(next.targetId(), next.rules()));
        }
    }

    static void clearObserver(ServerPlayer viewer) {
        var previous = OBSERVED_SENT.remove(viewer);
        if (previous != null && !previous.rules().equals(ChallengeGunRules.NONE)) {
            if (hasChannel(viewer, ObservedUpdateV3.TYPE.id())) {
                PacketDistributor.sendToPlayer(viewer, ObservedUpdateV3.CLEAR);
            } else if (hasChannel(viewer, ObservedUpdateV2.TYPE.id())) {
                PacketDistributor.sendToPlayer(viewer, ObservedUpdateV2.CLEAR);
            } else if (hasChannel(viewer, ObservedUpdate.TYPE.id())) {
                PacketDistributor.sendToPlayer(viewer, ObservedUpdate.CLEAR);
            }
        }
    }

    static void forgetObserverOnly(ServerPlayer viewer) {
        if (viewer != null) OBSERVED_SENT.remove(viewer);
    }

    static void prune(net.minecraft.server.players.PlayerList players) {
        OBSERVED_SENT.keySet().removeIf(p -> players.getPlayer(p.getUUID()) != p);
    }

    static void stopServer() {
        OBSERVED_SENT.clear();
        PveGunModifier.clearServer(null);
    }

    static State state(Player player) {
        return available ? player.getExistingDataOrNull(CURRENT) : null;
    }

    public static ChallengeGunRules rules(LivingEntity shooter) {
        if (!(shooter instanceof Player player)) return ChallengeGunRules.NONE;
        if (player.level().isClientSide() && (SpectatorHands.isRenderProxy(player)
                || observedTargetId >= 0 && player.getId() == observedTargetId)) {
            return observedRules;
        }
        State current = state(player);
        return current == null ? ChallengeGunRules.NONE : current.rules;
    }

    static void sync(ServerPlayer player, int damage, int piercing, int rate, int reload) {
        if (!available || PveGunModifier.hasExternal(player)) return;
        var next = new ChallengeGunRules(damage, piercing, rate, reload);
        if (next.equals(rules(player))) return;
        install(player, next);
        send(player, next);
    }

    static void syncExternal(ServerPlayer player, PveGunModifier modifier) {
        if (!available) return;
        var next = ChallengeGunRules.fromModifier(modifier);
        if (next.equals(rules(player))) return;
        install(player, next);
        send(player, next);
    }

    static void clearExternal(ServerPlayer player) {
        if (!available) return;
        install(player, ChallengeGunRules.NONE);
        send(player, ChallengeGunRules.NONE);
    }

    static void clear(ServerPlayer player) {
        if (!available || PveGunModifier.hasExternal(player)) return;
        install(player, ChallengeGunRules.NONE);
        // A freshly respawned spectator can still have the old local entity's snapshot.
        send(player, ChallengeGunRules.NONE);
    }

    static void forget(Player player) {
        if (player == null) return;
        State current = state(player);
        if (current != null) {
            player.removeData(CURRENT);
            current.restore();
        }
    }

    static void replaceLocalPlayer(Player oldPlayer, Player replacement) {
        var levels = rules(oldPlayer);
        forget(oldPlayer);
        install(replacement, levels);
    }

    private static void install(Player player, ChallengeGunRules next) {
        if (!available || next.equals(rules(player))) return;
        forget(player);
        if (!next.equals(ChallengeGunRules.NONE)) player.setData(CURRENT, new State(next));
        // Remove the old levels first. postChangeEvent constructs a fresh cache using this player's new state.
        ChallengeGunTaCZ.refresh(player);
    }

    private static boolean hasChannel(ServerPlayer player, ResourceLocation channelId) {
        return player.connection != null && player.connection.getConnection() != null
                && player.connection.getConnection().channel() != null
                && Cs2FairPlay.hasChannel(player, channelId);
    }

    private static void send(ServerPlayer player, ChallengeGunRules rules) {
        if (hasChannel(player, UpdateV3.TYPE.id())) {
            PacketDistributor.sendToPlayer(player, new UpdateV3(rules));
        } else if (hasChannel(player, UpdateV2.TYPE.id())) {
            PacketDistributor.sendToPlayer(player, new UpdateV2(rules));
        } else if (hasChannel(player, Update.TYPE.id())) {
            PacketDistributor.sendToPlayer(player, new Update(rules));
        }
    }

    record Update(ChallengeGunRules rules) implements CustomPacketPayload {
        static final Type<Update> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(
                Cs2FairPlay.MOD_ID, "challenge_guns_v1"));
        static final StreamCodec<ByteBuf, Update> CODEC = StreamCodec.of(
                (buffer, packet) -> buffer.writeByte(packet.rules().pack()),
                buffer -> new Update(ChallengeGunRules.unpack(buffer.readByte())));

        @Override
        public Type<Update> type() { return TYPE; }
    }

    record ObservedUpdate(int targetId, ChallengeGunRules rules) implements CustomPacketPayload {
        static final Type<ObservedUpdate> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(
                Cs2FairPlay.MOD_ID, "challenge_guns_observed_v1"));
        static final ObservedUpdate CLEAR = new ObservedUpdate(-1, ChallengeGunRules.NONE);
        static final StreamCodec<ByteBuf, ObservedUpdate> CODEC = StreamCodec.of(
                (buffer, packet) -> {
                    ByteBufCodecs.VAR_INT.encode(buffer, packet.targetId());
                    buffer.writeByte(packet.rules().pack());
                },
                buffer -> new ObservedUpdate(
                        ByteBufCodecs.VAR_INT.decode(buffer),
                        ChallengeGunRules.unpack(buffer.readByte())));

        @Override
        public Type<ObservedUpdate> type() { return TYPE; }
    }

    record UpdateV2(ChallengeGunRules rules) implements CustomPacketPayload {
        static final Type<UpdateV2> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(
                Cs2FairPlay.MOD_ID, "pve_guns_v2"));
        static final StreamCodec<ByteBuf, UpdateV2> CODEC = StreamCodec.of(
                (buffer, packet) -> packet.rules().writeV2(buffer),
                buffer -> new UpdateV2(ChallengeGunRules.readV2(buffer)));

        @Override
        public Type<UpdateV2> type() { return TYPE; }
    }

    record ObservedUpdateV2(int targetId, ChallengeGunRules rules) implements CustomPacketPayload {
        static final Type<ObservedUpdateV2> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(
                Cs2FairPlay.MOD_ID, "pve_guns_observed_v2"));
        static final ObservedUpdateV2 CLEAR = new ObservedUpdateV2(-1, ChallengeGunRules.NONE);
        static final StreamCodec<ByteBuf, ObservedUpdateV2> CODEC = StreamCodec.of(
                (buffer, packet) -> {
                    ByteBufCodecs.VAR_INT.encode(buffer, packet.targetId());
                    packet.rules().writeV2(buffer);
                },
                buffer -> new ObservedUpdateV2(
                        ByteBufCodecs.VAR_INT.decode(buffer),
                        ChallengeGunRules.readV2(buffer)));

        @Override
        public Type<ObservedUpdateV2> type() { return TYPE; }
    }

    record UpdateV3(ChallengeGunRules rules) implements CustomPacketPayload {
        static final Type<UpdateV3> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(
                Cs2FairPlay.MOD_ID, "pve_guns_v3"));
        static final StreamCodec<ByteBuf, UpdateV3> CODEC = StreamCodec.of(
                (buffer, packet) -> packet.rules().writeV3(buffer),
                buffer -> new UpdateV3(ChallengeGunRules.readV3(buffer)));

        @Override
        public Type<UpdateV3> type() { return TYPE; }
    }

    record ObservedUpdateV3(int targetId, ChallengeGunRules rules) implements CustomPacketPayload {
        static final Type<ObservedUpdateV3> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(
                Cs2FairPlay.MOD_ID, "pve_guns_observed_v3"));
        static final ObservedUpdateV3 CLEAR = new ObservedUpdateV3(-1, ChallengeGunRules.NONE);
        static final StreamCodec<ByteBuf, ObservedUpdateV3> CODEC = StreamCodec.of(
                (buffer, packet) -> {
                    ByteBufCodecs.VAR_INT.encode(buffer, packet.targetId());
                    packet.rules().writeV3(buffer);
                },
                buffer -> new ObservedUpdateV3(
                        ByteBufCodecs.VAR_INT.decode(buffer),
                        ChallengeGunRules.readV3(buffer)));

        @Override
        public Type<ObservedUpdateV3> type() { return TYPE; }
    }
}
