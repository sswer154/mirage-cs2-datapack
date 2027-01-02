package com.sandrone.cs2fairplay;

import java.util.Comparator;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;

/** Keep live enemies loaded while there are no more player-owned chunk tickets. */
final class ChallengePause {
    private static final TicketType<ChunkPos> TICKET = TicketType.create("cs2_challenge_pause",
            Comparator.comparingLong(ChunkPos::toLong));
    private record Held(ServerLevel level, ChunkPos chunk) {}
    private final Set<Held> held = new HashSet<>();

    void hold(Iterable<? extends Entity> enemies) {
        for (var mob : enemies) hold(mob);
    }

    private void hold(Entity mob) {
        if (!(mob.level() instanceof ServerLevel level) || !mob.isAlive()) return;
        var chunk = mob.chunkPosition();
        if (held.add(new Held(level, chunk))) level.getChunkSource().addRegionTicket(TICKET, chunk, 2, chunk, true);
    }

    void expedition(MinecraftServer server, boolean paused, ReconnectWindow window) {
        // cs2ai can be installed independently. Publish the same logical clock for its quest runner.
        var board = server.getScoreboard();
        var objective = board.getObjective("cs2_pve");
        if (objective != null) {
            board.getOrCreatePlayerScore(net.minecraft.world.scores.ScoreHolder.forNameOnly("#exp_paused"), objective)
                    .set(paused ? 1 : 0);
            board.getOrCreatePlayerScore(net.minecraft.world.scores.ScoreHolder.forNameOnly("#exp_skipped"), objective)
                    .set(window.serverDeadline(0, server.getTickCount()));
        }
        if (!paused) return;
        for (var level : server.getAllLevels()) for (var mob : level.getAllEntities()) {
            if (mob.getTags().contains("cs2_expedition_bot")) hold(mob);
        }
    }

    void release() {
        for (var h : held) h.level.getChunkSource().removeRegionTicket(TICKET, h.chunk, 2, h.chunk, true);
        held.clear();
    }
}
