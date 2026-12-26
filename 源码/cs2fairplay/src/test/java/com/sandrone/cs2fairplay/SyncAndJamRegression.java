package com.sandrone.cs2fairplay;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.LinkedList;
import java.util.Queue;
import net.minecraft.world.phys.Vec3;

/** Regression tests for #1265 (TaCZ binding diagnostics) and #1251 (NEB flush & velocity lead). */
public final class SyncAndJamRegression {
    private static final class FakeBuffer {
        final Queue<Object> buffer = new LinkedList<>();
        long lastTickTime = 123L;
        int flushCount;

        @SuppressWarnings("unused")
        private void flush() {
            flushCount++;
            buffer.clear();
        }
    }

    public static void main(String[] args) throws Exception {
        testBindingDiagnosis();
        testNebFlushBuffer();
        testVelocityLead();
        CoveredHitRegression.verify();
        testShotMotion();
        System.out.println("SyncAndJamRegression passed");
    }

    private static void testShotMotion() {
        var shot = new Vec3(0, 0, 27);
        for (double vx : new double[]{0.24, -0.24}) {
            var motion = new Vec3(vx, 0.07, -0.09);
            expectVec(ShotMotion.alongShot(motion, shot), new Vec3(0, 0.07, -0.09), "ground strafe");
            expectVec(ShotMotion.alongShot(motion, new Vec3(0, -27, 0)), motion, "vertical shot");
        }
        var impulse = new Vec3(1.2, 0.4, -0.2);
        expectVec(ShotMotion.alongShot(impulse, shot), impulse, "non-walking impulse");
        expectVec(ShotMotion.alongShot(new Vec3(0.2, -0.3, 0.1), new Vec3(-2, -4, 2)),
                new Vec3(0.05, -0.3, -0.05), "preserve actual off-axis shot after spread");
    }

    private static void testBindingDiagnosis() {
        expectEq(ProneTaCZ.diagnoseBinding(true, true, true), null, "healthy binding");
        expectEq(ProneTaCZ.diagnoseBinding(false, false, true), "null_supplier", "null supplier");
        expectEq(ProneTaCZ.diagnoseBinding(false, false, false), "null_supplier+null_cache", "null supplier + cache");
        expectEq(ProneTaCZ.diagnoseBinding(true, false, true), "stale_stack", "stale stack");
        expectEq(ProneTaCZ.diagnoseBinding(true, false, false), "stale_stack+null_cache", "stale stack + cache");
        expectEq(ProneTaCZ.diagnoseBinding(true, true, false), "null_cache", "null cache");
    }

    private static void testNebFlushBuffer() throws Exception {
        Field q = FakeBuffer.class.getDeclaredField("buffer");
        Method flush = FakeBuffer.class.getDeclaredMethod("flush");
        q.setAccessible(true);
        flush.setAccessible(true);

        if (NebFlushBridge.flushBuffer(null, q, flush)) {
            throw new AssertionError("null buffer must return false");
        }

        FakeBuffer fake = new FakeBuffer();
        if (NebFlushBridge.flushBuffer(fake, q, flush)) {
            throw new AssertionError("empty queue must not flush");
        }
        if (fake.flushCount != 0 || fake.lastTickTime != 123L) {
            throw new AssertionError("empty queue mutated buffer state");
        }

        fake.buffer.add("move_packet");
        if (!NebFlushBridge.flushBuffer(fake, q, flush)) {
            throw new AssertionError("non-empty queue must flush");
        }
        if (fake.flushCount != 1 || fake.lastTickTime != 123L || !fake.buffer.isEmpty()) {
            throw new AssertionError("early flush disturbed NEB cadence");
        }

        if (NebFlushBridge.flushBuffer(fake, q, flush)) {
            throw new AssertionError("second flush on drained queue must return false");
        }
        if (fake.flushCount != 1 || fake.lastTickTime != 123L) {
            throw new AssertionError("drained queue should stay untouched");
        }
    }

    private static void testVelocityLead() {
        Vec3 zero = Vec3.ZERO;
        var first = VisibilityStudy.sampleMotion(null, null, zero, 10);
        var moved = VisibilityStudy.sampleMotion(first, null, new Vec3(1, 0, 0), 14);
        var again = VisibilityStudy.sampleMotion(moved, null, new Vec3(1, 0, 0), 14);
        expectVec(again.lead(), new Vec3(1, 0, 0), "second viewer in the same tick");
        if (moved != again) throw new AssertionError("one sample per player per tick");
        expectVec(VisibilityStudy.sampleMotion(again, null, new Vec3(0.75, 0, 0), 15).lead(),
                new Vec3(-1, 0, 0), "reverse immediately");
        expectVec(VisibilityStudy.sampleMotion(again, null, new Vec3(8, 0, 0), 15).lead(),
                zero, "no lead after teleport");
        expectVec(VisibilityStudy.velocityLead(null, 0, new Vec3(1, 0, 0), 2), zero, "null previous");
        expectVec(VisibilityStudy.velocityLead(new Vec3(0, 0, 0), 5, new Vec3(1, 0, 0), 5), zero, "dt == 0");
        expectVec(VisibilityStudy.velocityLead(new Vec3(0, 0, 0), 5, new Vec3(1, 0, 0), 3), zero, "dt < 0");
        expectVec(VisibilityStudy.velocityLead(new Vec3(0, 0, 0), 0, new Vec3(2, 0, 0), 16), zero, "dt > 15");
        expectVec(VisibilityStudy.velocityLead(new Vec3(0, 0, 0), 0, new Vec3(0.1, 0, 0), 5), zero, "below min speed");
        expectVec(VisibilityStudy.velocityLead(new Vec3(0, 0, 0), 0, new Vec3(10, 0, 0), 2), zero, "teleport speed");

        // 0.25 blocks/tick * 4 ticks = 1.0 block lead along +X (Y ignored)
        expectVec(VisibilityStudy.velocityLead(new Vec3(0, 64, 0), 0, new Vec3(1.0, 66, 0), 4),
                new Vec3(1.0, 0.0, 0.0), "normal strafe lead");

        // 0.8 blocks/tick * 4 ticks = 3.2 -> clamped to 1.5 blocks
        Vec3 clamped = VisibilityStudy.velocityLead(new Vec3(0, 0, 0), 0, new Vec3(1.2, 0, 1.6), 2);
        if (Math.abs(clamped.length() - 1.5) > 1.0e-6 || Math.abs(clamped.y) > 1.0e-9) {
            throw new AssertionError("expected clamped lead 1.5, got " + clamped);
        }
    }

    private static void expectEq(Object actual, Object expected, String label) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(label + ": expected=" + expected + " actual=" + actual);
        }
    }

    private static void expectVec(Vec3 actual, Vec3 expected, String label) {
        if (actual.distanceTo(expected) > 1.0e-6) {
            throw new AssertionError(label + ": expected=" + expected + " actual=" + actual);
        }
    }
}
