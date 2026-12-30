package com.sandrone.cs2fairplay;

import com.sandrone.cs2fairplay.ObserverRegistry.TargetRef;
import com.sandrone.cs2fairplay.ObserverSession.Mode;
import com.sandrone.cs2fairplay.ObserverSession.Role;
import com.sandrone.cs2fairplay.SpectatorRules.Arena;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Regression tests for Phase 1 spectator refactoring (#1248, #1246) and CastBoard cache. */
public final class ObserverRegistryRegression {
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        testCameraPing();
        testRevisionWrap();
        testIdempotentAndRapidSwitch();
        testSubscriberRefCount();
        testCycleAndExplicitProtection();
        testFreeAndSuspendedModes();
        testReentryAndMixedMatches();
        testArenaIsolationAndBomb();
        testPruneReleasesSubscriptions();
        testCastBoardCacheRules();
        System.out.println("ObserverRegistryRegression passed");
    }

    private static TargetRef ref(UUID id, int entityId, Arena arena, String matchId) {
        return new TargetRef(id, entityId, arena, matchId);
    }

    private static void testCameraPing() {
        var s = new ObserverSession(UUID.randomUUID(), 40L);
        for (var mode : List.of(Mode.FREE, Mode.WAITING, Mode.SUSPENDED, Mode.NONE)) {
            s.mode = mode;
            check(!s.cameraPingDue(true, 10_000), "only an attached camera needs a ping");
        }
        s.mode = Mode.IN_EYE;
        s.targetUuid = UUID.randomUUID();
        int sent = 0;
        for (int ms = 0; ms <= 180_000; ms += 50) {
            if (ms % 450 == 0) s.targetUuid = UUID.randomUUID();
            if (s.cameraPingDue(true, ms)) sent++;
            check(sent == ms / 10_000, "switches cannot cause bursts or postpone pings");
        }
        check(!s.cameraPingDue(false, 190_000), "ordinary movement needs no ping");
        s.mode = Mode.BOMB;
        check(s.cameraPingDue(true, 200_000) && !s.cameraPingDue(true, 200_001), "no catch-up burst");
    }

    private static void testRevisionWrap() {
        check(ObserverRegistry.nextRevision(0) == 1, "0 -> 1");
        check(ObserverRegistry.nextRevision(1) == 2, "1 -> 2");
        check(ObserverRegistry.nextRevision(0xFFFE) == 0xFFFF, "FFFE -> FFFF");
        check(ObserverRegistry.nextRevision(0xFFFF) == 1, "FFFF wraps to 1, never 0");
    }

    private static void testIdempotentAndRapidSwitch() {
        var reg = new ObserverRegistry();
        UUID viewer = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID a = UUID.fromString("00000000-0000-0000-0000-000000000010");
        UUID b = UUID.fromString("00000000-0000-0000-0000-000000000020");

        var t1 = reg.attachInEye(viewer, Role.CASTER, ref(a, 101, Arena.NONE, "bomb"), true);
        check(t1.changed() && t1.firstSubscriber() && t1.revision() == 1, "first attach");
        var repeat = reg.attachInEye(viewer, Role.CASTER, ref(a, 101, Arena.NONE, "bomb"), true);
        check(!repeat.changed() && !repeat.firstSubscriber() && !repeat.lastSubscriberLeft()
                && repeat.revision() == 1, "idempotent repeat does not bump revision");

        // Rapid A -> B -> A increments revision every step.
        var toB = reg.attachInEye(viewer, Role.CASTER, ref(b, 102, Arena.NONE, "bomb"), true);
        check(toB.changed() && toB.lastSubscriberLeft() && toB.firstSubscriber() && toB.revision() == 2, "A -> B");
        check(!reg.isObserved(a) && reg.isObserved(b), "counts moved A -> B");

        var backA = reg.attachInEye(viewer, Role.CASTER, ref(a, 101, Arena.NONE, "bomb"), true);
        check(backA.changed() && backA.revision() == 3 && reg.isObserved(a) && !reg.isObserved(b), "B -> A");

        // Same UUID with new entityId (respawn/reconnect) must bump revision.
        var respawnA = reg.attachInEye(viewer, Role.CASTER, ref(a, 201, Arena.NONE, "bomb"), true);
        check(respawnA.changed() && respawnA.revision() == 4
                && reg.get(viewer).targetEntityId == 201, "entityId change bumps revision");
    }

    private static void testSubscriberRefCount() {
        var reg = new ObserverRegistry();
        UUID v1 = UUID.randomUUID();
        UUID v2 = UUID.randomUUID();
        UUID target = UUID.randomUUID();
        TargetRef ref = ref(target, 7, Arena.NONE, "dm");

        var t1 = reg.attachInEye(v1, Role.CASTER, ref, true);
        check(t1.firstSubscriber() && reg.subscriberCount(target) == 1, "0 -> 1");
        var t2 = reg.attachInEye(v2, Role.CASTER, ref, true);
        check(!t2.firstSubscriber() && reg.subscriberCount(target) == 2, "1 -> 2");
        var legacy = UUID.randomUUID();
        reg.attachInEye(legacy, Role.CASTER, ref, false);
        check(reg.inEyeSubscribers(target).size() == 2 && !reg.inEyeSubscribers(target).contains(legacy),
                "camera-only spectator receives no view samples");
        var l1 = reg.detachToFreeOrRemove(v1, true);
        check(!l1.lastSubscriberLeft() && reg.subscriberCount(target) == 1 && reg.isObserved(target), "2 -> 1");
        var l2 = reg.detachToFreeOrRemove(v2, true);
        check(l2.lastSubscriberLeft() && reg.subscriberCount(target) == 0 && !reg.isObserved(target), "1 -> 0");
    }

    private static void testCycleAndExplicitProtection() {
        var reg = new ObserverRegistry();
        UUID viewer = UUID.fromString("00000000-0000-0000-0000-000000000099");
        UUID a = UUID.fromString("00000000-0000-0000-0000-000000000010");
        UUID b = UUID.fromString("00000000-0000-0000-0000-000000000020");
        UUID c = UUID.fromString("00000000-0000-0000-0000-000000000030");
        UUID dead = UUID.fromString("00000000-0000-0000-0000-000000000015");
        UUID outsider = UUID.fromString("00000000-0000-0000-0000-000000000090");
        List<TargetRef> pool = List.of(
                ref(a, 1, Arena.NONE, "bomb"),
                ref(b, 2, Arena.NONE, "bomb"),
                ref(c, 3, Arena.NONE, "bomb")).stream()
                .sorted(Comparator.comparing(TargetRef::uuid)).toList();

        var first = reg.cycle(viewer, Role.CASTER, Arena.NONE, "bomb", 0, pool, true);
        check(first.mode() == Mode.IN_EYE && first.target().uuid().equals(a), "initial cycle -> A");

        // Illegal target while A is still legal must KEEP A and never exit cast (#1246).
        var kept = reg.selectExplicit(viewer, Role.CASTER, ref(outsider, 90, Arena.NONE, "bomb"),
                false, false, true, pool, true);
        check(kept.keptCurrent() && kept.mode() == Mode.IN_EYE && kept.target().uuid().equals(a)
                && reg.isWatchingInEye(viewer, a), "illegal request keeps current target");

        // Dead participant skips forward to next alive candidate (dead=15 -> b=20).
        var skipped = reg.selectExplicit(viewer, Role.CASTER, ref(dead, 15, Arena.NONE, "bomb"),
                false, true, true, pool, true);
        check(skipped.skippedDead() && skipped.mode() == Mode.IN_EYE && skipped.target().uuid().equals(b),
                "dead target skips to next alive");

        // Empty candidate pool enters WAITING and keeps preferred target without kicking caster.
        var waiting = reg.cycle(viewer, Role.CASTER, Arena.NONE, "bomb", 1, List.of(), true);
        check(waiting.mode() == Mode.WAITING && reg.get(viewer).isFollowingCast()
                && b.equals(reg.get(viewer).preferredTargetUuid) && !reg.isObserved(b),
                "empty pool transitions to WAITING");
    }

    private static void testReentryAndMixedMatches() {
        var reg = new ObserverRegistry();
        var viewer = UUID.randomUUID();
        var dead = ref(UUID.randomUUID(), 5, Arena.RAID, "pve:RAID");
        var other = ref(UUID.randomUUID(), 6, Arena.RAINPORT, "pve:RAINPORT");
        var otherRun = ref(UUID.randomUUID(), 7, Arena.RAID, "another");
        reg.enterFree(viewer, Arena.NONE, "");
        var denied = reg.selectExplicit(viewer, Role.CASTER, dead, false, false, false, List.of(other), true);
        check(denied.mode() == Mode.FREE && !reg.isObserved(other.uuid()), "unauthorized click leaves free seat alone");
        var waiting = reg.selectExplicit(viewer, Role.CASTER, dead, false, true, false,
                List.of(other, otherRun), true);
        check(waiting.mode() == Mode.WAITING && dead.uuid().equals(reg.get(viewer).preferredTargetUuid)
                && !reg.isObserved(other.uuid()) && !reg.isObserved(otherRun.uuid()), "dead target stays in match");
        int initial = reg.attachInEye(viewer, Role.CASTER, dead, true).revision();
        reg.invalidateTarget(dead.uuid());
        check(!reg.isObserved(dead.uuid()) && reg.get(viewer).mode == Mode.WAITING, "clone releases subscriptions");
        int rebound = reg.attachInEye(viewer, Role.CASTER, dead, true).revision();
        check(rebound == ObserverRegistry.nextRevision(initial), "same entity id clone needs new revision");
        reg.remove(viewer);
        int returned = reg.attachInEye(viewer, Role.CASTER, dead, false).revision();
        check(returned == ObserverRegistry.nextRevision(rebound) && !reg.isObserved(dead.uuid()),
                "re-entry on same connection advances revision");
        check(reg.attachInEye(viewer, Role.CASTER, dead, true).firstSubscriber(), "late channel subscription");
        check(reg.attachInEye(viewer, Role.CASTER, dead, false).lastSubscriberLeft(), "channel loss unsubscribes");
    }

    private static void testFreeAndSuspendedModes() {
        var reg = new ObserverRegistry();
        UUID caster = UUID.randomUUID();
        UUID target = UUID.randomUUID();
        var s = reg.getOrCreate(caster);
        s.seatEntered = true;

        reg.enterFree(caster, Arena.NONE, "bomb");
        check(reg.get(caster).isFreeCaster() && !reg.get(caster).isFollowingCast(), "initial FREE");

        reg.attachInEye(caster, Role.CASTER, ref(target, 5, Arena.NONE, "bomb"), true);
        check(reg.get(caster).isFollowingCast() && reg.isObserved(target), "FREE -> IN_EYE");

        // Voluntary gamemode switch suspends session, clears subscription, keeps seatEntered.
        var susp = reg.suspend(caster);
        check(susp.lastSubscriberLeft() && reg.get(caster).isSuspended()
                && !reg.get(caster).isFollowingCast() && reg.get(caster).seatEntered
                && !reg.isObserved(target), "IN_EYE -> SUSPENDED");

        // Explicit exit from IN_EYE returns caster to FREE while preserving seatEntered.
        reg.attachInEye(caster, Role.CASTER, ref(target, 5, Arena.NONE, "bomb"), true);
        reg.detachToFreeOrRemove(caster, true);
        check(reg.get(caster).isFreeCaster() && reg.get(caster).seatEntered && !reg.isObserved(target),
                "IN_EYE -> FREE keeps seat");
    }

    private static void testArenaIsolationAndBomb() {
        var reg = new ObserverRegistry();
        UUID deadBomb = UUID.randomUUID();
        UUID pveViewer = UUID.randomUUID();
        UUID raidTarget = UUID.randomUUID();

        reg.enterBomb(deadBomb, "bomb");
        check(reg.get(deadBomb).mode == Mode.BOMB && reg.get(deadBomb).role == Role.BOMB_DEAD, "BOMB mode");

        reg.attachInEye(pveViewer, Role.PVE_DEAD, ref(raidTarget, 11, Arena.RAID, "pve:RAID"), true);
        check(reg.get(pveViewer).arena == Arena.RAID && reg.get(pveViewer).matchId.equals("pve:RAID"),
                "PvE session preserves arena and matchId");
    }

    private static void testPruneReleasesSubscriptions() {
        var reg = new ObserverRegistry();
        UUID onlineViewer = UUID.randomUUID();
        UUID goneViewer = UUID.randomUUID();
        UUID target = UUID.randomUUID();
        TargetRef ref = ref(target, 3, Arena.NONE, "dm");
        reg.attachInEye(onlineViewer, Role.CASTER, ref, true);
        reg.attachInEye(goneViewer, Role.CASTER, ref, true);
        check(reg.subscriberCount(target) == 2, "two subscribers");

        reg.prune(Set.of(onlineViewer)::contains);
        check(reg.subscriberCount(target) == 1 && reg.get(goneViewer) == null && reg.isObserved(target),
                "prune removes offline viewer and decrements count");

        reg.prune(id -> false);
        check(reg.subscriberCount(target) == 0 && !reg.hasAnySession(), "prune clears remaining");
    }

    private static void testCastBoardCacheRules() {
        check(CastBoard.shouldRebuild(true, 100, 100, 3, 3, 1, 1), "dirty forces rebuild");
        check(!CastBoard.shouldRebuild(false, 100, 104, 3, 3, 1, 1), "within 5 ticks reuses cache");
        check(CastBoard.shouldRebuild(false, 100, 105, 3, 3, 1, 1), "5 tick interval refreshes");
        check(CastBoard.shouldRebuild(false, 100, 101, 3, 4, 1, 1), "phase change rebuilds");
        check(CastBoard.shouldRebuild(false, 100, 101, 3, 3, 1, 3), "bomb change rebuilds");
        check(CastBoard.shouldRebuild(false, 102, 105, 3, 3, 1, 1), "dirty refresh does not delay regular send");
        check(CastBoard.shouldRebuild(false, 100, 5, 3, 3, 1, 1), "tick wrap rebuilds");
    }
}
