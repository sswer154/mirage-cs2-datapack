package com.sandrone.cs2fairplay;

import io.netty.buffer.PooledByteBufAllocator;
import io.netty.util.internal.PlatformDependent;
import java.lang.management.BufferPoolMXBean;
import java.lang.management.ManagementFactory;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

public final class DirectMemoryMonitor {
    private static final long MIB = 1024 * 1024;
    private static final int SAMPLE_INTERVAL = 600;
    private static final Map<MinecraftServer, Sample> SERVERS = new WeakHashMap<>();
    private static final BufferPoolMXBean DIRECT = ManagementFactory.getPlatformMXBeans(BufferPoolMXBean.class)
            .stream().filter(pool -> pool.getName().equals("direct")).findFirst().orElse(null);

    private DirectMemoryMonitor() {}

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

    private static Sample sample(MinecraftServer server) {
        var previous = SERVERS.get(server);
        long jvm = DIRECT == null ? 0 : Math.max(0, DIRECT.getMemoryUsed());
        long netty = Math.max(0, PooledByteBufAllocator.DEFAULT.metric().usedDirectMemory());
        // Netty's pool can already be included in the JVM reading.
        long used = Math.max(jvm, netty);
        long limit = PlatformDependent.maxDirectMemory();
        double ratio = limit > 0 ? (double) used / limit : 0;
        int priorLevel = previous == null ? 0 : previous.level();
        int level = ratio >= .90 ? 2 : ratio >= .80 ? Math.max(priorLevel, 1) : ratio < .75 ? 0 : priorLevel;
        var current = new Sample(jvm, netty, limit, Math.max(used, previous == null ? 0 : previous.peak()), level);
        if (level > priorLevel) Cs2FairPlay.LOGGER.warn("[cs2fairplay] Direct memory pressure · {} · {} players",
                current.summary(), server.getPlayerList().getPlayerCount());
        SERVERS.put(server, current);
        return current;
    }

    private record Sample(long jvm, long netty, long limit, long peak, int level) {
        String summary() {
            return "Direct memory · JVM " + jvm / MIB + " MiB · Netty pool " + netty / MIB
                    + " MiB · limit " + (limit > 0 ? limit / MIB + " MiB" : "unknown") + " · peak " + peak / MIB + " MiB";
        }
    }
}
