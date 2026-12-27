package com.sandrone.cs2pve.hunt;

import com.sandrone.cs2coopmodels.Cs2CoopModels;
import io.netty.buffer.ByteBuf;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/** A pose snapshot is sent on tracking start and only when a motion or part state changes. */
public final class HuntBossWire {
    public record PosePayload(int entityId, UUID uuid, HuntBossPose pose) implements CustomPacketPayload {
        public static final Type<PosePayload> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(Cs2CoopModels.MOD_ID, "hunt_actor_v1"));
        public static final StreamCodec<ByteBuf, PosePayload> CODEC = StreamCodec.of(PosePayload::encode, PosePayload::decode);

        @Override public Type<PosePayload> type() { return TYPE; }

        private static void encode(ByteBuf out, PosePayload update) {
            ByteBufCodecs.VAR_INT.encode(out, update.entityId);
            out.writeLong(update.uuid.getMostSignificantBits()).writeLong(update.uuid.getLeastSignificantBits());
            HuntBossPose pose = update.pose;
            out.writeByte(pose.kind().ordinal()).writeByte(pose.motion().ordinal());
            out.writeLong(pose.startedAt());
            ByteBufCodecs.VAR_INT.encode(out, pose.duration());
            out.writeByte(pose.flags()).writeFloat(pose.yaw()).writeFloat(pose.width()).writeFloat(pose.height());
        }

        private static PosePayload decode(ByteBuf in) {
            int id = ByteBufCodecs.VAR_INT.decode(in);
            UUID uuid = new UUID(in.readLong(), in.readLong());
            HuntBossPose.Kind kind = HuntBossPose.Kind.values()[in.readUnsignedByte()];
            HuntBossPose.Motion motion = HuntBossPose.Motion.values()[in.readUnsignedByte()];
            return new PosePayload(id, uuid, new HuntBossPose(kind, motion,
                    in.readLong(), ByteBufCodecs.VAR_INT.decode(in), in.readUnsignedByte(),
                    in.readFloat(), in.readFloat(), in.readFloat()));
        }
    }

    private static Consumer<PosePayload> clientHandler;

    public static void setClientHandler(Consumer<PosePayload> handler) { clientHandler = handler; }

    static void register(PayloadRegistrar registrar) {
        registrar.playToClient(PosePayload.TYPE, PosePayload.CODEC, (payload, ctx) -> {
            if (ctx.player().level().isClientSide() && clientHandler != null) clientHandler.accept(payload);
        });
    }

    static boolean connected(ServerPlayer player) {
        return player != null && !(player instanceof net.neoforged.neoforge.common.util.FakePlayer)
                && player.connection != null && player.connection.getConnection() != null
                && player.connection.getConnection().isConnected();
    }

    static void send(ServerPlayer player, PosePayload update) {
        if (connected(player) && player.connection.hasChannel(PosePayload.TYPE)) {
            PacketDistributor.sendToPlayer(player, update);
        }
    }

    private HuntBossWire() {}
}
