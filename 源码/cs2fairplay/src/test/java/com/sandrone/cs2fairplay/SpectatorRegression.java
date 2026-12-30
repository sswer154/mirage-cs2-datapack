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
        var portViewer = SpectatorRules.terminal(true, true, true);
        check(!SpectatorRules.terminal(true, false, true).member(), "terminal lobby");
        check(portViewer.follows(SpectatorRules.terminal(true, true, false)), "terminal survivors");
        check(!portViewer.follows(SpectatorRules.raid(true, true, false, false)), "cross-campaign camera");
        check(!SpectatorRules.raid(true, true, false, true).follows(SpectatorRules.terminal(true, true, false)), "icebreaker isolation");
        check(ServerFootsteps.botScope(java.util.Set.of("cs2_terminal", "cs2_raid_bot")) == ServerFootsteps.Scope.TERMINAL
                && !ServerFootsteps.listenerAllowed(ServerFootsteps.Scope.TERMINAL, ServerFootsteps.Scope.RAID, false),
                "separate terminal footsteps");
        check(!SpectatorRules.raid(true, false, false, true).watching(), "registration is not raid entry");
        check(!SpectatorRules.raid(true, true, true, true).watching(), "downed raid member");
        check(SpectatorRules.raid(true, true, false, true).watching(), "eliminated raid member");
        check(!SpectatorRules.rainport(false, false, true).member(), "non-member not in rainport");
        check(!SpectatorRules.rainport(true, true, true).watching(), "downed rainport member");
        check(SpectatorRules.rainport(true, false, true).watching(), "eliminated rainport member");
        check(SpectatorRules.rainport(true, false, false).standing(), "living rainport member");
        check(SpectatorRules.enterCaster(true, false), "new caster enters spectator");
        check(!SpectatorRules.enterCaster(true, true), "already spectating on entry");
        check(!SpectatorRules.enterCaster(false, false), "respect manual mode in bomb and deathmatch");
        check(!SpectatorRules.enterCaster(false, true), "no reinitialization when returning to spectator");
        // Cast failure reason disambiguation (#1266)
        check(SpectatorRules.castReadyFailure(false, false, "0.7.19", null, false).contains("未安装"), "missing mod");
        check(SpectatorRules.castReadyFailure(true, false, "0.7.19", null, false).contains("0.7.19"), "version mismatch");
        String restrictedReason = SpectatorRules.castReadyFailure(
                true, true, "0.7.19", "正式赛禁用的模组 xaerominimap", false);
        check(restrictedReason.contains("xaerominimap") && !restrictedReason.contains("版本"), "restricted mod beats channel");
        check(SpectatorRules.castReadyFailure(true, true, "0.7.19", null, false).contains("观战通道"), "missing watch channel");
        check(SpectatorRules.castReadyFailure(true, true, "0.7.19", null, true) == null, "ready viewer has no failure");
        check(SpectatorRules.castFollowFailure(false, false, null, true, false, true, true, false, false).contains("旁观"),
                "non-spectator");
        check(SpectatorRules.castFollowFailure(false, true, null, true, false, true, true, false, false).contains("解说席位"),
                "non-caster");
        check(SpectatorRules.castFollowFailure(true, true, "正式赛禁用的模组 xaerominimap", true, false, true, true, false, false)
                .equals("无法附身：正式赛禁用的模组 xaerominimap"), "admission reason forwarded");
        check(SpectatorRules.castFollowFailure(true, true, null, false, false, true, true, false, false).contains("比赛进行阶段"),
                "not in follow phase");
        check(SpectatorRules.castFollowFailure(true, true, null, true, true, true, true, false, false).contains("自己"),
                "same target");
        check(SpectatorRules.castFollowFailure(true, true, null, true, false, false, false, false, false).contains("参赛者"),
                "non-participant");
        check(SpectatorRules.castFollowFailure(true, true, null, true, false, true, true, true, false).contains("其他活动"),
                "arena mismatch");
        check(SpectatorRules.castFollowFailure(true, true, null, true, false, true, true, false, true).contains("只有解说席位"),
                "non-caster pvp");
        check(SpectatorRules.castFollowFailure(true, true, null, true, false, true, false, false, false).contains("阵亡或倒地"),
                "dead or downed target");
        // Competitive HUD suppression while casting PvE (#1262)
        check(SpectatorRules.suppressesCompetitiveHud(true, Arena.NONE, false, true),
                "suppress stale bomb state 7 HUD during PvE");
        check(SpectatorRules.suppressesCompetitiveHud(true, Arena.RAID, true, true),
                "suppress competitive HUD while explicitly following PvE");
        check(!SpectatorRules.suppressesCompetitiveHud(true, Arena.NONE, true, true),
                "keep competitive HUD when casting an active competitive match");
        check(!SpectatorRules.suppressesCompetitiveHud(false, Arena.RAID, false, true),
                "non-caster does not carry PvE cast suppression");

        var wire = Unpooled.buffer();
        try {
            var roster = new SpectatorFov.Outlines(true, List.of(51, 205));
            SpectatorFov.Outlines.CODEC.encode(wire, roster);
            check(SpectatorFov.Outlines.CODEC.decode(wire).equals(roster), "caster roster survives packet roundtrip");
            var motion = new SpectatorFov.Motion(30, "reload_loop_2", 430, 18);
            var actual = new SpectatorFov.ObservedMotion(51, 65535, motion);
            SpectatorFov.ObservedMotion.CODEC.encode(wire, actual);
            check(SpectatorFov.ObservedMotion.CODEC.decode(wire).equals(actual), "multi-stage reload wire timing");
            var later = new SpectatorFov.Motion(30, "reload_loop_2", 480, 18);
            check(!later.shouldPublish(motion, 1) && later.shouldPublish(motion, 2)
                    && SpectatorFov.Motion.IDLE.shouldPublish(later, 1)
                    && motion.shouldPublish(later, 1), "coalesce clip clock only, preserve stop/restart");
            for (int rev : new int[]{1, 15, 16, 2048, 65535}) {
                var action = new SpectatorFov.Action(51, rev, SpectatorFov.ACTION_FIRE);
                SpectatorFov.Action.CODEC.encode(wire, action);
                check(wire.readableBytes() == (rev < 16 ? 2 : rev < 2048 ? 3 : 4), "compact action size");
                check(SpectatorFov.Action.CODEC.decode(wire).equals(action), "action binding roundtrip");
            }
            check(motion.valid() && SpectatorFov.Motion.IDLE.valid() && SpectatorFov.Motion.supported("bolt_scope")
                    && SpectatorFov.Motion.supported("tactical_reload")
                    && SpectatorFov.Motion.supported("empty_reload")
                    && SpectatorFov.Motion.supported("put_away")
                    && SpectatorFov.Motion.supported("chamber")
                    && !SpectatorFov.Motion.supported("gun:other") && !SpectatorFov.Motion.supported("reload_../other")
                    && !new SpectatorFov.Motion(5, "reload", 100_000, 6).valid(), "restricted animation inputs");
            var observedRules = new ChallengeGuns.ObservedUpdate(42, new ChallengeGunRules(2, 1, 3, 2));
            ChallengeGuns.ObservedUpdate.CODEC.encode(wire, observedRules);
            check(ChallengeGuns.ObservedUpdate.CODEC.decode(wire).equals(observedRules),
                    "observed gun buff packet roundtrip");
            check(observedRules.rules().reloadScale() > 1f && observedRules.rules().rateScale() > 1f,
                    "gun buff scales reflect reload and fire-rate perks");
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
        // When remote walkDistance stops advancing, RUN falls back to elapsed time instead of freezing at frame 0.
        var stalled = new SpectatorPlayback.Stride();
        stalled.advance(true, true, 0, 0, 0f, 0f);
        stalled.advance(true, true, 0, 400_000_000L, 0f, 0f);
        check(stalled.seconds(.8f) > .39f, "stalled walkDistance still advances sprint cycle");
        check(stride.advance(true, false, 2, 400_000_000L, .3f, .6f) == Phase.HOLD, "airborne");
        check(stride.advance(false, true, 2, 500_000_000L, .3f, .6f) == Phase.END, "run end");
        check(stride.advance(false, true, 2, 1_100_000_000L, .3f, .6f) == Phase.IDLE, "restored idle");
        var sight = new SpectatorPlayback.SightSwitch();
        check(!sight.switchTo("scope_a", 0, 0L) && sight.progress(0L) == 1f, "initial scope snaps cleanly");
        check(sight.switchTo("scope_a", 1, 100_000_000L), "zoom change starts transition");
        float mid = sight.progress(230_000_000L);
        check(mid > 0f && mid < 1f && sight.progress(400_000_000L) == 1f, "zoom ease curve finishes at 1");
        check(!sight.switchTo("scope_b", 0, 500_000_000L) && sight.progress(500_000_000L) == 1f,
                "changing scope resets zoom transition");
        check(SpectatorPlayback.crossed(-.001f, 0, 0) && SpectatorPlayback.crossed(.1f, .3f, .2)
                && !SpectatorPlayback.crossed(.3f, .3f, .2) && !SpectatorPlayback.crossed(.3f, .2f, .25),
                "sound cues play once even with skipped and repeated render passes");
        check(Math.abs(SpectatorPlayback.sampleTime(330, 50_000_000L, 2) - .38f) < .001
                && Math.abs(SpectatorPlayback.sampleTime(330, 50_000_000L, 2, 1.5f) - .405f) < .001
                && SpectatorPlayback.sampleTime(2100, 80_000_000L, 2) == 2, "clip time, speed and clamp");
        // Reload animation speed helper (#1227)
        check(ChallengeGunRules.isReloadAnimation("reload_empty")
                && ChallengeGunRules.isReloadAnimation("RELOAD_TACTICAL")
                && !ChallengeGunRules.isReloadAnimation("draw")
                && !ChallengeGunRules.isReloadAnimation(null), "reload animation detection");
        check(ChallengeGunRules.scaleAnimationDelta(10_000_000L, 1f) == 10_000_000L
                && ChallengeGunRules.extraAnimationDelta(10_000_000L, 1f) == 0L
                && ChallengeGunRules.scaleAnimationDelta(10_000_000L, 1.48f) == 14_800_000L
                && ChallengeGunRules.extraAnimationDelta(10_000_000L, 1.48f) == 4_800_000L
                && ChallengeGunRules.scaleAnimationDelta(-5L, 1.48f) == -5L, "reload delta scaling");
        // Multi-frame actionStartNanos + elapsedActionSeconds must stay linear (no exponential runaway).
        long frameNow = 1_000_000_000L;
        float speed = 1.5f;
        float seconds = 0.2f;
        long startNanos = SpectatorPlayback.actionStartNanos(frameNow, seconds, speed);
        for (int i = 0; i < 10; i++) {
            frameNow += 20_000_000L;
            seconds = SpectatorPlayback.elapsedActionSeconds(frameNow, startNanos, speed);
            startNanos = SpectatorPlayback.actionStartNanos(frameNow, seconds, speed);
        }
        check(Math.abs(seconds - 0.5f) < 0.01f, "action clock scales linearly across frames: " + seconds);
        // Track priority (#1228)
        check(SpectatorPlayback.clipPriority("reload_empty") > SpectatorPlayback.clipPriority("draw")
                && SpectatorPlayback.clipPriority("draw") > SpectatorPlayback.clipPriority("bolt")
                && SpectatorPlayback.clipPriority("put_away") == SpectatorPlayback.clipPriority("draw")
                && SpectatorPlayback.clipPriority("bolt") > SpectatorPlayback.clipPriority(""), "clip priority ordering");
        // ClipCatchup (#1228)
        var catchup = new SpectatorPlayback.ClipCatchup();
        long t0 = 2_000_000_000L;
        catchup.start(0.35f, true, t0);
        check(catchup.isCatchingUp() && catchup.advance(0.35f, 2.0f, 1.0f, t0) == 0f, "catchup starts from 0");
        float midCatch = catchup.advance(0.35f, 2.0f, 1.0f, t0 + 100_000_000L);
        check(midCatch > 0.1f && midCatch < 0.35f && catchup.isCatchingUp(), "catchup advances smoothly: " + midCatch);
        float doneCatch = midCatch;
        for (int i = 2; i <= 8; i++) {
            doneCatch = catchup.advance(0.35f + i * 0.05f, 2.0f, 1.0f, t0 + i * 100_000_000L);
        }
        check(!catchup.isCatchingUp() && Math.abs(doneCatch - 0.75f) < 0.02f, "catchup converges to live time: " + doneCatch);
        catchup.start(1.5f, true, t0);
        check(!catchup.isCatchingUp() && Math.abs(catchup.advance(1.5f, 2.0f, 1.0f, t0) - 1.5f) < 0.001f,
                "late target switch jumps straight to live time");
        catchup.start(0.35f, false, t0);
        check(!catchup.isCatchingUp() && Math.abs(catchup.advance(0.35f, 2.0f, 1.0f, t0) - 0.35f) < 0.001f,
                "catchup disabled jumps straight to live time");
        // ShotTracker multi-source dedup and overlapping rapid fire (#1255)
        var tracker = new SpectatorPlayback.ShotTracker();
        float[] elapsedOut = new float[SpectatorPlayback.ShotTracker.MAX_ACTIVE];
        long s0 = 1_000_000_000L;
        check(tracker.record(SpectatorPlayback.ShotSource.SERVER_ACTION, s0), "server fire accepted");
        check(!tracker.record(SpectatorPlayback.ShotSource.CLIENT_EVENT, s0 + 15_000_000L),
                "client event deduped after server fire");
        check(!tracker.record(SpectatorPlayback.ShotSource.SOUND_FALLBACK, s0 + 35_000_000L),
                "sound fallback deduped after server fire");
        check(tracker.activeElapsedSeconds(s0 + 40_000_000L, 0.2f, 1.0f, elapsedOut) == 1,
                "single shot creates exactly 1 active recoil track");

        // CLIENT_EVENT arriving 20ms before SERVER_ACTION promotes without doubling recoil.
        tracker.clear();
        check(tracker.record(SpectatorPlayback.ShotSource.CLIENT_EVENT, s0), "early client event accepted");
        check(!tracker.record(SpectatorPlayback.ShotSource.SERVER_ACTION, s0 + 20_000_000L),
                "matching server action promotes without doubling recoil");
        check(tracker.record(SpectatorPlayback.ShotSource.SERVER_ACTION, s0 + 120_000_000L),
                "next shot 100ms later accepted via server action");
        check(tracker.activeElapsedSeconds(s0 + 125_000_000L, 0.25f, 1.0f, elapsedOut) == 2,
                "both distinct shots stay active for additive blend");

        tracker.clear();
        check(tracker.record(SpectatorPlayback.ShotSource.SOUND_FALLBACK, s0), "sound-first fallback");
        check(!tracker.record(SpectatorPlayback.ShotSource.CLIENT_EVENT, s0 + 5_000_000L)
                && !tracker.record(SpectatorPlayback.ShotSource.SERVER_ACTION, s0 + 20_000_000L),
                "audio before client event and server action still counts once");
        check(tracker.activeElapsedSeconds(s0 + 25_000_000L, 0.5f, 1.0f, elapsedOut) == 1, "one audio recoil");
        tracker.clear();
        check(tracker.record(SpectatorPlayback.ShotSource.CLIENT_EVENT, s0)
                && tracker.record(SpectatorPlayback.ShotSource.CLIENT_EVENT, s0 + 25_000_000L), "two fast client shots");
        check(!tracker.record(SpectatorPlayback.ShotSource.SERVER_ACTION, s0 + 65_000_000L)
                && !tracker.record(SpectatorPlayback.ShotSource.SERVER_ACTION, s0 + 65_000_000L)
                && tracker.record(SpectatorPlayback.ShotSource.SERVER_ACTION, s0 + 65_000_000L),
                "batched server events confirm predictions once each and retain the third shot");
        check(tracker.activeElapsedSeconds(s0 + 66_000_000L, 0.5f, 1.0f, elapsedOut) == 3,
                "three distinct shots survive a single frame");
        tracker.clear();
        check(tracker.record(SpectatorPlayback.ShotSource.SOUND_FALLBACK, s0)
                && tracker.record(SpectatorPlayback.ShotSource.SOUND_FALLBACK, s0 + 60_000_000L),
                "sound-only automatic fire is not subject to cross-source dedup");

        var highlights = new SpectatorHighlights<String>();
        String self = "self", camera = "camera", entity = new String("entity");
        highlights.publish(java.util.List.of(self, camera, entity), self, camera);
        check(highlights.contains(entity) && !highlights.contains(camera) && !highlights.contains(self)
                && !highlights.contains(new String("entity")) && !highlights.contains(null),
                "only the live entity identity is highlighted");
        highlights.clear();
        check(!highlights.contains(entity), "revoked highlight snapshot");

        // 1000 RPM rapid fire (60ms interval) never drops shots and caps concurrency at MAX_ACTIVE=4.
        tracker.clear();
        for (int i = 0; i < 10; i++) {
            check(tracker.record(SpectatorPlayback.ShotSource.SERVER_ACTION, s0 + i * 60_000_000L),
                    "rapid fire shot " + i + " accepted");
        }
        int activeRapid = tracker.activeElapsedSeconds(s0 + 9 * 60_000_000L + 10_000_000L, 0.5f, 1.0f, elapsedOut);
        check(activeRapid == SpectatorPlayback.ShotTracker.MAX_ACTIVE,
                "active recoil tracks capped at MAX_ACTIVE: " + activeRapid);
        int expiredAfterRate = tracker.activeElapsedSeconds(s0 + 9 * 60_000_000L + 260_000_000L, 0.5f, 2.0f, elapsedOut);
        check(expiredAfterRate == 0 && !tracker.hasActive(),
                "rateScale advances and expires active recoil tracks: " + expiredAfterRate);

        // Sound fallback works independently when primary sources are silent, and clearActiveShotsOnly blocks late audio.
        tracker.clear();
        check(tracker.record(SpectatorPlayback.ShotSource.SOUND_FALLBACK, s0), "standalone sound fallback accepted");
        check(!tracker.record(SpectatorPlayback.ShotSource.SOUND_FALLBACK, s0 + 20_000_000L), "sound bounce deduped");
        check(tracker.record(SpectatorPlayback.ShotSource.SOUND_FALLBACK, s0 + 150_000_000L), "next sound fallback accepted");
        tracker.clearActiveShotsOnly();
        check(!tracker.hasActive(), "clearActiveShotsOnly empties active tracks");
        check(!tracker.record(SpectatorPlayback.ShotSource.SOUND_FALLBACK, s0 + 180_000_000L),
                "late sound after reload/clearActiveShotsOnly is suppressed");

        // Fallback scope hands/world FOV math (#1255)
        check(Math.abs(SpectatorPlayback.fallbackHandsFov(0f, 20f) - 70f) < 1e-4f, "hip hands FOV fallback is 70");
        check(Math.abs(SpectatorPlayback.fallbackHandsFov(1f, 20f) - 20f) < 1e-4f, "scoped hands FOV fallback is 20");
        check(Math.abs(SpectatorPlayback.fallbackHandsFov(0.5f, 20f) - 45f) < 1e-4f, "half-ADS hands FOV fallback is 45");
        double worldHip = SpectatorPlayback.fallbackWorldFov(90.0, 0f, 8f);
        double worldHalf = SpectatorPlayback.fallbackWorldFov(90.0, 0.5f, 8f);
        double worldFull = SpectatorPlayback.fallbackWorldFov(90.0, 1f, 8f);
        check(Math.abs(worldHip - 90.0) < 1e-4 && worldFull < 20.0 && worldHip > worldHalf && worldHalf > worldFull,
                "scoped world FOV fallback decreases monotonically: " + worldHip + " > " + worldHalf + " > " + worldFull);

        // Verify #1233 glow/Tritium mixins are client-only in cs2fairplay.mixins.json.
        try (var in = SpectatorRegression.class.getClassLoader().getResourceAsStream("cs2fairplay.mixins.json")) {
            check(in != null, "cs2fairplay.mixins.json must be on test classpath");
            String json = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            var root = com.google.gson.JsonParser.parseString(json).getAsJsonObject();
            var commonMixins = root.getAsJsonArray("mixins");
            var clientMixins = root.getAsJsonArray("client");
            var commonSet = new java.util.HashSet<String>();
            var clientSet = new java.util.HashSet<String>();
            commonMixins.forEach(e -> commonSet.add(e.getAsString()));
            clientMixins.forEach(e -> clientSet.add(e.getAsString()));
            for (String name : List.of("SpectatorEntityGlowMixin", "SpectatorTritiumCullMixin", "SpectatorTritiumTickMixin")) {
                check(clientSet.contains(name), name + " must be registered in client mixins");
                check(!commonSet.contains(name), name + " must NOT be registered in common/server mixins");
            }
        } catch (java.io.IOException e) {
            throw new AssertionError("Failed reading cs2fairplay.mixins.json", e);
        }

        check(SpectatorFov.Sample.TYPE.id().toString().equals("cs2fairplay:view_sample_v3")
                && SpectatorFov.Observed.TYPE.id().toString().equals("cs2fairplay:observed_view_v3")
                && SpectatorFov.Action.TYPE.id().toString().equals("cs2fairplay:observed_action_v2"),
                "optional spectator payload ids");
        System.out.println("SpectatorRegression passed (PvE roster, caster mode, pose sync, sound and sprint)");
    }
}
