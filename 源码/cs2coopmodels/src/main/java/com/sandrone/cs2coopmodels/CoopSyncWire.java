package com.sandrone.cs2coopmodels;

import io.netty.buffer.ByteBuf;
import java.util.UUID;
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

    // Distinct optional v2 identifiers: a 0.1.0 peer never receives a packet with a changed layout.
    private static final StreamCodec<ByteBuf, String> VARIANT = ByteBufCodecs.stringUtf8(32);
    private static final StreamCodec<ByteBuf, UUID> UUID_CODEC = StreamCodec.of(
            (buf, id) -> buf.writeLong(id.getMostSignificantBits()).writeLong(id.getLeastSignificantBits()),
            buf -> new UUID(buf.readLong(), buf.readLong()));

    public record EntityStatePayload(int entityId, UUID uuid, CoopProfile profile, int animFlags)
            implements CustomPacketPayload {
        public static final Type<EntityStatePayload> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(Cs2CoopModels.MOD_ID, "entity_state_v2"));

        public static final StreamCodec<ByteBuf, EntityStatePayload> CODEC = StreamCodec.of(
                (buf, value) -> {
                    ByteBufCodecs.VAR_INT.encode(buf, value.entityId);
                    UUID_CODEC.encode(buf, value.uuid);
                    CoopProfile p = value.profile;
                    VARIANT.encode(buf, p.id());
                    ByteBufCodecs.VAR_INT.encode(buf, value.animFlags & CoopVariant.STATE_MASK);
                    buf.writeFloat(p.scale()).writeFloat(p.bodyWidth()).writeFloat(p.bodyHeight()).writeFloat(p.eyeHeight());
                    buf.writeFloat(p.headMinX()).writeFloat(p.headMinY()).writeFloat(p.headMinZ());
                    buf.writeFloat(p.headMaxX()).writeFloat(p.headMaxY()).writeFloat(p.headMaxZ());
                    buf.writeBoolean(p.rotateHeadWithBody()).writeBoolean(p.useCustomHitbox())
                            .writeBoolean(p.suppressSunBurn()).writeBoolean(p.hideVanillaArmor());
                },
                buf -> {
                    int id = ByteBufCodecs.VAR_INT.decode(buf);
                    UUID uuid = UUID_CODEC.decode(buf);
                    String variant = VARIANT.decode(buf);
                    int flags = ByteBufCodecs.VAR_INT.decode(buf) & CoopVariant.STATE_MASK;
                    CoopProfile profile = new CoopProfile(variant,
                            buf.readFloat(), buf.readFloat(), buf.readFloat(), buf.readFloat(),
                            buf.readFloat(), buf.readFloat(), buf.readFloat(),
                            buf.readFloat(), buf.readFloat(), buf.readFloat(),
                            buf.readBoolean(), buf.readBoolean(), buf.readBoolean(), buf.readBoolean()).sanitized();
                    return new EntityStatePayload(id, uuid, profile, flags);
                });

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public record ClearStatePayload(int entityId, UUID uuid) implements CustomPacketPayload {
        public static final Type<ClearStatePayload> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(Cs2CoopModels.MOD_ID, "clear_state_v2"));

        public static final StreamCodec<ByteBuf, ClearStatePayload> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, ClearStatePayload::entityId,
                UUID_CODEC, ClearStatePayload::uuid,
                ClearStatePayload::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("2").optional();
        registrar.playToClient(EntityStatePayload.TYPE, EntityStatePayload.CODEC, (payload, ctx) -> {
            if (FMLEnvironment.dist == Dist.CLIENT) {
                ctx.enqueueWork(() -> com.sandrone.cs2coopmodels.client.ClientEnemyState.put(payload));
            }
        });
        registrar.playToClient(ClearStatePayload.TYPE, ClearStatePayload.CODEC, (payload, ctx) -> {
            if (FMLEnvironment.dist == Dist.CLIENT) {
                ctx.enqueueWork(() -> com.sandrone.cs2coopmodels.client.ClientEnemyState.remove(payload.entityId(), payload.uuid()));
            }
        });
    }

    /** Sends an optional payload ONLY if this player's client advertised cs2coopmodels' channel. */
    public static void sendIfSupported(ServerPlayer player, CustomPacketPayload payload) {
        if (player == null || player.connection == null || player.connection.getConnection() == null
                || player.connection.getConnection().channel() == null) return;
        if (NetworkRegistry.hasChannel(player.connection, payload.type().id())) {
            PacketDistributor.sendToPlayer(player, payload);
        }
    }
}
