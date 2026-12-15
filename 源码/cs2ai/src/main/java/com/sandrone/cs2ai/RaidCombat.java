package com.sandrone.cs2ai;

import com.sandrone.cs2grenade.GrenadeManager;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.Vec3;

/** Only installed on explicitly zoned expedition placements. One instance per life. */
final class RaidCombat {
    static final String PREFIX = "cs2_zone.";
    final BotRole role;
    final String zoneId;
    final RaidDamage damage;
    final AimEscalation aim = new AimEscalation();
    final RaidTactics tactics = new RaidTactics();
    private final TrainingBot bot;
    private final ServerLevel level;
    private final double rangeSquared;
    private final Map<Shot, Double> spent = new HashMap<>();
    private record Shot(UUID victim, int tick) {}
    private ServerPlayer target;
    private Vec3 lastSeen;
    private int lastContactAt;
    private boolean sighted;
    private int reportAt;
    private final RaidInvestigation investigation = new RaidInvestigation();
    private boolean pendingReport;
    private int delay;
    private int side;
    private int nextShot;
    private int authorizedAt = -1;
    private Vec3 aimPoint;

    RaidCombat(TrainingBot bot, CompoundTag config) {
        this.bot = bot;
        this.level = (ServerLevel) bot.level();
        role = BotRole.parse(config.getString("botRole"));
        zoneId = config.getString("zoneId");
        if (role == null || !validZone(zoneId)) throw new IllegalArgumentException("Invalid raid placement");
        damage = RaidDamage.read(config, role);
        int range = config.contains("aggroRange", 99) ? Math.clamp(config.getInt("aggroRange"), 6, 96) : 42;
        rangeSquared = range * range;
    }

    static boolean validZone(String zone) { return zone.matches("[a-zA-Z0-9_.-]{1,64}"); }

    static boolean inZone(Iterable<String> tags, String zone) {
        boolean found = false;
        for (String tag : tags) {
            if (!tag.startsWith(PREFIX)) continue;
            if (!tag.substring(PREFIX.length()).equals(zone)) return false;
            found = true;
        }
        return found;
    }

    boolean accepts(LivingEntity actor) {
        return actor instanceof ServerPlayer player && actor.level() == level && !actor.isRemoved()
                && !player.getTags().contains("cs2_raid_down")
                && (bot.raidMatch == null ? ExpeditionRun.inPhase(level.getServer()) && ExpeditionRun.participating(player)
                        : bot.raidMatch.participating(player)) && !player.isCreative()
                && (player.getTags().contains("cs2_icebreaker") || player.getTags().contains("cs2_exploration"))
                && inZone(player.getTags(), zoneId) && bot.brain.withinExpeditionBounds(player.position());
    }

    boolean sameZone(TrainingBot peer) {
        return peer.level() == level && peer.raid != null && peer.raidMatch == bot.raidMatch && zoneId.equals(peer.raid.zoneId);
    }

    private boolean inRange(LivingEntity actor) {
        return bot.distanceToSqr(actor) <= rangeSquared && accepts(actor);
    }

    static void enterZone(List<TrainingBot> units, ServerPlayer player) {
        // Only the nearest eligible group is woken by crossing the zone boundary.
        // Its own member's location is a search landmark, not a through-wall player fix.
        TrainingBot first = null;
        for (var member : units) {
            if (!member.isAlive() || member.raid == null || member.raid.role.blackFox()
                    || !member.raid.accepts(player)) continue;
            if (first == null || member.distanceToSqr(player) < first.distanceToSqr(player)) first = member;
        }
        if (first != null) first.raid.broadcast(units, player.server.getTickCount(), RaidInvestigation.Event.ENTER);
    }

    void reportLoss(List<TrainingBot> peers, int now) {
        if (!role.blackFox()) broadcast(peers, now, RaidInvestigation.Event.LOSS);
    }

    private void broadcast(List<TrainingBot> peers, int now, RaidInvestigation.Event event) {
        var origin = bot.position();
        for (var peer : peers) {
            if (!peer.isAlive() || peer.level() != level || peer.raid == null
                    || peer == bot && event != RaidInvestigation.Event.ENTER
                    || !RaidInvestigation.sameGroup(role, peer.raid.role, bot.raidMatch, peer.raidMatch,
                    zoneId, peer.raid.zoneId, bot.expeditionGroup, peer.expeditionGroup)
                    || !peer.brain.inArea(origin)) continue;
            if (peer.raid.investigation.offer(event, origin, now))
                peer.brain.trace(now, "raid_investigate", event.name(), origin);
        }
    }

    void alert(LivingEntity actor, Vec3 origin) {
        if (target != null && target != actor || !inRange(actor)) return;
        int now = level.getServer().getTickCount();
        // A previously sighted opponent may be behind cover again. Refresh the
        // last known position without granting visual aim credit to the recipient.
        if (sighted && lastContactAt == now) return;
        target = (ServerPlayer) actor;
        lastSeen = origin;
        lastContactAt = now;
        if (!role.blackFox()) pendingReport = true;
    }

    // Use the last observation or report only. An unseen player's live position
    // must never steer door interactions after contact is lost.
    Vec3 doorTarget(int now) {
        if (target == null || !target.isAlive() || tactics.evading() || now - lastContactAt >= 120
                || bot.committedTreatment() || blinded()) return null;
        return lastSeen;
    }

    void interrupt() {
        aim.reset();
        sighted = false;
        authorizedAt = -1;
    }

    void suspend() {
        interrupt();
        pendingReport = false;
        target = null;
        lastSeen = null;
        tactics.release();
    }

    void forget(LivingEntity actor) {
        if (target != actor) return;
        boolean down = !actor.isAlive() || actor.getTags().contains("cs2_raid_down");
        boolean close = actor.level() == level && bot.distanceToSqr(actor) <= rangeSquared;
        if (aim.releaseTarget(role == BotRole.WEDGE && sighted && down, close, blinded(), tactics.evading())) {
            tactics.retreatAfterDown(bot, level.getServer().getTickCount());
        }
        sighted = false;
        authorizedAt = -1;
        target = null;
        lastSeen = null;
    }

    private boolean blinded() {
        return bot.hasEffect(MobEffects.BLINDNESS) || GrenadeManager.inTeargas(bot);
    }

    private boolean clear(Vec3 point) {
        Vec3 eye = bot.getEyePosition();
        return bot.brain.blocksClear(eye, point) && !GrenadeManager.isRayOccludedBySmoke(level, eye, point);
    }

    private boolean sees(ServerPlayer player) {
        return clear(player.getEyePosition()) || clear(player.getBoundingBox().getCenter());
    }

    private void acquire(ServerPlayer player) {
        // AimEscalation owns target changes, including Wedge's post-down handoff.
        target = player;
        sighted = true;
        lastSeen = player.position();
        reportAt = 0;
        delay = 5 + bot.getRandom().nextInt(4);
        side = bot.getRandom().nextBoolean() ? 1 : -1;
        BotVoice.emit(bot, zoneId, BotVoice.spotCue(role));
    }

    private static boolean proximityRole(BotRole role) {
        return role == BotRole.BLACK_DIV_ELITE || role == BotRole.WEDGE;
    }

    static boolean sensesThroughCover(BotRole role, Vec3 origin, Vec3 player) {
        if (!proximityRole(role)) return false;
        double dx = origin.x - player.x, dz = origin.z - player.z;
        return dx * dx + dz * dz <= 16 && Math.abs(player.y - origin.y) <= 2;
    }

    private ServerPlayer senseNearby(List<TrainingBot> peers) {
        if (!proximityRole(role)) return null;
        ServerPlayer best = null;
        for (var player : level.players()) {
            if (!sensesThroughCover(role, bot.position(), player.position()) || !accepts(player)) continue;
            // Report every close contact immediately, even when already fighting another player.
            for (var peer : peers) {
                if (peer != bot && peer.isAlive() && sameZone(peer) && proximityRole(peer.raid.role)) {
                    peer.raid.alert(player, player.position());
                }
            }
            if (player == target || best == null || best != target && bot.distanceToSqr(player) < bot.distanceToSqr(best)) {
                best = player;
            }
        }
        return best;
    }

    private boolean scan() {
        if (target != null && sees(target)) {
            if (!sighted) acquire(target);
            return true;
        }
        ServerPlayer best = null;
        double distance = rangeSquared;
        for (var player : level.players()) {
            if (player == target || !inRange(player)) continue;
            double d = bot.distanceToSqr(player);
            if (d <= distance && sees(player)) {
                best = player;
                distance = d;
            }
        }
        if (best == null) return false;
        acquire(best);
        return true;
    }

    private void share(List<TrainingBot> peers, int now) {
        if (now < reportAt) return;
        reportAt = now + 10;
        if (!role.blackFox()) {
            broadcast(peers, now, RaidInvestigation.Event.REPORT);
            return;
        }
        for (var peer : peers) {
            if (peer != bot && peer.isAlive() && sameZone(peer) && peer.raid.role.blackFox())
                peer.raid.alert(target, lastSeen);
        }
    }

    void tick(int now, List<TrainingBot> peers) {
        authorizedAt = -1;
        if ((now & 63) == 0) spent.keySet().removeIf(key -> now - key.tick > 200);
        boolean blind = blinded();
        if (target != null && !inRange(target)) forget(target);
        boolean searching = !blind && !tactics.evading();
        var nearby = searching ? senseNearby(peers) : null;
        if (nearby != null && (nearby != target || !sighted)) acquire(nearby);
        boolean contact = searching && (nearby != null || scan());
        if (contact) {
            investigation.clear();
            lastSeen = target.position();
            lastContactAt = now;
            // Only actual sightings go to the regular squad on its normal cadence.
            if (nearby == null || now >= reportAt && sees(target)) share(peers, now);
        } else if (pendingReport && searching && target != null) share(peers, now);
        pendingReport = false;
        if (searching) aim.tick(target, now, contact, role.fastAim(), delay);
        boolean wasMoving = investigation.moving();
        Vec3 clue = !contact && searching && !role.blackFox()
                ? investigation.next(bot.position(), bot.getId(), now, bot.brain::inArea,
                        point -> bot.brain.wasRejected(point, now)) : null;
        if (wasMoving && clue == null) bot.brain.stop();
        boolean permit = tactics.tick(bot, role, zoneId, blind || clue != null ? null : target, lastSeen, contact, now);
        if (clue != null) bot.brain.moveRaid(clue, now);
        if (blind || tactics.evading()) interrupt();
        if (blind || tactics.evading() || clue != null || target == null) {
            bot.aimWeapon(false, now);
            return;
        }
        Vec3 point = contact ? aim.point(bot.getEyePosition(), target.getBoundingBox(), target.getEyeY(),
                side, .55 + .40 * bot.getRandom().nextDouble()) : lastSeen.add(0, 1.2, 0);
        Vec3 toward = point.subtract(bot.getEyePosition());
        float yaw = (float) Math.toDegrees(Math.atan2(-toward.x, toward.z));
        float pitch = (float) -Math.toDegrees(Math.atan2(toward.y, toward.horizontalDistance()));
        float turn = aim.turnFraction(now);
        if (turn < 1) {
            yaw = bot.getYRot() + turn * Mth.wrapDegrees(yaw - bot.getYRot());
            pitch = bot.getXRot() + turn * (pitch - bot.getXRot());
        }
        bot.setYRot(yaw);
        bot.setYHeadRot(yaw);
        bot.setXRot(pitch);
        bot.aimWeapon(contact && !bot.isReloading() && !bot.isSprinting(), now);
        if (!permit || !contact || now < nextShot || !aim.ready(now) || !clear(point)) return;
        aimPoint = point;
        authorizedAt = now;
        if (bot.shootAt(pitch, yaw, now) && bot.lastServerShotTick == now) {
            tactics.fired(now);
            side = -side;
            nextShot = now + 2;
            bot.brain.trace(now, "raid_shot", aim.stage().name(), point);
        }
        authorizedAt = -1;
    }

    boolean canFire(int now) {
        return now == authorizedAt && bot.isAlive() && !tactics.evading()
                && aim.ready(now) && !blinded();
    }

    void launch(Projectile bullet, int now) {
        bullet.getPersistentData().putBoolean("cs2ai_air", aim.stage() == AimEscalation.Stage.AIR);
        bullet.getPersistentData().putInt("cs2ai_tick", now);
        // Override TaCZ spread at launch only. Trajectory, obstructions and travel time stay physical.
        double speed = bullet.getDeltaMovement().length();
        if (speed > 0) bullet.setDeltaMovement(aimPoint.subtract(bullet.position()).normalize().scale(speed));
    }

    double limit(ServerPlayer player, int tick, double total) {
        // Multiple pellets can arrive on different ticks. They share the trigger's per-victim budget.
        var key = new Shot(player.getUUID(), tick);
        double bounded = damage.bounded(total, spent.getOrDefault(key, 0d));
        spent.merge(key, bounded, Double::sum);
        return bounded;
    }

    String status() {
        String phase = investigation.moving() ? investigation.label() : tactics.phase();
        return role + " · " + zoneId + " · " + phase + " · " + aim.stage()
                + " · " + (investigation.moving() ? "事件点" : target == null ? "idle" : target.getScoreboardName());
    }
}
