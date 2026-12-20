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

    public static boolean customSource(ServerPlayer player) {
        boolean inChallenge = ChallengeMode.challengeListener(player);
        boolean enabled = playerSource(inChallenge, inChallenge && ChallengeMode.challengeFootsteps(player),
                onTeam(player) || Deathmatch.hasParticipant(player) || allowed(player));
        return sourceAllowed(player.getTags(), enabled,
                player.isAlive(), player.isSpectator(), player.isSilent(), Cs2FairPlay.supportsFootsteps(player));
    }

    @SubscribeEvent
    public static void startTracking(PlayerEvent.StartTracking event) {
        if (!(event.getEntity() instanceof ServerPlayer listener)) return;
        var source = event.getTarget();
        if (botSource(source)) TRACKED_BOTS.add(source);
        else if (!(source instanceof ServerPlayer player) || !customSource(player)) return;
        boolean challenge = source instanceof ServerPlayer player && ChallengeMode.challengeListener(player);
        if (listener.level() != source.level() || !canHear(listener, challenge)
                || !Cs2FairPlay.supportsFootsteps(listener)) return;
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
        var players = event.getServer().getPlayerList();
        SENT.keySet().removeIf(player -> players.getPlayer(player.getUUID()) != player);
        ALLOWED.removeIf(id -> players.getPlayer(id) == null);
        Map<ServerPlayer, List<Integer>> sources = new IdentityHashMap<>();
        Map<ServerPlayer, List<Integer>> regular = new IdentityHashMap<>();
        Map<ServerPlayer, List<Integer>> challenge = new IdentityHashMap<>();
        for (ServerPlayer player : players.getPlayers()) {
            if (!Cs2FairPlay.supportsFootsteps(player)) continue;
            var ids = new ArrayList<Integer>();
            sources.put(player, ids);
            if (canHear(player, false)) regular.put(player, ids);
            if (canHear(player, true)) challenge.put(player, ids);
        }
        for (ServerPlayer source : players.getPlayers()) {
            if (!customSource(source)) continue;
            sources.get(source).add(source.getId());
            collectWatchers(source, ChallengeMode.challengeListener(source) ? challenge : regular);
        }
        TRACKED_BOTS.removeIf(bot -> bot.isRemoved() || !bot.isAlive());
        for (var bot : TRACKED_BOTS) {
            if (botSource(bot) && bot.getServer() == event.getServer()) collectWatchers(bot, regular);
        }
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

    /** Suppress zombie steps even during a freeze or cloak, when no custom source is sent. */
    public static boolean replacesChallengeSteps(Entity entity) {
        return ChallengeMode.challengeEnemy(entity);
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

    static boolean listenerAllowed(boolean challengeSource, boolean challengeMember,
                                   boolean regularMember, boolean privileged) {
        return privileged || (challengeSource ? challengeMember : regularMember && !challengeMember);
    }

    private static boolean canHear(ServerPlayer player, boolean challengeSource) {
        return listenerAllowed(challengeSource, ChallengeMode.challengeListener(player),
                raidListener(player.getTags()) || onTeam(player) || Deathmatch.hasParticipant(player),
                allowed(player) || player.getTeam() != null && "cs2_cast".equals(player.getTeam().getName()));
    }

    private static boolean onTeam(ServerPlayer player) {
        if (player.getTeam() == null) return false;
        String name = player.getTeam().getName();
        return "cs2_t".equals(name) || "cs2_ct".equals(name);
    }
}
