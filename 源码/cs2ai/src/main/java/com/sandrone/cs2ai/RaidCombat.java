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
    final RaidFaction faction;
    final boolean pierGuard;
    private boolean firingBlank;
    private final RaidDuel duel = new RaidDuel();
    private boolean duelShot;
    final String zoneId;
    final RaidDamage damage;
    final AimEscalation aim = new AimEscalation();
    final RaidThrow throwing = new RaidThrow();
    final RaidTactics tactics = new RaidTactics();
    final RaidSuppression suppression = new RaidSuppression();
    final TerminalBossAi bossAi;
    private TerminalBossSquad bossSquad;
    private int nextHealAlly = Integer.MIN_VALUE / 2;
    final boolean standaloneBoss;
    private UUID brotherId;
    private int bossLastHitTick = Integer.MIN_VALUE / 2;
    private int bossNextGrenade;
    private boolean bossWasBlind;
    private boolean bossWasMelee;
    private TerminalBossAi.Action bossLastAction = TerminalBossAi.Action.IDLE;
    private boolean suppressing;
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
    private RaidContacts.Fix pendingReport, incoming;

    // Only the victim may look along an incoming projectile or toward its blast.
    // Keep this short reflex separate from the search origin, deadline and firing permissions.
    private Vec3 incomingDirection(int now) {
        if (incoming == null || !incoming.fresh(now, 12)) return null;
        return incoming.point();
    }
    private final RaidContacts memory = new RaidContacts();
    private final RaidPerception perception = new RaidPerception();
    private UUID investigating;
    private final RaidExitPrediction prediction = new RaidExitPrediction();
    private final RaidRoam roam = new RaidRoam();
    private final RaidPatrol patrol = new RaidPatrol();
    private final FoxShelter shelter = new FoxShelter();
    private final FoxSmokeEscape smokeEscape = new FoxSmokeEscape();
    private boolean awake;
    RaidCrewStairs crew;
    Vec3 bendExit;

    boolean descending(Vec3 observation) {
        return crew != null && crew.pursue(bot.raidMatch.archiveOpened, awake, duty(), observation)
                && !RaidMovement.sameFloor(bot.position(), observation);
    }
    private int lastVisualAt = Integer.MIN_VALUE;
    private int lastSmokeLoss = Integer.MIN_VALUE;
    private final Map<UUID, Integer> retaliation = new HashMap<>();
    private int nextEscort, watchUntil;
    private Vec3 watchPost, casualty;

    // Encounter cleanup must not erase a pursuit or a duel in progress.
    boolean engaged(int now) {
        return target != null || duel.engaged(now) || suppression.active() || busyAfterLoss(now)
                || bot.treating() || bot.hurtTime > 0 || bot.lastServerShotTick >= now - 10;
    }

    boolean busyAfterLoss(int now) {
        return now < watchUntil || investigation.searching(now) || incomingDirection(now) != null;
    }

    private void watchLoss(Vec3 origin, RaidOrders board, boolean repeated, FoxShelter.Inspector inspector, int now) {
        // Losing a partner reassigns the active search; do not erase it to watch the casualty.
        if (target != null || investigation.searching(now)) return;
        investigation.clear();
        investigating = null;
        stopRoaming();
        bot.brain.stop();
        casualty = origin;
        watchUntil = now + (repeated ? 200 : 80);
        boolean inspect = inspector != null && inspector.bot() == bot;
        watchPost = inspect ? inspector.end() : repeated && !board.dangerous(bot.position(), now)
                ? null : RaidMovement.watchLoss(bot, origin, board, now);
        bot.brain.trace(now, inspect ? "raid_inspect" : "raid_watch", repeated ? "danger" : "loss",
                watchPost == null ? bot.position() : watchPost);
    }

    boolean dangerous(Vec3 point, int now) {
        return role.blackFox() && (BotNavigation.smoky(bot, point)
                || bot.raidMatch != null && bot.raidMatch.orders(zoneId).dangerous(point, now));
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
        faction = config.contains("raidFaction") ? RaidFaction.valueOf(config.getString("raidFaction")) : RaidFaction.LEGACY;
        zoneId = config.getString("zoneId");
        pierGuard = bot.raidMatch != null && bot.raidMatch.terminal
                && faction == RaidFaction.RUAF && config.getBoolean("terminalGuard");
        if (role == null || !validZone(zoneId)) throw new IllegalArgumentException("Invalid raid placement");
        damage = RaidDamage.read(config, role);
        bossAi = role.terminalUnit() ? new TerminalBossAi(role) : null;
        standaloneBoss = config.getBoolean("standaloneBoss");
        if (config.hasUUID("brotherId")) brotherId = config.getUUID("brotherId");
        int range = config.contains("aggroRange", 99) ? Math.clamp(config.getInt("aggroRange"), 6, 96) : role.visionRange;
        rangeSquared = range * range;
    }

    void linkBrother(UUID id) {
        brotherId = id;
    }

    void attachSquad(TerminalBossSquad squad) {
        bossSquad = squad;
    }

    TerminalBossSquad bossSquad() {
        return bossSquad;
    }

    boolean isStandaloneBoss() {
        return standaloneBoss;
    }

    private TerminalEscape escape;

    void opening(List<Vec3> path) {
        if (faction == RaidFaction.CIVILIAN && bot.raidMatch != null && bot.raidMatch.terminal)
            escape = new TerminalEscape(path);
        else roam.opening(path, bot.raidMatch != null && bot.raidMatch.terminal && role.blackFox());
    }

    void setPatrolPoints(List<Vec3> points) {
        roam.setAnchors(points);
    }

    static boolean acceptsEnter(BotRole role) {
        return role != BotRole.WEDGE;
    }

    void offerEnter(Vec3 point, int now) {
        if (target == null && !dormant() && acceptsEnter(role)) {
            investigate(RaidInvestigation.Event.ENTER, pursuit(point), now, null);
        }
    }

    private boolean dormant() {
        return bot.raidMatch != null && bot.raidMatch.waitingForBend(zoneId);
    }

    static Vec3 impact(Vec3 feet, Vec3 velocity, Vec3 explosion) {
        if (explosion != null) return explosion;
        if (velocity == null || velocity.horizontalDistanceSqr() < 1.0e-6) return feet;
        return feet.subtract(velocity.multiply(1, 0, 1).normalize().scale(6));
    }

    void attackedBy(ServerPlayer player, net.minecraft.world.damagesource.DamageSource damage, int now) {
        if (dormant()) return;
        wake();
        if (bot.raidMatch != null && (faction == RaidFaction.RUAF || faction == RaidFaction.CIVILIAN))
            bot.raidMatch.incident(zoneId, faction, damage);
        if (faction == RaidFaction.CIVILIAN || pierGuard) return;
        // Positive damage was validated at impact. Stepping out afterwards must not cancel the response.
        bossLastHitTick = now;
        if (bossAi != null) {
            bossAi.onHit(now);
            if (bot.treating()) bossAi.onHitWhileHealing(now);
        }
        if (role.blackFox() && bot.raidMatch != null) {
            bot.raidMatch.orders(zoneId).attacked(player.getUUID(), now);
        } else if (standaloneBoss || !inside(player)) {
            retaliation.put(player.getUUID(), now + 360);
        }
        // A projectile can arrive long after the shooter has left. Do not ask the owner where they are now.
        var velocity = damage.getDirectEntity() instanceof Projectile shot ? shot.getDeltaMovement() : null;
        var blast = damage.is(net.minecraft.tags.DamageTypeTags.IS_EXPLOSION) ? damage.sourcePositionRaw() : null;
        // A victim on cooldown (or killed by this very round) can still give the rest of the zone a bearing.
        if (bot.raidMatch != null && role.blackFox() && !damage.is(net.minecraft.tags.DamageTypeTags.IS_EXPLOSION)
                && damage.getDirectEntity() instanceof com.tacz.guns.entity.EntityKineticBullet round
                && round.getOwner() == player) {
            int volume = GrenadeManager.smokePassage(round, bot);
            if (volume >= 0) relaySmoke(player.getUUID(), round.position(), velocity, volume, now);
        }
        var point = pursuit(impact(bot.position(), velocity, blast));
        var id = player.getUUID();
        var hit = RaidContacts.Fix.signal(id, point, now, bot.getUUID(), RaidContacts.Source.HIT);
        if (point.subtract(bot.position()).horizontalDistanceSqr() > .01) incoming = hit;
        if (!memory.receive(hit, now)) return;
        if (target == null && !investigation.searching(now)) investigate(RaidInvestigation.Event.FIGHT, point, now, id);
        if (!role.blackFox()) pendingReport = hit;
    }

    private void relaySmoke(UUID source, Vec3 segment, Vec3 travel, int volume, int now) {
        var reverse = RaidSuppression.direction(travel);
        if (reverse == null) return;
        // Project onto the actual flight line at the victim, never onto the shooter's current position.
        var center = bot.getBoundingBox().getCenter();
        var hit = segment.add(reverse.scale(center.subtract(segment).dot(reverse)));
        offerSmoke(source, travel, volume, now);
        var end = hit.add(reverse.scale(96));
        var front = GrenadeManager.smokeContact(level, volume, hit, end);
        if (front == null) return;
        // Aim into the crossed bank. Converging on its near face can point at the victim
        // instead, especially when they were already standing in the smoke.
        var back = GrenadeManager.smokeContact(level, volume, end, hit);
        var contact = back == null ? front : front.lerp(back, .5);
        for (var peer : bot.raidMatch.allies(bot)) {
            if (!sameZone(peer) || !peer.raid.role.blackFox()) continue;
            var bearing = RaidSuppression.bearing(peer.getEyePosition(), contact, reverse);
            if (bearing != null) peer.raid.offerSmoke(source, bearing.scale(-1), volume, now);
        }
    }

    private void offerSmoke(UUID source, Vec3 travel, int volume, int now) {
        offerSmoke(source, travel, volume, now, RaidSuppression.Trigger.HIT);
    }

    boolean canCounter(int now) {
        return role.blackFox() && !dormant() && bot.isAlive() && !bot.isRemoved() && !bot.isNoAi() && !blinded()
                && !bot.isReloading() && !bot.treating() && !bot.committedTreatment() && tactics.canRespond(now);
    }

    private void offerSmoke(UUID source, Vec3 travel, int volume, int now, RaidSuppression.Trigger reason) {
        if (bot.raidMatch == null || !canCounter(now)) return;
        var axis = RaidSuppression.direction(travel);
        if (axis == null) return;
        var eye = bot.getEyePosition();
        var end = eye.add(axis.scale(96));
        var near = GrenadeManager.smokeContact(level, volume, eye, end);
        if (near != null && bot.brain.blocksClear(eye, near)) {
            var far = GrenadeManager.smokeContact(level, volume, end, eye);
            if (far != null) bot.raidMatch.counter.signal(volume, zoneId, source, near, far, reason, now);
        } else if (reason != RaidSuppression.Trigger.HIT) return;
        if (!bot.emptyMagazine() && suppression.begin(role, source, travel, volume, now, bot.getRandom(), reason))
            wake();
    }

    private void blockedBySmoke(UUID source, Vec3 point, int now, RaidSuppression.Trigger reason) {
        var eye = bot.getEyePosition();
        if (!smokeOccluded(eye, point) || !bot.brain.blocksClear(eye, point)) return;
        int volume = GrenadeManager.smokePassage(level, eye, point);
        if (volume >= 0) offerSmoke(source, eye.subtract(point), volume, now, reason);
    }

    void nearMiss(ServerPlayer source, Vec3 from, Vec3 to, int volume, boolean prior, int now) {
        if (!role.blackFox()) return;
        var body = bot.getBoundingBox();
        var close = RaidSmokeCounter.closest(from, to, body.getCenter());
        if (close == null || body.contains(from) || body.clip(from, to).isPresent() || !canCounter(now) || !accepts(source)) return;
        if (!prior && GrenadeManager.smokePassage(level, from, close) != volume) return;
        if (bot.brain.blocksClear(bot.getEyePosition(), close))
            offerSmoke(source.getUUID(), to.subtract(from), volume, now, RaidSuppression.Trigger.GRAZE);
    }

    private boolean inside(ServerPlayer player) {
        return (inZone(player.getTags(), zoneId) || bot.brain.terminalPost() != null)
                && bot.brain.withinExpeditionBounds(player.position());
    }

    // Limit pursuit to legal feet positions. The firing ray still aims at the actual observation.
    Vec3 pursuit(Vec3 point) {
        if (bot.brain.terminalPost() != null)
            return bot.brain.terminalPost().pursuit(bot.position(), point);
        var area = bot.brain.expeditionBounds();
        if (point == null || area == null || area.contains(point)) return point;
        if (crew != null && crew.contains(point)) {
            return crew.pursue(bot.raidMatch.archiveOpened, awake, duty(), point) ? point : crew.post();
        }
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
        if (actor instanceof TrainingBot other) {
            return bot.raidMatch != null && !dormant() && !bot.raidMatch.paused() && sameEncounter(other)
                    && !other.raid.dormant() && other.isAlive() && !other.isRemoved()
                    && (!pierGuard || bot.raidMatch.guard.covers())
                    && faction.fights(other.raid.faction)
                    && bot.brain.withinExpeditionBounds(other.position());
        }
        if (dormant() || !(actor instanceof ServerPlayer player) || actor.level() != level || actor.isRemoved()
                || player.isCreative() || player.isSpectator() || player.getTags().contains("cs2_raid_down")) return false;
        if (!hostileToPlayers()) return false;
        if (standaloneBoss) {
            return !player.getTags().contains("cs2_icebreaker")
                    && (bot.brain.withinExpeditionBounds(player.position())
                    || canRetaliate(retaliation.get(player.getUUID()), level.getServer().getTickCount()));
        }
        return (bot.raidMatch == null ? ExpeditionRun.inPhase(level.getServer()) && ExpeditionRun.participating(player)
                        : bot.raidMatch.participating(player))
                && (player.getTags().contains("cs2_icebreaker") || player.getTags().contains("cs2_exploration"))
                // Already alerted guards may see down the stairwell. Do not add an entry
                // tag, relay proximity through the floor, or wake anyone just by walking below.
                && (inside(player) || crew != null && awake && bot.raidMatch.archiveOpened
                        && crew.contains(player.position()) || acceptsOutside(player));
    }

    private boolean acceptsOutside(ServerPlayer player) {
        if (bot.raidMatch == null || !RaidHitEligibility.accepts(bot, player)) return false;
        var id = player.getUUID();
        int now = level.getServer().getTickCount();
        if (!role.blackFox()) return canRetaliate(retaliation.get(id), now);
        return memory.recentZoneSight(id, now) || bot.raidMatch.orders(zoneId).retaliate(id, now);
    }

    static boolean canRetaliate(Integer until, int now) {
        return until != null && now < until;
    }

    boolean sameZone(TrainingBot peer) {
        return sameEncounter(peer) && faction == peer.raid.faction;
    }

    private boolean sameEncounter(TrainingBot peer) {
        return peer.level() == level && peer.raid != null && peer.raidMatch == bot.raidMatch
                && zoneId.equals(peer.raid.zoneId) && (bot.raidMatch != null
                || !bot.expeditionGroup.isEmpty() && bot.expeditionGroup.equals(peer.expeditionGroup));
    }

    private boolean inRange(LivingEntity actor) {
        return bot.distanceToSqr(actor) <= rangeSquared && accepts(actor);
    }

    static void enterZone(List<TrainingBot> units, ServerPlayer player) {
        // Only the nearest eligible group is woken by crossing the zone boundary.
        // The boundary crossing is a one-time investigation point, never a sighting.
        TrainingBot first = null;
        for (var member : units) {
            if (!member.isAlive() || member.raid == null || member.raid.role.blackFox()
                    || !member.raid.accepts(player)) continue;
            if (first == null || member.distanceToSqr(player) < first.distanceToSqr(player)) first = member;
        }
        if (first != null) first.raid.broadcast(units, player.server.getTickCount(), RaidInvestigation.Event.ENTER, player.position(), null);
    }

    void wake() {
        if (bot.raidMatch != null && !dormant()) awake = true;
    }

    void reportLoss(List<TrainingBot> peers, int now) {
        if (bossSquad != null && bot.getUUID().equals(bossSquad.bossId())) bossSquad.onBossDeath();
        if (dormant()) return;
        if (bot.raidMatch != null || !role.blackFox()) broadcast(peers, now, RaidInvestigation.Event.LOSS, bot.position(), null);
    }

    private void broadcast(List<TrainingBot> peers, int now, RaidInvestigation.Event event,
                           Vec3 origin, RaidContacts.Fix report) {
        var board = event == RaidInvestigation.Event.LOSS && bot.raidMatch != null && role.blackFox()
                ? bot.raidMatch.orders(zoneId) : null;
        if (board != null) board.advance.release(bot.getUUID());
        boolean repeated = board != null && board.loss(origin, now);
        var inspector = board == null || repeated ? null : FoxShelter.assign(bot, peers, origin, now);
        for (var peer : peers) {
            if (!peer.isAlive() || peer.level() != level || peer.raid == null
                    || peer.raid.faction != faction || peer == bot && event != RaidInvestigation.Event.ENTER
                    || !RaidInvestigation.sameGroup(event, role, peer.raid.role, bot.raidMatch, peer.raidMatch,
                    zoneId, peer.raid.zoneId, bot.expeditionGroup, peer.expeditionGroup)) continue;
            // Even a death just outside the bounds wakes the squad. Only investigate legal points.
            if (event == RaidInvestigation.Event.LOSS || peer.raid.role == BotRole.KNIGHT) peer.raid.wake();
            if (board != null && peer.raid.role.blackFox()) {
                peer.raid.watchLoss(origin, board, repeated, inspector, now);
                continue;
            }
            if (report != null && !peer.raid.memory.receive(report, now)) continue;
            var point = report == null ? origin : peer.raid.pursuit(report.point());
            if (peer.brain.inArea(point) && peer.raid.investigate(event, point, now, report == null ? null : report.player()))
                peer.brain.trace(now, "raid_investigate", event.name(), point);
        }
    }

    private RaidPairs.Duty duty() {
        return bot.raidMatch == null ? RaidPairs.Duty.NONE : bot.raidMatch.pairs.duty(bot.getUUID());
    }

    void alert(LivingEntity actor, Vec3 origin) {
        int now = level.getServer().getTickCount();
        bossLastHitTick = now;
        if (bossAi != null) {
            bossAi.onHit(now);
            if (bot.treating()) bossAi.onHitWhileHealing(now);
        }
        if (actor instanceof ServerPlayer player)
            alert(player, RaidContacts.Fix.signal(actor.getUUID(), origin, now, bot.getUUID(), RaidContacts.Source.HIT), false);
    }

    private void alert(ServerPlayer actor, RaidContacts.Fix fix, boolean partner) {
        if (!actor.getUUID().equals(fix.player()) || !accepts(actor)) return;
        if (bot.raidMatch != null && fix.source() == RaidContacts.Source.PROXIMITY) return;
        int now = level.getServer().getTickCount();
        if (!memory.receive(fix, now)) return;
        // Remember reports about other players, without switching targets or gaining visual credit.
        if (target != null && target != actor || !partner && bot.distanceToSqr(fix.point()) > rangeSquared) return;
        if ((fix.source() == RaidContacts.Source.REPORT || fix.source() == RaidContacts.Source.PROXIMITY)
                && investigating != null
                && !investigating.equals(fix.player()) && investigation.searching(now)) return;
        if (sighted && lastContactAt >= fix.tick()) return;
        if (role.blackFox() || role == BotRole.KNIGHT) wake();
        target = actor;
        lastSeen = fix.point();
        lastContactAt = fix.tick();
        if (!role.blackFox() && fix.source() == RaidContacts.Source.HIT) pendingReport = fix;
    }

    private boolean investigate(RaidInvestigation.Event event, Vec3 point, int now, UUID id) {
        // Reject the entire entrance lead, including the sweep around its origin.
        if (bot.brain.blocksRaidApproach(point)) return false;
        // A heard shot is still a location hint, including when it was radioed by a peer.
        if (event == RaidInvestigation.Event.REPORT || event == RaidInvestigation.Event.FIGHT) {
            if (target != null && !target.getUUID().equals(id)) return false;
            if (investigating != null && !investigating.equals(id) && investigation.searching(now)) return false;
        }
        if (!investigation.offer(event, point, now)) return false;
        investigating = id;
        return true;
    }

    // Use the last observation or report only. An unseen player's live position
    // must never steer door interactions after contact is lost.
    Vec3 doorTarget(int now) {
        if (blinded() || bot.raidMatch != null && bot.raidMatch.paused() || bot.committedTreatment() || tactics.evading() || suppression.active()) return null;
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
        duel.reset();
        shelter.clear();
        tactics.endStealth();
        suppression.cancel();
        patrol.clearAim();
        throwing.reset();
        prediction.clear();
        aim.reset();
        sighted = false;
        authorizedAt = -1;
    }

    void suspend() {
        if (crew != null) bot.brain.crewRoute(null);
        interrupt();
        patrol.reset();
        stopRoaming();
        sightGain.clear();
        perception.clear();
        memory.clear();
        investigation.clear();
        investigating = null;
        pendingReport = incoming = null;
        watchUntil = 0;
        watchPost = casualty = null;
        target = null;
        lastSeen = null;
        tactics.release();
    }

    void removeContact(ServerPlayer player, boolean downed) {
        shelter.forget(player.getUUID());
        suppression.forget(player.getUUID());
        retaliation.remove(player.getUUID());
        sightGain.remove(player.getUUID());
        perception.forget(player.getUUID());
        memory.forget(player.getUUID());
        if (pendingReport != null && pendingReport.player().equals(player.getUUID())) pendingReport = null;
        if (incoming != null && incoming.player().equals(player.getUUID())) incoming = null;
        if (player.getUUID().equals(investigating)) {
            if (target == null && investigation.moving() && !tactics.evading()) bot.brain.stop();
            investigation.clear();
            investigating = null;
        }
        forget(player, downed);
    }

    void forget(LivingEntity actor) {
        forget(actor, !actor.isAlive() || actor.getTags().contains("cs2_raid_down"));
    }

    private void forget(LivingEntity actor, boolean down) {
        if (target != actor) return;
        tactics.endStealth();
        patrol.reset();
        throwing.reset();
        prediction.clear();
        boolean close = lastSeen != null && bot.distanceToSqr(lastSeen) <= rangeSquared;
        if (aim.releaseTarget(role == BotRole.WEDGE && sighted && down, close, blinded(), tactics.evading())) {
            tactics.retreatAfterDown(bot, level.getServer().getTickCount());
        }
        sighted = false;
        authorizedAt = -1;
        target = null;
        lastSeen = null;
    }

    static boolean immuneToGasEffects(BotRole role) {
        return role != null && role.blackFox();
    }

    private boolean smokeOccluded(Vec3 start, Vec3 end) {
        return GrenadeManager.isRayOccludedBySmoke(level, start, end);
    }

    private boolean blinded() {
        return bot.hasEffect(MobEffects.BLINDNESS) || (!immuneToGasEffects(role) && GrenadeManager.inTeargas(bot));
    }

    boolean clear(Vec3 point) {
        Vec3 eye = bot.getEyePosition();
        return bot.brain.blocksClear(eye, point) && !smokeOccluded(eye, point);
    }

    private boolean smokeInScan;
    private int terminalExposure = Integer.MIN_VALUE;

    private boolean scanRay(Vec3 point) {
        bot.brain.work().raidRay();
        var eye = bot.getEyePosition();
        if (!bot.brain.blocksClear(eye, point)) return false;
        if (!smokeOccluded(eye, point)) return true;
        smokeInScan = true;
        return false;
    }

    private boolean sees(ServerPlayer player) {
        if (bot.raidMatch != null) {
            var work = bot.brain.work();
            long started = work.measure();
            boolean seen = perception.sees(bot, player, level.getServer().getTickCount(), this::scanRay);
            work.sight(started);
            return seen;
        }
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
            // Permission to return fire outside the zone does not extend through-wall sensing.
            if (bot.raidMatch != null && !inside(player)) continue;
            // A personal proximity hint must not supply live coordinates through smoke.
            if (smokeOccluded(bot.getEyePosition(), player.getBoundingBox().getCenter())) continue;
            // On the ship, close sensing is personal. Only a confirmed visual can be relayed.
            if (bot.raidMatch == null) {
                for (var peer : peers) {
                    if (peer != bot && peer.isAlive() && sameZone(peer) && proximityRole(peer.raid.role)) {
                        peer.raid.alert(player, RaidContacts.Fix.signal(player.getUUID(), player.position(),
                                level.getServer().getTickCount(), bot.getUUID(), RaidContacts.Source.PROXIMITY), false);
                    }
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
        Vec3 clue = incomingDirection(now);
        if (clue == null) clue = investigation.activeGoal();
        if (clue == null && now < watchUntil) clue = casualty;
        if (clue != null) {
            Vec3 clueDir = clue.subtract(bot.position()).multiply(1, 0, 1);
            if (clueDir.lengthSqr() > 1.0e-4 && clueDir.normalize().dot(dir) >= role.fovCos) return true;
        }
        return false;
    }

    // Read transient equipment and actions only after the observer has actually recognized this player.
    private void report(RaidOrders board, ServerPlayer player, int now) {
        var previous = board.recentIntel(player.getUUID(), now);
        if (previous != null && previous.tick() == now) return;
        var held = player.getMainHandItem();
        var gun = com.tacz.guns.api.item.IGun.getIGunOrNull(held);
        boolean sniper = gun != null && com.tacz.guns.api.TimelessAPI.getCommonGunIndex(gun.getGunId(held))
                .map(index -> "sniper".equals(index.getType())).orElse(false);
        boolean reloading = gun != null && com.tacz.guns.api.entity.IGunOperator.fromLivingEntity(player)
                .getSynReloadState().getStateType().isReloading();
        board.report(player.getUUID(), player.position(), now, bot.getUUID(), sniper, RaidLoop.rescuing(player), reloading);
        if (role.blackFox()) board.fox.see(player.getUUID(), player.position(), bot.position(),
                player.getLookAngle(), inside(player) && !bot.brain.blocksRaidApproach(player.position()), now);
    }

    private boolean scan(int now) {
        // Report every personal sighting before ranking targets. A focus order never grants LOS.
        var match = bot.raidMatch;
        var board = match == null ? null : match.sightings(zoneId, role, faction);
        var visible = new java.util.ArrayList<ServerPlayer>(4);
        var seenIds = match == null ? new java.util.HashSet<UUID>(4) : null;
        for (var player : level.players()) {
            if (!inRange(player)) continue;
            var id = player.getUUID();
            boolean tracked = player == target && sighted && lastVisualAt == now - 1;
            int parts;
            if (match != null) {
                var work = bot.brain.work();
                long started = work.measure();
                smokeInScan = false;
                var frame = perception.observe(bot, player, role, now, inVisionCone(player, now), tracked,
                        player == target, this::scanRay);
                work.sight(started);
                if (frame.blocked() && role.blackFox()) {
                    if (!smokeInScan) board.occluded(id, bot.getUUID(), now);
                    else if (player == target) {
                        var prior = memory.sight(id);
                        if (prior != null && prior.tick() > lastSmokeLoss && now - prior.tick() <= 40) {
                            // A disappearing silhouette is a single clue, not continuing fire.
                            lastSmokeLoss = prior.tick();
                            blockedBySmoke(id, prior.point().add(0, 1.2, 0), now, RaidSuppression.Trigger.LOST);
                        }
                    }
                }
                // Wait for the normal visual confirmation before tracking the player.
                // During that delay a new NPC duel must not turn us away from a
                // visible silhouette. Smoke, sound and second-hand reports do not count.
                if (match.terminal && frame.mask() != 0) terminalExposure = now;
                if (!frame.confirmed()) continue;
                parts = frame.mask();
            } else {
                // Keep the expedition mode's original two-ray recognition curve.
                boolean eyeClear = clear(player.getEyePosition());
                boolean bodyClear = clear(player.getBoundingBox().getCenter());
                if (!eyeClear && !bodyClear) continue;
                seenIds.add(id);
                int blockLight = level.getBrightness(LightLayer.BLOCK, player.blockPosition());
                double step = sightStep(role, bot.distanceToSqr(player), eyeClear && bodyClear,
                        inVisionCone(player, now), tracked, blockLight);
                double gain = Mth.clamp(sightGain.getOrDefault(id, 0.0) + step, 0.0, 1.0);
                if (gain <= 0) sightGain.remove(id);
                else sightGain.put(id, gain);
                if (gain < 1.0) continue;
                parts = (bodyClear ? 1 : 0) | (eyeClear ? 2 : 0);
            }
            memory.see(id, player.position(), now, bot.getUUID(), parts,
                    match != null && role.blackFox() && inside(player));
            visible.add(player);
            if (board != null) report(board, player, now);
        }
        if (match != null) perception.prune(now);
        else sightGain.entrySet().removeIf(entry -> {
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
        if (now < reportAt || target == null) return;
        var sight = memory.sight(target.getUUID());
        if (sight == null || sight.tick() != now) return;
        var fix = sight.relayed();
        reportAt = now + 10;
        if (!role.blackFox()) {
            broadcast(peers, now, RaidInvestigation.Event.REPORT, fix.point(), fix);
            return;
        }
        for (var peer : peers) {
            if (peer == bot || !peer.isAlive() || !sameZone(peer) || !peer.raid.role.blackFox()) continue;
            boolean partner = bot.raidMatch != null && bot.raidMatch.pairs.partners(bot.getUUID(), peer.getUUID());
            peer.raid.alert(target, fix, partner);
            if (peer.raid.target == null)
                peer.raid.receiveLead(RaidInvestigation.Event.REPORT, fix.point(), now, fix.player());
        }
    }

    private boolean receiveLead(RaidInvestigation.Event event, Vec3 point, int now, UUID id) {
        // A first radio call can be the very event that wakes a searcher. Projecting
        // the fix while still asleep would irreversibly move the clue upstairs.
        boolean stairs = crew != null && bot.raidMatch.archiveOpened && crew.contains(point);
        Vec3 clue = stairs && duty() == RaidPairs.Duty.SEARCH ? point : pursuit(point);
        if (!investigate(event, clue, now, id)) return false;
        if (event == RaidInvestigation.Event.FIGHT || stairs) wake();
        return true;
    }

    private void stopRoaming() {
        if (roam.goal() != null) bot.brain.stop();
        bot.brain.clearRoamAvoidance();
        roam.reset();
    }

    static int hearingRange(BotRole role, Cs2Ai.NoiseKind kind, boolean sneaking) {
        return hearingRange(role, kind, sneaking, false);
    }

    static int hearingRange(BotRole role, Cs2Ai.NoiseKind kind, boolean sneaking, boolean silentWalk) {
        return switch (kind) {
            case SHOT, QUIET_SHOT -> role.gunshotHear;
            case EXPLOSION, VANILLA_EXPLOSION -> role.gunshotHear + 10;
            case STEP -> sneaking || silentWalk ? 0 : role.stepHear;
            case STEP_ACTION -> sneaking ? 0 : role.stepHear;
            case DOOR, RELOAD, GRENADE_IMPACT -> Math.min(18, role.stepHear + 4);
        };
    }

    private boolean hostileToPlayers() {
        return !pierGuard && faction.hostilePlayer(bot.raidMatch != null && bot.raidMatch.provoked(zoneId));
    }

    private boolean soundSource(LivingEntity source) {
        if (dormant() || !(source instanceof ServerPlayer player) || player.isCreative()
                || !hostileToPlayers()
                || player.level() != level || !player.isAlive() || player.isSpectator()) return false;
        if (standaloneBoss) return !player.getTags().contains("cs2_icebreaker");
        return bot.raidMatch != null ? !bot.raidMatch.paused() && bot.raidMatch.participating(player)
                : accepts(player);
    }

    boolean hearsFight(LivingEntity source, Vec3 point, Cs2Ai.NoiseKind kind) {
        if (!soundSource(source)) return false;
        int range = hearingRange(role, kind, source.isShiftKeyDown(), kind == Cs2Ai.NoiseKind.STEP && BotSteps.silent(source));
        return range > 0 && bot.distanceToSqr(point) <= range * range;
    }

    void heard(LivingEntity source, Vec3 point, Cs2Ai.NoiseKind kind, int now, int emitted) {
        // The queue already sampled range and stance at emission. Only recheck membership now.
        if (!soundSource(source)) return;
        var sound = RaidContacts.Fix.signal(source.getUUID(), point, emitted, bot.getUUID(), RaidContacts.Source.SOUND);
        if ((kind == Cs2Ai.NoiseKind.SHOT || kind == Cs2Ai.NoiseKind.QUIET_SHOT)
                && bot.raidMatch != null && role.blackFox() && accepts(source)) {
            bot.raidMatch.orders(zoneId).heardShot(source.getUUID(), point, emitted);
            if (kind == Cs2Ai.NoiseKind.SHOT && now - emitted <= 10)
                blockedBySmoke(source.getUUID(), point.add(.5, 1.2, .5), now, RaidSuppression.Trigger.SOUND);
        }
        if (!memory.receive(sound, now) || target != null && lastContactAt >= emitted) return;
        wake();
        if (!investigate(RaidInvestigation.Event.FIGHT, pursuit(point), now, source.getUUID())) return;
        stopRoaming();
        // Radio a single location to idle foxes in this encounter. Never grant the shooter as a target.
        if (role.blackFox() && bot.raidMatch != null && !kind.footstep()
                && kind != Cs2Ai.NoiseKind.DOOR && kind != Cs2Ai.NoiseKind.RELOAD) {
            for (var peer : bot.raidMatch.allies(bot)) {
                if (!sameZone(peer) || !peer.raid.role.blackFox() || peer.raid.target != null || peer.raid.dormant()) continue;
                if (peer.raid.memory.receive(sound, now)
                        && peer.raid.receiveLead(RaidInvestigation.Event.FIGHT, point, now, source.getUUID())) {
                    peer.raid.stopRoaming();
                }
            }
        }
    }

    void tick(int now, List<TrainingBot> peers) {
        if (escape != null) {
            escape.tick(bot, now);
            return;
        }
        authorizedAt = -1;
        if (dormant()) return;
        if (role.painkiller()) {
            bot.removeEffect(MobEffects.MOVEMENT_SLOWDOWN);
            bot.removeEffect(MobEffects.DIG_SLOWDOWN);
        }
        if (role.regenPer40Ticks() > 0 && now % 40 == 0 && bot.isAlive() && bot.getHealth() < bot.getMaxHealth()) {
            bot.heal(role.regenPer40Ticks());
        }
        if ((now & 63) == 0) spent.keySet().removeIf(key -> now - key.tick > 200);
        if ((now & 63) == 0) retaliation.values().removeIf(until -> now >= until);
        if (role.blackFox() && bot.raidMatch != null) bot.brain.observeRaidSmoke(now);
        if (role.blackFox() && smokeEscape.tick(bot, now)) {
            shelter.clear();
            // Do not interrupt(): suppression retains the fixed incoming bearing and its original expiry.
            return;
        }
        fight(now, peers);
        if (bot.raidMatch != null && bossAi == null) tactics.travelPace(bot, now);
    }

    boolean firingBlank() { return firingBlank; }

    private void guardPost(int now, boolean blind) {
        duel.reset();
        if (tactics.emergency(bot, role, zoneId, null, now)) {
            bot.aimWeapon(false, now);
            return;
        }
        stopRoaming();
        RaidMovement.brake(bot);
        if (blind || !bot.raidMatch.guard.canSignal(now)) {
            bot.aimWeapon(false, now);
            return;
        }
        // Only warn the arriving squad in person. No aiming through the vessel,
        // smoke or a wall, and no repeated bursts while the team waits to board.
        ServerPlayer seen = null;
        double nearest = rangeSquared;
        for (var p : level.players()) {
            double d = bot.distanceToSqr(p);
            if (d > nearest || !bot.raidMatch.participating(p) || !inside(p) || !clear(p.getEyePosition())) continue;
            nearest = d;
            seen = p;
        }
        if (seen == null) {
            bot.aimWeapon(false, now);
            return;
        }
        var above = seen.getEyePosition().add(0, 1.3, 0);
        // Vanilla can level a mob's pitch between ticks. A close warning often
        // needs more elevation than one normal turn, even with yaw aligned.
        var delta = above.subtract(bot.getEyePosition());
        bot.setXRot((float) -Math.toDegrees(Math.atan2(delta.y, delta.horizontalDistance())));
        bot.reloadIfNeeded(now, bot.emptyMagazine());
        bot.aimWeapon(!bot.isReloading(), now);
        if (!bot.brain.turnToward(above) || !weaponReady(now) || bot.isReloading() || bot.emptyMagazine()
                || !clear(above)) return;
        // Keep the real weapon animation, report and ammo use. The server drops
        // the projectile before insertion, even if someone jumps across the line.
        firingBlank = true;
        authorizedAt = now;
        try {
            if (bot.shootAt(bot.getXRot(), bot.getYRot(), now) && bot.lastServerShotTick == now) {
                bot.raidMatch.guard.signalled(now);
                nextShot = now + 10;
                level.sendParticles(net.minecraft.core.particles.ParticleTypes.CRIT,
                        above.x, above.y, above.z, 4, .10, .05, .10, .02);
            }
        } finally {
            firingBlank = false;
            authorizedAt = -1;
        }
    }

    private void fight(int now, List<TrainingBot> peers) {
        boolean blind = blinded();
        if (pierGuard && !bot.raidMatch.guard.covers()) {
            guardPost(now, blind);
            return;
        }
        if (bossAi != null) {
            tickTerminalBoss(now, peers, blind);
            return;
        }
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
        if (!observed && nearby != null) {
            if (bot.raidMatch == null) {
                if (nearby != target || !sighted) acquire(nearby);
            } else if (nearby != target) {
                target = nearby;
                sighted = false;
                prediction.clear();
                throwing.reset();
            }
        }
        boolean contact = observed || nearby != null;
        boolean visible = observed || nearby != null && bot.raidMatch == null;
        if (contact) {
            if (visible) incoming = null;
            if (fox || role == BotRole.KNIGHT) wake();
            if (fox && observed)
                throwing.observe(target.getUUID(), target.position(), target.getLookAngle(), target.getEyeHeight(), now);
            if (fox && observed && role == BotRole.WEDGE)
                bot.raidMatch.orders(zoneId).command(bot.getUUID(), target.getUUID(), bot.position(), now);
            investigation.clear();
            investigating = null;
            lastSeen = target.position();
            lastContactAt = now;
            if (observed) share(peers, now);
            else memory.receive(RaidContacts.Fix.signal(target.getUUID(), lastSeen, now, bot.getUUID(),
                    RaidContacts.Source.PROXIMITY), now);
        } else if (pendingReport != null && searching && now >= reportAt
                && (target == null || target.getUUID().equals(pendingReport.player()))) {
            broadcast(peers, now, RaidInvestigation.Event.FIGHT, pendingReport.point(), pendingReport);
            reportAt = now + 10;
        }
        pendingReport = null;
        if (searching && patrol.lost(target != null, contact, role.hotMemory) && !bot.committedTreatment()) {
            var id = target.getUUID();
            var board = bot.raidMatch == null ? null : bot.raidMatch.sightings(zoneId, role, faction);
            var intel = memory.search(id, now, role.warmMemory, board);
            if (intel != null && intel.tick() < lastContactAt) intel = null;
            Vec3 searchOrigin = pursuit(intel == null ? lastSeen : intel.point());
            Vec3 drift = intel != null ? memory.sweep(intel, now) : Vec3.ZERO;
            Vec3 guessed = intel != null && intel.source() != RaidContacts.Source.SIGHT || lastSeen == null
                    ? null : prediction.expected(lastSeen, now, bot.brain::inArea);
            Vec3 dir = drift.horizontalDistanceSqr() > .0001 ? drift
                    : guessed != null && guessed.distanceToSqr(searchOrigin) > .25 ? guessed.subtract(searchOrigin)
                    : searchOrigin == null ? null : searchOrigin.subtract(bot.position());
            int age = now - (intel == null ? lastContactAt : intel.tick());
            int remaining = role.warmMemory - Math.max(role.hotMemory, age);
            forget(target);
            contact = false;
            if (searchOrigin != null && !bot.brain.blocksRaidApproach(searchOrigin) && remaining > 0
                    && investigation.offerSearch(searchOrigin, dir, now, remaining, duty)) {
                investigating = id;
            }
        }
        if (crew != null) {
            // A report, sound or sight has a finite lifetime. Never read a hidden target's position.
            Vec3 evidence = target == null ? investigation.evidence(now) : lastSeen;
            boolean press = crew.pursue(bot.raidMatch.archiveOpened, awake, duty, evidence);
            // Also admit the return path after a role change or loss of contact downstairs.
            bot.brain.crewRoute(press || crew.contains(bot.position()) ? crew : null);
        }
        // Always let emergency movement take precedence. The reaction never samples
        // a hidden target, advances normal aim or borrows an exit-prediction shot.
        double healthRatio = bot.getHealth() / Math.max(1f, bot.getMaxHealth());
        if (bossSquad != null) {
            if (bot.getUUID().equals(bossSquad.bossId())) {
                bossSquad.updateBoss(bot.isAlive(), bot.position(), healthRatio, now - bossLastHitTick <= 60, now);
            }
            int aliveGuards = 0;
            for (var peer : peers) {
                if (peer.isAlive() && peer.raid != null && peer.raid.bossSquad() == bossSquad
                        && !peer.getUUID().equals(bossSquad.bossId())) {
                    aliveGuards++;
                }
            }
            bossSquad.setAliveGuards(aliveGuards);
        }
        if (bot.raidMatch != null && (contact || blind || suppression.active() || incomingDirection(now) != null))
            tactics.readyWeapon(bot, now);
        if (tactics.emergency(bot, role, zoneId, lastSeen, now)) {
            interrupt();
            bot.brain.clearRoamAvoidance();
            roam.reset();
            bot.aimWeapon(false, now);
            return;
        }
        // The door is never opened by the bend guards. If displaced through an open
        // doorway, use an outward-only path and resume normal orders on the outside.
        if (bendExit != null && bot.brain.blocksRaidApproach(bot.position())) {
            stopRoaming();
            tactics.endStealth();
            suppression.cancel();
            bot.brain.moveRaid(bendExit, now);
            bot.aimWeapon(false, now);
            return;
        }
        if (visible && terminalExposure == now && duel.inBurst(now) && !bot.treating()
                && duel.tick(bot, peers, rangeSquared, now, true)) return;
        if (fox && !visible && !blind && bot.raidMatch.counter.respond(bot, peers, now)) return;
        boolean covering = fox && bot.raidMatch.counter.cover(bot, visible ? target.getEyePosition() : null, now);
        if (covering) {
            suppression.cancel();
            if (!visible) return;
        }
        if (suppression.active()) {
            shelter.clear();
            tactics.endStealth();
            if (blind || !fox || suppression.yieldToSight(visible ? target.getUUID() : null, now)) suppression.cancel();
            else if (suppression.tick(bot, peers, now)) return;
        }
        if (searching) {
            var mode = bot.raidMatch == null ? AimEscalation.Mode.EXPEDITION
                    : fox && target != null && !inside(target) ? AimEscalation.Mode.CROSS_ZONE
                    : AimEscalation.Mode.ICEBREAKER;
            aim.tick(target, now, visible, role.fastAim(), delay, mode);
        }
        if (fox) {
            if (visible || blind || bot.treating() || !tactics.canRespond(now)) shelter.clear();
            else if (shelter.react(bot, incoming, now)) {
                stopRoaming();
                tactics.endStealth();
                return;
            }
        }
        boolean patrolShot = covering || fox && patrol.engage(now, bot.position(), bot.holdingAim(now) ? bot.getMainHandItem() : null,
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
        investigation.assign(duty);
        Vec3 clue = !contact && searching && target == null
                ? investigation.next(bot.position(), bot.getId(), now, bot.brain::inArea,
                        point -> bot.brain.wasRejected(point, now) || dangerous(point, now), dwellTicks,
                        (point, watch) -> {
                            if (!RaidMovement.clear(bot, point)) return false;
                            Vec3 from = point.add(0, bot.getEyeHeight(), 0), to = watch.add(0, 1.2, 0);
                            return bot.brain.blocksClear(from, to) && !smokeOccluded(from, to);
                        }) : null;
        if (searching && wasMoving && clue == null && !investigation.dwelling(now)) {
            investigation.clear();
            bot.brain.stop();
        }
        boolean watching = fox && now < watchUntil && target == null && searching && !investigation.searching(now);
        boolean searchPause = !contact && searching && target == null && clue == null && investigation.dwelling(now);
        // Follow the outdoor route for a report or noise at the pump. A
        // straight investigation can stall against the tanks and expire
        // before reaching cover. Keep its evidence and original deadline.
        var sector = bot.brain.terminalPost();
        Vec3 pumpLead = target != null ? lastSeen : clue == null ? null : investigation.evidence(now);
        boolean advanceToPump = sector != null && searching && !visible && early == null
                && roam.openingPending() && !bot.treating() && incomingDirection(now) == null
                && sector.approachPump(bot.position(), pumpLead);
        if (advanceToPump) clue = null;
        boolean patrolMove = advanceToPump
                || roaming && searching && clue == null && !searchPause && target == null && !watching;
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
                if (peer.raid.investigate(RaidInvestigation.Event.RALLY, rally, now,
                        observed ? target.getUUID() : investigating)
                        && ++followers >= 2) break;
            }
        }
        // Arrival clears the waypoint before the patrol dwell ends. Release patrol-only
        // restrictions even then, before tactics can issue a combat or evasion order.
        if (!patrolMove) stopRoaming();
        if (bot.raidMatch != null && (early != null || watching)) tactics.readyWeapon(bot, now);
        boolean permit = tactics.tick(bot, role, zoneId, blind || clue != null || advanceToPump ? null : target,
                lastSeen, visible, now, duty, exit, early != null, patrolShot);
        if (blind || tactics.evading()) {
            interrupt();
            // Grenade evasion owns the new path. Do not stop it or replace it with a patrol leg.
            bot.brain.clearRoamAvoidance();
            roam.reset();
            bot.aimWeapon(false, now);
            return;
        }
        Vec3 hit = incomingDirection(now);
        if (!visible && hit != null && !bot.committedTreatment()) {
            if (target == null) RaidMovement.brake(bot);
            bot.brain.turnToward(hit.add(0, 1.2, 0));
            bot.aimWeapon(fox && !bot.isReloading() && !bot.emptyMagazine(), now);
            return;
        }
        if (faction != RaidFaction.LEGACY && faction != RaidFaction.CIVILIAN && bot.raidMatch != null) {
            if (target == null && !watching && tactics.canPatrol(now) && !bot.treating()) {
                if (duel.tick(bot, peers, rangeSquared, now, terminalExposure == now)) {
                    stopRoaming();
                    return;
                }
            } else duel.reset();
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
        if (clue != null || searchPause || target == null || advanceToPump) {
            boolean walking = false;
            if (tactics.canPatrol(now) && (patrolMove || clue != null || searchPause)) {
                boolean hadGoal = roam.goal() != null;
                boolean roamingMove = clue == null && !searchPause;
                boolean returning = roamingMove && crew != null && crew.contains(bot.position());
                var waypoint = clue != null ? clue : searchPause ? null : returning ? crew.post() : roam.next(bot, now);
                if (bot.brain.watchingSmoke(now)) return;
                if (fox && clue != null && duty == RaidPairs.Duty.SEARCH && !descending(clue)
                        && (crew == null || !crew.contains(clue))) {
                    var board = bot.raidMatch.orders(zoneId);
                    waypoint = board.advance.route(bot, clue, board, now);
                    if (waypoint == null) {
                        RaidMovement.brake(bot);
                        bot.brain.turnToward(clue.add(0, 1.2, 0));
                        bot.aimWeapon(!bot.isReloading() && !bot.emptyMagazine(), now);
                        return;
                    }
                }
                if (waypoint != null) {
                    bot.brain.moveRaid(waypoint, now, roamingMove);
                    walking = true;
                } else if (searchPause || roam.dwelling(now)) {
                    RaidMovement.brake(bot);
                    Vec3 watch = investigation.watch(now);
                    if (watch != null) bot.brain.turnToward(watch.add(0, 1.2, 0));
                    else {
                        float sweepYaw = bot.getYRot() + (float) (Math.sin(now * 0.08 + bot.getId()) * 2.2);
                        bot.setYRot(sweepYaw);
                        bot.setYHeadRot(sweepYaw);
                    }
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
        Vec3 guard = visible || crossingShot ? null : tactics.guardWatch(now);
        double offset = visible && !crossingShot ? .55 + .40 * bot.getRandom().nextDouble() : 0;
        Vec3 point = crossingShot ? early.add(0, 1.2, 0) : visible ? aim.point(bot.getEyePosition(), target.getBoundingBox(), target.getEyeY(),
                side, offset) : (guard == null ? lastSeen : guard).add(0, 1.2, 0);
        if (visible && !crossingShot && bot.raidMatch != null) {
            var frame = perception.current(target.getUUID(), now);
            if (frame == null) return;
            if (aim.stage() == AimEscalation.Stage.AIR && permit && now >= nextShot && aim.ready(now)) {
                var box = target.getBoundingBox();
                Vec3 opposite = aim.point(bot.getEyePosition(), box, target.getEyeY(), -side, offset);
                Vec3 above = box.getCenter().add(0, box.getYsize() * .5 + .65, 0);
                point = RaidPerception.Frame.warning(point, opposite, above, this::clear);
                if (point == null) return; // Never redirect a deliberate warning onto a body part.
            } else point = frame.choose(aim.stage(), point, this::clear);
        }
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
        bot.aimWeapon((visible || crossingShot || guard != null || bot.brain.watchingSmoke(now))
                && !bot.isReloading() && !bot.isSprinting(), now);
        if (!permit || now < nextShot || !crossingShot && (!visible || !aim.ready(now))) return;
        if (fox && !RaidSuppression.safe(bot, peers, bot.getEyePosition(), point)) return;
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

    boolean freeToFlank(int now) {
        return role.blackFox() && target == null && !dormant() && !bot.isNoAi() && !suppression.active()
                && !blinded() && !bot.treating() && !bot.committedTreatment()
                && !bot.isReloading() && !bot.emptyMagazine() && tactics.canPatrol(now);
    }

    void startResponse() {
        stopRoaming();
        tactics.release();
        investigation.clear();
        investigating = null;
        incoming = null;
        prediction.clear();
        throwing.reset();
        patrol.reset();
        aim.reset();
        sighted = crossingShot = false;
    }

    boolean weaponReady(int now) { return now >= nextShot; }

    boolean suppress(Vec3 point, int now) {
        if (!suppression.active() || !weaponReady(now)) return false;
        aimPoint = point;
        suppressing = true;
        authorizedAt = now;
        try {
            if (!bot.shootAt(bot.getXRot(), bot.getYRot(), now) || bot.lastServerShotTick != now) return false;
            nextShot = now + 2;
            bot.brain.trace(now, "raid_suppress", role.name(), point);
            return true;
        } finally {
            authorizedAt = -1;
            suppressing = false;
        }
    }

    boolean fireAtBot(TrainingBot enemy, Vec3 point, int now) {
        if (!accepts(enemy) || !clear(point) || !weaponReady(now) || blinded() || tactics.evading()) return false;
        aimPoint = point;
        duelShot = true;
        authorizedAt = now;
        try {
            if (!bot.shootAt(bot.getXRot(), bot.getYRot(), now) || bot.lastServerShotTick != now) return false;
            nextShot = now + 6;
            bot.brain.trace(now, "raid_duel", enemy.raid.faction.name(), point);
            return true;
        } finally {
            authorizedAt = -1;
            duelShot = false;
        }
    }

    boolean canFire(int now) {
        return now == authorizedAt && bot.isAlive() && !tactics.evading()
                && (firingBlank || duelShot || suppressing || crossingShot || aim.ready(now)) && !blinded();
    }

    void launch(Projectile bullet, int now) {
        if (duelShot) bullet.getPersistentData().putBoolean("cs2ai_duel", true);
        bullet.getPersistentData().putBoolean("cs2ai_air", !duelShot && !suppressing && aim.stage() == AimEscalation.Stage.AIR);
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

    private boolean isPlayerVulnerable(ServerPlayer player) {
        if (player.isUsingItem() || player.containerMenu != player.inventoryMenu) return true;
        var held = player.getMainHandItem();
        if (com.tacz.guns.api.item.IGun.getIGunOrNull(held) != null) {
            return com.tacz.guns.api.entity.IGunOperator.fromLivingEntity(player)
                    .getSynReloadState().getStateType().isReloading();
        }
        return false;
    }

    private boolean safeFromAllies(Vec3 eye, Vec3 end, List<TrainingBot> peers) {
        for (var peer : peers) {
            if (peer != bot && peer.isAlive() && sameZone(peer)
                    && RaidSuppression.blocks(peer.getBoundingBox(), eye, end)) return false;
        }
        return true;
    }

    private void tickTerminalBoss(int now, List<TrainingBot> peers, boolean blind) {
        bot.updateMagazine(now);
        bot.updatePosture(now);
        if (blind && !bossWasBlind) bossAi.onContused(now);
        bossWasBlind = blind;
        if (target != null && (!accepts(target) || now - lastContactAt >= role.warmMemory)) {
            forget(target);
        }
        double healthRatio = bot.getHealth() / Math.max(1f, bot.getMaxHealth());
        if (bossSquad != null) {
            if (bot.getUUID().equals(bossSquad.bossId())) {
                bossSquad.updateBoss(bot.isAlive(), bot.position(), healthRatio, now - bossLastHitTick <= 60, now);
            }
            int aliveGuards = 0;
            for (var peer : peers) {
                if (peer.isAlive() && peer.raid != null && peer.raid.bossSquad() == bossSquad
                        && !peer.getUUID().equals(bossSquad.bossId())) {
                    aliveGuards++;
                }
            }
            bossSquad.setAliveGuards(aliveGuards);
        }
        if (tactics.emergency(bot, role, zoneId, lastSeen, now)) {
            bossWasMelee = false;
            bot.drawPrimaryGun(now);
            interrupt();
            bot.aimWeapon(false, now);
            return;
        }
        var snapshots = new java.util.ArrayList<TerminalBossAi.EnemySnapshot>(4);
        var visiblePlayers = new java.util.HashMap<UUID, ServerPlayer>();
        var smokePlayers = new java.util.HashMap<UUID, ServerPlayer>();
        for (var player : level.players()) {
            if (!inRange(player)) continue;
            var eye = bot.getEyePosition();
            var pEye = player.getEyePosition();
            var pMid = player.getBoundingBox().getCenter();
            boolean wallClear = bot.brain.blocksClear(eye, pEye) || bot.brain.blocksClear(eye, pMid);
            if (!wallClear) continue;
            boolean inCone = bot.distanceToSqr(player) <= 64 || inVisionCone(player, now);
            boolean smokeBlocked = smokeOccluded(eye, pEye) && smokeOccluded(eye, pMid);
            if (smokeBlocked) {
                // Smoke blocks sight: only include previously spotted targets using remembered lastSeen.
                var prior = memory.sight(player.getUUID());
                if (prior != null && now - prior.tick() <= 200) {
                    Vec3 pos = prior.point();
                    snapshots.add(new TerminalBossAi.EnemySnapshot(player.getUUID(), pos,
                            bot.position().distanceTo(pos), pos.y - bot.getY(),
                            false, false, true, false));
                    smokePlayers.put(player.getUUID(), player);
                }
                continue;
            }
            if (!inCone && player != target) continue;
            memory.see(player.getUUID(), player.position(), now, bot.getUUID(), 3, true);
            visiblePlayers.put(player.getUUID(), player);
            snapshots.add(new TerminalBossAi.EnemySnapshot(player.getUUID(), player.position(),
                    bot.distanceTo(player), player.getY() - bot.getY(),
                    true, true, false, isPlayerVulnerable(player)));
        }
        boolean playerInView = bot.raidMatch != null && bot.raidMatch.terminal && !visiblePlayers.isEmpty();
        if (playerInView) {
            if (!blind && !bot.treating() && duel.inBurst(now)
                    && duel.tick(bot, peers, rangeSquared, now, true)) return;
            // Non-idle decisions bypass the duel tick. Drop any stale NPC warm-up too.
            duel.reset();
        }
        if (!visiblePlayers.isEmpty() && bossSquad != null) {
            ServerPlayer closest = null;
            double bestDist = Double.POSITIVE_INFINITY;
            for (var p : visiblePlayers.values()) {
                double d = bot.distanceToSqr(p);
                if (d < bestDist) {
                    bestDist = d;
                    closest = p;
                }
            }
            if (closest != null) {
                bossSquad.reportThreat(closest.getUUID(), closest.position(), now);
                if ((role == BotRole.GUARD_GLUHAR_SCOUT || role == BotRole.BOSS_GLUHAR)
                        && bossSquad.onScoutContact(now)) {
                    BotVoice.emit(bot, zoneId, BotVoice.Cue.GLUHAR_ASSAULT);
                }
            }
        }
        if (target != null && !visiblePlayers.containsKey(target.getUUID()) && !smokePlayers.containsKey(target.getUUID()) && lastSeen != null) {
            snapshots.add(new TerminalBossAi.EnemySnapshot(target.getUUID(), lastSeen,
                    bot.position().distanceTo(lastSeen), lastSeen.y - bot.getY(),
                    false, false, false, false));
        }
        if (snapshots.isEmpty() && bossSquad != null) {
            UUID sId = bossSquad.sharedThreatId(now);
            Vec3 sPos = bossSquad.sharedThreatPos(now);
            if (sId != null && sPos != null) {
                snapshots.add(new TerminalBossAi.EnemySnapshot(sId, sPos,
                        bot.position().distanceTo(sPos), sPos.y - bot.getY(),
                        false, false, false, false));
            }
        }

        TerminalBossAi.BrotherState brother = null;
        if (brotherId != null) {
            for (var peer : peers) {
                if (peer != bot && peer.getUUID().equals(brotherId) && peer.level() == level && sameZone(peer)) {
                    boolean alive = peer.isAlive();
                    var bTarget = alive ? peer.raid.target : null;
                    var bThreatPos = alive && bTarget != null ? peer.raid.lastSeen : null;
                    brother = new TerminalBossAi.BrotherState(alive, peer.position(),
                            alive && now - peer.raid.bossLastHitTick <= 60,
                            alive ? peer.getHealth() / Math.max(1f, peer.getMaxHealth()) : 0,
                            bTarget == null ? null : bTarget.getUUID(), bThreatPos);
                    break;
                }
            }
        }

        boolean inCover = lastSeen != null && RaidMovement.concealed(bot, bot.position(), lastSeen);
        boolean hasMed = bot.hasMedical() && bot.getHealth() < bot.getMaxHealth() * .72f;
        boolean hasGren = now >= bossNextGrenade && (!bot.grenade("he").isEmpty() || !bot.grenade("flash").isEmpty());
        var decision = bossAi.decide(now, bot.position(), healthRatio,
                inCover, hasMed, hasGren, bot.emptyMagazine(), bot.lowAmmo(), snapshots, brother,
                bossSquad == null ? null : bossSquad.snapshot(now), bot.getRandom().nextDouble());
        bossLastAction = decision.action();

        if (decision.callForSavages()) {
            BotVoice.emit(bot, zoneId, BotVoice.Cue.TAGILLA_RALLY);
            Vec3 rally = decision.moveGoal() != null ? decision.moveGoal() : bot.position();
            int called = 0;
            for (var peer : peers) {
                if (peer == bot || !peer.isAlive() || peer.raid == null || peer.level() != level
                        || !sameZone(peer) || peer.raid.role != BotRole.ROGUE || peer.raid.target != null
                        || peer.distanceToSqr(bot) > 36 * 36) continue;
                if (peer.raid.investigate(RaidInvestigation.Event.RALLY, rally, now, decision.focusTarget())
                        && ++called >= 3) break;
            }
        }

        ServerPlayer focusPlayer = decision.focusTarget() == null ? null : visiblePlayers.get(decision.focusTarget());
        if (focusPlayer != null) {
            if (focusPlayer != target || !sighted) acquire(focusPlayer);
            lastSeen = focusPlayer.position();
            lastContactAt = now;
            lastVisualAt = now;
        } else if (decision.focusTarget() != null && smokePlayers.containsKey(decision.focusTarget())) {
            target = smokePlayers.get(decision.focusTarget());
            sighted = false;
        } else if (decision.focusTarget() == null) {
            sighted = false;
        }

        var action = decision.action();
        boolean meleeAction = action == TerminalBossAi.Action.MELEE_CHASE || action == TerminalBossAi.Action.MELEE_STRIKE;
        if (meleeAction) {
            if (!bossWasMelee) {
                bossWasMelee = true;
                BotVoice.emit(bot, zoneId, BotVoice.Cue.TAGILLA_MELEE);
            }
            bot.drawMelee(now);
            bot.aimWeapon(false, now);
            Vec3 goal = decision.moveGoal();
            if (goal != null) {
                bot.brain.turnToward(goal.add(0, 1.2, 0));
                bot.brain.moveRaid(goal, now);
                bot.getNavigation().setSpeedModifier(1.32 * bot.postureMovement(now));
            }
            if (action == TerminalBossAi.Action.MELEE_STRIKE && focusPlayer != null) {
                bot.performMeleeStrike(focusPlayer, now);
            }
            return;
        }
        bossWasMelee = false;
        bot.drawPrimaryGun(now);

        boolean focusVisible = focusPlayer != null;
        aim.tick(focusVisible ? focusPlayer : target, now, focusVisible, true, delay, AimEscalation.Mode.ICEBREAKER);
        if (focusVisible && !role.warnsBeforeFire()) aim.skipWarning(now);

        switch (action) {
            case IDLE -> {
                // Only idle, opt-in raid placements can duel. Standalone practice and
                // brother support keep their own decisions and never enter this branch.
                if (faction == RaidFaction.BOSS && bot.raidMatch != null && !blind
                        && !bot.treating() && duel.tick(bot, peers, rangeSquared, now, playerInView)) return;
                bot.reloadIfNeeded(now, true);
                bot.aimWeapon(!bot.isReloading() && !bot.emptyMagazine(), now);
            }
            case HEAL_IN_COVER -> {
                RaidMovement.brake(bot);
                boolean safe = !focusVisible && lastSeen != null && RaidMovement.concealed(bot, bot.position(), lastSeen);
                if (bot.tryMedical(now, safe)) BotVoice.emit(bot, zoneId, BotVoice.healCue(role));
                bot.aimWeapon(false, now);
            }
            case RUN_TO_COVER, HOLD_COVER -> {
                if (lastSeen != null) {
                    var post = RaidMovement.post(bot, new RaidSquad(), lastSeen, action == TerminalBossAi.Action.RUN_TO_COVER);
                    if (action == TerminalBossAi.Action.HOLD_COVER && inCover) {
                        RaidMovement.brake(bot);
                        bot.brain.turnToward(lastSeen.add(0, 1.2, 0));
                    } else {
                        RaidMovement.approach(bot, post.hide(), .30, now);
                    }
                }
                bot.reloadIfNeeded(now, !focusVisible || bot.emptyMagazine());
                bot.aimWeapon(!bot.isReloading() && !bot.emptyMagazine(), now);
            }
            case SEARCH -> {
                Vec3 goal = decision.moveGoal();
                if (goal != null && bot.brain.inArea(goal)) {
                    bot.brain.moveRaid(goal, now);
                    bot.getNavigation().setSpeedModifier(1.15 * bot.postureMovement(now));
                }
                bot.reloadIfNeeded(now, true);
                bot.aimWeapon(!bot.isReloading() && !bot.emptyMagazine(), now);
            }
            case AMBUSH_GRENADE -> {
                Vec3 goal = decision.moveGoal();
                int stagger = role == BotRole.GUARD_RESHALA ? TerminalBossSquad.RESHALA_GRENADE_STAGGER_TICKS : 120;
                var item = bot.grenade("he");
                if (item.isEmpty()) item = bot.grenade("flash");
                if (goal != null && !item.isEmpty()) {
                    var id = GrenadeManager.utilityGrenadeId(item);
                    if (id != null && RaidSquad.permittedUtility(id.getNamespace(), id.getPath())) {
                        var grenade = new BotGrenades.Throw(id.getPath(), false, item);
                        var aimRot = BotGrenades.aim(bot, goal, grenade, 0);
                        if (aimRot != null && (bossSquad == null || bossSquad.tryClaimSquadGrenade(now, stagger))) {
                            aimRot.apply(bot);
                            if (BotGrenades.release(bot, grenade, 0)) {
                                bossAi.onGrenadeThrown(now);
                                bossNextGrenade = now + TerminalBossAi.TAGILLA_AMBUSH_GRENADE_COOLDOWN;
                                bot.swing(net.minecraft.world.InteractionHand.MAIN_HAND, true);
                                BotVoice.emit(bot, zoneId, BotVoice.grenadeThrowCue(role, false));
                            }
                        }
                    }
                }
            }
            case USE_STIM -> {
                if (bossSquad == null || bossSquad.tryClaimStim(now)) {
                    bot.addEffect(new net.minecraft.world.effect.MobEffectInstance(MobEffects.REGENERATION, 160, 2));
                    bot.addEffect(new net.minecraft.world.effect.MobEffectInstance(MobEffects.MOVEMENT_SPEED, 200, 1));
                    bot.addEffect(new net.minecraft.world.effect.MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 200, 0));
                    level.sendParticles(net.minecraft.core.particles.ParticleTypes.HAPPY_VILLAGER,
                            bot.getX(), bot.getY() + 1.1, bot.getZ(), 10, 0.35, 0.5, 0.35, 0.02);
                    BotVoice.emit(bot, zoneId, BotVoice.Cue.SANITAR_STIM);
                }
                bot.aimWeapon(!bot.isReloading() && !bot.emptyMagazine(), now);
            }
            case HEAL_ALLY -> {
                UUID reqId = bossSquad == null ? null : bossSquad.healRequester(now);
                TrainingBot injured = null;
                if (reqId != null) {
                    for (var peer : peers) {
                        if (peer.isAlive() && peer.getUUID().equals(reqId)) {
                            injured = peer;
                            break;
                        }
                    }
                }
                if (injured != null) {
                    if (bot.distanceToSqr(injured) <= 36.0 && now >= nextHealAlly) {
                        injured.heal(28.0f);
                        level.sendParticles(net.minecraft.core.particles.ParticleTypes.HAPPY_VILLAGER,
                                injured.getX(), injured.getY() + 1.1, injured.getZ(), 12, 0.4, 0.5, 0.4, 0.02);
                        if (bossSquad != null) bossSquad.clearHealRequest(injured.getUUID());
                        nextHealAlly = now + 100;
                        BotVoice.emit(bot, zoneId, BotVoice.Cue.SANITAR_HEAL);
                    } else if (bot.brain.inArea(injured.position())) {
                        bot.brain.moveRaid(injured.position(), now);
                        bot.getNavigation().setSpeedModifier(1.20 * bot.postureMovement(now));
                    }
                } else if (bossSquad != null) {
                    bossSquad.clearHealRequest(reqId);
                }
                bot.aimWeapon(false, now);
            }
            case SEEK_BOSS_HEAL -> {
                if (bossSquad != null && bossSquad.bossAlive() && bossSquad.bossPos() != null) {
                    bossSquad.requestHeal(bot.getUUID(), bot.position(), now);
                    Vec3 bossPos = bossSquad.bossPos();
                    if (bot.distanceToSqr(bossPos) > 16.0 && bot.brain.inArea(bossPos)) {
                        bot.brain.moveRaid(bossPos, now);
                        bot.getNavigation().setSpeedModifier(1.25 * bot.postureMovement(now));
                    } else {
                        RaidMovement.brake(bot);
                    }
                }
                if (focusVisible && !bot.isReloading()) {
                    bossShootAt(focusPlayer, now, peers);
                } else {
                    bot.aimWeapon(!bot.isReloading() && !bot.emptyMagazine(), now);
                }
            }
            case FLANK_COVER -> {
                Vec3 anchor = bossSquad != null && bossSquad.bossPos() != null ? bossSquad.bossPos() : decision.moveGoal();
                if (anchor != null) {
                    double desired = switch (role) {
                        case GUARD_RESHALA -> 10.0;
                        case GUARD_SANITAR -> 14.0;
                        case GUARD_GLUHAR_SECURITY -> 11.0;
                        default -> 12.0;
                    };
                    Vec3 goal = anchor;
                    if (lastSeen != null) {
                        Vec3 dir = RaidMovement.horizontal(lastSeen.subtract(anchor));
                        if (dir.lengthSqr() > 1.0e-4) {
                            double sideSign = (bot.getId() & 1) == 0 ? 1.0 : -1.0;
                            Vec3 candidate = anchor.add(dir.scale(desired * 0.7))
                                    .add(RaidMovement.side(dir).scale(sideSign * desired * 0.45));
                            if (bot.brain.inArea(candidate)) goal = candidate;
                        }
                    }
                    if (bot.distanceToSqr(goal) > 6.25 && bot.brain.inArea(goal)) {
                        bot.brain.moveRaid(goal, now);
                        bot.getNavigation().setSpeedModifier(1.22 * bot.postureMovement(now));
                    } else {
                        RaidMovement.brake(bot);
                    }
                }
                if (focusVisible && !bot.isReloading()) {
                    bossShootAt(focusPlayer, now, peers);
                } else if (lastSeen != null) {
                    bot.brain.turnToward(lastSeen.add(0, 1.2, 0));
                    bot.aimWeapon(!bot.isReloading() && !bot.emptyMagazine(), now);
                }
            }
            case SHOOT_TO_SMOKE, SUPPRESS_AFTER_GRENADE -> {
                Vec3 base = decision.moveGoal() != null ? decision.moveGoal() : lastSeen;
                if (base != null && !bot.isReloading() && !bot.emptyMagazine()) {
                    var eye = bot.getEyePosition();
                    Vec3 dir = base.add(0, 1.2, 0).subtract(eye);
                    if (dir.lengthSqr() > 1.0e-4) {
                        double yawRad = Math.atan2(-dir.x, dir.z) + Math.toRadians((2 * bot.getRandom().nextDouble() - 1) * 6.0);
                        double pitchRad = Math.atan2(dir.y, dir.horizontalDistance()) + Math.toRadians((2 * bot.getRandom().nextDouble() - 1) * 3.0);
                        double h = Math.cos(pitchRad);
                        Vec3 end = eye.add(new Vec3(-Math.sin(yawRad) * h, Math.sin(pitchRad), Math.cos(yawRad) * h).scale(48));
                        float yaw = (float) Math.toDegrees(yawRad);
                        float pitch = (float) -Math.toDegrees(pitchRad);
                        bot.setYRot(yaw);
                        bot.setYHeadRot(yaw);
                        bot.setXRot(pitch);
                        bot.aimWeapon(true, now);
                        if (now >= nextShot && safeFromAllies(eye, end, peers)) {
                            bossSuppressShot(end, pitch, yaw, now);
                        }
                    }
                } else {
                    bot.reloadIfNeeded(now, true);
                }
            }
            case ZIGZAG_ADVANCE, DOGFIGHT, ATTACK_MOVING, SHOOT_FROM_PLACE, GUARD_BROTHER -> {
                Vec3 move = decision.moveGoal();
                if (action == TerminalBossAi.Action.ZIGZAG_ADVANCE && move != null) {
                    Vec3 fwd = RaidMovement.horizontal(move.subtract(bot.position()));
                    Vec3 sideVec = RaidMovement.side(fwd).scale(bossAi.zigzagSide(now) * 2.5);
                    Vec3 zigGoal = bot.position().add(fwd.scale(4)).add(sideVec);
                    Vec3 chosen = bot.brain.inArea(zigGoal) && RaidMovement.clear(bot, zigGoal) ? zigGoal : move;
                    bot.brain.moveRaid(chosen, now);
                    bot.getNavigation().setSpeedModifier(1.18 * bot.postureMovement(now));
                } else if (action == TerminalBossAi.Action.DOGFIGHT && focusPlayer != null) {
                    Vec3 fwd = RaidMovement.horizontal(focusPlayer.position().subtract(bot.position()));
                    Vec3 strafe = focusPlayer.position().add(RaidMovement.side(fwd).scale(bossAi.zigzagSide(now) * 2.8));
                    if (bot.brain.inArea(strafe)) RaidMovement.approach(bot, strafe, .26, now);
                } else if (action == TerminalBossAi.Action.GUARD_BROTHER && move != null) {
                    bot.brain.moveRaid(move, now);
                    bot.getNavigation().setSpeedModifier(1.22 * bot.postureMovement(now));
                } else if (action == TerminalBossAi.Action.SHOOT_FROM_PLACE) {
                    RaidMovement.brake(bot);
                } else if (move != null && bot.distanceToSqr(move) > 16) {
                    bot.brain.moveRaid(move, now);
                    bot.getNavigation().setSpeedModifier(1.08 * bot.postureMovement(now));
                }
                boolean loading = bot.isReloading();
                bot.reloadIfNeeded(now, !focusVisible || bot.emptyMagazine());
                if (!loading && bot.isReloading()) BotVoice.emit(bot, zoneId, BotVoice.reloadCue(role));
                if (focusVisible && !bot.isReloading()) {
                    bossShootAt(focusPlayer, now, peers);
                } else if (move != null) {
                    bot.brain.turnToward(move.add(0, 1.2, 0));
                    bot.aimWeapon(!bot.isReloading() && !bot.emptyMagazine(), now);
                }
            }
        }
    }

    private void bossShootAt(ServerPlayer focusPlayer, int now, List<TrainingBot> peers) {
        double offset = .55 + .40 * bot.getRandom().nextDouble();
        Vec3 point = aim.point(bot.getEyePosition(), focusPlayer.getBoundingBox(), focusPlayer.getEyeY(), side, offset);
        Vec3 toward = point.subtract(bot.getEyePosition());
        float yaw = (float) Math.toDegrees(Math.atan2(-toward.x, toward.z));
        float pitch = (float) -Math.toDegrees(Math.atan2(toward.y, toward.horizontalDistance()));
        float turn = bossAi.isContused(now) ? 0.55f : aim.turnFraction(now);
        if (turn < 1) {
            yaw = bot.getYRot() + turn * Mth.wrapDegrees(yaw - bot.getYRot());
            pitch = bot.getXRot() + turn * (pitch - bot.getXRot());
        }
        bot.setYRot(yaw);
        bot.setYHeadRot(yaw);
        bot.setXRot(pitch);
        bot.aimWeapon(!bot.isSprinting(), now);
        if (now >= nextShot && aim.ready(now) && clear(point) && safeFromAllies(bot.getEyePosition(), point, peers)) {
            aimPoint = point;
            authorizedAt = now;
            try {
                if (bot.shootAt(pitch, yaw, now) && bot.lastServerShotTick == now) {
                    side = -side;
                    nextShot = now + 2;
                    bot.brain.trace(now, "raid_shot", aim.stage().name(), point);
                }
            } finally {
                authorizedAt = -1;
            }
        }
    }

    private void bossSuppressShot(Vec3 point, float pitch, float yaw, int now) {
        aimPoint = point;
        suppressing = true;
        authorizedAt = now;
        try {
            if (bot.shootAt(pitch, yaw, now) && bot.lastServerShotTick == now) {
                nextShot = now + 2;
                bot.brain.trace(now, "boss_suppress", role.name(), point);
            }
        } finally {
            authorizedAt = -1;
            suppressing = false;
        }
    }

    private void tickTerminalBoss(int now, List<TrainingBot> peers) {
        tickTerminalBoss(now, peers, blinded());
    }

    String status() {
        if (bossAi != null) {
            return role + " · " + zoneId + " · " + bossAi.mode() + "/" + bossLastAction
                    + " · " + aim.stage() + " · " + (target == null ? "idle" : target.getScoreboardName());
        }
        String phase = investigation.moving() ? investigation.label() : tactics.phase();
        if (roam.goal() != null) phase = bot.isAggressive() ? "持瞄巡游" : "巡游";
        else if (awake && phase.equals("IDLE")) phase = "警戒";
        if (duty() != RaidPairs.Duty.NONE) phase = duty() + " · " + phase;
        return role + " · " + zoneId + " · " + phase + " · " + aim.stage()
                + " · " + (investigation.moving() ? "事件点" : target == null ? "idle" : target.getScoreboardName());
    }
}
