package com.sandrone.cs2ai;

import java.util.List;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.phys.Vec3;

/** A one-way escape. A failed waypoint never restarts the route or hands control to patrol AI. */
final class TerminalEscape {
    private static final double RUN_SPEED = 1.15;
    private static final int STALLED_TICKS = 60;
    private final List<Vec3> route;
    private int next, stalled;
    private double bestDistance = Double.POSITIVE_INFINITY;

    TerminalEscape(List<Vec3> route) {
        this.route = List.copyOf(route);
    }

    boolean finished() { return next == route.size(); }

    void advance(Vec3 feet) {
        if (finished()) return;
        // A crowd pushing the runner back and forth is not forward progress.
        double distance = feet.distanceTo(route.get(next));
        if (distance <= bestDistance - .75) {
            bestDistance = distance;
            stalled = 0;
        }
        // Allow navigation to repath around a temporary obstruction. If the lane
        // stays blocked, try the next forward point, then shelter at the last safe spot.
        if (BotNavigation.arrived(feet, route.get(next), 1.35) || ++stalled >= STALLED_TICKS) {
            next++;
            stalled = 0;
            bestDistance = Double.POSITIVE_INFINITY;
        }
    }

    void tick(TrainingBot bot, int now) {
        advance(bot.position());
        if (finished()) {
            bot.sprint(false, now);
            if (!bot.getNavigation().isDone() || bot.getPose() != Pose.CROUCHING) {
                RaidMovement.brake(bot);
                bot.setShiftKeyDown(true);
                bot.setPose(Pose.CROUCHING);
            }
            return;
        }
        bot.updatePosture(now);
        bot.brain.moveAndWatch(route.get(next), now);
        var nav = bot.getNavigation();
        bot.sprint(!nav.isDone(), now);
        if (!nav.isDone()) nav.setSpeedModifier(RUN_SPEED);
    }
}
