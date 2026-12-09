package com.sandrone.cs2fairplay;

import io.netty.buffer.PooledByteBufAllocator;
import io.netty.channel.Channel;
import io.netty.channel.ChannelOutboundBuffer;
import io.netty.util.internal.PlatformDependent;
import java.lang.management.BufferPoolMXBean;
import java.lang.management.ManagementFactory;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

public final class DirectMemoryMonitor {
    private static final long KIB = 1024;
    private static final long MIB = 1024 * 1024;
    private static final long RECOMMENDED_MIN_LIMIT = 512 * MIB;
    private static final int SAMPLE_INTERVAL = 600;
    private static final Map<MinecraftServer, Sample> SERVERS = new WeakHashMap<>();
    private static final BufferPoolMXBean DIRECT = ManagementFactory.getPlatformMXBeans(BufferPoolMXBean.class)
            .stream().filter(pool -> pool.getName().equals("direct")).findFirst().orElse(null);

    private DirectMemoryMonitor() {}

    @SubscribeEvent
    public static void started(ServerStartedEvent event) {
        var server = event.getServer();
        var baseline = sample(server);
        if (baseline.limit > 0 && baseline.limit <= RECOMMENDED_MIN_LIMIT) {
            Cs2FairPlay.LOGGER.warn(
                    "[cs2fairplay] Direct memory limit is {} MiB (Netty directArenas={}, chunk={} MiB); consider raising -XX:MaxDirectMemorySize (e.g. 1G-2G) or lowering -Dio.netty.allocator.maxOrder if spikes occur · {}",
                    baseline.limit / MIB, baseline.directArenas, baseline.chunkSize / MIB, baseline.summary());
        } else {
            Cs2FairPlay.LOGGER.info("[cs2fairplay] Direct memory baseline · {}", baseline.summary());
        }
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        var server = event.getServer();
        if (server.getTickCount() % SAMPLE_INTERVAL == 0) sample(server);
    }

    @SubscribeEvent
    public static void commands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("cs2netmemory").requires(source -> source.hasPermission(2))
                .executes(ctx -> {
                    var source = ctx.getSource();
                    var sample = sample(source.getServer());
                    source.sendSuccess(() -> Component.literal(sample.summary()), false);
                    return 1;
                }));
    }

    @SubscribeEvent
    public static void stop(ServerStoppedEvent event) {
        SERVERS.remove(event.getServer());
    }

    private static OutboundStats inspectOutbound(MinecraftServer server) {
        long totalPending = 0;
        long maxPending = 0;
        int unwritable = 0;
        String topPlayer = "";
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (player.connection == null) continue;
            var connection = player.connection.getConnection();
            if (connection == null) continue;
            Channel channel = connection.channel();
            if (channel == null) continue;
            if (!channel.isWritable()) unwritable++;
            ChannelOutboundBuffer outbound = channel.unsafe() == null ? null : channel.unsafe().outboundBuffer();
            long pending = outbound == null ? 0 : Math.max(0, outbound.totalPendingWriteBytes());
            totalPending += pending;
            if (pending > maxPending) {
                maxPending = pending;
                topPlayer = player.getScoreboardName();
            }
        }
        return new OutboundStats(totalPending, maxPending, unwritable, topPlayer);
    }

    private static Sample sample(MinecraftServer server) {
        var previous = SERVERS.get(server);
        var metric = PooledByteBufAllocator.DEFAULT.metric();
        long jvm = DIRECT == null ? 0 : Math.max(0, DIRECT.getMemoryUsed());
        long directCount = DIRECT == null ? 0 : Math.max(0, DIRECT.getCount());
        long netty = Math.max(0, metric.usedDirectMemory());
        int directArenas = metric.numDirectArenas();
        int chunkSize = metric.chunkSize();
        // Netty's pool can already be included in the JVM reading.
        long used = Math.max(jvm, netty);
        long nonPool = Math.max(0, jvm - netty);
        long limit = PlatformDependent.maxDirectMemory();
        double ratio = limit > 0 ? (double) used / limit : 0;
        int priorLevel = previous == null ? 0 : previous.level();
        int level = ratio >= .90 ? 2 : ratio >= .80 ? Math.max(priorLevel, 1) : ratio < .75 ? 0 : priorLevel;
        if (level >= 1) {
            PooledByteBufAllocator.DEFAULT.trimCurrentThreadCache();
        }
        long delta = previous == null ? 0 : used - previous.used();
        var outbound = inspectOutbound(server);
        var current = new Sample(
                jvm, directCount, netty, nonPool, used, delta, limit,
                Math.max(used, previous == null ? 0 : previous.peak()),
                directArenas, chunkSize, outbound, level);
        if (level > priorLevel || (level >= 2 && delta > 8 * MIB)) {
            Cs2FairPlay.LOGGER.warn("[cs2fairplay] Direct memory pressure (L{}) · {} · {} players",
                    level, current.summary(), server.getPlayerList().getPlayerCount());
        }
        SERVERS.put(server, current);
        return current;
    }

    private record OutboundStats(long totalPending, long maxPending, int unwritable, String topPlayer) {
        String format() {
            if (totalPending == 0 && unwritable == 0) return "outbound 0 KiB";
            String base = "outbound " + (totalPending / KIB) + " KiB";
            if (unwritable > 0) base += " (" + unwritable + " unwritable)";
            if (!topPlayer.isEmpty() && maxPending > 0) {
                base += " top=" + topPlayer + ":" + (maxPending / KIB) + " KiB";
            }
            return base;
        }
    }

    private record Sample(long jvm, long directCount, long netty, long nonPool, long used, long delta,
                          long limit, long peak, int directArenas, int chunkSize,
                          OutboundStats outbound, int level) {
        String summary() {
            String deltaStr = (delta >= 0 ? "+" : "") + (delta / MIB) + " MiB";
            return "Direct memory · JVM " + jvm / MIB + " MiB (" + directCount + " bufs) · Netty pool " + netty / MIB
                    + " MiB (" + directArenas + " arenas/" + Math.max(1, chunkSize / MIB) + " MiB chunk) · non-pool "
                    + nonPool / MIB + " MiB · limit " + (limit > 0 ? limit / MIB + " MiB" : "unknown")
                    + " · peak " + peak / MIB + " MiB · delta " + deltaStr + " · " + outbound.format();
        }
    }
}
