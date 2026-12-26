package com.sandrone.cs2taczcompat.network;

import net.minecraft.network.protocol.BundlePacket;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.resources.ResourceLocation;

/**
 * Mod-agnostic entry point for querying whether a packet or channel ID should bypass
 * third-party packet aggregation/compression layers (#603).
 */
public final class NetworkBypassRegistry {
    private static volatile ChannelExclusionConfig config = ChannelExclusionConfig.loadOrCreate();

    private NetworkBypassRegistry() {}

    public static ChannelExclusionConfig config() {
        return config;
    }

    public static ChannelExclusionConfig reload() {
        ChannelExclusionConfig loaded = ChannelExclusionConfig.loadOrCreate();
        config = loaded;
        return loaded;
    }

    public static boolean shouldExclude(ResourceLocation channelId) {
        return config.matches(channelId);
    }

    public static boolean shouldExclude(String channelId) {
        return config.matches(channelId);
    }

    /**
     * Resolves the effective channel/packet ID (unwrapping custom payload packets) and checks
     * whether the packet should skip aggregation and use the vanilla send path.
     */
    public static boolean shouldBypass(Packet<?> packet) {
        ChannelExclusionConfig active = config;
        if (packet == null || !active.enabled()) {
            return false;
        }
        if (packet instanceof BundlePacket<?> bundle) {
            for (Packet<?> sub : bundle.subPackets()) {
                if (shouldBypassSingle(active, sub)) {
                    return true;
                }
            }
            return false;
        }
        return shouldBypassSingle(active, packet);
    }

    private static boolean shouldBypassSingle(ChannelExclusionConfig active, Packet<?> packet) {
        if (packet == null) return false;
        if (packet instanceof ClientboundCustomPayloadPacket custom) {
            return active.matches(custom.payload().type().id());
        }
        if (packet instanceof ServerboundCustomPayloadPacket custom) {
            return active.matches(custom.payload().type().id());
        }
        return active.matches(packet.type().id());
    }
}
