package com.sandrone.cs2ai;

import com.sandrone.cs2ai.Cs2Ai.NoiseKind;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

/** Snapshot recipients at emission. Budget delays must not admit new listeners. */
final class BotHearing {
    static double facing(Vec3 look, Vec3 toSource) {
        if (toSource.horizontalDistanceSqr() < 1) return 1;
        Vec3 forward = look.multiply(1, 0, 1).normalize();
        return .85 + .15 * forward.dot(toSource.multiply(1, 0, 1).normalize());
    }
    private record Ear(TrainingBot bot, Vec3 eye, double distance, int due, double facing) {}
    private record Noise(ServerLevel level, Vec3 origin, LivingEntity source, NoiseKind kind,
                         double range, int emitted, List<Ear> pending) {
        int rank() { return emitted - priority(kind) * 3; }
    }

    private final List<Noise> queue = new ArrayList<>();
    private long queued, dropped, delayed, delivered;

    private static int priority(NoiseKind kind) {
        return switch (kind) {
            case SHOT, QUIET_SHOT, EXPLOSION, VANILLA_EXPLOSION -> 2;
            case RELOAD, GRENADE_IMPACT -> 1;
            default -> 0;
        };
    }

    void offer(ServerLevel level, Vec3 origin, double range, LivingEntity source, NoiseKind kind,
               int now, List<TrainingBot> bots) {
        if (!(range > 0)) return;
        for (var n : queue) {
            if (n.emitted == now && n.kind == kind && n.level == level && n.source == source
                    && n.origin.equals(origin) && n.range == range) return;
        }
        var pending = new ArrayList<Ear>();
        for (var bot : bots) {
            if (bot == source || bot.level() != level || !bot.isAlive() || source != null && bot.isAlliedTo(source)
                    || source instanceof TrainingBot other && (other.mode != bot.mode || bot.mode != TrainingBot.Mode.DEATHMATCH)
                    || !level.isPositionEntityTicking(bot.blockPosition())) continue;
            // Check the listener at emission. A same-zone shot still has to be audible.
            if (bot.raid != null && !bot.raid.hearsFight(source, origin, kind)) continue;
            Vec3 eye = bot.getEyePosition();
            Vec3 listener = switch (kind) {
                case SHOT, QUIET_SHOT, RELOAD, VANILLA_EXPLOSION, DOOR -> bot.position();
                default -> eye;
            };
            double distance = listener.distanceTo(origin);
            if (distance >= range) continue;
            pending.add(new Ear(bot, eye, distance, now + bot.brain.hearingDelay(priority(kind)),
                    kind.footstep() ? facing(bot.getLookAngle(), origin.subtract(eye)) : 1));
        }
        if (pending.isEmpty()) return;
        var noise = new Noise(level, origin, source, kind, range, now, pending);
        if (queue.size() >= 64) {
            var worst = queue.stream().max(Comparator.comparingInt(Noise::rank)).orElseThrow();
            if (worst.rank() <= noise.rank()) { dropped += pending.size(); return; }
            dropped += worst.pending.size();
            queue.remove(worst);
        }
        queue.add(noise);
        queued += pending.size();
    }

    void dispatch(int now, List<TrainingBot> bots, BotWork work) {
        queue.sort(Comparator.comparingInt(Noise::rank));
        int events = 0;
        for (var it = queue.iterator(); it.hasNext();) {
            var n = it.next();
            if (now - n.emitted > 20 || n.source != null && (!n.source.isAlive() || n.source.level() != n.level)) {
                dropped += n.pending.size();
                it.remove();
                continue;
            }
            if (events >= 12 || !work.canHear()) continue;
            boolean used = false;
            for (var listeners = n.pending.iterator(); listeners.hasNext() && work.canHear();) {
                var ear = listeners.next();
                if (now < ear.due) continue;
                listeners.remove();
                var bot = ear.bot;
                if (!bots.contains(bot) || !bot.isAlive() || bot.level() != n.level
                        || !n.level.isPositionEntityTicking(bot.blockPosition())
                        || n.source != null && bot.isAlliedTo(n.source)) { dropped++; continue; }
                used = true;
                if (now > ear.due) delayed++;
                work.acoustic();
                bot.brain.hear(n.origin, n.range, n.kind, n.source, now, n.emitted, ear.eye, ear.distance, ear.facing);
                delivered++;
            }
            if (used) events++;
            if (n.pending.isEmpty()) it.remove();
        }
    }

    void forget(Set<LivingEntity> ended) {
        queue.removeIf(n -> {
            if (n.source != null && ended.contains(n.source)) return true;
            n.pending.removeIf(ear -> ended.contains(ear.bot));
            return n.pending.isEmpty();
        });
    }

    void resetMetrics() {
        queued = dropped = delayed = delivered = 0;
    }

    void clear() { queue.clear(); }

    String status() {
        return " · 听觉队列 " + queue.size() + " · 入队 " + queued + " · 分发 " + delivered
                + " · 延迟 " + delayed + " · 淘汰 " + dropped;
    }
}
