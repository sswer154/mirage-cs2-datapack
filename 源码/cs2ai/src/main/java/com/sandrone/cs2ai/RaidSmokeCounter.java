package com.sandrone.cs2ai;

import com.sandrone.cs2grenade.GrenadeLoader;
import com.sandrone.cs2grenade.GrenadeManager;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.Vec3;

/** One ledger per expedition, including the groups on the opposite side of a zone boundary. */
final class RaidSmokeCounter {
    private static final String[] TYPES = {"he", "teargas", "flash"};
    private final Map<Integer, Window> banks = new HashMap<>();
    private final Map<UUID, Watch> cover = new HashMap<>();
    private record Watch(int volume, UUID source, Vec3 aim, int from, int until) {}

    static final class Window {
        final int volume;
        int next, spent, lastFire, lastSignal, choice;
        int preferenceUntil;
        UUID source;
        String zone;
        Vec3 near, far;

        Window(int volume, int now) {
            this.volume = volume;
            next = now + 10 + Math.floorMod(volume, 9);
            lastFire = Integer.MIN_VALUE;
        }

        void observe(String sector, UUID player, Vec3 entry, Vec3 exit, RaidSuppression.Trigger trigger, int now) {
            if (spent >= 2) return;
            if (source == null || now - lastSignal > 40) {
                zone = sector;
                source = player;
                near = entry;
                far = exit;
                choice = 0;
                next = Math.max(next, now + 10 + Math.floorMod(volume, 9));
                preferenceUntil = next;
            }
            // One fixed line per engagement. Repeated observations extend activity, never track a player.
            if (!zone.equals(sector)) return;
            lastSignal = now;
            if (trigger != RaidSuppression.Trigger.LOST) lastFire = now;
        }

        boolean due(String sector, int now) {
            return source != null && spent < 2 && zone.equals(sector) && now >= next && now - lastSignal <= 40
                    && (spent == 0 || lastFire >= now - 40);
        }

        void used(int now) {
            spent++;
            choice = 0;
            next = now + 90;
            preferenceUntil = next;
            lastFire = Integer.MIN_VALUE;
        }

        Vec3 goal(String kind) {
            return switch (kind) {
                case "flash" -> far.add(far.subtract(near).normalize().scale(1.5));
                case "teargas" -> near.lerp(far, .8);
                default -> near.lerp(far, .6);
            };
        }
    }

    void signal(int volume, String zone, UUID player, Vec3 near, Vec3 far, RaidSuppression.Trigger trigger, int now) {
        if (volume < 0 || near.distanceToSqr(far) < .25) return;
        banks.computeIfAbsent(volume, id -> new Window(id, now)).observe(zone, player, near, far, trigger, now);
    }

    void forget(UUID player) {
        for (var w : banks.values()) if (player.equals(w.source)) w.source = null;
        cover.values().removeIf(w -> w.source.equals(player));
    }

    static Vec3 closest(Vec3 from, Vec3 to, Vec3 center) {
        var travel = to.subtract(from);
        double d = travel.lengthSqr();
        if (!Double.isFinite(d) || d < 1e-8) return null;
        double t = center.subtract(from).dot(travel) / d;
        if (t <= 0 || t > 1) return null;
        var nearest = from.lerp(to, t);
        return center.distanceToSqr(nearest) <= 1.5 * 1.5 ? nearest : null;
    }

    // Let a teammate with a preferred item act first, but never wait on a busy teammate
    // beyond this tick. A failed trajectory already rotates the next solve.
    private static boolean higherPriority(TrainingBot bot, List<TrainingBot> peers, int index, int now) {
        for (var peer : peers) {
            if (!bot.raid.sameZone(peer) || !peer.raid.canCounter(now) || !peer.raid.tactics.utilityReady(now)) continue;
            for (int j = 0; j < index; ++j) {
                var id = GrenadeManager.utilityGrenadeId(peer.grenade(TYPES[j]));
                if (id != null && id.getPath().equals(TYPES[j]) && RaidSquad.permittedUtility(id.getNamespace(), TYPES[j]))
                    return true;
            }
        }
        return false;
    }

    boolean respond(TrainingBot bot, List<TrainingBot> peers, int now) {
        if (banks.isEmpty() || !bot.raid.canCounter(now) || !bot.raid.tactics.utilityReady(now)) return false;
        var level = (ServerLevel) bot.level();
        var zone = bot.raid.zoneId;
        for (var it = banks.values().iterator(); it.hasNext();) {
            var w = it.next();
            if (now - w.lastSignal > 40 && !GrenadeManager.activeSmoke(level, w.volume)) {
                it.remove();
                continue;
            }
            if (!w.due(zone, now) || !GrenadeManager.activeSmoke(level, w.volume)
                    || bot.distanceToSqr(w.far) > 36 * 36 || !bot.brain.blocksClear(bot.getEyePosition(), w.near))
                continue;
            var orders = bot.raidMatch.orders(zone);
            var squad = bot.raidMatch.squads.get(zone);
            if (!orders.maySolve(now) || squad != null && !squad.mayThrow(now)) return false;
            for (int i = 0; i < TYPES.length; i++) {
                int index = (i + w.choice) % TYPES.length;
                var kind = TYPES[index];
                var item = bot.grenade(kind);
                if (item.isEmpty()) continue;
                var id = GrenadeManager.utilityGrenadeId(item);
                if (id == null || !kind.equals(id.getPath()) || !RaidSquad.permittedUtility(id.getNamespace(), kind)) continue;
                var goal = w.goal(kind);
                if (!bot.brain.inArea(goal) || bot.distanceToSqr(goal) < (kind.equals("teargas") ? 9 : 25)) continue;
                if (index > 0 && now == w.preferenceUntil && higherPriority(bot, peers, index, now)) break;
                var work = bot.brain.work();
                if (!work.raidThrow.take(bot.getUUID(), now)) return false;
                long started = work.measure();
                orders.solved(now, false);
                w.next = now + 16;
                w.choice = (index + 1) % TYPES.length;
                RaidThrow.Solution solution;
                try {
                    solution = bot.raid.throwing.bank(bot, new BotGrenades.Throw(kind, false, item), goal, now);
                } finally {
                    work.raidThrow.finish(started);
                }
                if (solution == null) {
                    work.throwFailed();
                    return false;
                }
                solution.rotation().apply(bot);
                if (!BotGrenades.release(bot, solution.grenade(), 0)) return false;
                w.used(now);
                orders.solved(now, true);
                if (squad != null) squad.threw(now);
                bot.raid.tactics.utilitySpent(now);
                bot.swing(InteractionHand.MAIN_HAND, true);
                BotVoice.emit(bot, zone, BotVoice.grenadeThrowCue(bot.raid.role, kind.equals("teargas")));
                bot.brain.trace(now, "raid_counter", kind, goal);
                if (kind.equals("he")) {
                    int burst = now + GrenadeManager.throwFuse(GrenadeLoader.get(id), 0);
                    int watchers = 0;
                    for (var peer : peers) {
                        if (peer == bot || !bot.raid.sameZone(peer) || !peer.raid.canCounter(now)
                                || peer.emptyMagazine() || !peer.brain.blocksClear(peer.getEyePosition(), w.near)) continue;
                        cover.put(peer.getUUID(), new Watch(w.volume, w.source, goal, burst - 14, burst + 10));
                        if (++watchers >= 2) break;
                    }
                }
                return true;
            }
        }
        return false;
    }

    static boolean aligned(Vec3 eye, Vec3 look, Vec3 aim, Vec3 seen) {
        return look.dot(aim.subtract(eye).normalize()) > .94 && look.dot(seen.subtract(eye).normalize()) > .94;
    }

    boolean cover(TrainingBot bot, Vec3 visible, int now) {
        var watch = cover.get(bot.getUUID());
        if (watch == null || now < watch.from) return false;
        if (now > watch.until || !bot.raid.canCounter(now) || bot.emptyMagazine()
                || !GrenadeManager.activeSmoke((ServerLevel) bot.level(), watch.volume)
                || !bot.brain.blocksClear(bot.getEyePosition(), watch.aim)) {
            cover.remove(bot.getUUID());
            return false;
        }
        if (visible != null) {
            cover.remove(bot.getUUID());
            return bot.holdingAim(now) && aligned(bot.getEyePosition(), bot.getLookAngle(), watch.aim, visible);
        }
        bot.raid.tactics.readyWeapon(bot, now);
        RaidMovement.brake(bot);
        bot.brain.turnToward(watch.aim);
        bot.aimWeapon(true, now);
        return true;
    }
}
