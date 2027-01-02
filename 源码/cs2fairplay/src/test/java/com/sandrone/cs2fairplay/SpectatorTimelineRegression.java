package com.sandrone.cs2fairplay;

import io.netty.buffer.Unpooled;

public final class SpectatorTimelineRegression {
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        testQuantizationAndAspect();
        testWireCodecAndValidation();
        testSenderBatchingAndEdges();
        testReceiverSmoothnessAndJitter();
        testBurstyCamera();
        testReceiverStopAndSilenceAnchor();
        testReceiverYawWrapAround();
        testReceiverLagCap();
        testRevisionAndTargetIsolation();
        testPerFrameCache();
        testRateLimiter();
        testU16TickWrapAround();
        SpectatorPoseRegression.run();
        System.out.println("SpectatorTimelineRegression passed (quantization, V3 wire, batching, jitter buffer, wrap, revision)");
    }

    private static void testQuantizationAndAspect() {
        check(SpectatorViewTimeline.quantizeYaw(-180f) == 32768, "-180 yaw code");
        check(SpectatorViewTimeline.quantizeYaw(180f) == 32768, "+180 yaw code matches -180");
        check(SpectatorViewTimeline.quantizeYaw(0f) == 0, "0 yaw code");
        check(SpectatorViewTimeline.quantizeYaw(360f) == 0, "360 yaw code wraps to 0");
        for (float yaw = -360f; yaw <= 360f; yaw += 0.013f) {
            float decoded = SpectatorViewTimeline.dequantizeYaw(SpectatorViewTimeline.quantizeYaw(yaw));
            float err = Math.abs(SpectatorViewTimeline.degreesDifference(yaw, decoded));
            check(err <= 0.0028f, "yaw quantization error " + err + " at " + yaw);
        }

        check(SpectatorViewTimeline.quantizePitch(-90f) == 0
                && SpectatorViewTimeline.dequantizePitch(0) == -90f, "-90 pitch exact");
        check(SpectatorViewTimeline.quantizePitch(0f) == 32767
                && Math.abs(SpectatorViewTimeline.dequantizePitch(32767)) < 1e-4f, "0 pitch exact");
        check(SpectatorViewTimeline.quantizePitch(90f) == SpectatorViewTimeline.PITCH_Q_MAX
                && SpectatorViewTimeline.dequantizePitch(SpectatorViewTimeline.PITCH_Q_MAX) == 90f, "+90 pitch exact");
        for (float pitch = -90f; pitch <= 90f; pitch += 0.017f) {
            float decoded = SpectatorViewTimeline.dequantizePitch(SpectatorViewTimeline.quantizePitch(pitch));
            float err = Math.abs(pitch - decoded);
            check(err <= 0.0014f, "pitch quantization error " + err + " at " + pitch);
        }

        for (float aim = 0f; aim <= 1f; aim += 0.01f) {
            float err = Math.abs(aim - SpectatorViewTimeline.dequantizeAim(SpectatorViewTimeline.quantizeAim(aim)));
            check(err <= 1f / 510f + 1e-5f, "aim quantization error " + err);
        }
        for (float fov = 1f; fov <= 175f; fov += 0.37f) {
            float err = Math.abs(fov - SpectatorViewTimeline.dequantizeFov(SpectatorViewTimeline.quantizeFov(fov)));
            check(err <= 1f / 512f + 1e-5f, "fov quantization error " + err);
        }
        for (float aspect = 0.25f; aspect <= 8f; aspect += 0.07f) {
            float err = Math.abs(aspect - SpectatorViewTimeline.dequantizeAspect(SpectatorViewTimeline.quantizeAspect(aspect)));
            check(err <= 1f / 8192f + 1e-5f, "aspect quantization error " + err);
        }

        double unclamped = SpectatorViewTimeline.worldForAspect(90f, 16f / 9f, 21f / 9f, false);
        double clamped = SpectatorViewTimeline.worldForAspect(90f, 16f / 9f, 21f / 9f, true);
        double narrower = SpectatorViewTimeline.worldForAspect(90f, 16f / 9f, 4f / 3f, true);
        check(unclamped == 90.0 && clamped < 90.0 && narrower == 90.0, "worldForAspect fair-play clamp");
    }

    private static void testWireCodecAndValidation() {
        var frame = new SpectatorViewTimeline.WireFrame(
                43210,
                SpectatorViewTimeline.FLAG_HAS_PREV,
                SpectatorViewTimeline.quantizeYaw(12.345f),
                SpectatorViewTimeline.quantizePitch(-23.456f),
                SpectatorViewTimeline.quantizeAim(0.5f),
                SpectatorViewTimeline.quantizeYaw(16.789f),
                SpectatorViewTimeline.quantizePitch(-20.123f),
                SpectatorViewTimeline.quantizeAim(0.75f),
                SpectatorViewTimeline.quantizeFov(70f),
                SpectatorViewTimeline.quantizeFov(55f),
                SpectatorViewTimeline.quantizeAspect(16f / 9f));
        var sample = new SpectatorFov.Sample(frame);
        var observed = new SpectatorFov.Observed(42, 1234, sample);
        var buf = Unpooled.buffer();
        try {
            SpectatorFov.Sample.CODEC.encode(buf, sample);
            check(buf.readableBytes() == 19, "Sample V3 must be exactly 19 bytes, got " + buf.readableBytes());
            var decodedSample = SpectatorFov.Sample.CODEC.decode(buf);
            check(decodedSample.equals(sample) && decodedSample.valid(), "Sample V3 roundtrip");

            buf.clear();
            SpectatorFov.Observed.CODEC.encode(buf, observed);
            check(buf.readableBytes() == 22, "Observed V3 (1B VarInt id) must be 22 bytes, got " + buf.readableBytes());
            var decodedObserved = SpectatorFov.Observed.CODEC.decode(buf);
            check(decodedObserved.equals(observed) && decodedObserved.valid(), "Observed V3 roundtrip");
        } finally {
            buf.release();
        }

        var attach = frame.asAttachSnapshot();
        check(!attach.hasPrev() && attach.urgent()
                && attach.prevYawQ() == frame.currYawQ()
                && attach.prevPitchQ() == frame.currPitchQ()
                && attach.prevAimQ() == frame.currAimQ(), "attach snapshot strips history");

        check(!new SpectatorViewTimeline.WireFrame(0, 0x04, 0, 0, 0, 0, 0, 0, 256, 256, 4096).valid(),
                "reserved flags rejected");
        check(!new SpectatorViewTimeline.WireFrame(0, 0, 0, 65535, 0, 0, 0, 0, 256, 256, 4096).valid(),
                "prevPitchQ 65535 rejected");
        check(!new SpectatorViewTimeline.WireFrame(0, 0, 0, 0, 0, 0, 65535, 0, 256, 256, 4096).valid(),
                "currPitchQ 65535 rejected");
        check(!new SpectatorViewTimeline.WireFrame(0, 0, 0, 0, 0, 0, 0, 0, 255, 256, 4096).valid(),
                "worldFov below 1 rejected");
        check(!new SpectatorViewTimeline.WireFrame(0, 0, 0, 0, 0, 0, 0, 0, 44801, 256, 4096).valid(),
                "worldFov above 175 rejected");
        check(!new SpectatorViewTimeline.WireFrame(0, 0, 0, 0, 0, 0, 0, 0, 256, 256, 1023).valid(),
                "aspect below 0.25 rejected");
        check(!new SpectatorViewTimeline.WireFrame(0, 0, 0, 0, 0, 0, 0, 0, 256, 256, 32769).valid(),
                "aspect above 8.0 rejected");
        check(!new SpectatorFov.Observed(1, 0, sample).valid(), "revision 0 rejected");
        check(!new SpectatorFov.Observed(1, 65536, sample).valid(), "revision 65536 rejected");
    }

    private static void testSenderBatchingAndEdges() {
        var sender = new SpectatorViewTimeline.Sender();
        var first = sender.sample(0, 90f, 70f, 16f / 9f, 0f, 0f, 0f, false);
        check(first != null && !first.hasPrev() && first.urgent(), "first frame sent immediately as single sample");

        for (int t = 1; t <= 20; t++) {
            check(sender.sample(t, 90f, 70f, 16f / 9f, 0f, 0f, 0f, false) == null, "static emits 0 packets");
        }

        int emitted = 0;
        for (int t = 21; t <= 40; t++) {
            float yaw = (t - 20) * 4.5f;
            var f = sender.sample(t, 90f, 70f, 16f / 9f, yaw, 0f, 0f, false);
            if (t % 2 == 1) {
                check(f == null, "odd changing tick buffered at t=" + t);
            } else {
                check(f != null && f.hasPrev(), "even changing tick emits 2-sample batch at t=" + t);
                check(Math.abs(SpectatorViewTimeline.degreesDifference(yaw - 4.5f,
                        SpectatorViewTimeline.dequantizeYaw(f.prevYawQ()))) <= 0.0028f, "prev yaw matches odd tick");
                check(Math.abs(SpectatorViewTimeline.degreesDifference(yaw,
                        SpectatorViewTimeline.dequantizeYaw(f.currYawQ()))) <= 0.0028f, "curr yaw matches even tick");
                emitted++;
            }
        }
        check(emitted == 10, "20 changing ticks emit exactly 10 packets");
        check(sender.sample(40, 90f, 70f, 16f / 9f, 99f, 0f, 0f, true) == null, "duplicate tick ignored");

        // Sub-0.25 degree micro-adjustment stop-turn leaves zero deadzone residual.
        sender.reset();
        check(sender.sample(0, 90f, 70f, 16f / 9f, 10.0f, 0f, 0f, false) != null, "micro base frame");
        check(sender.sample(1, 90f, 70f, 16f / 9f, 10.10f, 0f, 0f, false) == null, "micro step buffered");
        var stopFrame = sender.sample(2, 90f, 70f, 16f / 9f, 10.10f, 0f, 0f, false);
        check(stopFrame != null && stopFrame.hasPrev() && stopFrame.urgent(), "micro stop flushed urgently");
        check(Math.abs(SpectatorViewTimeline.dequantizeYaw(stopFrame.currYawQ()) - 10.10f) <= 0.0028f,
                "micro stop residual <= 0.0028 deg");

        // Turn-out-and-back (prev != lastSent && curr == lastSent) is NOT dropped.
        sender.reset();
        check(sender.sample(10, 90f, 70f, 16f / 9f, 0f, 0f, 0f, false) != null, "snap base frame");
        check(sender.sample(11, 90f, 70f, 16f / 9f, 5.0f, 0f, 0f, false) == null, "turn-out buffered");
        var back = sender.sample(12, 90f, 70f, 16f / 9f, 0f, 0f, 0f, false);
        check(back != null && back.hasPrev(), "turn-out-and-back emitted");
        check(Math.abs(SpectatorViewTimeline.dequantizeYaw(back.prevYawQ()) - 5.0f) <= 0.0028f
                && Math.abs(SpectatorViewTimeline.dequantizeYaw(back.currYawQ())) <= 0.0028f,
                "turn-out-and-back preserves peak sample");

        // Non-consecutive tick drops pending instead of fabricating old state.
        check(sender.sample(20, 90f, 70f, 16f / 9f, 3.0f, 0f, 0f, false) == null, "pending before gap");
        var afterGap = sender.sample(25, 90f, 70f, 16f / 9f, 8.0f, 0f, 0f, false);
        check(afterGap != null && !afterGap.hasPrev() && afterGap.urgent(), "gap emits single sample");

        // Immediate send on >= 8 deg FOV jump and forceFlush.
        var zoomJump = sender.sample(26, 40f, 30f, 16f / 9f, 8.0f, 0f, 0f, false);
        check(zoomJump != null && !zoomJump.hasPrev() && zoomJump.urgent(), "FOV jump flushes immediately");
        var forced = sender.sample(27, 40f, 30f, 16f / 9f, 8.0f, 0f, 0f, true);
        check(forced != null && !forced.hasPrev() && forced.urgent(), "forceFlush emits immediately");
    }

    private static void testReceiverSmoothnessAndJitter() {
        var receiver = new SpectatorViewTimeline.Receiver();
        var sender = new SpectatorViewTimeline.Sender();
        long frameStep = 10_000_000L; // 100 FPS
        long t0 = 1_000_000_000L;
        var initial = sender.sample(0, 90f, 70f, 16f / 9f, 0f, 0f, 0f, false);
        check(receiver.accept(7, 1, initial, t0), "initial accepted");

        int stalls = 0;
        float prevYaw = Float.NaN;
        for (int ms = 0; ms < 3000; ms += 10) {
            long now = t0 + ms * 1_000_000L;
            if (ms > 0 && ms % 100 == 0) {
                int tickEven = ms / 50;
                int tickOdd = tickEven - 1;
                check(sender.sample(tickOdd, 90f, 70f, 16f / 9f, tickOdd * 4.5f, 0f, 0f, false) == null, "odd buffered");
                var pkt = sender.sample(tickEven, 90f, 70f, 16f / 9f, tickEven * 4.5f, 0f, 0f, false);
                check(pkt != null && receiver.accept(7, 1, pkt, now), "even pkt accepted at " + ms);
            }
            var snap = receiver.sampleAt(7, now);
            check(snap != null, "snapshot present");
            if (ms >= 500 && ms <= 2900) {
                float delta = SpectatorViewTimeline.degreesDifference(prevYaw, snap.yaw());
                if (Math.abs(delta) < 1e-4f) stalls++;
            }
            prevYaw = snap.yaw();
        }
        check(stalls == 0, "expected 0 stall frames during steady 100 FPS turn, got " + stalls);

        // Deterministic +/- 20ms jitter replay stays monotonic and smooth.
        var jitterRecv = new SpectatorViewTimeline.Receiver();
        var jitterSend = new SpectatorViewTimeline.Sender();
        long[] jitterMs = {0, 20, -20, 15, -15, 20, -10, 5, -20, 10, 0, -15, 20, -20, 12, -12, 18, -18, 0, 10};
        var jf0 = jitterSend.sample(0, 90f, 70f, 16f / 9f, 0f, 0f, 0f, false);
        jitterRecv.accept(7, 1, jf0, t0);
        int nextSendIdx = 1;
        long nextArrivalMs = 100 + jitterMs[1];
        float lastYaw = 0f;
        float maxStep = 0f;
        for (int ms = 0; ms <= 1900; ms += 10) {
            long now = t0 + ms * 1_000_000L;
            while (nextSendIdx < jitterMs.length && ms >= nextArrivalMs) {
                int tickEven = nextSendIdx * 2;
                int tickOdd = tickEven - 1;
                jitterSend.sample(tickOdd, 90f, 70f, 16f / 9f, tickOdd * 3.0f, 0f, 0f, false);
                var pkt = jitterSend.sample(tickEven, 90f, 70f, 16f / 9f, tickEven * 3.0f, 0f, 0f, false);
                check(pkt != null && jitterRecv.accept(7, 1, pkt, now), "jitter pkt accepted");
                nextSendIdx++;
                if (nextSendIdx < jitterMs.length) {
                    nextArrivalMs = nextSendIdx * 100L + jitterMs[nextSendIdx];
                }
            }
            var snap = jitterRecv.sampleAt(7, now);
            float diff = SpectatorViewTimeline.degreesDifference(lastYaw, snap.yaw());
            check(diff >= -0.001f, "jitter replay moved backward by " + diff + " at ms=" + ms);
            if (ms >= 300) {
                maxStep = Math.max(maxStep, diff);
            }
            lastYaw = snap.yaw();
        }
        check(maxStep <= 2.5f, "jitter max frame step too large: " + maxStep);
        check(frameStep == 10_000_000L, "sanity");
    }

    private static void testReceiverStopAndSilenceAnchor() {
        var receiver = new SpectatorViewTimeline.Receiver();
        var sender = new SpectatorViewTimeline.Sender();
        long t0 = 5_000_000_000L;
        receiver.accept(1, 1, sender.sample(0, 90f, 70f, 16f / 9f, 0f, 0f, 0f, false), t0);
        for (int pair = 1; pair <= 5; pair++) {
            int odd = pair * 2 - 1;
            int even = pair * 2;
            sender.sample(odd, 90f, 70f, 16f / 9f, odd * 4.5f, 0f, 0f, false);
            var pkt = sender.sample(even, 90f, 70f, 16f / 9f, even * 4.5f, 0f, 0f, false);
            long now = t0 + pair * 100_000_000L;
            receiver.accept(1, 1, pkt, now);
            receiver.sampleAt(1, now);
        }
        // Hold steady at 45 deg for 300ms and verify crisp convergence without overshoot.
        float peak = 0f;
        SpectatorViewTimeline.Snapshot finalSnap = null;
        for (int ms = 510; ms <= 800; ms += 10) {
            finalSnap = receiver.sampleAt(1, t0 + ms * 1_000_000L);
            peak = Math.max(peak, finalSnap.yaw());
        }
        check(peak <= 45.005f, "stop-turn overshot to " + peak);
        check(Math.abs(finalSnap.yaw() - 45f) <= 0.005f, "stop-turn did not converge: " + finalSnap.yaw());

        // Silence for 2 seconds, then resume turning at tick 50 -> smooth anchor transition.
        var s2 = new SpectatorViewTimeline.Receiver();
        long base = 10_000_000_000L;
        var f10 = new SpectatorViewTimeline.WireFrame(
                10, SpectatorViewTimeline.FLAG_URGENT,
                SpectatorViewTimeline.quantizeYaw(0f), SpectatorViewTimeline.quantizePitch(0f), 0,
                SpectatorViewTimeline.quantizeYaw(0f), SpectatorViewTimeline.quantizePitch(0f), 0,
                SpectatorViewTimeline.quantizeFov(90f), SpectatorViewTimeline.quantizeFov(70f),
                SpectatorViewTimeline.quantizeAspect(16f / 9f));
        s2.accept(2, 1, f10, base);
        for (int ms = 50; ms <= 2000; ms += 50) {
            s2.sampleAt(2, base + ms * 1_000_000L);
        }
        var f51 = new SpectatorViewTimeline.WireFrame(
                51, SpectatorViewTimeline.FLAG_HAS_PREV,
                SpectatorViewTimeline.quantizeYaw(4.5f), SpectatorViewTimeline.quantizePitch(0f), 0,
                SpectatorViewTimeline.quantizeYaw(9.0f), SpectatorViewTimeline.quantizePitch(0f), 0,
                SpectatorViewTimeline.quantizeFov(90f), SpectatorViewTimeline.quantizeFov(70f),
                SpectatorViewTimeline.quantizeAspect(16f / 9f));
        long resumeAt = base + 2_000_000_000L;
        check(s2.accept(2, 1, f51, resumeAt), "post-silence packet accepted");
        var at25 = s2.sampleAt(2, resumeAt + 25_000_000L);
        var at50 = s2.sampleAt(2, resumeAt + 50_000_000L);
        var at120 = s2.sampleAt(2, resumeAt + 120_000_000L);
        check(at25.yaw() > 1.0f && at25.yaw() < 3.5f, "anchor interpolates smoothly at +25ms: " + at25.yaw());
        check(at50.yaw() > 3.5f && at50.yaw() < 5.5f, "anchor reaches prev sample near +50ms: " + at50.yaw());
        check(at120.yaw() > 7.5f && at120.yaw() <= 9.01f, "anchor converges to latest sample: " + at120.yaw());
    }

    private static void testReceiverYawWrapAround() {
        var receiver = new SpectatorViewTimeline.Receiver();
        long t0 = 1_000_000_000L;
        var f0 = new SpectatorViewTimeline.WireFrame(
                0, SpectatorViewTimeline.FLAG_URGENT,
                SpectatorViewTimeline.quantizeYaw(175f), SpectatorViewTimeline.quantizePitch(0f), 0,
                SpectatorViewTimeline.quantizeYaw(175f), SpectatorViewTimeline.quantizePitch(0f), 0,
                SpectatorViewTimeline.quantizeFov(90f), SpectatorViewTimeline.quantizeFov(70f),
                SpectatorViewTimeline.quantizeAspect(16f / 9f));
        receiver.accept(3, 1, f0, t0);
        var f2 = new SpectatorViewTimeline.WireFrame(
                2, SpectatorViewTimeline.FLAG_HAS_PREV,
                SpectatorViewTimeline.quantizeYaw(179f), SpectatorViewTimeline.quantizePitch(0f), 0,
                SpectatorViewTimeline.quantizeYaw(-177f), SpectatorViewTimeline.quantizePitch(0f), 0,
                SpectatorViewTimeline.quantizeFov(90f), SpectatorViewTimeline.quantizeFov(70f),
                SpectatorViewTimeline.quantizeAspect(16f / 9f));
        receiver.accept(3, 1, f2, t0 + 100_000_000L);
        for (int ms = 100; ms <= 250; ms += 5) {
            float yaw = receiver.sampleAt(3, t0 + ms * 1_000_000L).yaw();
            check(yaw >= 174.9f || yaw <= -176.9f, "yaw wrap crossed wrong side: " + yaw);
        }
    }

    private static void testBurstyCamera() {
        for (int rate : new int[]{60, 120, 144}) for (int lag : new int[]{0, 50, 100}) {
            var sender = new SpectatorViewTimeline.Sender();
            var receiver = new SpectatorViewTimeline.Receiver();
            int batch = 0;
            float previous = 0;
            int stalls = 0;
            for (int frame = 0; frame < rate * 22; frame++) {
                long now = Math.round(frame * 1.e9 / rate);
                while (true) {
                    int late = lag == 100 ? (batch % 10 == 5 ? 100 : 0) : batch % 2 * lag;
                    long arrival = (100L + 100L * batch + late) * 1_000_000;
                    if (arrival > now) break;
                    int tick = batch * 2;
                    if (tick > 0) check(sender.sample(tick - 1, 70, 70, 1.5f, 3 * (tick - 1), 0, 0, false) == null,
                            "preserve two-sample batching");
                    var pair = sender.sample(tick, 70, 70, 1.5f, 3 * tick, 0, 0, false);
                    check(receiver.accept(5, 1, pair, arrival), "ordered arrival");
                    batch++;
                }
                var s = receiver.sampleAt(5, now);
                if (s == null) continue;
                float step = SpectatorViewTimeline.degreesDifference(previous, s.yaw());
                if (frame >= rate * 2) {
                    if (Math.abs(step) < .0001) stalls++;
                    check(step >= 0 && step < 1.3 * 60 / rate, "no jitter jump " + step);
                }
                previous = s.yaw();
            }
            check(stalls == 0, "stalled on late batch " + lag + " ms, " + rate + " fps: " + stalls);
            receiver.cameraJump(5);
            check(receiver.currentLagNanos() == 0 && receiver.current(5, 1), "teleport retains only head");
        }
        var track = new SpectatorCamera.EyeTrack();
        var a = net.minecraft.world.phys.Vec3.ZERO;
        var b = a.add(.3, 0, 0);
        track.step(1, a, 0);
        var next = track.step(1, b, 10_000_000);
        check(next.x > 0 && next.x < b.x && next == track.step(1, b, 10_000_000), "smooth and frame stable");
        check(track.step(2, b, 20_000_000).equals(b), "target switch");
        check(track.step(2, b.add(5, 0, 0), 30_000_000).x == 5.3, "no teleport sweep");
    }

    private static void testReceiverLagCap() {
        var receiver = new SpectatorViewTimeline.Receiver();
        long t0 = 2_000_000_000L;
        var f0 = new SpectatorViewTimeline.WireFrame(
                0, SpectatorViewTimeline.FLAG_URGENT,
                SpectatorViewTimeline.quantizeYaw(0f), SpectatorViewTimeline.quantizePitch(0f), 0,
                SpectatorViewTimeline.quantizeYaw(0f), SpectatorViewTimeline.quantizePitch(0f), 0,
                SpectatorViewTimeline.quantizeFov(90f), SpectatorViewTimeline.quantizeFov(70f),
                SpectatorViewTimeline.quantizeAspect(16f / 9f));
        receiver.accept(4, 1, f0, t0);

        // Dump 5 consecutive 2-sample packets (500 ms backlog) at once.
        long burstAt = t0 + 500_000_000L;
        for (int pair = 1; pair <= 5; pair++) {
            var pkt = new SpectatorViewTimeline.WireFrame(
                    pair * 2, SpectatorViewTimeline.FLAG_HAS_PREV,
                    SpectatorViewTimeline.quantizeYaw((pair * 2 - 1) * 5f), SpectatorViewTimeline.quantizePitch(0f), 0,
                    SpectatorViewTimeline.quantizeYaw((pair * 2) * 5f), SpectatorViewTimeline.quantizePitch(0f), 0,
                    SpectatorViewTimeline.quantizeFov(90f), SpectatorViewTimeline.quantizeFov(70f),
                    SpectatorViewTimeline.quantizeAspect(16f / 9f));
            check(receiver.accept(4, 1, pkt, burstAt), "burst pkt accepted");
        }
        long lag = receiver.currentLagNanos();
        check(lag <= SpectatorViewTimeline.MAX_LAG_NANOS,
                "lag exceeded 150ms cap: " + (lag / 1_000_000.0) + "ms");
        var snap = receiver.sampleAt(4, burstAt);
        check(snap.yaw() >= 34.5f && snap.yaw() <= 50.1f, "burst fast-forwarded near head: " + snap.yaw());
    }

    private static void testRevisionAndTargetIsolation() {
        var receiver = new SpectatorViewTimeline.Receiver();
        long t0 = 3_000_000_000L;
        var a1 = new SpectatorViewTimeline.WireFrame(
                10, SpectatorViewTimeline.FLAG_URGENT,
                SpectatorViewTimeline.quantizeYaw(10f), SpectatorViewTimeline.quantizePitch(0f), 0,
                SpectatorViewTimeline.quantizeYaw(10f), SpectatorViewTimeline.quantizePitch(0f), 0,
                SpectatorViewTimeline.quantizeFov(70f), SpectatorViewTimeline.quantizeFov(55f),
                SpectatorViewTimeline.quantizeAspect(16f / 9f));
        check(receiver.accept(1, 10, a1, t0), "target A rev 10 accepted");
        check(!receiver.accept(2, 10, a1, t0 + 1L), "same revision cannot swap target");
        check(!receiver.acceptMetadata(2, 10) && !receiver.acceptMetadata(1, 0), "metadata binding guard");
        var actions = new SpectatorViewTimeline.Receiver();
        check(actions.acceptMetadata(1, 10) && actions.accept(1, 10, a1, t0), "motion before initial view");
        check(actions.acceptMetadata(2, 11) && actions.sampleAt(1, t0) == null, "new action retires old view");
        check(actions.acceptMetadata(1, 12) && !actions.acceptMetadata(1, 10)
                && !actions.accept(1, 10, a1, t0), "ABA rejects old action and sample");
        check(!receiver.accept(1, 10, a1, t0 + 11_000_000_000L), "idle replay is stale");
        check(SpectatorViewTimeline.newerSourceTick(0, 65535, 2)
                && !SpectatorViewTimeline.newerSourceTick(65535, 0, 1)
                && SpectatorViewTimeline.newerSourceTick(0, 0, 65536), "source tick wrap and long idle");
        receiver.recordRenderedWorldFov(70.0);
        receiver.recordRenderedHandsFov(55.0);

        var b = new SpectatorViewTimeline.WireFrame(
                20, SpectatorViewTimeline.FLAG_URGENT,
                SpectatorViewTimeline.quantizeYaw(120f), SpectatorViewTimeline.quantizePitch(15f), 255,
                SpectatorViewTimeline.quantizeYaw(120f), SpectatorViewTimeline.quantizePitch(15f), 255,
                SpectatorViewTimeline.quantizeFov(90f), SpectatorViewTimeline.quantizeFov(70f),
                SpectatorViewTimeline.quantizeAspect(16f / 9f));
        check(receiver.accept(2, 11, b, t0 + 10_000_000L), "target B rev 11 accepted");
        var snapB = receiver.sampleAt(2, t0 + 10_000_000L);
        check(Math.abs(SpectatorViewTimeline.degreesDifference(120f, snapB.yaw())) <= 0.005f,
                "target switch snaps yaw immediately without cross-target blend");
        double fovMid = receiver.blendWorldFov(90.0, t0 + 35_000_000L);
        double fovEnd = receiver.blendWorldFov(90.0, t0 + 60_000_000L);
        check(fovMid > 75.0 && fovMid < 85.0 && Math.abs(fovEnd - 90.0) < 1e-6,
                "target switch blends only FOV over 50ms: mid=" + fovMid + " end=" + fovEnd);

        // Stale A packet from rev 10 must be rejected.
        check(!receiver.accept(1, 10, a1, t0 + 70_000_000L), "stale revision 10 rejected");

        // Rapid A -> B -> A with newer rev 12 succeeds with zero bleed from B or old A.
        var a2 = new SpectatorViewTimeline.WireFrame(
                10, SpectatorViewTimeline.FLAG_URGENT,
                SpectatorViewTimeline.quantizeYaw(-45f), SpectatorViewTimeline.quantizePitch(-5f), 0,
                SpectatorViewTimeline.quantizeYaw(-45f), SpectatorViewTimeline.quantizePitch(-5f), 0,
                SpectatorViewTimeline.quantizeFov(90f), SpectatorViewTimeline.quantizeFov(70f),
                SpectatorViewTimeline.quantizeAspect(16f / 9f));
        check(receiver.accept(1, 12, a2, t0 + 80_000_000L), "target A rev 12 accepted");
        var snapA2 = receiver.sampleAt(1, t0 + 80_000_000L);
        check(Math.abs(SpectatorViewTimeline.degreesDifference(-45f, snapA2.yaw())) <= 0.005f,
                "return to A rev 12 has zero angle bleed");

        // Revision wrap 65535 -> 1 on a fresh receiver (12 -> 65535 is backward on a 16-bit ring).
        var wrapReceiver = new SpectatorViewTimeline.Receiver();
        check(wrapReceiver.accept(1, 65535, a2, t0 + 90_000_000L), "rev 65535 accepted");
        check(!wrapReceiver.accept(1, 65534, a2, t0 + 95_000_000L), "rev 65534 rejected after 65535");
        check(wrapReceiver.accept(1, 1, a2, t0 + 100_000_000L), "rev wrap 65535 -> 1 accepted");
        check(!wrapReceiver.accept(1, 65535, a2, t0 + 105_000_000L), "rev 65535 rejected after wrap to 1");
    }

    private static void testPerFrameCache() {
        var receiver = new SpectatorViewTimeline.Receiver();
        long t0 = 4_000_000_000L;
        var f0 = new SpectatorViewTimeline.WireFrame(
                0, SpectatorViewTimeline.FLAG_URGENT,
                SpectatorViewTimeline.quantizeYaw(0f), SpectatorViewTimeline.quantizePitch(0f), 0,
                SpectatorViewTimeline.quantizeYaw(0f), SpectatorViewTimeline.quantizePitch(0f), 0,
                SpectatorViewTimeline.quantizeFov(90f), SpectatorViewTimeline.quantizeFov(70f),
                SpectatorViewTimeline.quantizeAspect(16f / 9f));
        var f2 = new SpectatorViewTimeline.WireFrame(
                2, SpectatorViewTimeline.FLAG_HAS_PREV,
                SpectatorViewTimeline.quantizeYaw(10f), SpectatorViewTimeline.quantizePitch(0f), 0,
                SpectatorViewTimeline.quantizeYaw(20f), SpectatorViewTimeline.quantizePitch(0f), 0,
                SpectatorViewTimeline.quantizeFov(90f), SpectatorViewTimeline.quantizeFov(70f),
                SpectatorViewTimeline.quantizeAspect(16f / 9f));
        receiver.accept(9, 1, f0, t0);
        receiver.accept(9, 1, f2, t0 + 100_000_000L);
        receiver.beginFrame(t0 + 120_000_000L);
        var s1 = receiver.sampleForFrame(9, t0 + 121_000_000L);
        var s2 = receiver.sampleForFrame(9, t0 + 165_000_000L);
        check(s1.equals(s2), "same render frame returns identical snapshot");
        receiver.beginFrame(t0 + 130_000_000L);
        var s3 = receiver.sampleForFrame(9, t0 + 130_000_000L);
        check(s3.yaw() > s1.yaw(), "next render frame advances timeline");
    }

    private static void testRateLimiter() {
        var normal = new SpectatorFov.RateLimiter();
        for (int tick = 0; tick < 200; tick++) {
            check(normal.allow(tick), "20 pkt/s stream must always pass at tick=" + tick);
        }
        var burst = new SpectatorFov.RateLimiter();
        for (int i = 0; i < 12; i++) {
            check(burst.allow(10), "burst slot " + i + " allowed");
        }
        check(!burst.allow(10), "13th packet in same tick rejected");

        var flood = new SpectatorFov.RateLimiter();
        int rejected = 0;
        for (int tick = 0; tick < 40; tick++) {
            for (int i = 0; i < 5; i++) {
                if (!flood.allow(tick)) rejected++;
            }
        }
        check(rejected > 100, "100 pkt/s flood must be throttled, rejected=" + rejected);
    }

    private static void testU16TickWrapAround() {
        var sender = new SpectatorViewTimeline.Sender();
        var receiver = new SpectatorViewTimeline.Receiver();
        long t0 = 6_000_000_000L;
        int startTick = 65532;
        var f0 = sender.sample(startTick, 90f, 70f, 16f / 9f, 0f, 0f, 0f, false);
        check(f0 != null && receiver.accept(5, 1, f0, t0), "pre-wrap base accepted");
        float prevYaw = 0f;
        int acceptedPairs = 0;
        for (int i = 1; i <= 10; i++) {
            int tick = startTick + i;
            float yaw = i * 4.0f;
            var pkt = sender.sample(tick, 90f, 70f, 16f / 9f, yaw, 0f, 0f, false);
            if (pkt != null) {
                long now = t0 + i * 50_000_000L;
                check(receiver.accept(5, 1, pkt, now), "wrapped pkt accepted at rawTick=" + (tick & 0xFFFF));
                var snap = receiver.sampleAt(5, now);
                check(snap.yaw() >= prevYaw - 0.001f, "wrapped playback monotonic");
                prevYaw = snap.yaw();
                acceptedPairs++;
            }
        }
        check(acceptedPairs == 5, "all 5 wrapped 2-sample packets accepted");
    }
}
