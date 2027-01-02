package com.sandrone.cs2fairplay;

import com.tacz.guns.api.client.animation.AnimationListener;
import com.tacz.guns.api.client.animation.ObjectAnimation;
import com.tacz.guns.api.client.animation.ObjectAnimationChannel;
import com.tacz.guns.api.client.animation.ObjectAnimationChannel.ChannelType;
import com.tacz.guns.api.client.animation.interpolator.Linear;
import java.util.HashMap;
import java.util.List;
import static com.tacz.guns.api.client.animation.ObjectAnimationChannel.ChannelType.*;

/** Exercise the real TaCZ channel copy, listener binding and pose evaluation, without a GL context. */
final class SpectatorPoseRegression {
    private static final class Pose extends ObjectAnimation {
        Pose(String name) { super(name); }

        Pose key(String node, ChannelType type, float value, float duration) {
            var channel = new ObjectAnimationChannel(type);
            channel.node = node;
            channel.content.keyframeTimeS = new float[]{0f, duration};
            channel.content.values = new float[][]{{value, 0, 0}, {value, 0, 0}};
            channel.interpolator = new Linear();
            channel.interpolator.compile(channel.content);
            addChannel(channel);
            return this;
        }
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static void actionBeforeFirstFrame() {
        var first = new Object();
        var second = new Object();
        var connection = new Object();
        var shots = new SpectatorPlayback.ShotTracker();
        var pending = new SpectatorPlayback.Weapon[1];
        int[] resets = {0};
        var view = new SpectatorPlayback.ViewBinding(() -> {
            resets[0]++;
            pending[0] = null;
            shots.clear();
        });
        view.bind(first, connection);
        shots.record(SpectatorPlayback.ShotSource.CLIENT_EVENT, 100_000_000L);
        pending[0] = new SpectatorPlayback.Weapon(first, 0, "rifle");
        view.clear(); // observer revision changes before the first frame of the new actor
        check(!shots.hasActive() && pending[0] == null, "old target tracks cleared immediately");
        view.bind(second, connection);
        check(shots.record(SpectatorPlayback.ShotSource.SERVER_ACTION, 110_000_000L),
                "first shot on the new target is not deduplicated against the previous target");
        pending[0] = new SpectatorPlayback.Weapon(second, 0, "rifle");
        view.bind(second, connection); // first frame
        view.bind(second, connection); // extra render pass
        check(resets[0] == 1 && shots.hasActive() && pending[0] != null
                && pending[0].matches(second, 0, "rifle"), "first frame retains early shot and melee");
        check(!pending[0].matches(second, 1, "pistol") && !pending[0].matches(second, 0, "pistol"),
                "a different gun cannot consume pending melee");
        view.bind(first, connection); // local event precedes metadata
        check(resets[0] == 2 && pending[0] == null && !shots.hasActive(), "camera jump without metadata");
        shots.record(SpectatorPlayback.ShotSource.CLIENT_EVENT, 115_000_000L);
        view.bind(first, connection);
        check(shots.hasActive(), "first render after a predicted shot");
        view.bind(first, new Object());
        check(resets[0] == 3 && !shots.hasActive(), "connection change invalidates reused player");
        view.bind(second, connection);
        shots.record(SpectatorPlayback.ShotSource.SERVER_ACTION, 120_000_000L);
        view.clear();
        view.bind(second, connection);
        check(resets[0] == 5 && !shots.hasActive(), "same target after a revision discontinuity");
    }

    static void run() {
        actionBeforeFirstFrame();
        var actor = new Object();
        var rifle = new SpectatorPlayback.Weapon(actor, 0, "rifle");
        check(rifle.matches(actor, 0, "rifle") && !rifle.matches(actor, 1, "rifle")
                && !rifle.matches(actor, 0, "pistol") && !rifle.matches(new Object(), 0, "rifle"),
                "slot, same-slot pickup and actor each isolate the previous weapon's action");
        check(SpectatorPlayback.meleeThrust(0f) == 0f && SpectatorPlayback.meleeThrust(1f) == 0f
                && SpectatorPlayback.meleeThrust(0.5f) == -0.12f, "gripped fallback travels forward and returns");
        var primary = grip(1f);
        var secondary = grip(7f);
        for (var name : List.of("melee_stock", "melee_push", "melee_bayonet_1", "put_away", "draw")) {
            boolean draw = name.equals("draw");
            var idle = draw ? secondary : primary;
            var prototype = new Pose(name).key("root", TRANSLATION, 9f, .5f);
            if (draw) prototype.key("lefthand", SCALE, 2f, .5f);
            var pose = new ObjectAnimation(prototype);
            SpectatorTaCZPose.completeGrip(pose, idle);
            var values = new HashMap<String, Float>();
            pose.applyAnimationListeners((node, type) -> new AnimationListener() {
                public void update(float[] value, boolean additive) {
                    check(!additive, "absolute action");
                    check(values.put(node + type, value[0]) == null, "duplicate channel");
                }
                public float[] initialValue() { return new float[]{0f, 0f, 0f}; }
                public ChannelType getType() { return type; }
            });
            pose.update(false, 250_000_000f);
            check(values.get("root" + TRANSLATION) == 9f && pose.getMaxEndTimeS() == .5f, name + " retained action");
            check(values.get("lefthand" + TRANSLATION) == (draw ? 7f : 1f)
                    && values.get("righthand" + TRANSLATION) == (draw ? 8f : 2f), name + " held with own grip");
            check(values.get("lefthand" + SCALE) == (draw ? 2f : 1f), "explicit partial hand channel wins");
            check(!prototype.getChannels().containsKey("righthand")
                    && idle.getChannels().get("righthand").getFirst().getListeners().isEmpty(),
                    "observer must not mutate pack prototypes or share listeners");
        }
        System.out.println("SpectatorPoseRegression passed (melee, put away, secondary draw, missing channels)");
    }

    private static Pose grip(float left) {
        return new Pose("static_idle").key("lefthand", TRANSLATION, left, 1f)
                .key("lefthand", SCALE, 1f, 1f).key("righthand", TRANSLATION, left + 1f, 1f);
    }
}
