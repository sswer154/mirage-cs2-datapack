package com.sandrone.cs2fairplay;

import java.util.UUID;

/**
 * Authoritative server-side spectator session keyed by viewer UUID.
 * Holds only identifiers (never {@code ServerPlayer} references) so clones and disconnects cannot leak.
 */
final class ObserverSession {
    enum Role { NONE, BOMB_DEAD, QUEUED, PVE_DEAD, CASTER }

    enum Mode { NONE, IN_EYE, FREE, BOMB, WAITING, SUSPENDED }

    final UUID viewerUuid;
    final long sessionId;

    Role role = Role.NONE;
    Mode mode = Mode.NONE;
    SpectatorRules.Arena arena = SpectatorRules.Arena.NONE;
    String matchId = "";
    UUID targetUuid;
    int targetEntityId;
    UUID preferredTargetUuid;
    int revision;
    boolean subscribedView;
    boolean seatEntered;
    boolean autoEnteredPveSpectator;
    boolean pveViewerActive;
    boolean waitingNotified;
    boolean lobbyWaitNotified;
    private long nextCameraPing = Long.MIN_VALUE;

    // The vanilla client stops sending movement reminders when its camera is attached.
    // Use the play ping/pong, not a synthetic move or a second keep-alive challenge.
    boolean cameraPingDue(boolean attached, long millis) {
        if (!attached || !(isActiveInEye() || mode == Mode.BOMB)) return false;
        if (nextCameraPing == Long.MIN_VALUE) nextCameraPing = millis + 10_000;
        if (millis < nextCameraPing) return false;
        nextCameraPing = millis + 10_000;
        return true;
    }

    ObserverSession(UUID viewerUuid, long sessionId) {
        this.viewerUuid = viewerUuid;
        this.sessionId = sessionId;
    }

    boolean isFollowingCast() {
        return role == Role.CASTER && (mode == Mode.IN_EYE || mode == Mode.WAITING);
    }

    boolean isActiveInEye() {
        return mode == Mode.IN_EYE && targetUuid != null;
    }

    boolean isFreeCaster() {
        return role == Role.CASTER && mode == Mode.FREE;
    }

    boolean isSuspended() {
        return mode == Mode.SUSPENDED;
    }
}
