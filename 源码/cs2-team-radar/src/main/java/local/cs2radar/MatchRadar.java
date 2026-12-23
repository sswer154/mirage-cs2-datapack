package local.cs2radar;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Marker;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Vindicator;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.scores.ScoreHolder;
import net.minecraft.world.scores.Scoreboard;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

/**
 * Server-side PvP-only tactical radar aggregator (Bomb + Deathmatch; explicitly excludes all PvE modes).
 */
final class MatchRadar {
    static final int SPOT_LIVE_GRACE = 4;
    static final int SPOT_FADE_TICKS = 50;
    static final int DEATH_FADE_TICKS = 80;
    private static final int SITE_REFRESH_TICKS = 20;
    private static final int SPOT_STEP_TICKS = 2;

    private static final ScoreHolder STATE = ScoreHolder.forNameOnly("#state");
    private static final ScoreHolder BOMB = ScoreHolder.forNameOnly("#bomb");
    private static final ScoreHolder ROUND = ScoreHolder.forNameOnly("#round");

    private static final Map<UUID, TeamRadar.Frame> lastFrame = new HashMap<>();
    private static final Map<UUID, Boolean> lastAlive = new HashMap<>();
    private static final Map<SpotGroup, Map<UUID, Spot>> spotted = new HashMap<>();
    private static final Map<String, List<Death>> deaths = new HashMap<>();
    private static final Map<UUID, Integer> slotColors = new HashMap<>();
    private static final Map<String, CachedSites> siteCache = new HashMap<>();

    private static boolean ctSpottedDrop;
    private static int lastPhase = -1;
    private static int lastRound = -1;
    private static long lastSpotTick = -100;

    private record Member(ServerPlayer player, String side, boolean bombMode, boolean visible, boolean hasBomb) {}
    record SpotGroup(String dimension, String side, UUID individual) {
        static SpotGroup of(String dimension, String side, UUID viewer) {
            return new SpotGroup(dimension, side, side.isEmpty() ? viewer : null);
        }
    }
    record Spot(double x, double y, double z, long seenTick) {
        TeamRadar.Enemy marker(long now) {
            long age = now - seenTick;
            if (age < 0 || age > SPOT_LIVE_GRACE + SPOT_FADE_TICKS) return null;
            if (age <= SPOT_LIVE_GRACE) return new TeamRadar.Enemy(x, y, z, true, 1.0f);
            float fade = Math.max(0.05f, 1.0f - (float) (age - SPOT_LIVE_GRACE) / SPOT_FADE_TICKS);
            return new TeamRadar.Enemy(x, y, z, false, Math.round(fade * 10.0f) / 10.0f);
        }
    }
    private record Death(double x, double z, long diedTick) {}
    private record CachedSites(long tick, List<TeamRadar.Site> sites) {}
    private record WorldBomb(TeamRadar.Bomb bomb, ItemEntity droppedEntity) {}

    private static int score(Scoreboard board, ScoreHolder holder, String name) {
        var objective = board.getObjective(name);
        var value = objective == null ? null : board.getPlayerScoreInfo(holder, objective);
        return value == null ? 0 : value.value();
    }

    /**
     * Mode filter: ONLY PvP (Bomb phases 1..6 and Deathmatch phase 8).
     * Explicitly returns null for PvE (Challenge phase 9, Icebreaker raid tag) and Lobby.
     */
    static String resolveSide(int phase, int inMatch, int inDm, String team, boolean icebreaker) {
        if (icebreaker || phase == 9) return null;
        if (phase >= 1 && phase <= 6 && inMatch == 1
                && ("cs2_t".equals(team) || "cs2_ct".equals(team))) {
            return team;
        }
        if (phase == 8 && inDm == 1) {
            return team.startsWith("cs2dm_t_") || team.startsWith("cs2dm_ct_") ? team : "";
        }
        return null;
    }

    static boolean isOppositeTeam(String viewerSide, String targetSide) {
        if (viewerSide == null || targetSide == null) return false;
        if ("cs2_t".equals(viewerSide)) return "cs2_ct".equals(targetSide);
        if ("cs2_ct".equals(viewerSide)) return "cs2_t".equals(targetSide);
        if (viewerSide.isEmpty()) return true; // Free-for-all deathmatch.
        if (viewerSide.startsWith("cs2dm_t_")) return targetSide.startsWith("cs2dm_ct_");
        if (viewerSide.startsWith("cs2dm_ct_")) return targetSide.startsWith("cs2dm_t_");
        return false;
    }

    static boolean isBombItem(ItemStack stack) {
        if (stack.isEmpty() || !stack.is(Items.NAUTILUS_SHELL)) return false;
        var custom = stack.get(DataComponents.CUSTOM_DATA);
        return custom != null && custom.copyTag().getBoolean("cs2_bomb");
    }

    private static boolean carriesBomb(ServerPlayer player, Scoreboard board, String side, int bombState) {
        if (!"cs2_t".equals(side) || bombState == 3) return false;
        if (score(board, player, "cs2_carrier") == 1) return true;
        var inv = player.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            if (isBombItem(inv.getItem(i))) return true;
        }
        return false;
    }

    private static Member member(ServerPlayer player, Scoreboard board, int phase, int bombState) {
        String team = player.getTeam() == null ? "" : player.getTeam().getName();
        boolean icebreaker = player.getTags().contains("cs2_icebreaker");
        String side = resolveSide(phase, score(board, player, "cs2_inmatch"),
                score(board, player, "cs2_dm"), team, icebreaker);
        if (side == null) return null;
        boolean bombMode = phase >= 1 && phase <= 6;
        boolean visible = player.isAlive() && !player.isSpectator()
                && (!bombMode || phase < 2 || phase > 5 || score(board, player, "cs2_alive") == 1);
        boolean hasBomb = visible && bombMode && carriesBomb(player, board, side, bombState);
        return new Member(player, side, bombMode, visible, hasBomb);
    }

    private static double q(double v) {
        return Math.rint(v * 4.0) / 4.0;
    }

    private static float qYaw(float yaw) {
        return Math.round(yaw / 4.0f) * 4.0f;
    }

    private static int colorFor(UUID id, List<Member> sameTeam) {
        Integer existing = slotColors.get(id);
        if (existing != null) return existing;
        var sorted = sameTeam.stream().map(m -> m.player.getUUID()).sorted(Comparator.naturalOrder()).toList();
        for (int i = 0; i < sorted.size(); i++) {
            slotColors.putIfAbsent(sorted.get(i), i % 5);
        }
        return slotColors.getOrDefault(id, Math.floorMod(id.hashCode(), 5));
    }

    private static List<TeamRadar.Site> sitesFor(ServerLevel level, long now) {
        String dim = level.dimension().location().toString();
        CachedSites cached = siteCache.get(dim);
        if (cached != null && now - cached.tick < SITE_REFRESH_TICKS) return cached.sites;
        TeamRadar.Site siteA = null;
        TeamRadar.Site siteB = null;
        TeamRadar.Site fallbackA = null;
        TeamRadar.Site fallbackB = null;
        for (Entity entity : level.getAllEntities()) {
            var tags = entity.getTags();
            if (tags.isEmpty()) continue;
            if (entity instanceof Marker) {
                if (tags.contains("cs2_site_a")) siteA = new TeamRadar.Site("A", q(entity.getX()), q(entity.getZ()));
                else if (tags.contains("cs2_site_b")) siteB = new TeamRadar.Site("B", q(entity.getX()), q(entity.getZ()));
            } else if (entity instanceof Display.TextDisplay) {
                if (fallbackA == null && tags.contains("cs2_site_a_text"))
                    fallbackA = new TeamRadar.Site("A", q(entity.getX()), q(entity.getZ()));
                else if (fallbackB == null && tags.contains("cs2_site_b_text"))
                    fallbackB = new TeamRadar.Site("B", q(entity.getX()), q(entity.getZ()));
            }
        }
        var result = new ArrayList<TeamRadar.Site>(2);
        if (siteA != null) result.add(siteA);
        else if (fallbackA != null) result.add(fallbackA);
        if (siteB != null) result.add(siteB);
        else if (fallbackB != null) result.add(fallbackB);
        var immutable = List.copyOf(result);
        siteCache.put(dim, new CachedSites(now, immutable));
        return immutable;
    }

    private record BombCache(int state, boolean carried, long tick, Entity entity) {}
    private record Bots(long tick, List<LivingEntity> entities) {}
    private static final Map<ServerLevel, BombCache> bombs = new HashMap<>();
    private static final Map<ServerLevel, Bots> botCache = new HashMap<>();

    private static boolean matchesBomb(Entity e, int state) {
        if (!e.isAlive()) return false;
        return state == 3 ? e instanceof Marker && e.getTags().contains("cs2_bomb")
                : e instanceof ItemEntity item && isBombItem(item.getItem());
    }

    private static WorldBomb locateWorldBomb(ServerLevel level, int state, boolean carried, long now) {
        var cache = bombs.get(level);
        Entity entity = cache == null ? null : cache.entity;
        if (cache == null || state != cache.state || carried != cache.carried || now - cache.tick >= 10
                || entity != null && (entity.level() != level || !matchesBomb(entity, state))) {
            Entity previous = entity;
            entity = null;
            for (Entity e : level.getAllEntities()) {
                if (matchesBomb(e, state)) { entity = e; break; }
            }
            if (entity != previous || entity == null || state == 3) ctSpottedDrop = false;
            bombs.put(level, new BombCache(state, carried, now, entity));
        }
        if (entity == null) return new WorldBomb(TeamRadar.Bomb.NONE, null);
        return new WorldBomb(new TeamRadar.Bomb(state == 3 ? 2 : 1,
                q(entity.getX()), q(entity.getY()), q(entity.getZ())), entity instanceof ItemEntity item ? item : null);
    }

    private static boolean activeBot(LivingEntity bot, ServerLevel level) {
        if (!bot.isAlive() || bot.level() != level || bot.getTags().contains("cs2_icebreaker")) return false;
        var t = bot.getTeam();
        return t != null && (t.getName().startsWith("cs2dm_t_") || t.getName().startsWith("cs2dm_ct_"));
    }

    private static SpotGroup spotGroupKey(Member m) {
        return SpotGroup.of(m.player.level().dimension().location().toString(), m.side, m.player.getUUID());
    }

    // Tracking an entity (including for positional audio) alone never grants a spot.
    // Only a fresh visual observation can write coordinates or refresh seenTick.
    private static void observe(ServerPlayer observer, LivingEntity target, long now, Map<UUID, Spot> spots,
                                Map<LivingEntity, Set<ServerPlayer>> tracking) {
        Spot previous = spots.get(target.getUUID());
        if (previous != null && previous.seenTick == now) return;
        if (!tracking.computeIfAbsent(target, entity -> Set.copyOf(
                observer.serverLevel().getChunkSource().chunkMap.getPlayersWatching(entity))).contains(observer)) return;
        if (RadarSight.canSpotEntity(observer, target)) {
            spots.put(target.getUUID(), new Spot(q(target.getX()), q(target.getY()), q(target.getZ()), now));
        }
    }

    private static void updateSpotting(List<Member> members, int phase, long now, Map<ServerLevel, WorldBomb> worldBombs) {
        // Freeze phase (2) and non-combat phases do not spot enemies.
        boolean allowSpotting = phase == 3 || phase == 4 || phase == 5 || phase == 8;
        if (!allowSpotting) {
            spotted.clear();
            return;
        }
        if (now - lastSpotTick < SPOT_STEP_TICKS) return;
        lastSpotTick = now;

        // Gather deathmatch AI bots (Vindicator entities on dm teams) if phase == 8.
        Map<ServerLevel, List<LivingEntity>> dmBots = new HashMap<>();
        if (phase == 8) {
            for (var m : members) {
                var lvl = m.player.serverLevel();
                if (dmBots.containsKey(lvl)) continue;
                Bots cached = botCache.get(lvl);
                if (cached == null || now - cached.tick >= 10) {
                    var found = new ArrayList<LivingEntity>();
                    for (Entity e : lvl.getAllEntities()) {
                        if (e instanceof Vindicator bot && activeBot(bot, lvl)) found.add(bot);
                    }
                    cached = new Bots(now, found);
                    botCache.put(lvl, cached);
                }
                var bots = cached.entities;
                bots.removeIf(bot -> !activeBot(bot, lvl));
                dmBots.put(lvl, bots);
            }
        }

        // Collect all currently alive target IDs so dead enemies vanish from radar immediately.
        Set<UUID> aliveIds = new HashSet<>();
        for (var m : members) if (m.visible) aliveIds.add(m.player.getUUID());
        for (var bots : dmBots.values()) for (var b : bots) aliveIds.add(b.getUUID());

        Map<LivingEntity, Set<ServerPlayer>> tracking = new HashMap<>();
        // Check every alive observer against opposing targets.
        for (var observer : members) {
            if (!observer.visible) continue;
            var group = spotGroupKey(observer);
            var groupSpots = spotted.computeIfAbsent(group, ignored -> new HashMap<>());

            for (var target : members) {
                if (!target.visible || target.player == observer.player) continue;
                if (target.player.level() != observer.player.level()) continue;
                if (!isOppositeTeam(observer.side, target.side)) continue;
                observe(observer.player, target.player, now, groupSpots, tracking);
            }

            if (phase == 8) {
                var bots = dmBots.get(observer.player.serverLevel());
                if (bots != null) {
                    for (var bot : bots) {
                        String botTeam = bot.getTeam() == null ? "" : bot.getTeam().getName();
                        if (!isOppositeTeam(observer.side, botTeam)) continue;
                        observe(observer.player, bot, now, groupSpots, tracking);
                    }
                }
            }

            // CT dropped C4 spotting: once any alive CT sees the dropped C4, share it with all CT teammates.
            if (observer.bombMode && "cs2_ct".equals(observer.side) && !ctSpottedDrop) {
                var wb = worldBombs.get(observer.player.serverLevel());
                if (wb != null && wb.droppedEntity != null && wb.bomb.state() == 1
                        && RadarSight.canSpotEntity(observer.player, wb.droppedEntity)) {
                    ctSpottedDrop = true;
                }
            }
        }

        // Prune expired or dead spotted enemies.
        for (var map : spotted.values()) {
            map.entrySet().removeIf(entry -> !aliveIds.contains(entry.getKey())
                    || now - entry.getValue().seenTick > SPOT_LIVE_GRACE + SPOT_FADE_TICKS);
        }
    }

    private static void trackDeaths(List<Member> members, long now) {
        for (var m : members) {
            UUID id = m.player.getUUID();
            boolean wasAlive = Boolean.TRUE.equals(lastAlive.put(id, m.visible));
            if (wasAlive && !m.visible && !m.side.isEmpty()) {
                deaths.computeIfAbsent(m.side, ignored -> new ArrayList<>())
                        .add(new Death(q(m.player.getX()), q(m.player.getZ()), now));
            }
        }
        for (var list : deaths.values()) {
            list.removeIf(d -> now - d.diedTick > DEATH_FADE_TICKS);
        }
    }

    private static TeamRadar.Frame snapshot(Member viewer, List<Member> members, long now,
                                            Map<ServerLevel, WorldBomb> worldBombs,
                                            Map<ServerLevel, List<TeamRadar.Site>> sitesByLevel) {
        var allies = new ArrayList<TeamRadar.Ally>();
        if (!viewer.side.isEmpty()) {
            var sameTeam = members.stream().filter(m -> m.side.equals(viewer.side)).toList();
            for (var ally : sameTeam) {
                if (ally.player == viewer.player || !ally.visible
                        || ally.player.level() != viewer.player.level()) continue;
                boolean showBomb = "cs2_t".equals(viewer.side) && ally.hasBomb;
                allies.add(new TeamRadar.Ally(
                        q(ally.player.getX()), q(ally.player.getY()), q(ally.player.getZ()),
                        qYaw(ally.player.getYRot()), colorFor(ally.player.getUUID(), sameTeam), showBomb));
            }
        }

        var enemies = new ArrayList<TeamRadar.Enemy>();
        var groupSpots = spotted.get(spotGroupKey(viewer));
        if (groupSpots != null) {
            for (var spot : groupSpots.values()) {
                var marker = spot.marker(now);
                if (marker != null) enemies.add(marker);
            }
        }

        TeamRadar.Bomb bomb = TeamRadar.Bomb.NONE;
        List<TeamRadar.Site> sites = List.of();
        if (viewer.bombMode) {
            sites = sitesByLevel.getOrDefault(viewer.player.serverLevel(), List.of());
            var wb = worldBombs.get(viewer.player.serverLevel());
            if (wb != null && wb.bomb.state() != 0) {
                if (wb.bomb.state() == 2) {
                    bomb = wb.bomb; // Planted C4 visible to everyone.
                } else if (wb.bomb.state() == 1 && ("cs2_t".equals(viewer.side) || ctSpottedDrop)) {
                    bomb = wb.bomb; // Dropped C4 visible to T always, and to CT once spotted.
                }
            }
        }

        var deathMarks = new ArrayList<TeamRadar.DeathMark>();
        if (!viewer.side.isEmpty()) {
            var list = deaths.get(viewer.side);
            if (list != null) {
                for (var d : list) {
                    long age = now - d.diedTick;
                    if (age <= DEATH_FADE_TICKS) {
                        float fade = Math.round(Math.max(0.1f, 1.0f - (float) age / DEATH_FADE_TICKS) * 10.0f) / 10.0f;
                        deathMarks.add(new TeamRadar.DeathMark(d.x, d.z, fade));
                    }
                }
            }
        }

        return new TeamRadar.Frame(true, viewer.player.level().dimension().location().toString(),
                allies, enemies, bomb, sites, deathMarks);
    }

    private static boolean supportsRadar(ServerPlayer player) {
        return NetworkRegistry.hasChannel(player.connection, TeamRadar.Frame.TYPE.id());
    }

    private static void resetRoundMemory() {
        bombs.clear();
        botCache.clear();
        spotted.clear();
        lastSpotTick = -100;
        deaths.clear();
        ctSpottedDrop = false;
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        var server = event.getServer();
        var board = server.getScoreboard();
        long now = server.getTickCount();
        int phase = score(board, STATE, "cs2_state");
        int bombState = score(board, BOMB, "cs2_bomb_state");
        int round = score(board, ROUND, "cs2_round");

        if (phase != lastPhase || round != lastRound) {
            if (phase == 2 || phase == 0 || phase == 1 || round != lastRound) {
                resetRoundMemory();
            }
            if (phase == 0) {
                slotColors.clear();
                lastAlive.clear();
                siteCache.clear();
            }
            lastPhase = phase;
            lastRound = round;
        }

        var members = new ArrayList<Member>();
        for (var player : server.getPlayerList().getPlayers()) {
            var current = member(player, board, phase, bombState);
            if (current == null) {
                lastAlive.remove(player.getUUID());
                if (lastFrame.remove(player.getUUID()) != null && supportsRadar(player)) {
                    PacketDistributor.sendToPlayer(player, TeamRadar.Frame.OFF);
                }
            } else {
                members.add(current);
            }
        }
        if (members.isEmpty()) {
            resetRoundMemory();
            return;
        }

        Map<ServerLevel, WorldBomb> worldBombs = new HashMap<>();
        Map<ServerLevel, List<TeamRadar.Site>> sitesByLevel = new HashMap<>();
        for (var m : members) {
            if (!m.bombMode) continue;
            var lvl = m.player.serverLevel();
            worldBombs.computeIfAbsent(lvl, l -> locateWorldBomb(l, bombState,
                    members.stream().anyMatch(v -> v.player.serverLevel() == l && v.hasBomb), now));
            sitesByLevel.computeIfAbsent(lvl, l -> sitesFor(l, now));
        }

        trackDeaths(members, now);
        updateSpotting(members, phase, now, worldBombs);

        if (now % 3 != 0) return;
        for (var viewer : members) {
            if (!supportsRadar(viewer.player)) {
                lastFrame.remove(viewer.player.getUUID());
                continue;
            }
            var frame = snapshot(viewer, members, now, worldBombs, sitesByLevel);
            if (!frame.equals(lastFrame.put(viewer.player.getUUID(), frame))) {
                PacketDistributor.sendToPlayer(viewer.player, frame);
            }
        }
    }

    @SubscribeEvent
    public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        UUID id = event.getEntity().getUUID();
        lastFrame.remove(id);
        spotted.keySet().removeIf(key -> id.equals(key.individual()));
        for (var spots : spotted.values()) spots.remove(id);
        lastAlive.remove(id);
        slotColors.remove(id);
    }

    @SubscribeEvent
    public static void stop(ServerStoppedEvent event) {
        lastFrame.clear();
        lastAlive.clear();
        slotColors.clear();
        siteCache.clear();
        resetRoundMemory();
        lastPhase = -1;
        lastRound = -1;
    }
}
