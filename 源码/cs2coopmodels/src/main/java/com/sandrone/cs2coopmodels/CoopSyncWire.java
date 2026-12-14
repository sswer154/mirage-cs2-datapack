package com.sandrone.cs2coopmodels;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

/**
 * Optional server-to-client synchronization channel.
 * Registered via registrar(...).optional() so clients without cs2coopmodels can join the server normally.
 */
public final class CoopSyncWire {
    private CoopSyncWire() {}

    public record EntityStatePayload(
            int entityId,
            String variantId,
            byte animFlags,
            float scale,
            boolean hideVanillaArmor,
            boolean useCustomHitbox,
            float bodyWidth,
            float bodyHeight,
            float headMinX,
            float headMinY,
            float headMinZ,
            float headMaxX,
            float headMaxY,
            float headMaxZ,
            boolean rotateHeadWithBody) implements CustomPacketPayload {

        public static final Type<EntityStatePayload> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(Cs2CoopModels.MOD_ID, "entity_state"));

        public static final StreamCodec<ByteBuf, EntityStatePayload> CODEC = StreamCodec.of(
                (buf, value) -> {
                    ByteBufCodecs.VAR_INT.encode(buf, value.entityId);
                    ByteBufCodecs.STRING_UTF8.encode(buf, value.variantId);
                    buf.writeByte(value.animFlags);
                    buf.writeFloat(value.scale);
                    buf.writeBoolean(value.hideVanillaArmor);
                    buf.writeBoolean(value.useCustomHitbox);
                    buf.writeFloat(value.bodyWidth);
                    buf.writeFloat(value.bodyHeight);
                    buf.writeFloat(value.headMinX);
                    buf.writeFloat(value.headMinY);
                    buf.writeFloat(value.headMinZ);
                    buf.writeFloat(value.headMaxX);
                    buf.writeFloat(value.headMaxY);
                    buf.writeFloat(value.headMaxZ);
                    buf.writeBoolean(value.rotateHeadWithBody);
                },
                buf -> new EntityStatePayload(
                        ByteBufCodecs.VAR_INT.decode(buf),
                        ByteBufCodecs.STRING_UTF8.decode(buf),
                        buf.readByte(),
                        buf.readFloat(),
                        buf.readBoolean(),
                        buf.readBoolean(),
                        buf.readFloat(),
                        buf.readFloat(),
                        buf.readFloat(),
                        buf.readFloat(),
                        buf.readFloat(),
                        buf.readFloat(),
                        buf.readFloat(),
                        buf.readFloat(),
                        buf.readBoolean()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }

        public static EntityStatePayload from(int entityId, CoopProfile p, byte animFlags) {
            return new EntityStatePayload(
                    entityId, p.id(), animFlags, p.scale(), p.hideVanillaArmor(), p.useCustomHitbox(),
                    p.bodyWidth(), p.bodyHeight(),
                    p.headMinX(), p.headMinY(), p.headMinZ(),
                    p.headMaxX(), p.headMaxY(), p.headMaxZ(),
                    p.rotateHeadWithBody());
        }
    }

    public record ClearStatePayload(int entityId) implements CustomPacketPayload {
        public static final Type<ClearStatePayload> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(Cs2CoopModels.MOD_ID, "clear_state"));

        public static final StreamCodec<ByteBuf, ClearStatePayload> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, ClearStatePayload::entityId,
                ClearStatePayload::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("1").optional();
        registrar.playToClient(EntityStatePayload.TYPE, EntityStatePayload.CODEC, (payload, ctx) -> {
            if (FMLEnvironment.dist == Dist.CLIENT) {
                ctx.enqueueWork(() -> com.sandrone.cs2coopmodels.client.ClientEnemyState.put(payload));
            }
        });
        registrar.playToClient(ClearStatePayload.TYPE, ClearStatePayload.CODEC, (payload, ctx) -> {
            if (FMLEnvironment.dist == Dist.CLIENT) {
                ctx.enqueueWork(() -> com.sandrone.cs2coopmodels.client.ClientEnemyState.remove(payload.entityId()));
            }
        });
    }

    /** Sends an optional payload ONLY if this player's client advertised cs2coopmodels' channel. */
    public static void sendIfSupported(ServerPlayer player, CustomPacketPayload payload) {
        if (player == null || player.connection == null) return;
        if (NetworkRegistry.hasChannel(player.connection, payload.type().id())) {
            PacketDistributor.sendToPlayer(player, payload);
        }
    }
}
