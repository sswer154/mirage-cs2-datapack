package com.sandrone.cs2grenade;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

record GrenadeSoundPayload(String event, Vec3 position, float volume, float pitch, long seed,
                           float range, float near, float far, float nearTransition, float farTransition, boolean stone) implements CustomPacketPayload {
    private static final Type<GrenadeSoundPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath("cs2grenade", "configured_sound"));
    private static final StreamCodec<ByteBuf, GrenadeSoundPayload> CODEC = StreamCodec.of(
            (buffer, packet) -> packet.write(new FriendlyByteBuf(buffer)),
            buffer -> read(new FriendlyByteBuf(buffer)));

    private void write(FriendlyByteBuf out) {
        out.writeUtf(event, 64);
        out.writeDouble(position.x);
        out.writeDouble(position.y);
        out.writeDouble(position.z);
        out.writeFloat(volume);
        out.writeFloat(pitch);
        out.writeLong(seed);
        out.writeFloat(range);
        out.writeFloat(near);
        out.writeFloat(far);
        out.writeFloat(nearTransition);
        out.writeFloat(farTransition);
        out.writeBoolean(stone);
    }

    private static GrenadeSoundPayload read(FriendlyByteBuf in) {
        return new GrenadeSoundPayload(in.readUtf(64), new Vec3(in.readDouble(), in.readDouble(), in.readDouble()),
                in.readFloat(), in.readFloat(), in.readLong(), in.readFloat(), in.readFloat(), in.readFloat(),
                in.readFloat(), in.readFloat(), in.readBoolean());
    }

    @Override public Type<GrenadeSoundPayload> type() { return TYPE; }

    static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").optional().playToClient(TYPE, CODEC, (packet, context) -> {});
    }

    static boolean supports(net.minecraft.server.level.ServerPlayer player, ResourceLocation id) {
        return player.connection != null && player.connection.getConnection().channel() != null
                && net.neoforged.neoforge.network.registration.NetworkRegistry.hasChannel(player.connection, id);
    }

    static boolean send(net.minecraft.server.level.ServerPlayer player, String event, Vec3 origin,
                        float volume, float pitch, long seed, GrenadeAudioConfig.Profile profile, boolean stone) {
        if (!supports(player, TYPE.id())) {
            return false;
        }
        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player, new GrenadeSoundPayload(event, origin,
                volume, pitch, seed, profile.range(), profile.near(), profile.far(), profile.nearTransition(), profile.farTransition(), stone));
        return true;
    }
}
