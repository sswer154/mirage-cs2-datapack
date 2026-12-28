package com.sandrone.cs2pve.hunt;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Checkpoint snapshot + 20-second wipe retry/quit vote honoring difficulty retry budgets. */
public final class HuntCheckpoint {
    public static final int VOTE_DURATION_TICKS = 400; // 20 seconds

    private String stageId = "";
    private final Map<UUID, HuntPlayerState.Snapshot> playerSnapshots = new HashMap<>();
    private int retriesUsed;
    private boolean voting;
    private int voteTicksLeft;
    private final Set<UUID> retryVotes = new HashSet<>();
    private final Set<UUID> quitVotes = new HashSet<>();

    public String stageId() { return stageId; }
    public int retriesUsed() { return retriesUsed; }
    public boolean isVoting() { return voting; }
    public int voteSecondsLeft() { return Math.max(0, Math.ceilDiv(voteTicksLeft, 20)); }

    public void save(String stageId, Map<UUID, HuntPlayerState> players) {
        this.stageId = stageId;
        this.playerSnapshots.clear();
        for (var e : players.entrySet()) {
            this.playerSnapshots.put(e.getKey(), e.getValue().snapshot());
        }
    }

    public HuntPlayerState.Snapshot snapshotOf(UUID uuid) {
        return playerSnapshots.get(uuid);
    }

    public void beginWipeVote(HuntDifficulty diff) {
        voting = true;
        voteTicksLeft = VOTE_DURATION_TICKS;
        retryVotes.clear();
        quitVotes.clear();
        if (!diff.canRetry(retriesUsed)) {
            voteTicksLeft = 60;
        }
    }

    public void remove(UUID id) {
        playerSnapshots.remove(id);
        retryVotes.remove(id);
        quitVotes.remove(id);
    }

    public void vote(UUID player, boolean retry) {
        if (!voting) return;
        if (retry) {
            quitVotes.remove(player);
            retryVotes.add(player);
        } else {
            retryVotes.remove(player);
            quitVotes.add(player);
        }
    }

    public enum VoteOutcome { PENDING, RETRY, QUIT }

    public VoteOutcome tickVote(HuntDifficulty diff, int onlineCount) {
        if (!voting) return VoteOutcome.PENDING;
        // Resolve early only on a strict majority. At timeout the larger vote wins;
        // tied or empty ballots retry only when the difficulty still allows it.
        int needed = onlineCount / 2 + 1;
        if (diff.canRetry(retriesUsed) && retryVotes.size() >= needed) {
            voting = false;
            retriesUsed++;
            return VoteOutcome.RETRY;
        }
        if (quitVotes.size() >= needed) {
            voting = false;
            return VoteOutcome.QUIT;
        }
        voteTicksLeft--;
        if (voteTicksLeft <= 0) {
            voting = false;
            if (diff.canRetry(retriesUsed) && retryVotes.size() >= quitVotes.size()) {
                retriesUsed++;
                return VoteOutcome.RETRY;
            }
            return VoteOutcome.QUIT;
        }
        return VoteOutcome.PENDING;
    }

    public void resetVote() {
        voting = false;
        voteTicksLeft = 0;
        retryVotes.clear();
        quitVotes.clear();
    }
}
