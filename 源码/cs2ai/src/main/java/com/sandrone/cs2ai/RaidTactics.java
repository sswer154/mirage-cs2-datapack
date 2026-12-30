package com.sandrone.cs2ai;

import com.sandrone.cs2grenade.GrenadeManager;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

/** Runs only for explicitly configured raid actors, on the server thread.
 * Detection, aim escalation and TaCZ firing remain with RaidCombat. */
final class RaidTactics {
    static final float WEDGE_PEEK_VOICE_CHANCE = 0.25f;
    private enum Phase { IDLE, PRESS, SEEK, PLAN, TAKE_COVER, HIDE, HEAL, SLIDE, PEEK, RETURN, FLANK, EVADE }
    private static final Map<ServerLevel, Map<String, RaidSquad>> ZONES = new WeakHashMap<>();
    private final GrenadeEvade dodge = new GrenadeEvade();
    private final PeekCycle cycle = new PeekCycle();
    private Phase state = Phase.IDLE;
    private RaidPairs.Duty duty = RaidPairs.Duty.NONE;
    private final RaidInvestigation sweep = new RaidInvestigation();
    private Vec3 searched;
    private final RaidViewpoint viewpoint = new RaidViewpoint();
    private UUID targetId;
    private UUID member, partner;
    private String zone;
    private Map<String, RaidSquad> dimension;
    private RaidSquad squad;
    private RaidMovement.Post post;
    private Vec3 flank, guardExit, guardOrigin;
    private boolean rotatePending;
    private int lastPostRequest = Integer.MIN_VALUE;
    private int motionDeadline;
    private int nextThrow;
    private int gap;
    private int peeks;
    private int forcedHideUntil;
    private RaidOrders orders;
    private UUID lane;
    private boolean commander;
    private int nextRetreat, nextFlankProbe, nextRotate, seekUntil;
    private int advanceStarted, lastFired = -1;
    private Vec3 advanceOrigin;
    private boolean defending, blocking, routedFlank;
    private int nextHandoff;
    private int checkDoorAt, holdDoorUntil;
    private FoxPosition.Door door;
    private TrainingBot quietMover;

    private int readyWeaponUntil;

    // Start only on a committed long leg. The shorter stop distance and the
    // contact latch keep navigation replans from rearming the gun sprint delay.
    static boolean runLeg(double distanceSqr, boolean running, boolean readyWeapon) {
        return !readyWeapon && distanceSqr >= (running ? 3.5 * 3.5 : 6 * 6);
    }

    void readyWeapon(TrainingBot bot, int now) {
        readyWeaponUntil = now + 12;
        bot.sprint(false, now);
    }

    void travelPace(TrainingBot bot, int now) {
        if (evading()) return; // GrenadeEvade controls sprint even when it has no path.
        var nav = bot.getNavigation();
        var path = nav.getPath();
        boolean walk = bot.raid.crew != null && bot.raid.crew.slowApproach(bot.position())
                || quietMover != null || now < readyWeaponUntil || bot.isReloading()
                || bot.treating() || bot.emptyMagazine() || now < holdDoorUntil
                || state == Phase.PEEK || state == Phase.SLIDE || state == Phase.HIDE || state == Phase.HEAL;
        boolean run = !nav.isDone() && path != null && path.getEndNode() != null
                && runLeg(bot.distanceToSqr(Vec3.atBottomCenterOf(path.getEndNode().asBlockPos())),
                        bot.isSprinting(), walk);
        bot.sprint(run, now);
        if (bot.isSprinting()) bot.aimWeapon(false, now);
    }

    void endStealth() {
        if (quietMover != null) BotSteps.flank(quietMover, false);
        quietMover = null;
    }

    private boolean quietRoute(TrainingBot bot, Vec3 observation, int now) {
        if (quietMover == null) return false;
        var facing = orders.fox.facing(targetId, observation, now);
        if (facing == null || !FoxPosition.rear(flank, observation, facing)
                || FoxPosition.rear(bot.position(), observation, facing)
                || bot.distanceToSqr(observation) < 9 || bot.getHealth() <= bot.getMaxHealth() * .48f) {
            endStealth();
            bot.brain.trace(now, "raid_flank", "assault", flank);
            return false;
        }
        return true;
    }

    // Hold a real threshold briefly. A doorway is an observation point, not a permit to fire through it.
    private boolean watchDoor(TrainingBot bot, Vec3 seen, int now) {
        if (now >= checkDoorAt) {
            checkDoorAt = now + 60;
            door = FoxPosition.doorway(bot, seen, now);
            if (door != null && !squad.occupied(member, door.post())) {
                holdDoorUntil = now + 36;
                squad.reserve(member, door.post());
                bot.brain.trace(now, "raid_door", zone, door.opening());
            } else door = null;
        }
        if (door == null || now >= holdDoorUntil || !RaidMovement.sameFloor(bot.position(), seen)
                || !RaidMovement.sameFloor(bot.position(), door.post()) || bot.raid.dangerous(door.post(), now)
                || RaidMovement.approach(bot, door.post(), .19, now) == RaidMovement.Move.BLOCKED) {
            door = null;
            return false;
        }
        if (bot.emptyMagazine()) reloadInCover(bot, bot.raid.role, now);
        return true;
    }

    void flashed(Vec3 point, int now) { dodge.flashed(point, now); }

    boolean evading() { return state == Phase.EVADE; }
    boolean canPatrol(int now) { return state == Phase.IDLE && now >= forcedHideUntil; }
    String phase() { return state.name(); }

    Vec3 moveGoal() {
        return switch (state) {
            case FLANK -> flank;
            case TAKE_COVER, RETURN -> post == null ? null : post.hide();
            case SLIDE -> post == null ? null : post.peek();
            case PRESS -> sweep.activeGoal();
            default -> null;
        };
    }

    // A blocked exit is an aim point only. It cannot set RaidCombat's crossing
    // flag or bypass the visibility requirement for a normal shot.
    Vec3 guardWatch(int now) {
        if (door != null && now < holdDoorUntil) return door.opening();
        if (state != Phase.PEEK || !blocking || guardExit == null || orders == null) return null;
        var sight = orders.recentIntel(targetId, now);
        return targetId.equals(orders.focus(now)) && RaidManeuver.guarding(guardOrigin, sight, now)
                ? guardExit : null;
    }

    boolean onPost(TrainingBot bot, int now) {
        return state == Phase.PEEK && duty == RaidPairs.Duty.HOLD && !defending
                && post != null && cycle.mayFire(now) && bot.distanceToSqr(post.peek()) <= .25
                && bot.getNavigation().isDone() && bot.getDeltaMovement().horizontalDistanceSqr() < .0025;
    }

    private TrainingBot teammate(TrainingBot bot) {
        if (partner == null || !(bot.level() instanceof ServerLevel level)
                || !(level.getEntity(partner) instanceof TrainingBot mate)
                || !mate.isAlive() || !bot.raid.sameZone(mate)) return null;
        var other = mate.raid.tactics;
        return member.equals(other.partner) && targetId.equals(other.targetId) && duty != other.duty ? mate : null;
    }

    private boolean supporting(TrainingBot bot) {
        if (defending) return true;
        if (duty != RaidPairs.Duty.HOLD) return false;
        TrainingBot mate = teammate(bot);
        if (mate == null) return false;
        var phase = mate.raid.tactics.state;
        return phase == Phase.PRESS || phase == Phase.FLANK;
    }

    private boolean handoff(TrainingBot bot, int now) {
        return bot.raidMatch.pairs.handoff(member, now, id ->
                bot.level() instanceof ServerLevel level && level.getEntity(id) instanceof TrainingBot guard
                        && bot.raid.sameZone(guard) && guard.raid.canCover(targetId, now));
    }

    void release() {
        endStealth();
        if (orders != null) {
            orders.fox.release(member);
            orders.advance.release(member);
        }
        door = null;
        checkDoorAt = holdDoorUntil = 0;
        if (squad != null) {
            squad.leave(member);
            if (squad.empty()) dimension.remove(zone, squad);
        }
        squad = null;
        orders = null;
        lane = partner = null;
        advanceOrigin = null;
        lastFired = -1;
        defending = blocking = false;
        seekUntil = 0;
        dimension = null;
        targetId = null;
        duty = RaidPairs.Duty.NONE;
        viewpoint.reset();
        sweep.clear();
        searched = null;
        post = null;
        flank = guardExit = guardOrigin = null;
        rotatePending = false;
        peeks = 0;
        state = Phase.IDLE;
    }

    /** Called only after a successful shot, never when a trigger request failed. */
    void fired(int now) {
        if (squad == null) return;
        if (state == Phase.PEEK) cycle.fired();
        lastFired = now;
        if (orders == null) squad.fired(member, now, gap);
        else orders.fired(lane, member, now, gap, commander);
    }

    private boolean permit(int now) {
        return orders == null ? squad.permit(member, now) : orders.permit(lane, member, now, commander);
    }

    void retreatAfterDown(TrainingBot bot, int now) {
        beginReturn(now, true);
        bot.cancelMedical(now);
        if (post != null) RaidMovement.approach(bot, post.hide(), .33, now);
    }

    void beginReturn(int now, boolean afterDown) {
        state = Phase.RETURN;
        motionDeadline = now + 14;
        if (afterDown) forcedHideUntil = now + 40;
    }

    void beginHide(int now, int duration) {
        state = Phase.HIDE;
        cycle.hide(now, duration);
    }

    boolean beginSlide(int now, BotRole role, AimEscalation.Stage aim) {
        if (state != Phase.HIDE || now < forcedHideUntil) return false;
        if (cycle.hidden(now) && !(role == BotRole.WEDGE && aim == AimEscalation.Stage.HEAD)) return false;
        state = Phase.SLIDE;
        motionDeadline = now + 14;
        return true;
    }

    void beginPeek(int now, int duration, int budget) {
        state = Phase.PEEK;
        peeks++;
        cycle.expose(now, duration, budget);
    }

    boolean canRespond(int now) {
        return now >= forcedHideUntil && state != Phase.HEAL && !evading();
    }

    boolean emergency(TrainingBot bot, BotRole role, String zoneId, Vec3 lastSeen, int now) {
        bot.updateMagazine(now);
        bot.updatePosture(now);
        boolean ice = bot.raidMatch != null;
        if (ice && state != Phase.EVADE) dodge.rememberShelter(post == null ? null : post.hide());
        if ((role.blackFox() || ice) && dodge.tick(bot, zoneId, now)) {
            if (state != Phase.EVADE) release();
            state = Phase.EVADE;
            return true;
        }
        if (!ice || state == Phase.EVADE) bot.sprint(false, now);
        if (ice && bot.hasEffect(net.minecraft.world.effect.MobEffects.BLINDNESS)) {
            if (state != Phase.EVADE) {
                bot.cancelMedical(now);
                bot.cancelBackpackUse();
                release();
            }
            state = Phase.EVADE;
            dodge.blinded(bot, lastSeen, now);
            return true;
        }
        return false;
    }

    boolean tick(TrainingBot bot, BotRole role, String zoneId, LivingEntity target, Vec3 lastSeen,
                 boolean los, int now, RaidPairs.Duty assignment, Vec3 expectedExit, boolean crossing, boolean patrolShot) {
        boolean ice = bot.raidMatch != null;
        // Returning to the reserved post must outlive the downed target. A new
        // contact during this time may be tracked without abandoning the return.
        if (now < forcedHideUntil && post != null) {
            targetId = target == null ? null : target.getUUID();
            lastFired = -1;
            if (state != Phase.HIDE) {
                var move = RaidMovement.approach(bot, post.hide(), .33, now);
                if (move == RaidMovement.Move.ARRIVED) beginHide(now, forcedHideUntil - now);
                else if (lastSeen != null && (move == RaidMovement.Move.BLOCKED || now >= motionDeadline))
                    plan(bot, lastSeen, now, true);
            }
            if (state == Phase.HIDE) reloadInCover(bot, role, now);
            return false;
        }
        if (target == null || lastSeen == null || !target.isAlive()) {
            if (state != Phase.IDLE) {
                bot.cancelMedical(now);
                bot.brain.stop();
                release();
            }
            return false;
        }
        UUID mate = ice && assignment != RaidPairs.Duty.NONE ? bot.raidMatch.pairs.partner(bot.getUUID()) : null;
        boolean sameContact = target.getUUID().equals(targetId) && zoneId.equals(zone);
        if (!sameContact || assignment != duty || !java.util.Objects.equals(partner, mate)) {
            // Pair repairs may happen mid-channel. Recheck actual danger every tick and
            // finish the current kit before changing roles. Do not start a new treatment here.
            if (sameContact && state == Phase.HEAL && bot.treating() && !los
                    && bot.tryMedical(now, RaidMovement.concealed(bot, bot.position(), lastSeen))) return false;
            bot.cancelMedical(now);
            bot.brain.stop();
            release();
            targetId = target.getUUID();
            duty = assignment;
            partner = mate;
            zone = zoneId;
            if (role.blackFox()) {
                member = bot.getUUID();
                commander = role == BotRole.WEDGE;
                if (bot.raidMatch != null) orders = bot.raidMatch.orders(zoneId);
                nextRotate = now + 50;
                dimension = bot.raidMatch != null ? bot.raidMatch.squads
                        : ZONES.computeIfAbsent((ServerLevel) bot.level(), ignored -> new HashMap<>());
                squad = dimension.computeIfAbsent(zone, ignored -> new RaidSquad());
                squad.reserve(member, bot.position());
            }
        }
        if (!role.blackFox()) {
            lastSeen = bot.raid.pursuit(lastSeen);
            state = Phase.PRESS;
            if ((!RaidMovement.sameFloor(bot.position(), lastSeen) || bot.distanceToSqr(lastSeen) > 4)
                    && bot.brain.inArea(lastSeen)) {
                bot.brain.moveRaid(lastSeen, now);
                bot.getNavigation().setSpeedModifier(1.1 * bot.postureMovement(now));
            } else bot.brain.stop();
            boolean loading = bot.isReloading();
            bot.reloadIfNeeded(now, !los || bot.emptyMagazine());
            if (!loading && bot.isReloading()) BotVoice.emit(bot, zone, BotVoice.reloadCue(role));
            return los && !bot.isReloading();
        }
        boolean boss = role == BotRole.WEDGE;
        boolean enemyReload = false;
        var directive = RaidOrders.Directive.NONE;
        if (orders != null) {
            var pairs = bot.raidMatch.pairs;
            lane = pairs.team(member);
            if (boss && state != Phase.HEAL && bot.getHealth() <= bot.getMaxHealth() * .48f
                    && now >= nextRetreat) {
                var retreat = findPost(bot, lastSeen, now, true);
                if (retreat != null && retreat.covered()) {
                    reservePost(bot, retreat, now);
                    orders.withdraw(now);
                    nextRetreat = now + 160;
                    beginReturn(now, true);
                    bot.brain.trace(now, "raid_withdraw", zone, post.hide());
                    return false;
                }
                if (retreat != null) {
                    nextRetreat = now + 40;
                    if (post == null) reservePost(bot, retreat, now);
                }
            }
            boolean repeated = orders.repeatedCover(targetId, lastSeen, now);
            if (!los && state != Phase.HEAL && !bot.isReloading() && now >= nextThrow
                    && bot.raid.throwing.fresh(targetId, now) && (repeated || orders.fortified(targetId, lastSeen, now))
                    && toss(bot, lastSeen, boss, now)) return false;
            if (boss && los && (repeated || orders.clustered(targetId, now)) && state != Phase.HEAL
                    && !bot.isReloading() && now >= nextThrow) {
                if (toss(bot, lastSeen, true, now)) return false;
            }
            // A lone survivor keeps searching, except when covering Wedge's retreat.
            if (!boss && (partner != null || orders.covering(now)))
                directive = orders.directive(lane, targetId, duty, now);
            boolean pursuing = duty == RaidPairs.Duty.SEARCH && orders.fox.assault(targetId, now)
                    && !orders.covering(now) && canAdvance(bot);
            boolean descending = bot.raid.descending(lastSeen);
            boolean cover = directive == RaidOrders.Directive.PIN && !pursuing && !descending;
            boolean block = directive == RaidOrders.Directive.BLOCK;
            enemyReload = duty == RaidPairs.Duty.SEARCH && orders.reloading(targetId, now)
                    && orders.recentIntel(targetId, now).point().distanceToSqr(lastSeen) <= 4
                    && canAdvance(bot) && bot.distanceToSqr(lastSeen) > 9;
            if (cover != defending || block != blocking) {
                if (state == Phase.FLANK) {
                    endStealth();
                    squad.endFlank(member, now);
                    bot.brain.stop();
                }
                defending = cover;
                blocking = block;
                if (!blocking) guardExit = guardOrigin = null;
                if (state != Phase.HEAL && (defending || duty == RaidPairs.Duty.HOLD)
                        && !(state == Phase.IDLE && patrolShot)) {
                    if (blocking && state == Phase.PEEK) guardPoint(bot, lastSeen, now);
                    else plan(bot, lastSeen, now, true);
                }
            }
            if (state == Phase.FLANK && duty == RaidPairs.Duty.SEARCH) {
                boolean stealth = quietRoute(bot, lastSeen, now);
                if (!descending && !enemyReload && !pursuing && squad.ownsFlank(member, now) && canAdvance(bot)
                        && !bot.raid.dangerous(flank, now) && movingToFlank(bot, now)) {
                    if (stealth) return false;
                    gap = 3 + bot.getRandom().nextInt(5);
                    return los && permit(now);
                }
                endStealth();
                squad.endFlank(member, now);
                if (routedFlank) bot.brain.stop();
                state = Phase.PRESS;
                advanceOrigin = null;
                squad.reserve(member, bot.position());
                if (!enemyReload && los && handoff(bot, now)) return false;
            }
        }
        if (patrolShot && los && now >= forcedHideUntil && (state == Phase.IDLE || state == Phase.PRESS)
                && !bot.isReloading() && !bot.emptyMagazine() && !bot.committedTreatment()) {
            // Take the first shot before choosing a post, subject to the same cadence.
            state = Phase.PRESS;
            gap = boss ? 3 : 3 + bot.getRandom().nextInt(5);
            return permit(now);
        }
        if (los) seekUntil = 0;
        if (orders != null && duty == RaidPairs.Duty.HOLD && !los && !crossing && state != Phase.HEAL
                && !bot.committedTreatment() && bot.getHealth() > bot.getMaxHealth() * .48f) {
            if (watchDoor(bot, lastSeen, now)) return false;
        } else door = null;
        if (expectedExit != null && state != Phase.HEAL && now >= forcedHideUntil) {
            if (boss && post == null) plan(bot, lastSeen, now, false);
            if (seekUntil == 0) seekUntil = now + 25;
            var look = duty == RaidPairs.Duty.SEARCH && now >= seekUntil ? null
                    : viewpoint.next(bot, squad, expectedExit, now, defending || duty == RaidPairs.Duty.HOLD);
            if (look != null) {
                state = Phase.SEEK;
                squad.reserve(member, look);
                if (bot.distanceToSqr(look) <= 2.25) RaidMovement.approach(bot, look, .23, now);
                else bot.brain.moveRaid(look, now);
                if (bot.emptyMagazine()) reloadInCover(bot, role, now);
            }
            if (crossing && !bot.isReloading() && !bot.emptyMagazine()) {
                gap = boss ? 3 : 3 + bot.getRandom().nextInt(5);
                return permit(now);
            }
            if (look != null) return false;
        }
        if (state == Phase.SEEK) {
            bot.brain.stop();
            squad.reserve(member, bot.position());
            if (duty != RaidPairs.Duty.SEARCH || defending) {
                if (los) {
                    // Keep the view just gained. Returning to cover before looking creates a seek loop.
                    Vec3 here = bot.position();
                    boolean close = post != null && post.hide().distanceToSqr(here) <= 16;
                    post = new RaidMovement.Post(close ? post.hide() : here, here, close && post.covered());
                    beginPeek(now, boss ? PeekCycle.wedgeWindow(bot.getRandom().nextInt()) : 18,
                            boss ? PeekCycle.wedgeBurst(bot.getRandom().nextInt()) : Integer.MAX_VALUE);
                } else plan(bot, lastSeen, now, false);
            }
        }
        if (duty == RaidPairs.Duty.SEARCH && !defending)
            return advance(bot, role, lastSeen, los, now, directive == RaidOrders.Directive.FLANK, enemyReload);
        if (orders != null && duty == RaidPairs.Duty.HOLD && !blocking && now >= nextRotate
                && state != Phase.HEAL && !bot.isReloading() && now - lastFired >= 50) {
            plan(bot, lastSeen, now, true);
            nextRotate = now + 60;
        }
        if (post == null || state == Phase.PLAN) plan(bot, lastSeen, now, rotatePending);
        if (state == Phase.PLAN || post == null) return false;
        boolean ready = maneuver(bot, lastSeen, los, now, role);
        if (state == Phase.HEAL) return false;
        if (state == Phase.HIDE || bot.emptyMagazine() && !post.covered()) reloadInCover(bot, role, now);
        if (!ready || !los || bot.isReloading()) return false;
        gap = boss ? 3 : 3 + bot.getRandom().nextInt(5);
        return permit(now);
    }

    private boolean movingToFlank(TrainingBot bot, int now) {
        if (!routedFlank) return RaidMovement.approach(bot, flank,
                quietMover == null ? .22 : .22 * BotSteps.FLANK_SPEED, now) == RaidMovement.Move.MOVING;
        if (RaidInvestigation.arrived(bot.position(), flank) || bot.brain.wasRejected(flank, now)) return false;
        bot.brain.moveRaid(flank, now);
        return true;
    }

    private boolean canAdvance(TrainingBot bot) {
        return bot.getHealth() > bot.getMaxHealth() * .48f && !bot.emptyMagazine() && !bot.isReloading()
                && !bot.committedTreatment();
    }

    private Vec3 flankPoint(TrainingBot bot, TrainingBot guard, Vec3 observation, int now) {
        if (guard == null) return RaidMovement.flank(bot, squad, observation);
        RaidMovement.Post anchor = guard.raid.tactics.post;
        Vec3 from = bot.position();
        Vec3 sight = observation.add(0, 1.2, 0);
        return RaidManeuver.crossfire(from, observation, anchor == null ? guard.position() : anchor.peek(), end -> {
            if (squad.occupied(member, end) || bot.brain.wasRejected(end, now) || bot.raid.dangerous(end, now)
                    || !bot.brain.withinExpeditionBounds(end) || !RaidMovement.lane(bot, from, end)) return false;
            Vec3 eye = end.add(0, bot.getEyeHeight(), 0);
            return bot.brain.blocksClear(eye, sight)
                    && !GrenadeManager.isRayOccludedBySmoke((ServerLevel) bot.level(), eye, sight);
        });
    }

    /** The searcher follows observations, never the hidden player's current position. */
    private boolean advance(TrainingBot bot, BotRole role, Vec3 observation, boolean visible, int now,
                            boolean directed, boolean enemyReload) {
        squad.reserve(member, bot.position());
        if (!visible && (state == Phase.HEAL || bot.getHealth() <= bot.getMaxHealth() * .48f)
                && !bot.isReloading() && bot.tryMedical(now, RaidMovement.concealed(bot, bot.position(), observation))) {
            if (state != Phase.HEAL) BotVoice.emit(bot, zone, BotVoice.healCue(role));
            state = Phase.HEAL;
            bot.brain.stop();
            return false;
        }
        if (state == Phase.HEAL) bot.cancelMedical(now);
        state = Phase.PRESS;
        if (advanceOrigin == null) {
            advanceOrigin = bot.position();
            advanceStarted = now;
        }
        boolean gained = bot.position().distanceToSqr(advanceOrigin) >= 16;
        boolean stalled = !gained && now - advanceStarted >= 40;
        boolean entrenched = orders.fortified(targetId, observation, now) || orders.repeatedCover(targetId, observation, now);
        TrainingBot guard = teammate(bot);
        boolean armed = canAdvance(bot);
        boolean assault = armed && orders.fox.assault(targetId, now) && !orders.covering(now)
                && bot.brain.inArea(observation);
        boolean wasPressing = orders.fox.pressing(member, targetId, now);
        boolean pressure = armed && !assault && guard != null && visible && !orders.covering(now)
                && bot.distanceToSqr(observation) > 25 && bot.brain.inArea(observation)
                && !bot.raid.dangerous(observation, now) && !bot.brain.wasRejected(observation, now)
                && orders.fox.press(member, targetId, now, (stalled || entrenched || now - advanceStarted >= 24)
                        && !guard.isReloading() && !guard.emptyMagazine() && !guard.treating());
        if (pressure && !wasPressing) bot.brain.trace(now, "raid_press", zone, observation);
        if (!pressure && wasPressing) orders.fox.release(member);
        boolean descending = bot.raid.descending(observation);
        boolean push = descending || assault || pressure || RaidManeuver.canPush(armed, bot.distanceToSqr(observation), enemyReload,
                guard == null ? -1 : guard.raid.tactics.lastFired, now);
        // The searcher can tick before the guard acquires the shared contact.
        // Allow one tick for its firing position without delaying the first shot.
        if (!descending && !pressure && !assault && now >= nextFlankProbe && armed && !enemyReload
                && (guard != null || partner == null || now > advanceStarted)) {
            nextFlankProbe = now + 15;
            if (visible && entrenched && toss(bot, observation, false, now)) return false;
            if (squad.mayFlank(now) && (visible || stalled || directed || entrenched || push)) {
                var facing = orders.fox.facing(targetId, observation, now);
                boolean behind = FoxPosition.rear(bot.position(), observation, facing);
                flank = behind ? null : FoxPosition.sideRoute(bot, squad, observation, facing, now);
                if (flank == null) flank = flankPoint(bot, guard, observation, now);
                routedFlank = flank == null && (stalled || directed || entrenched);
                if (routedFlank) flank = RaidMovement.detour(bot, squad, observation, now);
                if (flank != null && !bot.raid.dangerous(flank, now) && squad.beginFlank(member, now)) {
                    state = Phase.FLANK;
                    if (!behind && FoxPosition.rear(flank, observation, facing)) {
                        quietMover = bot;
                        BotSteps.flank(bot, true);
                        squad.slowFlank(member, now);
                    }
                    squad.reserve(member, flank);
                    bot.brain.stop();
                    BotVoice.emit(bot, zone, BotVoice.Cue.FLANK);
                    bot.brain.trace(now, "raid_flank", quietMover != null ? "quiet" : directed ? "Wedge" : zone, flank);
                    return false;
                }
            }
        }
        if (!pressure && !assault && !enemyReload && now >= nextHandoff && (stalled || gained && visible && lastFired >= advanceStarted)) {
            nextHandoff = now + 12;
            if (handoff(bot, now)) {
                bot.brain.stop();
                bot.brain.trace(now, "raid_relay", zone, bot.position());
                return false;
            }
        }
        observation = bot.raid.pursuit(observation);
        Vec3 goal;
        if (visible || push && bot.brain.inArea(observation) && !bot.raid.dangerous(observation, now)
                && !bot.brain.wasRejected(observation, now)) {
            sweep.clear();
            searched = null;
            goal = bot.distanceToSqr(observation) > 9 || !RaidMovement.sameFloor(bot.position(), observation)
                    ? observation : null;
        } else {
            if (searched == null || searched.distanceToSqr(observation) >= 4) {
                if (sweep.offer(RaidInvestigation.Event.REPORT, observation, now)) searched = observation;
            }
            goal = sweep.next(bot.position(), bot.getId(), now, bot.brain::inArea,
                    p -> bot.brain.wasRejected(p, now) || bot.raid.dangerous(p, now));
        }
        if (goal != null && !descending) goal = orders.advance.route(bot, goal, orders, now);
        if (goal != null && bot.brain.inArea(goal) && !bot.raid.dangerous(goal, now)) {
            squad.reserve(member, goal);
            bot.brain.moveRaid(goal, now);
            bot.getNavigation().setSpeedModifier((push ? 1.25 : 1.1) * bot.postureMovement(now));
        } else bot.brain.stop();
        if ((!push && !visible) || bot.emptyMagazine()) reloadInCover(bot, role, now);
        if (!visible || bot.isReloading()) return false;
        gap = 3 + bot.getRandom().nextInt(5);
        return permit(now);
    }

    private void reloadInCover(TrainingBot bot, BotRole role, int now) {
        boolean loading = bot.isReloading();
        bot.reloadIfNeeded(now, true);
        if (!loading && bot.isReloading()) BotVoice.emit(bot, zone, BotVoice.reloadCue(role));
    }

    private Vec3 guardPoint(TrainingBot bot, Vec3 threat, int now) {
        Vec3 watch = blocking && orders != null
                ? RaidManeuver.cutoff(bot.position(), threat, orders.recentIntel(targetId, now), now,
                        exit -> RaidMovement.clear(bot, exit) && bot.brain.blocksClear(
                                threat.add(0, 1.2, 0), exit.add(0, 1.2, 0)))
                : threat;
        guardExit = blocking ? watch : null;
        guardOrigin = blocking ? threat : null;
        return watch;
    }

    private RaidMovement.Post findPost(TrainingBot bot, Vec3 threat, int now, boolean rotate) {
        if (orders == null) return RaidMovement.post(bot, squad, threat, rotate);
        if (lastPostRequest == now) return null;
        lastPostRequest = now;
        BotWork work = bot.brain.work();
        if (!work.raidPost.take(member, now)) return null;
        long started = work.measure();
        try {
            return RaidMovement.post(bot, squad, guardPoint(bot, threat, now), rotate);
        } finally {
            work.raidPost.finish(started);
        }
    }

    private void plan(TrainingBot bot, Vec3 threat, int now, boolean rotate) {
        var candidate = findPost(bot, threat, now, rotate);
        if (candidate != null) {
            reservePost(bot, candidate, now);
        } else if (now >= forcedHideUntil) {
            // Keep a valid reservation until the next turn. Never walk into a rejected lane.
            if (state != Phase.PLAN) bot.brain.stop();
            state = Phase.PLAN;
            rotatePending |= rotate;
        }
    }

    private void reservePost(TrainingBot bot, RaidMovement.Post candidate, int now) {
        post = candidate;
        rotatePending = false;
        squad.reserve(member, post.hide());
        state = Phase.TAKE_COVER;
        motionDeadline = now + 45;
        bot.brain.trace(now, "raid_cover", post.covered() ? "protected" : "open_lane", post.hide());
    }

    private boolean maneuver(TrainingBot bot, Vec3 threat, boolean los, int now, BotRole role) {
        boolean boss = role == BotRole.WEDGE;
        if (state == Phase.FLANK) {
            var move = squad.ownsFlank(member, now)
                    ? RaidMovement.approach(bot, flank, .22, now) : RaidMovement.Move.BLOCKED;
            if (move == RaidMovement.Move.MOVING) return true;
            squad.endFlank(member, now);
            plan(bot, threat, now, false);
            if (state == Phase.PLAN) return false;
        }
        if (state == Phase.TAKE_COVER || state == Phase.RETURN) {
            var move = RaidMovement.approach(bot, post.hide(), state == Phase.RETURN ? .33 : .23, now);
            if (move != RaidMovement.Move.ARRIVED) {
                if (move == RaidMovement.Move.BLOCKED || now >= motionDeadline) plan(bot, threat, now, true);
                return false;
            }
            if (state == Phase.RETURN) {
                boolean healthy = bot.getHealth() > bot.getMaxHealth() * .48f && !bot.lowAmmo();
                if (healthy && !boss && !defending && duty != RaidPairs.Duty.HOLD && squad.mayFlank(now)) {
                    flank = RaidMovement.flank(bot, squad, threat);
                    if (flank != null && squad.beginFlank(member, now)) {
                        state = Phase.FLANK;
                        squad.reserve(member, flank);
                        BotVoice.emit(bot, zone, BotVoice.Cue.FLANK);
                        bot.brain.trace(now, "raid_flank", zone, flank);
                        return false;
                    }
                }
                if (!post.covered() || healthy && peeks % 2 == 0 || !RaidMovement.concealed(bot, post.hide(), threat)) {
                    plan(bot, threat, now, true);
                    if (state == Phase.PLAN || bot.distanceToSqr(post.hide()) > .0025) return false;
                }
            }
            int duration = boss ? PeekCycle.wedgeHide(bot.getRandom().nextInt())
                    : post.covered() || peeks > 0 ? 9 + bot.getRandom().nextInt(10) : 0;
            if (!boss && supporting(bot) && canAdvance(bot)) duration /= 2;
            beginHide(now, duration);
        }
        if (state == Phase.HIDE || state == Phase.HEAL) {
            boolean healing = state == Phase.HEAL;
            var aim = bot.raid.aim.stage();
            boolean press = boss && aim == AimEscalation.Stage.HEAD && now >= forcedHideUntil;
            if (healing || !press && bot.getHealth() <= bot.getMaxHealth() * .48f && !bot.isReloading()) {
                boolean safe = !los && RaidMovement.concealed(bot, bot.position(), threat);
                if (bot.tryMedical(now, safe)) {
                    if (!healing && bot.raid != null) BotVoice.emit(bot, zone, BotVoice.healCue(bot.raid.role));
                    state = Phase.HEAL;
                    return false;
                }
                state = Phase.HIDE;
            }
            if (bot.isReloading() || bot.emptyMagazine() || !beginSlide(now, role, aim)) return false;
        }
        if (state == Phase.SLIDE) {
            if (boss) squad.prioritize(member, now);
            var move = RaidMovement.approach(bot, post.peek(), .27, now);
            if (move != RaidMovement.Move.ARRIVED) {
                if (move == RaidMovement.Move.BLOCKED || now >= motionDeadline) plan(bot, threat, now, true);
                return false;
            }
            int duration = boss ? PeekCycle.wedgeWindow(bot.getRandom().nextInt()) : 18 + bot.getRandom().nextInt(13);
            // Stay exposed a little longer while the partner moves. Every
            // bullet still needs sight, acquisition and the existing cadence.
            if (!boss && supporting(bot) && canAdvance(bot)) duration += 8;
            int budget = boss ? PeekCycle.wedgeBurst(bot.getRandom().nextInt()) : Integer.MAX_VALUE;
            beginPeek(now, duration, budget);
            bot.brain.trace(now, "raid_peek", "window=" + duration + " budget=" + budget, post.peek());
            if (boss && bot.getRandom().nextFloat() < WEDGE_PEEK_VOICE_CHANCE) {
                BotVoice.emit(bot, zone, BotVoice.Cue.PEEK);
            }
        }
        if (state == Phase.PEEK) {
            if (cycle.visibleWindow(now)) {
                if (boss && los && cycle.mayFire(now)) squad.prioritize(member, now);
                return cycle.mayFire(now);
            }
            if (los && !bot.isReloading()) toss(bot, threat, boss, now);
            beginReturn(now, false);
            RaidMovement.approach(bot, post.hide(), .33, now);
        }
        return false;
    }

    boolean utilityReady(int now) { return now >= nextThrow && canRespond(now); }

    void utilitySpent(int now) { nextThrow = now + 85; }

    private boolean toss(TrainingBot bot, Vec3 threat, boolean boss, int now) {
        if (now < nextThrow || !squad.mayThrow(now)
                || orders != null && (!orders.maySolve(now) || !bot.raid.throwing.fresh(targetId, now))
                || bot.distanceToSqr(threat) < 36
                || bot.distanceToSqr(threat) > 36 * 36) return false;
        String preferred = boss ? "teargas" : peeks % 2 == 1 ? "he" : "flash";
        var item = bot.grenade(preferred);
        if (item.isEmpty()) return false;
        var id = GrenadeManager.utilityGrenadeId(item);
        // TrainingBot.grenade can return a fallback. Validate the actual stack.
        if (id == null || !RaidSquad.permittedUtility(id.getNamespace(), id.getPath())) return false;
        var grenade = new BotGrenades.Throw(id.getPath(), false, item);
        if (orders != null) {
            var throwing = bot.raid.throwing;
            var work = bot.brain.work();
            if (throwing.unchangedFailure(grenade.kind(), bot.getEyePosition(), bot.getDeltaMovement(), now)) {
                work.throwCached();
                return false;
            }
            if (!work.raidThrow.take(member, now)) return false;
            nextThrow = now + 12;
            orders.solved(now, false);
            long started = work.measure();
            RaidThrow.Solution solution;
            try {
                solution = throwing.aim(bot, grenade, targetId, now);
            } finally {
                work.raidThrow.finish(started);
            }
            if (solution == null) {
                throwing.failed(grenade.kind(), bot.getEyePosition(), bot.getDeltaMovement(), now);
                work.throwFailed();
                return false;
            }
            solution.rotation().apply(bot);
            grenade = solution.grenade();
        } else {
            var aim = BotGrenades.aim(bot, threat, grenade, 0);
            if (aim == null) return false;
            aim.apply(bot);
        }
        if (!BotGrenades.release(bot, grenade, 0)) return false;
        if (orders != null) orders.solved(now, true);
        squad.threw(now);
        utilitySpent(now);
        bot.swing(InteractionHand.MAIN_HAND, true);
        if (bot.raid != null) BotVoice.emit(bot, zone, BotVoice.grenadeThrowCue(bot.raid.role, grenade.kind().equals("teargas")));
        bot.brain.trace(now, "raid_throw", grenade.kind(), threat);
        return true;
    }

}
