package com.sandrone.cs2fairplay;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.monster.Vindicator;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class ServerFootsteps {
    private static final Map<ServerPlayer, FootstepWire.Policy> SENT = new IdentityHashMap<>();
    /** 单独开启塔科夫脚步的玩家（不在队伍里也生效），重启回落。 */
    private static final Set<UUID> ALLOWED = new HashSet<>();
    private static final Set<Entity> TRACKED_BOTS = new HashSet<>();

    private ServerFootsteps() {}

    public static int allow(ServerPlayer player, boolean on) {
        if (on) ALLOWED.add(player.getUUID()); else ALLOWED.remove(player.getUUID());
        SENT.clear();
        return on ? 1 : 0;
    }

    public static boolean allowed(ServerPlayer player) {
        return ALLOWED.contains(player.getUUID());
    }

    /** Raid participation starts after deployment, not in the equipment lobby. */
    static boolean raidListener(Set<String> tags) {
        return tags.contains("cs2_icebreaker");
    }

    static boolean sourceAllowed(Set<String> tags, boolean otherwiseEnabled, boolean alive,
                                 boolean spectator, boolean silent, boolean compatible) {
        return alive && !spectator && !silent && compatible
                && (raidListener(tags) ? !tags.contains("cs2_raid_down") : otherwiseEnabled);
    }

    static boolean playerSource(boolean inChallenge, boolean standingInWave, boolean otherwiseEnabled) {
        // An admin opt-in or a previous scoreboard team must not unmute a downed teammate.
        return inChallenge ? standingInWave : otherwiseEnabled;
    }

    enum Scope { REGULAR, CHALLENGE, EXPEDITION, RAID, TERMINAL }

    static Scope botScope(Set<String> tags) {
        if (tags.contains("cs2_terminal")) return Scope.TERMINAL;
        // An authored expedition may use icebreaker combat roles too.
        if (tags.contains("cs2_raid_bot")) return Scope.RAID;
        if (tags.contains("cs2_expedition_bot")) return Scope.EXPEDITION;
        return Scope.REGULAR;
    }

    private static Scope playerScope(ServerPlayer player) {
        if (ChallengeMode.challengeListener(player)) return Scope.CHALLENGE;
        if (ChallengeMode.expeditionListener(player)) return Scope.EXPEDITION;
        if (player.getTags().contains("cs2_terminal")) return Scope.TERMINAL;
        if (raidListener(player.getTags())) return Scope.RAID;
        return Scope.REGULAR;
    }

    public static boolean customSource(ServerPlayer player) {
        Scope scope = playerScope(player);
        boolean active = switch (scope) {
            case CHALLENGE -> ChallengeMode.challengeFootsteps(player);
            case EXPEDITION -> ChallengeMode.expeditionFootsteps(player);
            case RAID -> !player.getTags().contains("cs2_raid_down");
            case TERMINAL -> true;
            case REGULAR -> false;
        };
        boolean enabled = playerSource(scope != Scope.REGULAR, active,
                onTeam(player) || Deathmatch.hasParticipant(player) || allowed(player));
        return sourceAllowed(player.getTags(), enabled,
                player.isAlive(), player.isSpectator(), player.isSilent(), Cs2FairPlay.supportsFootsteps(player));
    }

    @SubscribeEvent
    public static void startTracking(PlayerEvent.StartTracking event) {
        if (!(event.getEntity() instanceof ServerPlayer listener)) return;
        var source = event.getTarget();
        Scope group;
        if (managedBot(source)) {
            // A bot may be silent while its initial tracking packets are sent.
            TRACKED_BOTS.add(source);
            if (!botSource(source)) return;
            group = botScope(source.getTags());
        } else if (source instanceof ServerPlayer player && customSource(player)) {
            group = playerScope(player);
        } else return;
        if (listener.level() != source.level() || !Cs2FairPlay.supportsFootsteps(listener)
                || !canHear(listener, group)) return;
        var dimension = listener.level().dimension().location();
        var previous = SENT.get(listener);
        var sources = new ArrayList<Integer>();
        if (previous != null && previous.dimension().equals(dimension)) sources.addAll(previous.sources());
        if (!sources.contains(source.getId())) sources.add(source.getId());
        if (customSource(listener) && !sources.contains(listener.getId())) sources.add(listener.getId());
        sources.sort(null);
        sendPolicy(listener, new FootstepWire.Policy(dimension, List.copyOf(sources)));
    }

    // Rebuild the policy after ChallengeMode has applied this tick's freezes, cloaking and exits.
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void tick(ServerTickEvent.Post event) {
        if ((event.getServer().getTickCount() & 1) != 0) return;
        var players = event.getServer().getPlayerList();
        SENT.keySet().removeIf(player -> players.getPlayer(player.getUUID()) != player);
        ALLOWED.removeIf(id -> players.getPlayer(id) == null);
        Map<ServerPlayer, List<Integer>> sources = new IdentityHashMap<>();
        var listeners = new EnumMap<Scope, Map<ServerPlayer, List<Integer>>>(Scope.class);
        for (var scope : Scope.values()) listeners.put(scope, new IdentityHashMap<>());
        for (ServerPlayer player : players.getPlayers()) {
            if (!Cs2FairPlay.supportsFootsteps(player)) continue;
            var ids = new ArrayList<Integer>();
            sources.put(player, ids);
            Scope audience = audience(player);
            boolean all = hearsAll(player);
            for (var entry : listeners.entrySet()) {
                if (listenerAllowed(entry.getKey(), audience, all)) entry.getValue().put(player, ids);
            }
        }
        for (ServerPlayer source : players.getPlayers()) {
            if (!customSource(source)) continue;
            sources.get(source).add(source.getId());
            collectWatchers(source, listeners.get(playerScope(source)));
        }
        TRACKED_BOTS.removeIf(bot -> bot.isRemoved() || !bot.isAlive());
        for (var bot : TRACKED_BOTS) {
            if (botSource(bot) && bot.getServer() == event.getServer())
                collectWatchers(bot, listeners.get(botScope(bot.getTags())));
        }
        var challenge = listeners.get(Scope.CHALLENGE);
        if (!challenge.isEmpty()) {
            for (var enemy : ChallengeMode.challengeFootstepEnemies(event.getServer())) {
                collectWatchers(enemy, challenge);
            }
        }
        sources.forEach((listener, ids) -> {
            ids.sort(null);
            sendPolicy(listener, new FootstepWire.Policy(listener.level().dimension().location(), List.copyOf(ids)));
        });
    }

    private static void collectWatchers(Entity source, Map<ServerPlayer, List<Integer>> sources) {
        if (!(source.level() instanceof ServerLevel level)) return;
        for (ServerPlayer listener : level.getChunkSource().chunkMap.getPlayersWatching(source)) {
            var allowed = sources.get(listener);
            if (listener != source && allowed != null && listener.serverLevel() == level) allowed.add(source.getId());
        }
    }

    public static boolean playVanillaBotStep(Entity source, SoundEvent sound, float volume, float pitch) {
        if (!(source.level() instanceof ServerLevel level) || !botSource(source)) return false;
        var dimension = level.dimension().location();
        double range = sound.getRange(volume);
        var listeners = level.players().stream().filter(player -> player.distanceToSqr(source) < range * range).toList();
        Scope group = botScope(source.getTags());
        if (group == Scope.REGULAR && listeners.stream().noneMatch(player -> permitsBot(player, dimension, source.getId())))
            return false;
        var packet = new ClientboundSoundPacket(BuiltInRegistries.SOUND_EVENT.wrapAsHolder(sound), source.getSoundSource(),
                source.getX(), source.getY(), source.getZ(), volume, pitch, level.getRandom().nextLong());
        for (var player : listeners) {
            // Keep vanilla fallback for an eligible listener without the optional audio channel.
            if (group != Scope.REGULAR && !canHear(player, group)) continue;
            if (!permitsBot(player, dimension, source.getId())) player.connection.send(packet);
        }
        return true;
    }

    private static boolean permitsBot(ServerPlayer listener, net.minecraft.resources.ResourceLocation dimension, int sourceId) {
        var policy = SENT.get(listener);
        return policy != null && policy.dimension().equals(dimension) && policy.sources().contains(sourceId);
    }

    /** Same source policy for Bot listeners and the compatible client, before listener-specific filters. */
    public static boolean stepSource(Entity entity) {
        if (entity.isRemoved() || entity.isSilent() || entity.isSpectator()) return false;
        return entity instanceof ServerPlayer player ? customSource(player) : botSource(entity);
    }

    /** Suppress zombie steps even during a freeze or cloak, when no custom source is sent. */
    public static boolean replacesChallengeSteps(Entity entity) {
        return ChallengeMode.challengeEnemy(entity);
    }

    private static boolean managedBot(Entity entity) {
        return entity instanceof Vindicator && entity.getTags().contains("cs2_training_bot")
                && !entity.getTags().contains("cs2_editor_bot");
    }

    private static boolean botSource(Entity entity) {
        return managedBot(entity) && entity.isAlive() && !entity.isSilent();
    }

    private static void sendPolicy(ServerPlayer listener, FootstepWire.Policy policy) {
        if (!policy.equals(SENT.put(listener, policy))) PacketDistributor.sendToPlayer(listener, policy);
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        SENT.clear();
        ALLOWED.clear();
        TRACKED_BOTS.clear();
    }

    static boolean listenerAllowed(Scope source, Scope listener, boolean privileged) {
        return privileged || source == listener;
    }

    private static Scope audience(ServerPlayer player) {
        // Follow only a camera target already authorized by the PvE spectator controller.
        var target = MatchFairPlay.pveWatchTarget(player);
        if (target != null) return playerScope(target);
        Scope scope = playerScope(player);
        if (scope != Scope.REGULAR || onTeam(player) || Deathmatch.hasParticipant(player)) return scope;
        return null;
    }

    private static boolean hearsAll(ServerPlayer player) {
        return allowed(player) || player.getTeam() != null && "cs2_cast".equals(player.getTeam().getName());
    }

    private static boolean canHear(ServerPlayer player, Scope source) {
        return listenerAllowed(source, audience(player), hearsAll(player));
    }

    private static boolean onTeam(ServerPlayer player) {
        if (player.getTeam() == null) return false;
        String name = player.getTeam().getName();
        return "cs2_t".equals(name) || "cs2_ct".equals(name);
    }
}
