package com.sandrone.cs2fairplay;

import com.sandrone.cs2fairplay.ObserverSession.Mode;
import com.sandrone.cs2fairplay.ObserverSession.Role;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Central state machine and reference-counted subscription tracker for all spectator flows.
 * Pure Java (no Minecraft entity references) so lifecycle and edge cases are directly regression-tested.
 */
final class ObserverRegistry {
    record TargetRef(UUID uuid, int entityId, SpectatorRules.Arena arena, String matchId) {
        TargetRef {
            Objects.requireNonNull(uuid, "uuid");
            arena = arena == null ? SpectatorRules.Arena.NONE : arena;
            matchId = matchId == null ? "" : matchId;
        }
    }

    record Transition(boolean changed, boolean firstSubscriber, boolean lastSubscriberLeft,
                      UUID previousTarget, UUID newTarget, int revision) {}

    record CycleOutcome(Mode mode, TargetRef target, Transition transition,
                        boolean keptCurrent, boolean skippedDead) {}

    private static final Transition NOOP = new Transition(false, false, false, null, null, 0);

    private final Map<UUID, ObserverSession> sessions = new HashMap<>();
    private final Map<UUID, Integer> observedCounts = new HashMap<>();
    // Removing a seat does not end the connection. Never reuse that seat's revision on immediate re-entry.
    private final Map<UUID, Integer> previousRevisions = new HashMap<>();
    private long nextSessionId = 1L;

    static int nextRevision(int current) {
        int next = (current + 1) & 0xFFFF;
        return next == 0 ? 1 : next;
    }

    static int cycleIndex(int current, int direction, int size) {
        if (current < 0) return direction < 0 ? size - 1 : 0;
        return Math.floorMod(current + direction, size);
    }

    static TargetRef nextAfterUuid(List<TargetRef> pool, UUID anchor) {
        if (pool.isEmpty()) return null;
        if (anchor != null) {
            for (TargetRef candidate : pool) {
                if (candidate.uuid().compareTo(anchor) > 0) return candidate;
            }
        }
        return pool.getFirst();
    }

    ObserverSession get(UUID viewer) {
        return viewer == null ? null : sessions.get(viewer);
    }

    ObserverSession getOrCreate(UUID viewer) {
        Objects.requireNonNull(viewer, "viewer");
        return sessions.computeIfAbsent(viewer, id -> {
            var next = new ObserverSession(id, nextSessionId++);
            next.revision = previousRevisions.getOrDefault(id, 0);
            return next;
        });
    }

    int revision(UUID viewer) {
        ObserverSession s = get(viewer);
        return s == null ? 0 : s.revision;
    }

    boolean isObserved(UUID target) {
        return target != null && observedCounts.getOrDefault(target, 0) > 0;
    }

    int subscriberCount(UUID target) {
        return target == null ? 0 : observedCounts.getOrDefault(target, 0);
    }

    boolean isWatchingInEye(UUID viewer, UUID target) {
        if (viewer == null || target == null) return false;
        ObserverSession s = sessions.get(viewer);
        return s != null && s.isActiveInEye() && target.equals(s.targetUuid);
    }

    List<UUID> inEyeSubscribers(UUID target) {
        if (!isObserved(target)) return List.of();
        List<UUID> viewers = new ArrayList<>();
        for (ObserverSession s : sessions.values()) {
            if (s.subscribedView && s.isActiveInEye() && target.equals(s.targetUuid)) {
                viewers.add(s.viewerUuid);
            }
        }
        return viewers;
    }

    boolean hasAnySession() {
        return !sessions.isEmpty();
    }

    Transition attachInEye(UUID viewer, Role role, TargetRef target, boolean subscribesView) {
        Objects.requireNonNull(target, "target");
        ObserverSession s = getOrCreate(viewer);
        if (s.mode == Mode.IN_EYE
                && s.role == role
                && s.arena == target.arena()
                && s.matchId.equals(target.matchId())
                && target.uuid().equals(s.targetUuid)
                && s.targetEntityId == target.entityId()) {
            boolean first = false;
            boolean lastLeft = false;
            if (s.subscribedView != subscribesView) {
                if (subscribesView) {
                    first = increment(target.uuid());
                    s.subscribedView = true;
                } else {
                    lastLeft = decrement(target.uuid());
                    s.subscribedView = false;
                }
            }
            return new Transition(false, first, lastLeft, s.targetUuid, s.targetUuid, s.revision);
        }

        UUID prevTarget = s.targetUuid;
        boolean lastLeft = releaseSubscription(s);
        s.role = role;
        s.mode = Mode.IN_EYE;
        s.arena = target.arena();
        s.matchId = target.matchId();
        s.targetUuid = target.uuid();
        s.targetEntityId = target.entityId();
        s.preferredTargetUuid = target.uuid();
        s.revision = nextRevision(s.revision);
        s.waitingNotified = false;
        s.lobbyWaitNotified = false;
        boolean first = false;
        if (subscribesView) {
            first = increment(target.uuid());
            s.subscribedView = true;
        }
        return new Transition(true, first, lastLeft, prevTarget, target.uuid(), s.revision);
    }

    Transition enterFree(UUID viewer, SpectatorRules.Arena arena, String matchId) {
        ObserverSession s = getOrCreate(viewer);
        SpectatorRules.Arena nextArena = arena == null ? SpectatorRules.Arena.NONE : arena;
        String nextMatch = matchId == null ? "" : matchId;
        if (s.role == Role.CASTER && s.mode == Mode.FREE
                && s.arena == nextArena && s.matchId.equals(nextMatch) && s.targetUuid == null) {
            return new Transition(false, false, false, null, null, s.revision);
        }
        UUID prevTarget = s.targetUuid;
        boolean lastLeft = releaseSubscription(s);
        s.role = Role.CASTER;
        s.mode = Mode.FREE;
        s.arena = nextArena;
        s.matchId = nextMatch;
        s.targetUuid = null;
        s.targetEntityId = 0;
        s.waitingNotified = false;
        s.lobbyWaitNotified = false;
        return new Transition(true, false, lastLeft, prevTarget, null, s.revision);
    }

    Transition enterWaiting(UUID viewer, Role role, SpectatorRules.Arena arena, String matchId) {
        ObserverSession s = getOrCreate(viewer);
        SpectatorRules.Arena nextArena = arena == null ? SpectatorRules.Arena.NONE : arena;
        String nextMatch = matchId == null ? "" : matchId;
        if (s.role == role && s.mode == Mode.WAITING
                && s.arena == nextArena && s.matchId.equals(nextMatch) && s.targetUuid == null) {
            return new Transition(false, false, false, null, null, s.revision);
        }
        UUID prevTarget = s.targetUuid;
        boolean lastLeft = releaseSubscription(s);
        s.role = role;
        s.mode = Mode.WAITING;
        s.arena = nextArena;
        s.matchId = nextMatch;
        s.targetUuid = null;
        s.targetEntityId = 0;
        return new Transition(true, false, lastLeft, prevTarget, null, s.revision);
    }

    Transition enterBomb(UUID viewer, String matchId) {
        ObserverSession s = getOrCreate(viewer);
        String nextMatch = matchId == null ? "" : matchId;
        if (s.role == Role.BOMB_DEAD && s.mode == Mode.BOMB
                && s.arena == SpectatorRules.Arena.NONE && s.matchId.equals(nextMatch) && s.targetUuid == null) {
            return new Transition(false, false, false, null, null, s.revision);
        }
        UUID prevTarget = s.targetUuid;
        boolean lastLeft = releaseSubscription(s);
        s.role = Role.BOMB_DEAD;
        s.mode = Mode.BOMB;
        s.arena = SpectatorRules.Arena.NONE;
        s.matchId = nextMatch;
        s.targetUuid = null;
        s.targetEntityId = 0;
        s.lobbyWaitNotified = false;
        return new Transition(true, false, lastLeft, prevTarget, null, s.revision);
    }

    Transition suspend(UUID viewer) {
        ObserverSession s = sessions.get(viewer);
        if (s == null) return NOOP;
        if (s.mode == Mode.SUSPENDED && s.targetUuid == null) {
            return new Transition(false, false, false, null, null, s.revision);
        }
        UUID prevTarget = s.targetUuid;
        boolean lastLeft = releaseSubscription(s);
        s.mode = Mode.SUSPENDED;
        s.targetUuid = null;
        s.targetEntityId = 0;
        s.waitingNotified = false;
        s.lobbyWaitNotified = false;
        return new Transition(true, false, lastLeft, prevTarget, null, s.revision);
    }

    Transition detachToFreeOrRemove(UUID viewer, boolean keepCasterSeat) {
        ObserverSession s = sessions.get(viewer);
        if (s == null) return NOOP;
        if (keepCasterSeat) {
            return enterFree(viewer, SpectatorRules.Arena.NONE, s.matchId);
        }
        return remove(viewer);
    }

    Transition remove(UUID viewer) {
        if (viewer == null) return NOOP;
        ObserverSession s = sessions.remove(viewer);
        if (s == null) return NOOP;
        if (s.revision != 0) previousRevisions.put(viewer, s.revision);
        UUID prevTarget = s.targetUuid;
        boolean lastLeft = releaseSubscription(s);
        return new Transition(true, false, lastLeft, prevTarget, null, s.revision);
    }

    // Vanilla can reuse the same entity id on respawn. Require a fresh bind even in that case.
    void invalidateTarget(UUID target) {
        if (target == null) return;
        for (var s : sessions.values()) {
            if (target.equals(s.targetUuid)) enterWaiting(s.viewerUuid, s.role, s.arena, s.matchId);
        }
    }

    void prune(Predicate<UUID> isOnline) {
        previousRevisions.keySet().removeIf(id -> !isOnline.test(id));
        var it = sessions.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            if (!isOnline.test(entry.getKey())) {
                releaseSubscription(entry.getValue());
                it.remove();
            }
        }
    }

    void clear() {
        sessions.clear();
        observedCounts.clear();
        previousRevisions.clear();
    }

    CycleOutcome cycle(UUID viewer, Role role, SpectatorRules.Arena arena, String matchId,
                       int direction, List<TargetRef> candidates, boolean subscribesView) {
        if (candidates == null || candidates.isEmpty()) {
            Transition t = enterWaiting(viewer, role, arena, matchId);
            return new CycleOutcome(Mode.WAITING, null, t, false, false);
        }
        ObserverSession s = get(viewer);
        int current = -1;
        if (s != null && s.isActiveInEye()) {
            for (int i = 0; i < candidates.size(); i++) {
                if (candidates.get(i).uuid().equals(s.targetUuid)) {
                    current = i;
                    break;
                }
            }
        }
        TargetRef next;
        if (current >= 0) {
            next = candidates.get(cycleIndex(current, direction, candidates.size()));
        } else if (s != null && s.preferredTargetUuid != null && direction >= 0) {
            next = nextAfterUuid(candidates, s.preferredTargetUuid);
        } else {
            next = candidates.get(cycleIndex(-1, direction, candidates.size()));
        }
        Transition t = attachInEye(viewer, role, next, subscribesView);
        return new CycleOutcome(Mode.IN_EYE, next, t, false, false);
    }

    CycleOutcome selectExplicit(UUID viewer, Role role, TargetRef requested,
                                boolean requestedLegal, boolean requestedIsDeadParticipant,
                                boolean currentTargetStillLegal,
                                List<TargetRef> candidates, boolean subscribesView) {
        if (requested != null && requestedLegal) {
            Transition t = attachInEye(viewer, role, requested, subscribesView);
            return new CycleOutcome(Mode.IN_EYE, requested, t, false, false);
        }
        if (requested != null && requestedIsDeadParticipant) {
            candidates = candidates == null ? List.of() : candidates.stream()
                    .filter(t -> t.arena() == requested.arena() && t.matchId().equals(requested.matchId()))
                    .toList();
            if (candidates.isEmpty()) {
                Transition t = enterWaiting(viewer, role, requested.arena(), requested.matchId());
                getOrCreate(viewer).preferredTargetUuid = requested.uuid();
                return new CycleOutcome(Mode.WAITING, null, t, false, true);
            }
            TargetRef next = nextAfterUuid(candidates, requested.uuid());
            Transition t = attachInEye(viewer, role, next, subscribesView);
            return new CycleOutcome(Mode.IN_EYE, next, t, false, true);
        }
        ObserverSession s = get(viewer);
        if (s != null && s.isActiveInEye() && currentTargetStillLegal) {
            TargetRef kept = new TargetRef(s.targetUuid, s.targetEntityId, s.arena, s.matchId);
            return new CycleOutcome(Mode.IN_EYE, kept,
                    new Transition(false, false, false, s.targetUuid, s.targetUuid, s.revision), true, false);
        }
        // Invalid clicks in free camera must not subscribe the viewer to a random participant.
        if (s == null || s.role != role || (!s.isActiveInEye() && s.mode != Mode.WAITING)) {
            return new CycleOutcome(s == null ? Mode.NONE : s.mode, null, NOOP, false, false);
        }
        if (candidates != null && !candidates.isEmpty()) {
            UUID anchor = s == null ? null : (s.targetUuid != null ? s.targetUuid : s.preferredTargetUuid);
            TargetRef next = nextAfterUuid(candidates, anchor);
            Transition t = attachInEye(viewer, role, next, subscribesView);
            return new CycleOutcome(Mode.IN_EYE, next, t, false, false);
        }
        SpectatorRules.Arena arena = s == null ? SpectatorRules.Arena.NONE : s.arena;
        String matchId = s == null ? "" : s.matchId;
        Transition t = enterWaiting(viewer, role, arena, matchId);
        return new CycleOutcome(Mode.WAITING, null, t, false, false);
    }

    private boolean releaseSubscription(ObserverSession s) {
        if (!s.subscribedView || s.targetUuid == null) {
            s.subscribedView = false;
            return false;
        }
        s.subscribedView = false;
        return decrement(s.targetUuid);
    }

    private boolean increment(UUID target) {
        int next = observedCounts.getOrDefault(target, 0) + 1;
        observedCounts.put(target, next);
        return next == 1;
    }

    private boolean decrement(UUID target) {
        Integer prev = observedCounts.get(target);
        if (prev == null || prev <= 1) {
            observedCounts.remove(target);
            return prev != null;
        }
        observedCounts.put(target, prev - 1);
        return false;
    }
}
