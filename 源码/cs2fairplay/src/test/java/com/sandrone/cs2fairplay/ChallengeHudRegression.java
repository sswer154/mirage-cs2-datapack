package com.sandrone.cs2fairplay;

import com.sandrone.cs2fairplay.ChallengeHud.Frame;
import com.sandrone.cs2fairplay.ChallengeHud.Layout;
import com.sandrone.cs2fairplay.ChallengeHud.Member;
import com.sandrone.cs2fairplay.ChallengeHud.Status;
import io.netty.buffer.Unpooled;
import java.util.List;

final class ChallengeHudRegression {
    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }

    private static Frame sample(int restTicks, boolean ready) {
        return new Frame("ENDLESS", 15, 0, restTicks, List.of(
                new Member("A", 23.5f, 24, 2.5f, Status.ACTIVE, 0, true, ready, 13),
                new Member("乙", 1, 20, 0, Status.DOWN, 513, false, true, 2),
                new Member("C", 0, 0, 0, Status.SPECTATOR, 0, true, true, 4),
                new Member("D", 0, 0, 0, Status.OFFLINE, 0, true, true, 0)));
    }

    static void run() {
        var frame = sample(700, true);
        check(frame.readiness().equals("1/1"), "only actionable players contribute to HUD readiness");
        check(frame.cards().stream().filter(Member::ready).count() == 1, "invalid ready bits removed");
        check(frame.cards().stream().noneMatch(Member::rescuing), "only downed players may have a locked timer");
        var locked = new Member("乙", 1, 20, 0, Status.DOWN, 1, true, false, 15);
        var bleeding = new Member("乙", 1, 20, 0, Status.DOWN, 1, false, false, 15);
        var rescue = new Frame("ENDLESS", 15, 19, -1, List.of(locked));
        var interrupted = new Frame("ENDLESS", 15, 19, -1, List.of(bleeding));
        check(locked.downLabel(9).contains("已锁定 1s") && bleeding.downLabel(1).equals("倒地 0s"),
                "client interpolation stops only during rescue");
        check(frame.progress(0).equals("休整 35s   准备 1/1"), "compact header");
        check(ChallengeHud.seconds(21, 0) == 2 && ChallengeHud.seconds(20, 19) == 1
                && ChallengeHud.seconds(20, 21) == 0, "round seconds upward and stop at zero");
        check(ChallengeHud.amount(23.5f).equals("23.5") && ChallengeHud.amount(24).equals("24")
                && ChallengeHud.amount(.02f).equals("<0.1"), "fractional HP and shields remain visible");
        var buffer = Unpooled.buffer();
        try {
            for (var packet : List.of(frame, sample(-1, false), rescue, interrupted, Frame.CLEAR, Frame.TOGGLE)) {
                Frame.CODEC.encode(buffer.clear(), packet);
                check(buffer.readableBytes() <= 128, "four-member sample is small");
                var decoded = Frame.CODEC.decode(buffer);
                check(!buffer.isReadable() && packet.equals(decoded), "team wire roundtrip");
            }
            try {
                Frame.CODEC.decode(buffer.clear().writeByte(5));
                throw new AssertionError("oversize roster accepted");
            } catch (IllegalArgumentException expected) {
                // Reject before allocating or reading any member details.
            }
        } finally {
            buffer.release();
        }
        var feed = new ChallengeHud();
        check(feed.changed(100, frame), "initial snapshot");
        check(!feed.changed(109, sample(691, true)), "no per-tick timer packets");
        check(feed.changed(110, sample(690, true)), "two updates per second");
        check(feed.changed(111, sample(689, false)), "ready change");
        check(feed.changed(112, sample(60, false)), "deadline compressed");
        check(feed.changed(113, sample(-1, false)), "phase change");
        var battle = new Frame("ENDLESS", 15, 19, -1, List.of(frame.cards().getFirst()));
        check(feed.changed(114, battle) && battle.progress(0).equals("剩余 19"), "roster change and combat counter");
        check(battle.waveLabel().equals("15波") && battle.remainingWaves() == -1
                && battle.waveDetail().equals("第 15 波"), "endless wave summary");
        check(new Frame("ENDLESS", 2, 0, 0, 100, List.of(frame.cards().getFirst())).waveDetail()
                .equals("准备第 2 波"), "endless rest shows upcoming wave");
        var campaign = new Frame("CAMPAIGN", 3, 10, 5, -1, List.of(frame.cards().getFirst()));
        var campaignRest = new Frame("CAMPAIGN", 4, 10, 0, 200, List.of(frame.cards().getFirst()));
        check(campaign.waveLabel().equals("3/10波") && campaign.remainingWaves() == 7
                && campaign.waveDetail().equals("第 3/10 波 · 余 7 波"), "finite combat wave summary");
        check(campaignRest.waveLabel().equals("4/10波") && campaignRest.remainingWaves() == 7
                && campaignRest.waveDetail().equals("准备第 4/10 波 · 余 7 波"), "finite rest wave summary");
        var waveBuf = Unpooled.buffer();
        try {
            Frame.CODEC.encode(waveBuf, campaign);
            var decodedCampaign = Frame.CODEC.decode(waveBuf);
            check(!waveBuf.isReadable() && campaign.equals(decodedCampaign), "totalWaves wire roundtrip");
        } finally {
            waveBuf.release();
        }
        check(feed.changed(115, campaign), "totalWaves change triggers immediate HUD update");
        feed.reset(List.of());
        check(feed.changed(115, battle), "new session refreshes unconditionally");
        check(feed.changed(116, interrupted) && feed.changed(117, rescue) && !feed.changed(118, rescue)
                && feed.changed(119, interrupted), "lock and release reach the HUD before the next heartbeat");

        var view = new ChallengeHud.View();
        check(!view.canCast("A"), "no skill input outside a challenge");
        view.accept(frame);
        check(!view.canCast("A"), "no skill input during rest");
        view.accept(sample(-1, false));
        check(view.canCast("A") && !view.canCast("乙") && !view.canCast("C") && !view.canCast("D")
                && !view.canCast("guest"), "only active roster members can use shortcuts");
        view.accept(Frame.TOGGLE);
        view.accept(battle);
        check(view.canCast("A"), "hidden HUD keeps skills enabled");
        check(view.hidden() && view.visible() == null, "heartbeat cannot unhide a disabled panel");
        view.accept(Frame.TOGGLE);
        check(view.visible().equals(battle), "show latest state");
        view.accept(Frame.CLEAR);
        check(!view.canCast("A") && view.visible() == null, "clear immediately on exit");
        view.accept(frame);
        view.accept(battle);
        for (int i = 0; i < 80; i++) view.tick();
        check(!view.canCast("A"), "stale challenge cannot consume keys");
        check(view.visible() == null, "clear after a missed exit signal");

        for (int width : new int[]{256, 320, 400, 512, 854, 1920}) {
            for (int height : new int[]{180, 240, 480}) {
                var layout = Layout.fit(width, height, 4);
                float right = layout.left() + layout.width() * layout.scale();
                float bottom = layout.top() + (Layout.HEADER + 4 * Layout.CARD) * layout.scale();
                check(right < width / 2 - 10 && bottom <= height - 47, "clear crosshair and action bar");
                check(layout.top() >= 34 || right < width / 2 - 91, "clear boss bar");
            }
        }
    }
}
