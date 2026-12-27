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
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.phys.Vec3;

/** Only installed on explicitly zoned expedition placements. One instance per life. */
final class RaidCombat {
    static final String PREFIX = "cs2_zone.";
    final BotRole role;
    final String zoneId;
    final RaidDamage damage;
    final AimEscalation aim = new AimEscalation();
    final RaidThrow throwing = new RaidThrow();
    final RaidTactics tactics = new RaidTactics();
    private final TrainingBot bot;
    private final ServerLevel level;
    private final double rangeSquared;
    private final Map<Shot, Double> spent = new HashMap<>();
    private final Map<UUID, Double> sightGain = new HashMap<>();
    private record Shot(UUID victim, int tick) {}
    private ServerPlayer target;
    private Vec3 lastSeen;
    private int lastContactAt;
    private boolean sighted;
    private int reportAt;
    private final RaidInvestigation investigation = new RaidInvestigation();
    private boolean pendingReport;
    private final RaidExitPrediction prediction = new RaidExitPrediction();
    private final RaidRoam roam = new RaidRoam();
    private final RaidPatrol patrol = new RaidPatrol();
    private boolean awake;
    private int lastVisualAt = Integer.MIN_VALUE;
    private final Map<UUID, Integer> retaliation = new HashMap<>();
    private int nextEscort, watchUntil;
    private Vec3 watchPost, casualty;

    private void watchLoss(Vec3 origin, RaidOrders board, boolean repeated, int now) {
        if (target != null) return;
        investigation.clear();
        stopRoaming();
        bot.brain.stop();
        casualty = origin;
        watchUntil = now + (repeated ? 200 : 80);
        watchPost = repeated ? null : RaidMovement.watchLoss(bot, origin, board, now);
        bot.brain.trace(now, "raid_watch", repeated ? "danger" : "loss", watchPost == null ? bot.position() : watchPost);
    }

    boolean dangerous(Vec3 point, int now) {
        return bot.raidMatch != null && role.blackFox() && bot.raidMatch.orders(zoneId).dangerous(point, now);
    }

    private boolean crossingShot;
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
        int range = config.contains("aggroRange", 99) ? Math.clamp(config.getInt("aggroRange"), 6, 96) : role.visionRange;
        rangeSquared = range * range;
    }

    void opening(List<Vec3> path) {
        roam.opening(path);
    }

    void setPatrolPoints(List<Vec3> points) {
        roam.setAnchors(points);
    }

    static boolean acceptsEnter(BotRole role) {
        return role != BotRole.WEDGE;
    }

    void offerEnter(Vec3 point, int now) {
        if (target == null && !dormant() && acceptsEnter(role)) {
            investigation.offer(RaidInvestigation.Event.ENTER, pursuit(point), now);
        }
    }

    private boolean dormant() {
        return bot.raidMatch != null && bot.raidMatch.waitingForBend(zoneId);
    }

    void attackedBy(ServerPlayer player, int now) {
        if (dormant()) return;
        wake();
        if (!inside(player)) {
            if (role.blackFox() && bot.raidMatch != null) {
                bot.raidMatch.orders(zoneId).attacked(player.getUUID(), now);
            } else {
                retaliation.put(player.getUUID(), now + 360);
                investigation.offer(RaidInvestigation.Event.FIGHT, pursuit(player.position()), now);
            }
        }
        alert(player, player.position());
    }

    private boolean inside(ServerPlayer player) {
        return inZone(player.getTags(), zoneId) && bot.brain.withinExpeditionBounds(player.position());
    }

    // Limit pursuit to legal feet positions. The firing ray still aims at the actual observation.
    Vec3 pursuit(Vec3 point) {
        var area = bot.brain.expeditionBounds();
        if (point == null || area == null || area.contains(point)) return point;
        return edge(area, bot.position(), point);
    }

    static Vec3 edge(net.minecraft.world.phys.AABB area, Vec3 feet, Vec3 point) {
        return new Vec3(Mth.clamp(point.x, area.minX + .5, area.maxX - .5),
                Mth.clamp(feet.y, area.minY, area.maxY - 1),
                Mth.clamp(point.z, area.minZ + .5, area.maxZ - .5));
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
        return !dormant() && actor instanceof ServerPlayer player && actor.level() == level && !actor.isRemoved()
                && !player.getTags().contains("cs2_raid_down")
                && (bot.raidMatch == null ? ExpeditionRun.inPhase(level.getServer()) && ExpeditionRun.participating(player)
                        : bot.raidMatch.participating(player)) && !player.isCreative()
                && (player.getTags().contains("cs2_icebreaker") || player.getTags().contains("cs2_exploration"))
                && (inside(player) || bot.raidMatch != null && RaidHitEligibility.accepts(bot, player)
                        && (role.blackFox() ? bot.raidMatch.orders(zoneId).retaliate(player.getUUID(), level.getServer().getTickCount())
                                : canRetaliate(retaliation.get(player.getUUID()), level.getServer().getTickCount())));
    }

    static boolean canRetaliate(Integer until, int now) {
        return until != null && now < until;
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

    void wake() {
        if (bot.raidMatch != null && !dormant()) awake = true;
    }

    void reportLoss(List<TrainingBot> peers, int now) {
        if (dormant()) return;
        if (bot.raidMatch != null || !role.blackFox()) broadcast(peers, now, RaidInvestigation.Event.LOSS);
    }

    private void broadcast(List<TrainingBot> peers, int now, RaidInvestigation.Event event) {
        var origin = bot.position();
        var board = event == RaidInvestigation.Event.LOSS && bot.raidMatch != null ? bot.raidMatch.orders(zoneId) : null;
        boolean repeated = board != null && board.loss(origin, now);
        for (var peer : peers) {
            if (!peer.isAlive() || peer.level() != level || peer.raid == null
                    || peer == bot && event != RaidInvestigation.Event.ENTER
                    || !RaidInvestigation.sameGroup(event, role, peer.raid.role, bot.raidMatch, peer.raidMatch,
                    zoneId, peer.raid.zoneId, bot.expeditionGroup, peer.expeditionGroup)) continue;
            // Even a death just outside the bounds wakes the squad. Only investigate legal points.
            if (event == RaidInvestigation.Event.LOSS || peer.raid.role == BotRole.KNIGHT) peer.raid.wake();
            if (board != null && peer.raid.role.blackFox()) {
                peer.raid.watchLoss(origin, board, repeated, now);
                continue;
            }
            if (peer.brain.inArea(origin) && peer.raid.investigation.offer(event, origin, now))
                peer.brain.trace(now, "raid_investigate", event.name(), origin);
        }
    }

    private RaidPairs.Duty duty() {
        return bot.raidMatch == null ? RaidPairs.Duty.NONE : bot.raidMatch.pairs.duty(bot.getUUID());
    }

    void alert(LivingEntity actor, Vec3 origin) {
        alert(actor, origin, false);
    }

    private void alert(LivingEntity actor, Vec3 origin, boolean partner) {
        // A partner beyond personal sight range can investigate a reported point, never see through it.
        if (target != null && target != actor || !(partner ? accepts(actor) : inRange(actor))) return;
        int now = level.getServer().getTickCount();
        // A previously sighted opponent may be behind cover again. Refresh the
        // last known position without granting visual aim credit to the recipient.
        if (sighted && lastContactAt == now) return;
        if (role.blackFox() || role == BotRole.KNIGHT) wake();
        target = (ServerPlayer) actor;
        lastSeen = origin;
        lastContactAt = now;
        if (!role.blackFox()) pendingReport = true;
    }

    // Use the last observation or report only. An unseen player's live position
    // must never steer door interactions after contact is lost.
    Vec3 doorTarget(int now) {
        if (blinded() || RaidLoop.paused() || bot.committedTreatment() || tactics.evading()) return null;
        if (roam.goal() != null) return roam.goal();
        Vec3 clue = investigation.activeGoal();
        if (clue != null) return clue;
        if (now < watchUntil && watchPost != null) return watchPost;
        Vec3 tactic = tactics.moveGoal();
        if (tactic != null) return tactic;
        if (target == null || !target.isAlive() || now - lastContactAt >= role.warmMemory) return null;
        return pursuit(lastSeen);
    }

    void interrupt() {
        patrol.clearAim();
        throwing.reset();
        prediction.clear();
        aim.reset();
        sighted = false;
        authorizedAt = -1;
    }

    void suspend() {
        interrupt();
        patrol.reset();
        stopRoaming();
        sightGain.clear();
        pendingReport = false;
        target = null;
        lastSeen = null;
        tactics.release();
    }

    void removeContact(ServerPlayer player) {
        retaliation.remove(player.getUUID());
        sightGain.remove(player.getUUID());
        forget(player);
    }

    void forget(LivingEntity actor) {
        if (target != actor) return;
        patrol.reset();
        throwing.reset();
        prediction.clear();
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

    static boolean ignoresTeargas(BotRole role) {
        return role != null && role.blackFox();
    }

    private boolean smokeOccluded(Vec3 start, Vec3 end) {
        return GrenadeManager.isRayOccludedBySmoke(level, start, end, !ignoresTeargas(role));
    }

    private boolean blinded() {
        return bot.hasEffect(MobEffects.BLINDNESS) || (!ignoresTeargas(role) && GrenadeManager.inTeargas(bot));
    }

    private boolean clear(Vec3 point) {
        Vec3 eye = bot.getEyePosition();
        return bot.brain.blocksClear(eye, point) && !smokeOccluded(eye, point);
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

    static double sightStep(BotRole role, double distSqr, boolean fullVis, boolean inCone,
                            boolean alreadyTracked, int blockLight) {
        if (alreadyTracked || distSqr <= 64) return 1.0;
        if (!inCone) return -0.25;
        double base = distSqr <= 256 ? 1.0 : distSqr <= 1296 ? (fullVis ? 0.34 : 0.22) : (fullVis ? 0.16 : 0.10);
        return !role.darkImmune && blockLight <= 4 ? base * 0.80 : base;
    }

    private boolean inVisionCone(ServerPlayer player, int now) {
        Vec3 toPlayer = player.position().subtract(bot.position()).multiply(1, 0, 1);
        if (toPlayer.lengthSqr() < 1.0e-4) return true;
        Vec3 dir = toPlayer.normalize();
        Vec3 look = bot.getLookAngle().multiply(1, 0, 1);
        if (look.lengthSqr() > 1.0e-4 && look.normalize().dot(dir) >= role.fovCos) return true;
        Vec3 clue = investigation.activeGoal();
        if (clue == null && now < watchUntil) clue = casualty;
        if (clue != null) {
            Vec3 clueDir = clue.subtract(bot.position()).multiply(1, 0, 1);
            if (clueDir.lengthSqr() > 1.0e-4 && clueDir.normalize().dot(dir) >= role.fovCos) return true;
        }
        return false;
    }

    private boolean scan(int now) {
        // Report every personal sighting before ranking targets. A focus order never grants LOS.
        var board = bot.raidMatch == null ? null : bot.raidMatch.orders(zoneId);
        var visible = new java.util.ArrayList<ServerPlayer>(4);
        var seenIds = new java.util.HashSet<UUID>(4);
        for (var player : level.players()) {
            if (!inRange(player)) continue;
            boolean eyeClear = clear(player.getEyePosition());
            boolean bodyClear = clear(player.getBoundingBox().getCenter());
            if (!eyeClear && !bodyClear) continue;
            var id = player.getUUID();
            seenIds.add(id);
            int blockLight = level.getBrightness(LightLayer.BLOCK, player.blockPosition());
            double step = sightStep(role, bot.distanceToSqr(player), eyeClear && bodyClear,
                    inVisionCone(player, now), player == target && sighted && lastVisualAt == now - 1, blockLight);
            double gain = Mth.clamp(sightGain.getOrDefault(id, 0.0) + step, 0.0, 1.0);
            if (gain <= 0) sightGain.remove(id);
            else sightGain.put(id, gain);
            if (gain < 1.0) continue;
            visible.add(player);
            if (board != null) board.report(id, player.position(), now);
        }
        sightGain.entrySet().removeIf(entry -> {
            if (seenIds.contains(entry.getKey())) return false;
            double decayed = entry.getValue() - 0.12;
            if (decayed <= 0) return true;
            entry.setValue(decayed);
            return false;
        });
        UUID focus = board != null && role.blackFox() ? board.focus(now) : null;
        ServerPlayer best = null;
        double distance = Double.POSITIVE_INFINITY;
        ServerPlayer ordered = null;
        ServerPlayer close = null;
        double nearest = 7 * 7;
        for (var player : visible) {
            if (player.getUUID().equals(focus)) ordered = player;
            if (focus != null && bot.distanceToSqr(player) <= nearest) {
                nearest = bot.distanceToSqr(player);
                close = player;
            }
            double d = player == target ? -1 : bot.distanceToSqr(player);
            if (d >= 0 && board != null && role == BotRole.ROGUE && board.clustered(player.getUUID(), now))
                d *= 1.6;
            if (d < distance) {
                best = player;
                distance = d;
            }
        }
        if (ordered != null) best = close != null && bot.distanceToSqr(ordered) > 49 ? close : ordered;
        if (best == null) return false;
        if (best != target || !sighted) acquire(best);
        lastVisualAt = now;
        return true;
    }

    boolean canCover(UUID threat, int now) {
        return target != null && target.getUUID().equals(threat) && sighted
                && bot.isAlive() && !blinded() && bot.holdingAim(now)
                && !bot.emptyMagazine() && !bot.lowAmmo()
                && tactics.onPost(bot, now) && inRange(target) && sees(target);
    }

    private void share(List<TrainingBot> peers, int now) {
        if (now < reportAt) return;
        reportAt = now + 10;
        if (!role.blackFox()) {
            broadcast(peers, now, RaidInvestigation.Event.REPORT);
            return;
        }
        for (var peer : peers) {
            if (peer == bot || !peer.isAlive() || !sameZone(peer) || !peer.raid.role.blackFox()) continue;
            boolean partner = bot.raidMatch != null && bot.raidMatch.pairs.partners(bot.getUUID(), peer.getUUID());
            peer.raid.alert(target, lastSeen, partner);
            if (peer.raid.target == null && lastSeen != null) {
                peer.raid.investigation.offer(RaidInvestigation.Event.REPORT, peer.raid.pursuit(lastSeen), now);
            }
        }
    }

    private void stopRoaming() {
        if (roam.goal() != null) bot.brain.stop();
        bot.brain.clearRoamAvoidance();
        roam.reset();
    }

    static int hearingRange(BotRole role, Cs2Ai.NoiseKind kind, boolean sneaking) {
        return switch (kind) {
            case SHOT -> role.gunshotHear;
            case EXPLOSION, VANILLA_EXPLOSION -> role.gunshotHear + 10;
            case STEP -> sneaking ? 0 : role.stepHear;
            case DOOR, RELOAD, GRENADE_IMPACT -> Math.min(18, role.stepHear + 4);
        };
    }

    private boolean soundSource(LivingEntity source) {
        if (dormant() || !(source instanceof ServerPlayer player) || player.isCreative()
                || player.level() != level || !player.isAlive() || player.isSpectator()) return false;
        return bot.raidMatch != null ? !RaidLoop.paused() && bot.raidMatch.participating(player)
                : accepts(player);
    }

    boolean hearsFight(LivingEntity source, Vec3 point, Cs2Ai.NoiseKind kind) {
        if (!soundSource(source)) return false;
        int range = hearingRange(role, kind, source.isShiftKeyDown());
        return range > 0 && bot.distanceToSqr(point) <= range * range;
    }

    void heard(LivingEntity source, Vec3 point, Cs2Ai.NoiseKind kind, int now, int emitted) {
        // The queue already sampled range and stance at emission. Only recheck membership now.
        if (!soundSource(source)) return;
        if (kind == Cs2Ai.NoiseKind.SHOT && bot.raidMatch != null && role.blackFox() && accepts(source)) {
            bot.raidMatch.orders(zoneId).heardShot(source.getUUID(), point, emitted);
        }
        if (target != null && lastContactAt >= emitted) return;
        wake();
        if (!investigation.offer(RaidInvestigation.Event.FIGHT, pursuit(point), now)) return;
        stopRoaming();
        // Radio a single location to idle foxes in this encounter. Never grant the shooter as a target.
        if (role.blackFox() && bot.raidMatch != null && kind != Cs2Ai.NoiseKind.STEP
                && kind != Cs2Ai.NoiseKind.DOOR && kind != Cs2Ai.NoiseKind.RELOAD) {
            for (var peer : bot.raidMatch.allies(bot)) {
                if (!sameZone(peer) || !peer.raid.role.blackFox() || peer.raid.target != null || peer.raid.dormant()) continue;
                if (peer.raid.investigation.offer(RaidInvestigation.Event.FIGHT, peer.raid.pursuit(point), now)) {
                    peer.raid.wake();
                    peer.raid.stopRoaming();
                }
            }
        }
    }

    void tick(int now, List<TrainingBot> peers) {
        authorizedAt = -1;
        if (dormant()) return;
        if ((now & 63) == 0) spent.keySet().removeIf(key -> now - key.tick > 200);
        boolean blind = blinded();
        if ((now & 63) == 0) retaliation.values().removeIf(until -> now >= until);
        if (bot.raidMatch != null && role.blackFox()) bot.raidMatch.repairPairs(zoneId);
        var duty = duty();
        boolean fox = bot.raidMatch != null && role.blackFox();
        boolean roaming = bot.raidMatch != null && (role == BotRole.ROGUE || awake);
        boolean advanced = bot.raidMatch != null && RaidExitPrediction.enabled(role);
        if (target != null && ((duty == RaidPairs.Duty.NONE ? !inRange(target) : !accepts(target))
                || now - lastContactAt >= role.warmMemory)) forget(target);
        boolean searching = !blind && !tactics.evading();
        var nearby = searching ? senseNearby(peers) : null;
        // An elite's short-range sense behind cover must not mask a visible player.
        boolean observed = searching && (fox || nearby == null) && scan(now);
        if (!observed && nearby != null && (nearby != target || !sighted)) acquire(nearby);
        boolean contact = observed || nearby != null;
        boolean visible = observed || nearby != null && bot.raidMatch == null;
        if (contact) {
            if (fox || role == BotRole.KNIGHT) wake();
            if (fox && observed)
                throwing.observe(target.getUUID(), target.position(), target.getLookAngle(), target.getEyeHeight(), now);
            if (fox && observed && role == BotRole.WEDGE)
                bot.raidMatch.orders(zoneId).command(bot.getUUID(), target.getUUID(), bot.position(), now);
            investigation.clear();
            lastSeen = target.position();
            lastContactAt = now;
            if (observed || bot.raidMatch == null && now >= reportAt && sees(target)) share(peers, now);
        } else if (pendingReport && searching && target != null) share(peers, now);
        pendingReport = false;
        if (searching && patrol.lost(target != null, visible, role.hotMemory) && !bot.committedTreatment()) {
            Vec3 intel = fox ? bot.raidMatch.orders(zoneId).recentIntel(now) : null;
            Vec3 searchOrigin = pursuit(intel == null ? lastSeen : intel);
            Vec3 guessed = intel != null || lastSeen == null ? null : prediction.expected(lastSeen, now, bot.brain::inArea);
            Vec3 dir = guessed != null && guessed.distanceToSqr(searchOrigin) > .25
                    ? guessed.subtract(searchOrigin)
                    : searchOrigin == null ? null : searchOrigin.subtract(bot.position());
            int remaining = role.warmMemory - Math.max(role.hotMemory, now - lastContactAt);
            forget(target);
            contact = false;
            if (searchOrigin != null && remaining > 0) {
                investigation.offerSearch(searchOrigin, dir, now, remaining);
            }
        }
        if (searching) aim.tick(target, now, visible, role.fastAim(), delay, bot.raidMatch != null);
        boolean patrolShot = fox && patrol.engage(now, bot.position(), bot.holdingAim(now) ? bot.getMainHandItem() : null,
                visible ? target : null);
        if (patrolShot) aim.preAimed(now);
        Vec3 exit = null, early = null;
        if (advanced && searching && target != null) {
            // Only personal sight or the existing close-range sense supplies movement samples.
            prediction.sample(target, contact ? lastSeen : null, visible, now);
            if (!visible && now - lastContactAt < 120) {
                exit = prediction.expected(lastSeen, now, bot.brain::inArea);
                early = prediction.crossing(now, bot.brain::inArea,
                        p -> !bot.brain.blocksClear(bot.getEyePosition(), p.add(0, 1.2, 0)),
                        p -> clear(p.add(0, 1.2, 0)));
                if (early != null && smokeOccluded(bot.getEyePosition(), early.add(0, 1.2, 0))) early = null;
            }
        }
        boolean wasMoving = investigation.moving();
        int dwellTicks = fox ? 40 : 25;
        Vec3 clue = !contact && searching && target == null
                ? investigation.next(bot.position(), bot.getId(), now, bot.brain::inArea,
                        point -> bot.brain.wasRejected(point, now), dwellTicks) : null;
        if (wasMoving && clue == null && !investigation.dwelling(now)) {
            investigation.clear();
            bot.brain.stop();
        }
        boolean watching = fox && now < watchUntil && target == null && searching;
        boolean searchPause = !contact && searching && target == null && clue == null && investigation.dwelling(now);
        boolean idle = roaming && searching && clue == null && !searchPause && target == null && !watching;
        if (bot.raidMatch != null && role == BotRole.KNIGHT && searching && now >= nextEscort
                && (observed || clue != null)) {
            nextEscort = now + 60;
            Vec3 rally = observed ? pursuit(lastSeen) : clue;
            int followers = 0;
            var nearbyRogues = peers.stream().filter(peer -> peer.isAlive() && sameZone(peer)
                    && peer.raid.role == BotRole.ROGUE && peer.raid.target == null && peer.distanceToSqr(bot) <= 18 * 18)
                    .sorted(java.util.Comparator.comparingDouble((TrainingBot peer) -> peer.distanceToSqr(bot))
                            .thenComparing(TrainingBot::getUUID)).toList();
            for (var peer : nearbyRogues) {
                if (peer.raid.investigation.offer(RaidInvestigation.Event.RALLY, rally, now)
                        && ++followers >= 2) break;
            }
        }
        // Arrival clears the waypoint before the patrol dwell ends. Release patrol-only
        // restrictions even then, before tactics can issue a combat or evasion order.
        if (!idle) stopRoaming();
        boolean permit = tactics.tick(bot, role, zoneId, blind || clue != null ? null : target,
                lastSeen, visible, now, duty, exit, early != null, patrolShot);
        if (blind || tactics.evading()) {
            interrupt();
            // Grenade evasion owns the new path. Do not stop it or replace it with a patrol leg.
            bot.brain.clearRoamAvoidance();
            roam.reset();
            bot.aimWeapon(false, now);
            return;
        }
        if (watching && tactics.canPatrol(now)) {
            if (watchPost != null && !dangerous(watchPost, now)
                    && RaidMovement.approach(bot, watchPost, .22, now) == RaidMovement.Move.MOVING) {
                bot.aimWeapon(true, now);
            } else {
                watchPost = null;
                RaidMovement.brake(bot);
                bot.brain.turnToward(casualty.add(0, 1.2, 0));
                bot.reloadIfNeeded(now, true);
                bot.aimWeapon(!bot.isReloading() && !bot.emptyMagazine(), now);
            }
            return;
        }
        if (clue != null || searchPause || target == null) {
            boolean walking = false;
            if (tactics.canPatrol(now) && (idle || clue != null || searchPause)) {
                boolean hadGoal = roam.goal() != null;
                boolean roamingMove = clue == null && !searchPause;
                var waypoint = clue != null ? clue : searchPause ? null : roam.next(bot, now);
                if (waypoint != null) {
                    bot.brain.moveRaid(waypoint, now, roamingMove);
                    walking = true;
                } else if (searchPause || roam.dwelling(now)) {
                    RaidMovement.brake(bot);
                    float sweepYaw = bot.getYRot() + (float) (Math.sin(now * 0.08 + bot.getId()) * 2.2);
                    bot.setYRot(sweepYaw);
                    bot.setYHeadRot(sweepYaw);
                    if (fox) bot.reloadIfNeeded(now, true);
                    bot.aimWeapon(fox && !bot.isReloading() && !bot.emptyMagazine(), now);
                    return;
                } else if (hadGoal) bot.brain.stop();
            }
            if (fox && walking) bot.reloadIfNeeded(now, true);
            bot.aimWeapon(fox && walking && !bot.isReloading() && !bot.emptyMagazine(), now);
            if (fox && walking && bot.holdingAim(now)) patrol.walking(now, bot.position(), bot.getMainHandItem());
            return;
        }
        crossingShot = early != null;
        Vec3 point = crossingShot ? early.add(0, 1.2, 0) : visible ? aim.point(bot.getEyePosition(), target.getBoundingBox(), target.getEyeY(),
                side, .55 + .40 * bot.getRandom().nextDouble()) : lastSeen.add(0, 1.2, 0);
        Vec3 toward = point.subtract(bot.getEyePosition());
        float yaw = (float) Math.toDegrees(Math.atan2(-toward.x, toward.z));
        float pitch = (float) -Math.toDegrees(Math.atan2(toward.y, toward.horizontalDistance()));
        if (patrolShot && !bot.brain.turnToward(point)) return;
        float turn = crossingShot ? 1 : aim.turnFraction(now);
        if (turn < 1) {
            yaw = bot.getYRot() + turn * Mth.wrapDegrees(yaw - bot.getYRot());
            pitch = bot.getXRot() + turn * (pitch - bot.getXRot());
        }
        bot.setYRot(yaw);
        bot.setYHeadRot(yaw);
        bot.setXRot(pitch);
        bot.aimWeapon((visible || crossingShot) && !bot.isReloading() && !bot.isSprinting(), now);
        if (!permit || now < nextShot || !crossingShot && (!visible || !aim.ready(now))) return;
        if (!crossingShot && !clear(point)) {
            patrol.clearAim();
            return;
        }
        aimPoint = point;
        authorizedAt = now;
        try {
            if (bot.shootAt(pitch, yaw, now) && bot.lastServerShotTick == now) {
                if (crossingShot) prediction.fired();
                patrol.clearAim();
                tactics.fired(now);
                side = -side;
                nextShot = now + 2;
                bot.brain.trace(now, "raid_shot", aim.stage().name(), point);
            }
        } finally {
            authorizedAt = -1;
        }
    }

    boolean canFire(int now) {
        return now == authorizedAt && bot.isAlive() && !tactics.evading()
                && (crossingShot || aim.ready(now)) && !blinded();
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
        if (roam.goal() != null) phase = bot.isAggressive() ? "持瞄巡游" : "巡游";
        else if (awake && phase.equals("IDLE")) phase = "警戒";
        if (duty() != RaidPairs.Duty.NONE) phase = duty() + " · " + phase;
        return role + " · " + zoneId + " · " + phase + " · " + aim.stage()
                + " · " + (investigation.moving() ? "事件点" : target == null ? "idle" : target.getScoreboardName());
    }
}
