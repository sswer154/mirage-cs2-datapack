package com.sandrone.cs2fairplay;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.monster.Vindicator;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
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

    public static boolean customSource(ServerPlayer player) {
        return sourceAllowed(player.getTags(), onTeam(player) || Deathmatch.hasParticipant(player) || allowed(player)
                        || ChallengeMode.challengeFootsteps(player),
                player.isAlive(), player.isSpectator(), player.isSilent(), Cs2FairPlay.supportsFootsteps(player));
    }

    @SubscribeEvent
    public static void startTracking(PlayerEvent.StartTracking event) {
        if (!(event.getEntity() instanceof ServerPlayer listener)) return;
        var source = event.getTarget();
        if (botSource(source)) TRACKED_BOTS.add(source);
        else if (!(source instanceof ServerPlayer player) || !customSource(player)) return;
        if (listener.level() != source.level() || !canHear(listener) || !Cs2FairPlay.supportsFootsteps(listener)) return;
        var dimension = listener.level().dimension().location();
        var previous = SENT.get(listener);
        var sources = new ArrayList<Integer>();
        if (previous != null && previous.dimension().equals(dimension)) sources.addAll(previous.sources());
        if (!sources.contains(source.getId())) sources.add(source.getId());
        if (customSource(listener) && !sources.contains(listener.getId())) sources.add(listener.getId());
        sources.sort(null);
        sendPolicy(listener, new FootstepWire.Policy(dimension, List.copyOf(sources)));
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        var players = event.getServer().getPlayerList();
        SENT.keySet().removeIf(player -> players.getPlayer(player.getUUID()) != player);
        ALLOWED.removeIf(id -> players.getPlayer(id) == null);
        Map<ServerPlayer, List<Integer>> sources = new IdentityHashMap<>();
        for (ServerPlayer player : players.getPlayers()) {
            if (canHear(player) && Cs2FairPlay.supportsFootsteps(player)) sources.put(player, new ArrayList<>());
        }
        for (ServerPlayer source : players.getPlayers()) {
            if (!customSource(source)) continue;
            sources.get(source).add(source.getId());
            collectWatchers(source, sources);
        }
        TRACKED_BOTS.removeIf(bot -> bot.isRemoved() || !bot.isAlive());
        for (var bot : TRACKED_BOTS) {
            if (botSource(bot) && bot.getServer() == event.getServer()) collectWatchers(bot, sources);
        }
        for (var enemy : ChallengeMode.challengeFootstepEnemies(event.getServer())) {
            collectWatchers(enemy, sources);
        }
        for (ServerPlayer listener : players.getPlayers()) {
            if (!Cs2FairPlay.supportsFootsteps(listener)) continue;
            var allowed = sources.get(listener);
            if (allowed != null) allowed.sort(null);
            var policy = new FootstepWire.Policy(listener.level().dimension().location(),
                    allowed == null ? List.of() : List.copyOf(allowed));
            sendPolicy(listener, policy);
        }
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
        if (listeners.stream().noneMatch(player -> permitsBot(player, dimension, source.getId()))) return false;
        var packet = new ClientboundSoundPacket(BuiltInRegistries.SOUND_EVENT.wrapAsHolder(sound), source.getSoundSource(),
                source.getX(), source.getY(), source.getZ(), volume, pitch, level.getRandom().nextLong());
        for (var player : listeners) {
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

    /** Challenge enemies use the compatible client's footsteps instead of vanilla zombie steps. */
    public static boolean challengeEnemySource(Entity entity) {
        return ChallengeMode.challengeEnemyFootsteps(entity);
    }

    private static boolean botSource(Entity entity) {
        return entity instanceof Vindicator && entity.isAlive() && !entity.isSilent()
                && entity.getTags().contains("cs2_training_bot") && !entity.getTags().contains("cs2_editor_bot");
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

    private static boolean canHear(ServerPlayer player) {
        return raidListener(player.getTags()) || onTeam(player) || Deathmatch.hasParticipant(player) || allowed(player)
                || ChallengeMode.challengeListener(player)
                || (player.getTeam() != null && "cs2_cast".equals(player.getTeam().getName()));
    }

    private static boolean onTeam(ServerPlayer player) {
        if (player.getTeam() == null) return false;
        String name = player.getTeam().getName();
        return "cs2_t".equals(name) || "cs2_ct".equals(name);
    }
}
