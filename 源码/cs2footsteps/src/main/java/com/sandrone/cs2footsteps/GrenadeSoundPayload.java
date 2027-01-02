package com.sandrone.cs2footsteps;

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
        event.registrar("1").optional().playToClient(TYPE, CODEC, (packet, context) ->
                context.enqueueWork(packet::play));
    }

    private static final java.util.Map<String, Long> RECENT = new java.util.HashMap<>();

    private void play() {
        var client = net.minecraft.client.Minecraft.getInstance();
        if (client.level == null || !event.matches("(grenade|flash|smoke)\\.[a-z0-9_]+")
                || !Double.isFinite(position.x) || !Double.isFinite(position.y) || !Double.isFinite(position.z)
                || !Float.isFinite(volume) || volume <= 0 || volume > 2
                || !Float.isFinite(pitch) || pitch <= 0 || pitch > 4
                || !Float.isFinite(range) || range < 1 || range > 512
                || !Float.isFinite(near) || !Float.isFinite(far) || near <= 0 || far <= near || far >= range
                || !Float.isFinite(nearTransition) || nearTransition < 0 || nearTransition > 2 * near
                || !Float.isFinite(farTransition) || farTransition < 0 || farTransition > 2 * (range - far)
                || (nearTransition + farTransition) * .5f > far - near) return;
        // Explosions share a single gate with legacy sound packets at SoundEngine.play.
        if (com.sandrone.cs2footsteps.audio.BlastHistory.kind(event) == null && repeated()) return;
        client.getSoundManager().play(new com.sandrone.cs2footsteps.audio.ConfiguredGrenadeSound(
                ResourceLocation.fromNamespaceAndPath("cs2", event), position, volume, pitch, seed, range, near, far, nearTransition, farTransition, stone));
    }

    private boolean repeated() {
        String key = event + '@' + Math.round(position.x * 2) + ',' + Math.round(position.y * 2) + ',' + Math.round(position.z * 2);
        long now = net.minecraft.Util.getMillis();
        synchronized (RECENT) {
            Long last = RECENT.get(key);
            if (last != null && now - last < 250) return true;
            RECENT.put(key, now);
            if (RECENT.size() > 128) RECENT.entrySet().removeIf(e -> now - e.getValue() > 1000);
            return false;
        }
    }
}
