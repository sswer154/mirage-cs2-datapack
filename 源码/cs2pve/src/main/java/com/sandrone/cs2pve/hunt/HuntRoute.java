package com.sandrone.cs2pve.hunt;

import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** World-independent route state. A checkpoint always precedes activation of its encounter. */
final class HuntRoute {
    private final Set<String> completed = new HashSet<>();
    private final Set<String> destroyed = new HashSet<>();
    private final Set<UUID> approvals = new HashSet<>();
    private Set<String> savedCompleted = Set.of();
    private Set<String> savedDestroyed = Set.of();
    private HuntMapDef.StageDef stage;
    private boolean active;
    private int ticksLeft;

    /** A downed player is still rescuable. Only eliminated spectators are exempt from assembly. */
    static int required(Collection<HuntPlayerState> roster) {
        return (int) roster.stream().filter(ps -> !ps.eliminated).count();
    }

    boolean escaped(int inside, int required) {
        return active && stage.type() == HuntMapDef.StageType.ESCAPE_RUN
                && inside > 0 && (stage.arrival() == null || inside == required);
    }

    void prepare(HuntMapDef.StageDef next) {
        stage = next;
        active = false;
        ticksLeft = 0;
        approvals.clear();
    }

    boolean active() { return active; }
    int seconds() { return Math.ceilDiv(ticksLeft, 20); }
    boolean cleared(String id) { return completed.contains(id); }
    boolean destroyed(String id) { return destroyed.contains(id); }
    boolean destroy(String id) { return destroyed.add(id); }

    void save() {
        savedCompleted = Set.copyOf(completed);
        savedDestroyed = Set.copyOf(destroyed);
    }

    void rewind() {
        completed.clear();
        completed.addAll(savedCompleted);
        destroyed.clear();
        destroyed.addAll(savedDestroyed);
    }

    void debugJump(HuntMapDef map, String id) {
        completed.clear();
        destroyed.clear();
        for (var s : map.stages()) {
            if (s.id().equals(id)) break;
            completed.add(s.id());
        }
    }

    void finish() {
        if (!active) throw new IllegalStateException("不能跳过未启动的阶段");
        completed.add(stage.id());
        active = false;
    }

    /** Revoke stale approvals when a player leaves the zone, falls, or disconnects. */
    boolean assembled(Collection<UUID> present, int required) {
        approvals.retainAll(present);
        if (active || required == 0 || present.isEmpty()) return false;
        return !(stage.assembly() || stage.confirm()) || present.size() == required;
    }

    boolean approve(UUID id, Collection<UUID> present, int required) {
        return stage.confirm() && assembled(present, required) && present.contains(id) && approvals.add(id);
    }

    int confirmed() { return approvals.size(); }

    boolean activate(Collection<UUID> present, int required) {
        if (!assembled(present, required) || stage.confirm() && !approvals.containsAll(present)) return false;
        active = true;
        ticksLeft = stage.durationSeconds() * 20;
        return true;
    }

    /** Called once per server tick only after activation. A vacated defence point suspends time. */
    boolean countdown(boolean occupied) {
        if (!active || !occupied || ticksLeft <= 0) return false;
        return --ticksLeft == 0;
    }
}
