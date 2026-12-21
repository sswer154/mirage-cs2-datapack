package com.sandrone.cs2fairplay;

import com.sandrone.cs2fairplay.SpectatorPlayback.Phase;
import com.sandrone.cs2fairplay.SpectatorRules.Arena;
import com.sandrone.cs2fairplay.SpectatorRules.Seat;
import io.netty.buffer.Unpooled;
import java.util.List;

final class SpectatorRegression {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    static void run() {
        for (var arena : List.of(Arena.CHALLENGE, Arena.EXPEDITION, Arena.RAID, Arena.RAINPORT)) {
            var dead = new Seat(arena, true, false, true);
            var down = new Seat(arena, false, true, false);
            var alive = new Seat(arena, false, false, false);
            check(dead.follows(alive) && !dead.follows(dead) && !dead.follows(down), "only living PvE teammates");
            check(!alive.watching() && !down.watching() && !new Seat(arena, false, true, true).watching(),
                    "downed players retain the rescue view");
            for (var other : Arena.values()) {
                if (other != arena) check(!dead.follows(new Seat(other, false, false, false)), "cross-activity follow");
            }
        }
        check(!SpectatorRules.raid(true, false, false, true).watching(), "registration is not raid entry");
        check(!SpectatorRules.raid(true, true, true, true).watching(), "downed raid member");
        check(SpectatorRules.raid(true, true, false, true).watching(), "eliminated raid member");
        check(!SpectatorRules.rainport(false, false, true).member(), "non-member not in rainport");
        check(!SpectatorRules.rainport(true, true, true).watching(), "downed rainport member");
        check(SpectatorRules.rainport(true, false, true).watching(), "eliminated rainport member");
        check(SpectatorRules.rainport(true, false, false).standing(), "living rainport member");
        check(SpectatorRules.enterCaster(false, true, false) && !SpectatorRules.enterCaster(false, false, false)
                && SpectatorRules.enterCaster(true, false, false), "deathmatch honors caster mode changes");

        var wire = Unpooled.buffer();
        try {
            var roster = new SpectatorFov.Outlines(true, List.of(51, 205));
            SpectatorFov.Outlines.CODEC.encode(wire, roster);
            check(SpectatorFov.Outlines.CODEC.decode(wire).equals(roster), "caster roster survives packet roundtrip");
            var motion = new SpectatorFov.Motion(30, "reload_loop_2", 430, 18);
            var actual = new SpectatorFov.ObservedMotion(51, motion);
            SpectatorFov.ObservedMotion.CODEC.encode(wire, actual);
            check(SpectatorFov.ObservedMotion.CODEC.decode(wire).equals(actual), "multi-stage reload wire timing");
            check(motion.valid() && SpectatorFov.Motion.IDLE.valid() && SpectatorFov.Motion.supported("bolt_scope")
                    && !SpectatorFov.Motion.supported("gun:other") && !SpectatorFov.Motion.supported("reload_../other")
                    && !new SpectatorFov.Motion(5, "reload", 100_000, 6).valid(), "restricted animation inputs");
            var policy = new Cs2FairPlay.Policy(true, true, false, false, false, false, false, true);
            Cs2FairPlay.Policy.CODEC.encode(wire, policy);
            check(Cs2FairPlay.Policy.CODEC.decode(wire).equals(policy), "PvE permission bit roundtrip");
        } finally {
            wire.release();
        }
        var stride = new SpectatorPlayback.Stride();
        check(stride.advance(true, true, 1, 0, .3f, .6f) == Phase.START, "run start");
        check(stride.advance(true, true, 1, 300_000_000L, .3f, .6f) == Phase.RUN, "run loop");
        stride.advance(true, true, 2, 350_000_000L, .3f, .6f);
        check(Math.abs(stride.seconds(.8f) - .4f) < .001, "movement follows stride");
        check(stride.advance(true, false, 2, 400_000_000L, .3f, .6f) == Phase.HOLD, "airborne");
        check(stride.advance(false, true, 2, 500_000_000L, .3f, .6f) == Phase.END, "run end");
        check(stride.advance(false, true, 2, 1_100_000_000L, .3f, .6f) == Phase.IDLE, "restored idle");
        check(SpectatorPlayback.crossed(-.001f, 0, 0) && SpectatorPlayback.crossed(.1f, .3f, .2)
                && !SpectatorPlayback.crossed(.3f, .3f, .2) && !SpectatorPlayback.crossed(.3f, .2f, .25),
                "sound cues play once even with skipped and repeated render passes");
        check(Math.abs(SpectatorPlayback.sampleTime(330, 50_000_000L, 2) - .38f) < .001
                && SpectatorPlayback.sampleTime(2100, 80_000_000L, 2) == 2, "clip time and clamp");
        check(SpectatorFov.Observed.TYPE.id().toString().equals("cs2fairplay:observed_view_v2")
                && SpectatorFov.Action.TYPE.id().toString().equals("cs2fairplay:observed_action_v1"),
                "optional spectator payload ids");
        System.out.println("SpectatorRegression passed (PvE roster, caster mode, pose sync, sound and sprint)");
    }
}
