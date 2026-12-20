package com.sandrone.scorchwing;

import net.minecraft.network.ConnectionProtocol;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerEntity;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.ChannelAttributes;

/** Optional, server-to-client only. The spawn precedes metadata in the normal tracking bundle. */
final class PortVisuals {
    private record Spawn(String model, ClientboundAddEntityPacket position) implements CustomPacketPayload {
        static final Type<Spawn> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(ScorchwingMod.MOD_ID, "actor_spawn_v1"));
        static final StreamCodec<RegistryFriendlyByteBuf, Spawn> CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(24), Spawn::model,
                ClientboundAddEntityPacket.STREAM_CODEC, Spawn::position, Spawn::new);
        @Override public Type<Spawn> type() { return TYPE; }
    }

    static void register(RegisterPayloadHandlersEvent event) {
        // Default MAIN handling runs synchronously inside handleBundlePacket. A deferred
        // spawn would lose the initial attributes, pose and hitbox updates in that bundle.
        event.registrar("1").optional().playToClient(Spawn.TYPE, Spawn.CODEC,
                (payload, context) -> Client.add(payload));
    }

    static boolean connected(ServerPlayer player) {
        if (player.connection == null || !player.connection.hasChannel(Spawn.TYPE)) return false;
        // NeoForge 21.1 filters bundled payloads by negotiated PLAY channels only.
        // An ad-hoc registration alone would deliver metadata without the spawn.
        var setup = ChannelAttributes.getPayloadSetup(player.connection.getConnection());
        return setup != null && setup.getChannel(ConnectionProtocol.PLAY, Spawn.TYPE.id()) != null;
    }

    @SuppressWarnings("unchecked")
    static Packet<ClientGamePacketListener> spawn(PortActor mob, ServerEntity tracker, String model) {
        // getAddEntityPacket requires the exact listener type. Common packets are safe
        // for every game listener because ClientGamePacketListener extends ClientCommonPacketListener.
        Packet<? super ClientGamePacketListener> packet = new ClientboundCustomPayloadPacket(
                new Spawn(model, new ClientboundAddEntityPacket(mob, tracker)));
        return (Packet<ClientGamePacketListener>) packet;
    }

    private static final class Client {
        static void add(Spawn payload) {
            var level = net.minecraft.client.Minecraft.getInstance().level;
            var packet = payload.position();
            if (level == null || packet.getType() != EntityType.IRON_GOLEM) return;
            var kind = PortTypes.TYPES.get(payload.model());
            if (kind == null && !"scorchwing".equals(payload.model())) return;
            PortActor mob = kind == null ? new ScorchwingEntity(level) : new PortMob(level, kind);
            mob.recreateFromPacket(packet);
            level.addEntity(mob);
        }
    }

    private PortVisuals() {}
}
