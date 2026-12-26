package com.sandrone.cs2grenade;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

record C4WavePayload(Vec3 origin, int range, float strength, float shake, float distortion, float ring)
        implements CustomPacketPayload {
    private static final Type<C4WavePayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("cs2grenade", "c4_wave"));
    private static final StreamCodec<ByteBuf, C4WavePayload> CODEC = StreamCodec.of((buffer, p) -> {
        var b = new FriendlyByteBuf(buffer);
        b.writeVec3(p.origin);
        b.writeVarInt(p.range);
        b.writeFloat(p.strength);
        b.writeFloat(p.shake);
        b.writeFloat(p.distortion);
        b.writeFloat(p.ring);
    }, buffer -> {
        var b = new FriendlyByteBuf(buffer);
        return new C4WavePayload(b.readVec3(), b.readVarInt(), b.readFloat(), b.readFloat(), b.readFloat(), b.readFloat());
    });

    @Override public Type<C4WavePayload> type() { return TYPE; }

    static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").optional().playToClient(TYPE, CODEC, (packet, context) -> {});
    }

    boolean send(net.minecraft.server.level.ServerPlayer player) {
        if (player.connection == null || !net.neoforged.neoforge.network.registration.NetworkRegistry
                .hasChannel(player.connection, TYPE.id())) return false;
        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player, this);
        return true;
    }
}
