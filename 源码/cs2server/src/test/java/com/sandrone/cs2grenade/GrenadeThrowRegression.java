package com.sandrone.cs2grenade;

import com.google.gson.JsonParser;
import com.sandrone.cs2grenade.GrenadeThrowAuthority.ReleaseKind;
import com.sandrone.cs2grenade.GrenadeThrowAuthority.TickKind;
import com.sandrone.cs2grenade.GrenadeThrowPayload.Action;
import com.sandrone.cs2grenade.GrenadeThrowPayload.ThrowStrength;
import io.netty.buffer.Unpooled;
import java.util.Set;
import net.minecraft.resources.ResourceLocation;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

public final class GrenadeThrowRegression {
    private static int checks;

    private static void check(boolean ok, String message) {
        checks++;
        if (!ok) {
            throw new AssertionError(message);
        }
    }

    private static void checkClose(double actual, double expected, String message) {
        check(Math.abs(actual - expected) < 1e-9, message + " actual=" + actual + " expected=" + expected);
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

    private static void jsonAndSpeedChecks() {
        var id = ResourceLocation.fromNamespaceAndPath("cs2", "he");
        var defaults = GrenadeType.fromJson(id, JsonParser.parseString("{\"speed\":2.0}").getAsJsonObject());
        checkClose(defaults.speedHighScale(), 1.0, "default high scale");
        checkClose(defaults.speedMidScale(), 0.72, "default mid scale");
        checkClose(defaults.speedLowScale(), 0.45, "default low scale");
        checkClose(GrenadeManager.throwSpeed(defaults, ThrowStrength.HIGH), 2.0, "high throwSpeed");
        checkClose(GrenadeManager.throwSpeed(defaults, ThrowStrength.MID), 1.44, "mid throwSpeed");
        checkClose(GrenadeManager.throwSpeed(defaults, ThrowStrength.LOW), 0.9, "low throwSpeed");
        checkClose(GrenadeManager.throwSpeed(defaults, false), 2.0, "legacy high throwSpeed");
        checkClose(GrenadeManager.throwSpeed(defaults, true), 0.9, "legacy low throwSpeed");

        var custom = GrenadeType.fromJson(id, JsonParser.parseString(
                "{\"speed\":2.0,\"speed_high_scale\":1.05,\"speed_mid_scale\":0.70,\"speed_low_scale\":0.40}")
                .getAsJsonObject());
        checkClose(GrenadeManager.throwSpeed(custom, ThrowStrength.HIGH), 2.1, "custom high");
        checkClose(GrenadeManager.throwSpeed(custom, ThrowStrength.MID), 1.4, "custom mid");
        checkClose(GrenadeManager.throwSpeed(custom, ThrowStrength.LOW), 0.8, "custom low");

        var invalid = GrenadeType.fromJson(id, JsonParser.parseString(
                "{\"speed\":2.0,\"speed_high_scale\":0,\"speed_mid_scale\":-0.5,\"speed_low_scale\":0}")
                .getAsJsonObject());
        checkClose(invalid.speedHighScale(), 1.0, "zero high fallback");
        checkClose(invalid.speedMidScale(), 0.72, "negative mid fallback");
        checkClose(invalid.speedLowScale(), 0.45, "zero low fallback");
    }

    private static void authorityChecks() {
        Object raidA = new Object();
        Object raidB = new Object();

        // Hold past 6 ticks -> THROW_NOW for all three strengths.
        for (ThrowStrength strength : ThrowStrength.values()) {
            var start = GrenadeThrowAuthority.tryStart(null, false, true, 100, null, 1, 5, "he", null);
            check(start.accepted() && start.pin() != null, "start accepted " + strength);
            check(start.pin().minReadyTick == 106, "minReadyTick = now + 6");
            var res = GrenadeThrowAuthority.handleRelease(start.pin(), true, 106, 1, 5, "he", null, strength);
            check(res.kind() == ReleaseKind.THROW_NOW && res.strength() == strength, "throw now " + strength);
        }

        // Fast tap released at +1 queues and throws on exact minReadyTick (+6).
        var tap = GrenadeThrowAuthority.tryStart(null, false, true, 200, null, 2, 4, "smoke", null);
        check(tap.accepted(), "tap start");
        var queued = GrenadeThrowAuthority.handleRelease(tap.pin(), true, 201, 2, 4, "smoke", null, ThrowStrength.MID);
        check(queued.kind() == ReleaseKind.QUEUED, "fast tap queued");
        check(GrenadeThrowAuthority.handleRelease(tap.pin(), true, 202, 2, 4, "smoke", null, ThrowStrength.LOW).kind() == ReleaseKind.IGNORE,
                "duplicate release ignored");
        check(GrenadeThrowAuthority.tryStart(tap.pin(), false, true, 202, null, 3, 4, "smoke", null).accepted() == false,
                "duplicate PIN_START while queued rejected");
        check(GrenadeThrowAuthority.tickPin(tap.pin(), true, 205, 4, "smoke", null).kind() == TickKind.KEEP, "keep before ready");
        var auto = GrenadeThrowAuthority.tickPin(tap.pin(), true, 206, 4, "smoke", null);
        check(auto.kind() == TickKind.THROW && auto.strength() == ThrowStrength.MID, "auto throw at +6");

        // Draw cooldown latency tolerance (within 2 ticks accepted, >2 ticks rejected).
        check(!GrenadeThrowAuthority.tryStart(null, false, true, 7, 10, 4, 4, "flash", null).accepted(), "3 ticks early rejected");
        var earlyOk = GrenadeThrowAuthority.tryStart(null, false, true, 8, 10, 4, 4, "flash", null);
        check(earlyOk.accepted() && earlyOk.pin().minReadyTick == 16, "2 ticks early uses drawReady + 6");
        check(!GrenadeThrowAuthority.tryStart(null, true, true, 20, null, 5, 4, "flash", null).accepted(), "legacy pending blocks");

        // Stale seq ignored; matching cancel accepted.
        var active = GrenadeThrowAuthority.tryStart(null, false, true, 300, null, 10, 5, "fire", raidA).pin();
        check(GrenadeThrowAuthority.handleRelease(active, true, 310, 9, 5, "fire", raidA, ThrowStrength.LOW).kind() == ReleaseKind.IGNORE,
                "stale release ignored");
        check(!GrenadeThrowAuthority.matchesCancel(active, 9), "stale cancel ignored");
        check(GrenadeThrowAuthority.matchesCancel(active, 10), "matching cancel accepted");

        // Invalid release cancels; tickPin cancels on slot/util/scope/eligible change.
        check(GrenadeThrowAuthority.handleRelease(active, true, 310, 10, 6, "fire", raidA, ThrowStrength.HIGH).kind() == ReleaseKind.INVALID_CANCEL,
                "wrong slot release cancels");
        check(GrenadeThrowAuthority.tickPin(active, true, 310, 6, "fire", raidA).kind() == TickKind.CANCEL, "slot change cancels");
        check(GrenadeThrowAuthority.tickPin(active, true, 310, 5, "he", raidA).kind() == TickKind.CANCEL, "util change cancels");
        check(GrenadeThrowAuthority.tickPin(active, true, 310, 5, "fire", raidB).kind() == TickKind.CANCEL, "raid scope change cancels");
        check(GrenadeThrowAuthority.tickPin(active, false, 310, 5, "fire", raidA).kind() == TickKind.CANCEL, "ineligible cancels");

        check(GrenadeThrowAuthority.fresh(1, null), "initial sequence");
        check(!GrenadeThrowAuthority.fresh(0, null), "zero start ignored");
        check(!GrenadeThrowAuthority.fresh(10, 10), "complete repeated press ignored");
        check(!GrenadeThrowAuthority.fresh(8, 10), "expired press ignored");
        check(GrenadeThrowAuthority.fresh(12, 10), "cancelled or lost press can be skipped");
        check(GrenadeThrowAuthority.fresh(1, Integer.MAX_VALUE), "sequence wraps to positive one");
        check(!GrenadeThrowAuthority.fresh(Integer.MAX_VALUE, 1), "old cycle ignored");

        // Downed tags & world interact window.
        check(!GrenadeThrowAuthority.isDowned(Set.of("cs2_icebreaker")), "not downed");
        check(GrenadeThrowAuthority.isDowned(Set.of("cs2_raid_down")), "raid down");
        check(GrenadeThrowAuthority.isDowned(Set.of("cs2_rainport_down")), "rainport down");
        check(GrenadeThrowAuthority.isDowned(Set.of("cs2_hunt_down")), "hunt down");
        check(!GrenadeThrowAuthority.worldInteractRecent(null, 50), "null interact");
        check(GrenadeThrowAuthority.worldInteractRecent(50, 50), "same tick interact");
        check(GrenadeThrowAuthority.worldInteractRecent(50, 51), "1 tick interact");
        check(!GrenadeThrowAuthority.worldInteractRecent(50, 52), "2 ticks expired");
        check(!GrenadeThrowAuthority.worldInteractRecent(51, 50), "negative delta");
    }

    private static ClassNode readClass(Class<?> type) throws java.io.IOException {
        var node = new ClassNode();
        try (var stream = type.getResourceAsStream(type.getSimpleName() + ".class")) {
            new ClassReader(stream).accept(node, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        }
        return node;
    }

    private static void blastChecks() throws java.io.IOException {
        // ServerLevel and connected players require a live server. Check the compiled packet path and
        // the actual arguments passed to DamageSource, including the raid overload with an origin.
        var burst = readClass(GrenadeAudio.class).methods.stream()
                .filter(m -> m.name.equals("burst")).findFirst().orElseThrow();
        int sends = 0;
        for (var op : burst.instructions) {
            if (!(op instanceof MethodInsnNode call)) continue;
            check(!call.name.equals("playSound"), "no global broadcast from the listener loop");
            if (call.name.equals("send") && call.owner.endsWith("ServerGamePacketListenerImpl")) sends++;
        }
        check(sends == 1, "one direct packet send per audible listener");
        int constructors = 0;
        for (var method : readClass(GrenadeExplosionDamageSource.class).methods) {
            for (var op : method.instructions) {
                if (!(op instanceof MethodInsnNode call) || !call.name.equals("<init>")
                        || !call.owner.equals("net/minecraft/world/damagesource/DamageSource")) continue;
                var cause = call.getPrevious();
                if (call.desc.contains("Vec3")) cause = cause.getPrevious();
                for (var arg : java.util.List.of(cause, cause.getPrevious())) {
                    check(arg instanceof VarInsnNode load && load.getOpcode() == Opcodes.ALOAD && load.var == 2,
                            "same thrower for direct and causing entity");
                }
                constructors++;
            }
        }
        check(constructors == 2, "both HE paths tested");
        for (int tick = 0; tick <= 140; ++tick) {
            check(!GrenadeManager.canSpreadFire(0, tick), "extinguished fire cannot restart at " + tick);
            check(GrenadeManager.canSpreadFire(1, tick) == (tick >= 20), "surviving fire keeps its cadence");
        }
    }

    public static void main(String[] args) throws java.io.IOException {
        codecChecks();
        jsonAndSpeedChecks();
        authorityChecks();
        blastChecks();
        System.out.println("GrenadeThrowRegression passed " + checks);
    }
}
