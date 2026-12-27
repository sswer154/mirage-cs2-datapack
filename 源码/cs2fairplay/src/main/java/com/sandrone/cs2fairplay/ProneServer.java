package com.sandrone.cs2fairplay;

import com.sandrone.cs2fairplay.ProneTransition.Phase;
import java.util.IdentityHashMap;
import java.util.Map;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

public final class ProneServer {
    private static final Map<ServerPlayer, Entry> ACTIVE = new IdentityHashMap<>();
    private static final Map<ServerPlayer, Seen> SELF = new IdentityHashMap<>();
    private static final Map<ServerPlayer, Seen> WATCHED = new IdentityHashMap<>();
    private static final Seen CLEAR = new Seen(-1, Phase.OFF, 0, false);

    private ProneServer() {}

    static void register() {
        var bus = NeoForge.EVENT_BUS;
        bus.addListener(ProneServer::tick);
        bus.addListener(EventPriority.LOWEST, (LivingDeathEvent event) -> {
            if (event.getEntity() instanceof ServerPlayer player) reset(player);
        });
        bus.addListener((PlayerEvent.PlayerLoggedOutEvent event) -> {
            if (event.getEntity() instanceof ServerPlayer player) {
                reset(player);
                SELF.remove(player);
                WATCHED.remove(player);
            }
        });
        bus.addListener((PlayerEvent.Clone event) -> {
            if (event.getOriginal() instanceof ServerPlayer player) {
                reset(player);
                SELF.remove(player);
                WATCHED.remove(player);
            }
        });
        bus.addListener((ServerStoppingEvent event) -> {
            var server = event.getServer();
            for (var player : server.getPlayerList().getPlayers()) reset(player);
            SELF.keySet().removeIf(player -> player.getServer() == server);
            WATCHED.keySet().removeIf(player -> player.getServer() == server);
        });
    }

    static boolean downed(ServerPlayer player) {
        if (!player.isAlive() || player.isSpectator()) return false;
        if (ChallengeMode.isDowned(player)) return true;
        var tags = player.getTags();
        return tags.contains("cs2_raid_down") || tags.contains("cs2_rainport_down") || tags.contains("cs2_hunt_down");
    }

    public static boolean controlled(ServerPlayer player) {
        var server = player.getServer();
        if (server == null || !player.isAlive() || player.isSpectator()) return false;
        return downed(player) || MatchFairPlay.onTeam(player) || (MatchFairPlay.state(server, "#state", "cs2_state") == 8
                && MatchFairPlay.score(server, player, "cs2_dm") == 1);
    }

    public static boolean nativeRequest(ServerPlayer player, boolean down) {
        var entry = ACTIVE.get(player);
        if (entry != null && entry.applying || !controlled(player)) return false;
        request(player, down);
        return true;
    }

    public static boolean blocksJump(ServerPlayer player) {
        if (downed(player)) return true;
        var entry = ACTIVE.get(player);
        return entry != null && entry.transition.phase().low();
    }

    public static boolean blocksMovement(ServerPlayer player) {
        var entry = ACTIVE.get(player);
        return entry != null && controlled(player) && (entry.transition.phase().blocksMovement()
                || fireLocked(entry, player.getServer().getTickCount()));
    }

    static void fired(ServerPlayer player) {
        var entry = ACTIVE.get(player);
        if (entry != null && entry.transition.phase() == Phase.PRONE && controlled(player)) {
            entry.fireLockUntil = player.getServer().getTickCount() + ProneTransition.FIRE_LOCK_TICKS;
        }
    }

    private static boolean fireLocked(Entry entry, int now) {
        return entry.transition.phase() == Phase.PRONE && now < entry.fireLockUntil;
    }

    public static boolean blocksHands(ServerPlayer player) {
        if (downed(player)) return true;
        var entry = ACTIVE.get(player);
        if (entry == null) return false;
        var phase = entry.transition.phase();
        if (phase == Phase.DOWNED) return true;
        if (phase != Phase.PRONE) return phase.transitioning();
        int now = player.getServer().getTickCount();
        updateMotion(player, entry, now);
        return phase.blocksHands(entry.motion.moving(now));
    }

    public static void moved(ServerPlayer player) {
        var entry = ACTIVE.get(player);
        if (entry != null && entry.motion != null) {
            updateMotion(player, entry, player.getServer().getTickCount());
        }
    }

    public static void request(ServerPlayer player, boolean down) {
        if (!controlled(player)) return;
        int now = player.getServer().getTickCount();
        var entry = entryFor(player);
        if (downed(player) || entry.transition.phase() == Phase.DOWNED || fireLocked(entry, now)) {
            send(player, seen(player, entry, now), SELF, true, now, true);
            return;
        }
        boolean grounded = player.onGround() && !player.isInWater() && !player.isPassenger();
        var next = entry.transition.request(down, grounded,
                !down && entry.transition == ProneTransition.PRONE && headroom(player), now);
        if (next != entry.transition) {
            entry.transition = next;
            ProneTaCZ.serverAimOff(player);
            if (down) {
                player.setDeltaMovement(Vec3.ZERO);
                applyPose(player, entry, true);
            }
        }
        // A rejected input also acknowledges any client-side input lock.
        send(player, seen(player, entry, now), SELF, true, now, true);
    }

    private static Entry entryFor(ServerPlayer player) {
        var current = ACTIVE.get(player);
        if (current != null) return current;
        var entry = new Entry();
        ACTIVE.put(player, entry);
        if (!downed(player)) {
            entry.applying = true;
            try {
                ProneTaCZ.serverCrawl(player, false);
            } finally {
                entry.applying = false;
            }
            if (player.getForcedPose() == Pose.SWIMMING && !player.isInWater()) player.setForcedPose(null);
        }
        return entry;
    }

    private static void tick(ServerTickEvent.Post event) {
        var server = event.getServer();
        int now = server.getTickCount();
        var players = server.getPlayerList().getPlayers();
        for (var player : players) {
            if (!controlled(player)) {
                reset(player);
                continue;
            }
            var entry = entryFor(player);
            if (downed(player)) {
                if (entry.transition.phase() != Phase.DOWNED) {
                    entry.transition = ProneTransition.DOWNED;
                    ProneTaCZ.serverAimOff(player);
                    applyPose(player, entry, true);
                } else if (player.getForcedPose() != Pose.SWIMMING || player.getPose() != Pose.SWIMMING) {
                    entry.applying = true;
                    try {
                        ProneTaCZ.serverCrawl(player, true);
                    } finally {
                        entry.applying = false;
                    }
                    forcePose(player, entry, Pose.SWIMMING);
                }
                continue;
            }
            if (entry.transition.phase() == Phase.DOWNED) {
                entry.transition = ProneTransition.STANDING;
                applyPose(player, entry, false);
            }
            if (fireLocked(entry, now)) player.setShiftKeyDown(false);
            var current = entry.transition;
            if (current.phase().low()) updateMotion(player, entry, now);
            var next = current.tick(now, current.phase() != Phase.RISING || headroom(player));
            if (current == next) continue;
            entry.transition = next;
            if (next == ProneTransition.STANDING) {
                player.setShiftKeyDown(false);
                applyPose(player, entry, false);
            }
        }
        for (var viewer : players) {
            send(viewer, seen(viewer, ACTIVE.get(viewer), now), SELF, true, now, now % 40 == 0 && ACTIVE.containsKey(viewer));
            var watched = viewer.getCamera() instanceof ServerPlayer target && target != viewer
                    ? seen(target, ACTIVE.get(target), now) : CLEAR;
            send(viewer, watched, WATCHED, false, now, false);
        }
    }

    private static boolean headroom(ServerPlayer player) {
        return player.level().noCollision(player, player.getDimensions(Pose.STANDING).makeBoundingBox(player.position()));
    }

    private static void applyPose(ServerPlayer player, Entry entry, boolean prone) {
        entry.applying = true;
        try {
            ProneTaCZ.serverCrawl(player, prone);
        } finally {
            entry.applying = false;
        }
        if (prone) {
            forcePose(player, entry, Pose.SWIMMING);
            entry.motion = new ProneMotion(player.position(), player.getServer().getTickCount());
        } else if (entry.forced != null) {
            if (player.getForcedPose() == entry.forced) player.setForcedPose(null);
            entry.forced = null;
            if (!player.isInWater()) player.setPose(Pose.STANDING);
        }
        if (!prone) entry.motion = null;
    }

    private static void forcePose(ServerPlayer player, Entry entry, Pose pose) {
        entry.forced = pose;
        player.setForcedPose(pose);
        player.setPose(pose);
    }

    static void reset(ServerPlayer player) {
        var entry = ACTIVE.get(player);
        if (entry == null) return;
        applyPose(player, entry, false);
        ACTIVE.remove(player);
    }

    private static void updateMotion(ServerPlayer player, Entry entry, int now) {
        if (entry.motion.observe(player.position(), player.onGround(), now)) {
            ProneTaCZ.serverAimOff(player);
        }
    }

    private static Seen seen(ServerPlayer player, Entry entry, int now) {
        if (entry == null) return CLEAR;
        var transition = entry.transition;
        var phase = transition.phase();
        if (phase == Phase.STANDING && player.isCrouching()) phase = Phase.CROUCHING;
        return new Seen(player.getId(), phase, transition.deadline(), entry.motion != null && entry.motion.moving(now));
    }

    private static void send(ServerPlayer viewer, Seen next, Map<ServerPlayer, Seen> sent,
                             boolean own, int now, boolean force) {
        if (viewer.connection == null || !NetworkRegistry.hasChannel(viewer.connection, ProneWire.View.TYPE.id())) return;
        Seen previous = next == CLEAR ? sent.remove(viewer) : sent.put(viewer, next);
        if (!force && (next == CLEAR ? previous == null : next.equals(previous))) return;
        int left = next.phase.transitioning() ? Math.max(0, next.deadline - now) : 0;
        PacketDistributor.sendToPlayer(viewer, new ProneWire.View(next.subject, next.phase.ordinal(), left, own, next.moving));
    }

    private static final class Entry {
        private ProneTransition transition = ProneTransition.STANDING;
        private boolean applying;
        private Pose forced;
        private ProneMotion motion;
        private int fireLockUntil;
    }

    private record Seen(int subject, Phase phase, int deadline, boolean moving) {}
}
