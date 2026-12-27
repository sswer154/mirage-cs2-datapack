package com.sandrone.cs2taczcompat;

import com.mojang.logging.LogUtils;
import com.sandrone.cs2shop.LobbyMaps;
import java.lang.reflect.Method;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.scores.ScoreHolder;

/** Keeps a shot/throw bound to the same active arena, mode and round. */
public record Arena(String map, boolean deathmatch, int round) {
    private static final ResourceLocation MAP = ResourceLocation.fromNamespaceAndPath("cs2", "map");

    static int score(MinecraftServer server, String holder, String name) {
        var board = server.getScoreboard();
        var objective = board.getObjective(name);
        var entry = objective == null ? null : board.getPlayerScoreInfo(ScoreHolder.forNameOnly(holder), objective);
        return entry == null ? 0 : entry.value();
    }

    public static String activeMap(MinecraftServer server) {
        return server.getCommandStorage().get(MAP).getString("active");
    }

    public static int phase(MinecraftServer server) { return score(server, "#state", "cs2_state"); }

    static boolean live(int phase, int solo, int paused) {
        return paused == 0 && (phase == 8 || (phase == 3 || phase == 4) && solo == 0);
    }

    public static Arena capture(ServerLevel level, Entity owner) {
        var server = level.getServer();
        int phase = phase(server);
        if (!live(phase, score(server, "#solo", "cs2_counts"), score(server, "#paused", "cs2_counts"))) return null;
        String map = activeMap(server);
        if (map.isBlank() || map.equals("未选择")) return null;
        var arena = new Arena(map, phase == 8, phase == 8 ? 0 : score(server, "#round", "cs2_round"));
        return arena.member(level, owner) ? arena : null;
    }

    public boolean contains(ServerLevel level, BlockPos pos) {
        var bounds = LobbyMaps.coverBoundary(level.getServer(), map);
        if (bounds == null) return level == level.getServer().overworld();
        return bounds.dimension().equals(level.dimension().location().toString())
                && pos.getX() >= bounds.minX() && pos.getX() <= bounds.maxX()
                && pos.getY() >= bounds.minY() && pos.getY() <= bounds.maxY()
                && pos.getZ() >= bounds.minZ() && pos.getZ() <= bounds.maxZ();
    }

    public boolean member(ServerLevel level, Entity entity) {
        return entity != null && contains(level, entity.blockPosition())
                && (deathmatch || entity instanceof ServerPlayer) && combatant(level, entity);
    }

    static boolean combatant(ServerLevel level, Entity entity) {
        if (!(entity instanceof LivingEntity living) || entity.level() != level
                || !entity.isAlive() || entity.isSpectator()) return false;
        if (living instanceof ServerPlayer player) return Roster.test(Roster.PLAYER, player);
        return living.getTags().contains("cs2_training_bot") && Roster.test(Roster.BOT, living);
    }

    // Reuse FairPlay's actual roster (including the shop, respawn, PvE and observer checks).
    // This bundle must not require a new client or a hard dependency on the optional FairPlay JAR.
    private static final class Roster {
        static final Method PLAYER = lookup("MatchFairPlay", "liveCompetitor", ServerPlayer.class);
        static final Method BOT = lookup("Deathmatch", "isMatchBot", LivingEntity.class);

        private static Method lookup(String owner, String name, Class<?> arg) {
            try {
                var method = Class.forName("com.sandrone.cs2fairplay." + owner, false, Arena.class.getClassLoader())
                        .getDeclaredMethod(name, arg);
                if (method.trySetAccessible()) return method;
            } catch (ReflectiveOperationException | LinkageError ignored) {}
            LogUtils.getLogger().warn("[cs2] Cannot resolve {}.{}; disabling cover for this participant type", owner, name);
            return null;
        }

        private static boolean test(Method method, LivingEntity entity) {
            if (method == null) return false;
            try { return Boolean.TRUE.equals(method.invoke(null, entity)); }
            catch (ReflectiveOperationException ignored) { return false; }
        }
    }
}
