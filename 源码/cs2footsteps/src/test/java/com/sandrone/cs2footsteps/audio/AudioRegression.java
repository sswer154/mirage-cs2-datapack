package com.sandrone.cs2footsteps.audio;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import net.minecraft.world.phys.Vec3;

public final class AudioRegression {
    private record Step(Object player, double priority) implements AudioPriority.Step {}

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    public static void run() {
        var history = new BlastHistory();
        var p = new Vec3(11, 70, -4);
        String indoor = "grenade.explosion_indoor";
        check(!history.duplicate(indoor, p, 4L, 10), "first blast");
        check(history.duplicate("grenade.dry_he_indoor_stone", p.add(.11, 0, 0), null, 309),
                "dry and baked alias of one hit");
        check(!history.duplicate(indoor, p, 4L, 310), "300 ms boundary");
        check(!history.duplicate(indoor, p, 5L, 311), "independent grenade seed");
        check(history.duplicate(indoor, p, 4L, 312), "late duplicate after second grenade");
        check(!history.duplicate(indoor, p.add(.5, 0, 0), null, 312), "adjacent position");
        check(!history.duplicate("grenade.impact_explosion_close", p, null, 312),
                "different blast type");
        check(history.duplicate("grenade.dry_impact", p, null, 313), "impact alias");
        check(BlastHistory.kind("flash.ring") == null && BlastHistory.kind("grenade.pin") == null,
                "unrelated effects remain independent");
        history.clear();
        check(!history.duplicate(indoor, p, 5L, 314), "new world");

        for (String prefix : List.of("grenade.explosion_", "grenade.impact_explosion_")) {
            var names = List.of(prefix + "close", prefix + "far", prefix + "distant");
            for (int i = 0; i < 2; i++) {
                String low = names.get(i), high = names.get(i + 1);
                history.clear();
                double heard = history.duplicate(low, p, null, 10) ? 0 : .025;
                if (!history.duplicate(high, p, null, 11)) heard += .975;
                check(Math.abs(heard - 1) < 1e-6, "both legacy transition gains " + prefix + i);
                check(history.duplicate(low, p, null, 12) && history.duplicate(high, p, null, 13),
                        "duplicates of either layer are suppressed");
                check(history.duplicate(prefix + "indoor", p, null, 14), "indoor alias does not join a pair");
                history.clear();
                check(!history.duplicate(low, p, 1L, 15) && history.duplicate(high, p, 1L, 16)
                        && history.duplicate(high, p, null, 17), "configured mix already contains both layers");
                check(!history.duplicate(high, p, 2L, 18), "distinct authoritative seed still plays");
            }
            history.clear();
            check(!history.duplicate(names.getFirst(), p, null, 20)
                    && history.duplicate(names.getLast(), p, null, 21), "non-adjacent aliases still collapse");
            history.clear();
            check(!history.duplicate(prefix + "indoor", p, null, 22)
                    && history.duplicate(names.getFirst(), p, null, 23), "indoor still has one onset");
        }

        for (double distance : List.of(2.1, 4.0, 5.9, 21.0)) {
            var plan = ExplosionLayers.choose("grenade.dry_he_indoor", distance, 5L, id -> true, 200, 4, 26, 4, 28);
            check(plan.baseGain() == 1 && plan.additions().size() == 1
                    && plan.additions().getFirst().clip().getPath().contains("/he/"), "single indoor band");
            check(ExplosionLayers.reflections("grenade.explosion_indoor", plan.base(), .7) == 0,
                    "no second room response");
        }
        var outside = ExplosionLayers.choose("grenade.dry_he", 4, 5L, id -> true, 200, 4, 26, 4, 28);
        check(outside.baseGain() == .5f && outside.additions().size() == 3
                && ExplosionLayers.reflections("grenade.explosion_close", outside.base(), .7) == .7,
                "outdoor transition preserved");

        double bot = AudioPriority.footstep(false, false, 3);
        double remote = AudioPriority.footstep(false, true, .01);
        double local = AudioPriority.footstep(true, true, .01);
        check(bot < remote && remote < local && local < AudioPriority.BLAST, "strict priority tiers");
        var group = new ArrayList<Step>();
        for (int i = 0; i < 12; i++) {
            var next = new Step(new Object(), bot);
            check(AudioPriority.remoteSlot(group, next) == AudioPriority.FREE, "remote admission");
            group.add(next);
        }
        check(AudioPriority.remoteSlot(group, new Step(new Object(), bot)) == AudioPriority.REJECT, "12 remote limit");
        check(AudioPriority.remoteSlot(group, new Step(new Object(), remote)) >= 0, "player evicts AI");
        check(AudioPriority.remoteSlot(group, new Step(new Object(), local)) == AudioPriority.FREE, "listener exempt");
        var actor = new Object();
        var pair = List.of(new Step(actor, .1), new Step(actor, .2), new Step(new Object(), .01));
        check(AudioPriority.remoteSlot(pair, new Step(actor, .09)) == AudioPriority.REJECT, "2 per actor");
        check(AudioPriority.remoteSlot(pair, new Step(actor, .15)) == 0, "evict only that actor");
        for (int limit : List.of(AudioPriority.MAX_PENDING, AudioPriority.MAX_SOURCES)) {
            var queue = new ArrayList<>(Collections.nCopies(limit, bot));
            queue.set(0, local);
            int slot = AudioPriority.slot(queue, limit, AudioPriority.BLAST, Double::doubleValue);
            check(slot > 0, "burst evicts the weakest sound");
            queue.set(slot, AudioPriority.BLAST);
            check(AudioPriority.next(queue, Double::doubleValue) == slot, "burst decodes first");
            Collections.fill(queue, local);
            check(AudioPriority.slot(queue, limit, remote, Double::doubleValue) == AudioPriority.REJECT,
                    "remote cannot evict local");
        }
        var voice = new Pipeline.Ticket();
        voice.stop();
        check(voice.finished() && !voice.failed(), "silent walk cancels without fallback");
    }
}
