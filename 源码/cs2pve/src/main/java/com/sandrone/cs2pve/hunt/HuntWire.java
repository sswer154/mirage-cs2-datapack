package com.sandrone.cs2pve.hunt;

import com.sandrone.cs2coopmodels.Cs2CoopModels;
import io.netty.buffer.ByteBuf;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/** Optional Hunt network payloads (HUD snapshot, ground telegraphs, C2S frenzy trigger). */
public final class HuntWire {
    private static java.util.function.Consumer<ServerPlayer> serverActivateHandler;
    private static java.util.function.Consumer<HudPayload> clientHudHandler;
    private static java.util.function.Consumer<TelegraphBatchPayload> clientTelegraphHandler;

    public static void setServerActivateHandler(java.util.function.Consumer<ServerPlayer> handler) {
        serverActivateHandler = handler;
    }

    public static void setClientHudHandler(java.util.function.Consumer<HudPayload> handler) {
        clientHudHandler = handler;
    }

    public static void setClientTelegraphHandler(java.util.function.Consumer<TelegraphBatchPayload> handler) {
        clientTelegraphHandler = handler;
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar reg = event.registrar("1").optional();
        HuntBossWire.register(reg);
        reg.playToClient(HudPayload.TYPE, HudPayload.CODEC, (payload, ctx) -> {
            if (ctx.player().level().isClientSide() && clientHudHandler != null) {
                clientHudHandler.accept(payload);
            }
        });
        reg.playToClient(TelegraphBatchPayload.TYPE, TelegraphBatchPayload.CODEC, (payload, ctx) -> {
            if (ctx.player().level().isClientSide() && clientTelegraphHandler != null) {
                clientTelegraphHandler.accept(payload);
            }
        });
        reg.playToServer(ActivateFrenzyPayload.TYPE, ActivateFrenzyPayload.CODEC, (payload, ctx) -> {
            if (ctx.player() instanceof ServerPlayer sp && serverActivateHandler != null) {
                serverActivateHandler.accept(sp);
            }
        });
    }

    public static void sendHud(ServerPlayer player, HudPayload payload) {
        if (player == null || player.connection == null) return;
        try {
            if (player.connection.hasChannel(HudPayload.TYPE)) {
                PacketDistributor.sendToPlayer(player, payload);
            }
        } catch (RuntimeException ignored) {}
    }

    public static void sendTelegraphs(ServerPlayer player, List<HuntTelegraph> list) {
        if (player == null || player.connection == null) return;
        try {
            if (player.connection.hasChannel(TelegraphBatchPayload.TYPE)) {
                PacketDistributor.sendToPlayer(player, new TelegraphBatchPayload(list));
            }
        } catch (RuntimeException ignored) {}
    }

    public static void sendActivateFrenzy() {
        try {
            PacketDistributor.sendToServer(ActivateFrenzyPayload.INSTANCE);
        } catch (RuntimeException ignored) {}
    }

    public record HudPayload(
            boolean active,
            String mapName,
            String stageName,
            String objectiveText,
            int stageIndex,
            int totalStages,
            int coins,
            int frenzyCharge,
            int frenzyActiveTicks,
            String frenzySpecId,
            float dpsSharePct,
            int atkLv,
            int hpLv,
            int handLv,
            int logLv,
            int timerSeconds,
            boolean inSafehouse) implements CustomPacketPayload {

        public static final Type<HudPayload> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(Cs2CoopModels.MOD_ID, "hunt_hud_v1"));
        public static final HudPayload CLEAR = new HudPayload(false, "", "", "", 0, 0, 0, 0, 0,
                "firepower", 0f, 0, 0, 0, 0, -1, false);
        private static final StreamCodec<ByteBuf, String> STR = ByteBufCodecs.stringUtf8(96);
        public static final StreamCodec<ByteBuf, HudPayload> CODEC = StreamCodec.of(HudPayload::encode, HudPayload::decode);

        private static void encode(ByteBuf out, HudPayload p) {
            out.writeBoolean(p.active);
            if (!p.active) return;
            STR.encode(out, p.mapName);
            STR.encode(out, p.stageName);
            STR.encode(out, p.objectiveText);
            ByteBufCodecs.VAR_INT.encode(out, p.stageIndex);
            ByteBufCodecs.VAR_INT.encode(out, p.totalStages);
            ByteBufCodecs.VAR_INT.encode(out, p.coins);
            ByteBufCodecs.VAR_INT.encode(out, p.frenzyCharge);
            ByteBufCodecs.VAR_INT.encode(out, p.frenzyActiveTicks);
            STR.encode(out, p.frenzySpecId);
            out.writeFloat(p.dpsSharePct);
            out.writeByte(p.atkLv);
            out.writeByte(p.hpLv);
            out.writeByte(p.handLv);
            out.writeByte(p.logLv);
            ByteBufCodecs.VAR_INT.encode(out, p.timerSeconds + 1);
            out.writeBoolean(p.inSafehouse);
        }

        private static HudPayload decode(ByteBuf in) {
            if (!in.readBoolean()) return CLEAR;
            return new HudPayload(
                    true,
                    STR.decode(in),
                    STR.decode(in),
                    STR.decode(in),
                    ByteBufCodecs.VAR_INT.decode(in),
                    ByteBufCodecs.VAR_INT.decode(in),
                    ByteBufCodecs.VAR_INT.decode(in),
                    ByteBufCodecs.VAR_INT.decode(in),
                    ByteBufCodecs.VAR_INT.decode(in),
                    STR.decode(in),
                    in.readFloat(),
                    in.readUnsignedByte(),
                    in.readUnsignedByte(),
                    in.readUnsignedByte(),
                    in.readUnsignedByte(),
                    ByteBufCodecs.VAR_INT.decode(in) - 1,
                    in.readBoolean());
        }

        @Override
        public Type<HudPayload> type() { return TYPE; }
    }

    public record TelegraphBatchPayload(List<HuntTelegraph> telegraphs) implements CustomPacketPayload {
        public static final Type<TelegraphBatchPayload> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(Cs2CoopModels.MOD_ID, "hunt_telegraph_v1"));
        public static final StreamCodec<ByteBuf, TelegraphBatchPayload> CODEC =
                StreamCodec.of(TelegraphBatchPayload::encode, TelegraphBatchPayload::decode);

        public TelegraphBatchPayload {
            telegraphs = telegraphs == null ? List.of() : List.copyOf(telegraphs);
        }

        private static void encode(ByteBuf out, TelegraphBatchPayload p) {
            int n = Math.min(32, p.telegraphs.size());
            ByteBufCodecs.VAR_INT.encode(out, n);
            for (int i = 0; i < n; i++) p.telegraphs.get(i).write(out);
        }

        private static TelegraphBatchPayload decode(ByteBuf in) {
            int n = Math.clamp(ByteBufCodecs.VAR_INT.decode(in), 0, 32);
            List<HuntTelegraph> list = new ArrayList<>(n);
            for (int i = 0; i < n; i++) list.add(HuntTelegraph.read(in));
            return new TelegraphBatchPayload(list);
        }

        @Override
        public Type<TelegraphBatchPayload> type() { return TYPE; }
    }

    public record ActivateFrenzyPayload() implements CustomPacketPayload {
        public static final ActivateFrenzyPayload INSTANCE = new ActivateFrenzyPayload();
        public static final Type<ActivateFrenzyPayload> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(Cs2CoopModels.MOD_ID, "hunt_frenzy_c2s_v1"));
        public static final StreamCodec<ByteBuf, ActivateFrenzyPayload> CODEC = StreamCodec.unit(INSTANCE);

        @Override
        public Type<ActivateFrenzyPayload> type() { return TYPE; }
    }

    private HuntWire() {}
}
