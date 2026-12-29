package com.sandrone.cs2footsteps;

import com.sandrone.cs2footsteps.GrenadeThrowInput.Decision;
import com.sandrone.cs2footsteps.GrenadeThrowPayload.Action;
import com.sandrone.cs2footsteps.GrenadeThrowPayload.ThrowStrength;
import io.netty.buffer.Unpooled;

public final class GrenadeThrowClientRegression {
    private static int checks;

    private static void check(boolean ok, String message) {
        checks++;
        if (!ok) {
            throw new AssertionError(message);
        }
    }

    private static void expectInvalid(byte[] bytes, String label) {
        var buf = Unpooled.wrappedBuffer(bytes);
        try {
            GrenadeThrowPayload.CODEC.decode(buf);
            throw new AssertionError("expected invalid payload: " + label);
        } catch (IllegalArgumentException expected) {
            checks++;
        } finally {
            buf.release();
        }
    }

    private static void codecChecks() {
        for (Action action : Action.values()) {
            for (ThrowStrength strength : ThrowStrength.values()) {
                var original = new GrenadeThrowPayload(action, 42, 7, strength);
                var buf = Unpooled.buffer();
                try {
                    GrenadeThrowPayload.CODEC.encode(buf, original);
                    var decoded = GrenadeThrowPayload.CODEC.decode(buf);
                    check(original.equals(decoded), "round-trip " + action + " " + strength);
                    check(!buf.isReadable(), "no trailing bytes");
                } finally {
                    buf.release();
                }
            }
        }
        var sample = Unpooled.buffer();
        try {
            GrenadeThrowPayload.CODEC.encode(sample, new GrenadeThrowPayload(Action.PIN_START, 129, 4, ThrowStrength.MID));
            byte[] raw = new byte[sample.readableBytes()];
            sample.readBytes(raw);
            StringBuilder hex = new StringBuilder();
            for (byte b : raw) {
                hex.append(String.format("%02x", b));
            }
            System.out.println("throw_v1_sample=" + hex);
        } finally {
            sample.release();
        }
        expectInvalid(new byte[]{9, 1, 0, 0}, "action out of range");
        expectInvalid(new byte[]{0, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, 0x0F, 0, 0}, "negative seq");
        expectInvalid(new byte[]{0, 1, 9, 0}, "slot > 8");
        expectInvalid(new byte[]{0, 1, 0, 3}, "strength out of range");
    }

    private static void assertDecision(Decision d, Action action, ThrowStrength strength, String label) {
        check(d != null && d.action() == action && d.strength() == strength,
                label + " got=" + d);
    }

    private static void stateMachineChecks() {
        // LMB hold and release -> HIGH
        var in = new GrenadeThrowInput();
        assertDecision(in.tick(true, false, 4, "he|0", true, false, false), Action.PIN_START, ThrowStrength.HIGH, "lmb start");
        check(in.isPinned() && in.currentStrength() == ThrowStrength.HIGH, "lmb pinned high");
        check(in.tick(true, false, 4, "he|0", true, false, false) == null, "lmb hold");
        assertDecision(in.tick(true, false, 4, "he|0", false, false, false), Action.RELEASE, ThrowStrength.HIGH, "lmb release");
        check(!in.isPinned(), "lmb released idle");

        // RMB unauthorized (door/chest) stays idle; authorized pins LOW
        check(in.tick(true, false, 4, "he|0", false, true, false) == null && !in.isPinned(), "rmb unauthorized ignored");
        assertDecision(in.tick(true, false, 4, "he|0", false, true, true), Action.PIN_START, ThrowStrength.LOW, "rmb auth start");
        assertDecision(in.tick(true, false, 4, "he|0", false, false, false), Action.RELEASE, ThrowStrength.LOW, "rmb release");

        // Simultaneous LMB+RMB -> MID
        assertDecision(in.tick(true, false, 5, "smoke|0", true, true, false), Action.PIN_START, ThrowStrength.MID, "both start");
        assertDecision(in.tick(true, false, 5, "smoke|0", false, false, false), Action.RELEASE, ThrowStrength.MID, "both release");

        // Staggered press & staggered release within 3-tick grace -> MID
        assertDecision(in.tick(true, false, 5, "smoke|0", true, false, false), Action.PIN_START, ThrowStrength.HIGH, "stag start");
        check(in.tick(true, false, 5, "smoke|0", true, true, false) == null, "stag enter mid");
        check(in.currentStrength() == ThrowStrength.MID, "stag strength mid");
        check(in.tick(true, false, 5, "smoke|0", false, true, true) == null && in.currentStrength() == ThrowStrength.MID, "grace tick 1");
        check(in.tick(true, false, 5, "smoke|0", false, true, true) == null && in.currentStrength() == ThrowStrength.MID, "grace tick 2");
        assertDecision(in.tick(true, false, 5, "smoke|0", false, false, false), Action.RELEASE, ThrowStrength.MID, "stag release mid");

        // Mid-throw revert to HIGH when keeping LMB held past grace
        assertDecision(in.tick(true, false, 5, "flash|0", true, true, true), Action.PIN_START, ThrowStrength.MID, "revertH start");
        check(in.tick(true, false, 5, "flash|0", true, false, false) == null && in.currentStrength() == ThrowStrength.MID, "revertH g0");
        check(in.tick(true, false, 5, "flash|0", true, false, false) == null && in.currentStrength() == ThrowStrength.MID, "revertH g1");
        check(in.tick(true, false, 5, "flash|0", true, false, false) == null && in.currentStrength() == ThrowStrength.MID, "revertH g2");
        check(in.tick(true, false, 5, "flash|0", true, false, false) == null && in.currentStrength() == ThrowStrength.HIGH, "revertH switched high");
        assertDecision(in.tick(true, false, 5, "flash|0", false, false, false), Action.RELEASE, ThrowStrength.HIGH, "revertH release high");

        // Mid-throw revert to LOW when keeping RMB held past grace
        assertDecision(in.tick(true, false, 5, "flash|0", true, true, true), Action.PIN_START, ThrowStrength.MID, "revertL start");
        check(in.tick(true, false, 5, "flash|0", false, true, true) == null && in.currentStrength() == ThrowStrength.MID, "revertL g0");
        check(in.tick(true, false, 5, "flash|0", false, true, true) == null && in.currentStrength() == ThrowStrength.MID, "revertL g1");
        check(in.tick(true, false, 5, "flash|0", false, true, true) == null && in.currentStrength() == ThrowStrength.MID, "revertL g2");
        check(in.tick(true, false, 5, "flash|0", false, true, true) == null && in.currentStrength() == ThrowStrength.LOW, "revertL switched low");
        assertDecision(in.tick(true, false, 5, "flash|0", false, false, false), Action.RELEASE, ThrowStrength.LOW, "revertL release low");

        // Fast 1-tick taps
        assertDecision(in.tick(true, false, 6, "he|0", true, false, false), Action.PIN_START, ThrowStrength.HIGH, "tapH start");
        assertDecision(in.tick(true, false, 6, "he|0", false, false, false), Action.RELEASE, ThrowStrength.HIGH, "tapH rel");
        assertDecision(in.tick(true, false, 6, "he|0", false, true, true), Action.PIN_START, ThrowStrength.LOW, "tapL start");
        assertDecision(in.tick(true, false, 6, "he|0", false, false, false), Action.RELEASE, ThrowStrength.LOW, "tapL rel");
        assertDecision(in.tick(true, false, 6, "he|0", true, true, true), Action.PIN_START, ThrowStrength.MID, "tapM start");
        assertDecision(in.tick(true, false, 6, "he|0", false, false, false), Action.RELEASE, ThrowStrength.MID, "tapM rel");

        // Hold across draw cooldown seamlessly pins when cooldown clears
        check(in.tick(true, true, 6, "fire|0", true, false, false) == null && !in.isPinned(), "cooldown waits");
        assertDecision(in.tick(true, false, 6, "fire|0", true, false, false), Action.PIN_START, ThrowStrength.HIGH, "cooldown clears pins");
        // Slot change cancels and sets waitForRelease
        assertDecision(in.tick(true, false, 7, "fire|0", true, false, false), Action.CANCEL, ThrowStrength.HIGH, "slot change cancel");
        check(in.tick(true, false, 6, "fire|0", true, false, false) == null && !in.isPinned(), "waitForRelease blocks repin");
        check(in.tick(true, false, 6, "fire|0", false, false, false) == null, "release clears wait");

        // Item change and screen open cancel
        assertDecision(in.tick(true, false, 6, "fire|0", true, false, false), Action.PIN_START, ThrowStrength.HIGH, "repin item");
        assertDecision(in.tick(true, false, 6, "he|0", true, false, false), Action.CANCEL, ThrowStrength.HIGH, "item change cancel");
        check(in.tick(true, false, 6, "he|0", false, false, false) == null, "item clear wait");
        assertDecision(in.tick(true, false, 6, "he|0", true, false, false), Action.PIN_START, ThrowStrength.HIGH, "repin screen");
        assertDecision(in.tick(false, false, 6, "he|0", true, false, false), Action.CANCEL, ThrowStrength.HIGH, "ineligible cancel");
        check(in.tick(true, false, 6, "he|0", true, false, false) == null && !in.isPinned(), "ineligible waitForRelease");
        check(in.tick(true, false, 6, "he|0", false, false, false) == null, "ineligible clear wait");

        // Server cancel matching vs stale seq
        var start = in.tick(true, false, 6, "he|0", true, false, false);
        check(start != null && start.action() == Action.PIN_START, "server cancel setup");
        in.onServerCancel(start.seq() - 1, true);
        check(in.isPinned(), "stale server cancel ignored");
        in.onServerCancel(start.seq(), true);
        check(!in.isPinned(), "matching server cancel clears");
        check(in.tick(true, false, 6, "he|0", true, false, false) == null && !in.isPinned(), "server cancel waitForRelease");
        check(in.tick(true, false, 6, "he|0", false, false, false) == null, "server cancel clear wait");

        // Minimal HUD labels
        check("高抛".equals(GrenadeThrowInput.hudLabel(ThrowStrength.HIGH)), "label high");
        check("中抛".equals(GrenadeThrowInput.hudLabel(ThrowStrength.MID)), "label mid");
        check("低抛".equals(GrenadeThrowInput.hudLabel(ThrowStrength.LOW)), "label low");
    }

    private static void sampledInputChecks() {
        for (String util : new String[] {"repair_kit", "surgery_kit", "golden_star", ""}) {
            check(!GrenadeThrowInput.grenadeUtil(util), "non-throwable " + util);
        }
        check(GrenadeThrowInput.grenadeUtil("teargas") && GrenadeThrowInput.grenadeUtil("cs2:he"),
                "raid and namespaced grenade");
        for (var strength : ThrowStrength.values()) {
            var input = new GrenadeThrowInput();
            var sent = new java.util.ArrayList<Decision>();
            if (strength != ThrowStrength.LOW) input.press(5, "he|0", true);
            if (strength != ThrowStrength.HIGH) input.press(5, "he|0", false);
            input.sample(true, false, 5, "he|0", false, false, false, sent::add);
            check(sent.size() == 2 && sent.get(0).seq() == sent.get(1).seq(), "single-tick tap");
            assertDecision(sent.get(0), Action.PIN_START, strength, "single-tick press");
            assertDecision(sent.get(1), Action.RELEASE, strength, "single-tick release");
            input.sample(false, false, 5, "he|0", false, false, false, sent::add);
            assertDecision(sent.get(2), Action.CANCEL, strength, "opening menu during queued tap");
            input.sample(false, false, 5, "he|0", false, false, false, sent::add);
            check(sent.size() == 3, "cancel queued tap only once");
        }

        var input = new GrenadeThrowInput();
        var sent = new java.util.ArrayList<Decision>();
        input.sample(false, false, 0, null, true, false, false, sent::add);
        input.press(4, "smoke|0", true);
        input.sample(true, false, 4, "smoke|0", true, false, false, sent::add);
        input.sample(true, false, 4, "smoke|0", false, false, false, sent::add);
        check(sent.isEmpty(), "holding fire while switching to grenade never starts a pin");
        input.press(4, "smoke|0", true);
        input.sample(true, false, 5, "smoke|0", false, false, false, sent::add);
        check(sent.isEmpty(), "slot change invalidates buffered press");
        input.press(5, "smoke|0", true);
        input.reset();
        input.sample(true, false, 5, "smoke|0", false, false, false, sent::add);
        check(sent.isEmpty(), "unload forgets buffered clicks");

        input.press(5, "smoke|0", true);
        input.sample(true, false, 5, "smoke|0", true, false, false, sent::add);
        input.press(5, "smoke|0", false);
        input.sample(true, false, 5, "smoke|0", true, false, false, sent::add);
        input.sample(true, false, 5, "smoke|0", false, false, false, sent::add);
        assertDecision(sent.get(1), Action.RELEASE, ThrowStrength.MID, "tap second button while holding");
        for (int i = 0; i < 10; i++) input.sample(true, false, 5, "smoke|0", false, false, false, sent::add);
        input.sample(false, false, 5, null, false, false, false, sent::add);
        check(sent.size() == 2, "no late cancel after queue expires");

        input.reset();
        sent.clear();
        for (int i = 0; i < 2; i++) {
            input.press(5, "smoke|0", true);
            input.sample(true, false, 5, "smoke|0", false, false, false, sent::add);
        }
        check(sent.size() == 4, "two taps captured");
        input.onServerCancel(sent.get(2).seq(), false);
        input.sample(false, false, 5, "smoke|0", false, false, false, sent::add);
        check(sent.size() == 5 && sent.get(4).action() == Action.CANCEL
                && sent.get(4).seq() == sent.get(0).seq(), "menu still cancels first queued throw");

        input.reset();
        sent.clear();
        for (int i = 0; i < 12; i++) input.sample(true, false, 5, "smoke|0", true, false, false, sent::add);
        input.sample(true, false, 5, "smoke|0", false, false, false, sent::add);
        input.sample(false, false, 5, null, false, false, false, sent::add);
        check(sent.size() == 2 && sent.get(1).action() == Action.RELEASE, "no cancel after held throw");
    }

    public static void main(String[] args) {
        codecChecks();
        sampledInputChecks();
        stateMachineChecks();
        System.out.println("GrenadeThrowClientRegression passed " + checks);
    }
}
