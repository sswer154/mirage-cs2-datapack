package com.sandrone.scorchwing;

import java.util.*;
import net.minecraft.network.protocol.game.ClientboundGameEventPacket;
import net.minecraft.network.protocol.game.ClientboundSetTimePacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameRules;

/** Per-player sky and rain control for Rainport so shared overworld bystanders are unaffected. */
final class PortAtmosphere {
    enum Phase { INACTIVE, MIDNIGHT_DRY, MIDNIGHT_RAIN, SUNRISE_CLEAR }

    static final long MIDNIGHT_TIME = 18000L;
    static final long SUNRISE_START = 23200L;
    static final int SUNRISE_HOLD_TICKS = 140;

    private record Hold(ServerLevel level, ServerPlayer player, long sunriseStartTick, long expiresAt) {}
    private static final Map<UUID, Hold> PENDING = new HashMap<>();

    private Phase phase = Phase.INACTIVE;
    private long sunriseStartTick;
    private int weatherTick;

    Phase phase() { return phase; }
    long sunriseStart(ServerLevel level) { return sunriseStartTick == 0 ? level.getGameTime() : sunriseStartTick; }

    static ClientboundSetTimePacket timePacket(Phase phase, long gameTime, long sunriseStart) {
        return switch (phase) {
            case MIDNIGHT_DRY, MIDNIGHT_RAIN -> new ClientboundSetTimePacket(gameTime, MIDNIGHT_TIME, false);
            case SUNRISE_CLEAR -> {
                long elapsed = Math.max(0L, gameTime - sunriseStart);
                long dayTime = SUNRISE_START + Math.min(1200L, elapsed * 6L);
                yield new ClientboundSetTimePacket(gameTime, dayTime, true);
            }
            case INACTIVE -> null;
        };
    }

    static Phase nextForCheckpoint(int checkpoint) {
        return checkpoint >= 3 ? Phase.MIDNIGHT_RAIN : Phase.MIDNIGHT_DRY;
    }

    void startCombat(List<ServerPlayer> team) {
        phase = Phase.MIDNIGHT_DRY;
        weatherTick = 0;
        for (var p : team) syncPlayer(p);
    }

    boolean beginRain(List<ServerPlayer> team) {
        if (phase == Phase.MIDNIGHT_RAIN || phase == Phase.SUNRISE_CLEAR) return false;
        phase = Phase.MIDNIGHT_RAIN;
        weatherTick = 0;
        for (var p : team) syncPlayer(p);
        return true;
    }

    void syncForCheckpoint(int checkpoint, List<ServerPlayer> team) {
        phase = nextForCheckpoint(checkpoint);
        weatherTick = 0;
        for (var p : team) syncPlayer(p);
    }

    void beginSunrise(ServerLevel level, List<ServerPlayer> team) {
        if (phase == Phase.SUNRISE_CLEAR) return;
        phase = Phase.SUNRISE_CLEAR;
        sunriseStartTick = level.getGameTime();
        weatherTick = 0;
        for (var p : team) syncPlayer(p);
    }

    void syncPlayer(ServerPlayer p) {
        if (phase == Phase.INACTIVE || p == null || p.connection == null || p.hasDisconnected()) return;
        long gameTime = p.serverLevel().getGameTime();
        var pkt = timePacket(phase, gameTime, sunriseStartTick);
        if (pkt != null) p.connection.send(pkt);
        sendWeather(p, phase == Phase.MIDNIGHT_RAIN);
    }

    void tick(List<ServerPlayer> team) {
        if (phase == Phase.INACTIVE || team.isEmpty()) return;
        boolean sendWeatherNow = weatherTick++ % 40 == 0;
        // Follow the vanilla clock broadcast, including the first tick after a phase change.
        int interval = phase == Phase.SUNRISE_CLEAR ? 2 : 20;
        boolean rain = phase == Phase.MIDNIGHT_RAIN;
        for (var p : team) {
            if (p == null || p.connection == null || p.hasDisconnected()) continue;
            if (p.server.getTickCount() % interval == 0) {
                var pkt = timePacket(phase, p.serverLevel().getGameTime(), sunriseStartTick);
                if (pkt != null) p.connection.send(pkt);
            }
            if (sendWeatherNow) sendWeather(p, rain);
        }
    }

    private static void sendWeather(ServerPlayer p, boolean rain) {
        if (p == null || p.connection == null || p.hasDisconnected()) return;
        p.connection.send(new ClientboundGameEventPacket(
                rain ? ClientboundGameEventPacket.START_RAINING : ClientboundGameEventPacket.STOP_RAINING, 0.0F));
        p.connection.send(new ClientboundGameEventPacket(
                ClientboundGameEventPacket.RAIN_LEVEL_CHANGE, rain ? 1.0F : 0.0F));
        p.connection.send(new ClientboundGameEventPacket(
                ClientboundGameEventPacket.THUNDER_LEVEL_CHANGE, 0.0F));
    }

    static void holdSunrise(ServerLevel level, List<ServerPlayer> team, long startTick) {
        long now = level.getGameTime();
        long expires = now + SUNRISE_HOLD_TICKS;
        for (var p : team) {
            if (p == null || p.connection == null || p.hasDisconnected()) continue;
            PENDING.put(p.getUUID(), new Hold(level, p, startTick, expires));
            p.connection.send(timePacket(Phase.SUNRISE_CLEAR, now, startTick));
            sendWeather(p, false);
        }
    }

    static void tickPending(ServerLevel level) {
        if (PENDING.isEmpty()) return;
        long now = level.getGameTime();
        var it = PENDING.entrySet().iterator();
        while (it.hasNext()) {
            var hold = it.next().getValue();
            if (hold.level != level) continue;
            var p = hold.player;
            if (p == null || p.hasDisconnected() || p.connection == null || p.serverLevel() != level) {
                it.remove();
                continue;
            }
            if (now >= hold.expiresAt) {
                it.remove();
                sendRealWorld(level, p);
            } else if (level.getServer().getTickCount() % 2 == 0) {
                p.connection.send(timePacket(Phase.SUNRISE_CLEAR, now, hold.sunriseStartTick));
            }
        }
    }

    static void cancelHold(UUID id) {
        PENDING.remove(id);
    }

    static void clearLevel(ServerLevel level) {
        var it = PENDING.entrySet().iterator();
        while (it.hasNext()) {
            var hold = it.next().getValue();
            if (hold.level != level) continue;
            it.remove();
            if (hold.player != null && hold.player.connection != null && !hold.player.hasDisconnected()) {
                sendRealWorld(level, hold.player);
            }
        }
    }

    static void restore(ServerPlayer p) {
        if (p == null) return;
        PENDING.remove(p.getUUID());
        if (p.connection == null || p.hasDisconnected()) return;
        sendRealWorld(p.serverLevel(), p);
    }

    private static void sendRealWorld(ServerLevel level, ServerPlayer p) {
        p.connection.send(new ClientboundSetTimePacket(
                level.getGameTime(),
                level.getDayTime(),
                level.getGameRules().getBoolean(GameRules.RULE_DAYLIGHT)));
        boolean raining = level.isRaining();
        p.connection.send(new ClientboundGameEventPacket(
                raining ? ClientboundGameEventPacket.START_RAINING : ClientboundGameEventPacket.STOP_RAINING, 0.0F));
        p.connection.send(new ClientboundGameEventPacket(
                ClientboundGameEventPacket.RAIN_LEVEL_CHANGE, level.getRainLevel(1.0F)));
        p.connection.send(new ClientboundGameEventPacket(
                ClientboundGameEventPacket.THUNDER_LEVEL_CHANGE, level.getThunderLevel(1.0F)));
    }
}
