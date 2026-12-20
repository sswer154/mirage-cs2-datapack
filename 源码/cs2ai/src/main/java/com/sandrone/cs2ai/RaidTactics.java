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
    private enum Phase { IDLE, PRESS, SEEK, TAKE_COVER, HIDE, HEAL, SLIDE, PEEK, RETURN, FLANK, EVADE }
    private static final Map<ServerLevel, Map<String, RaidSquad>> ZONES = new WeakHashMap<>();
    private final GrenadeEvade dodge = new GrenadeEvade();
    private final PeekCycle cycle = new PeekCycle();
    private Phase state = Phase.IDLE;
    private RaidPairs.Duty duty = RaidPairs.Duty.NONE;
    private final RaidInvestigation sweep = new RaidInvestigation();
    private Vec3 searched;
    private final RaidViewpoint viewpoint = new RaidViewpoint();
    private UUID targetId;
    private UUID member;
    private String zone;
    private Map<String, RaidSquad> dimension;
    private RaidSquad squad;
    private RaidMovement.Post post;
    private Vec3 flank;
    private int motionDeadline;
    private int nextThrow;
    private int gap;
    private int peeks;
    private int forcedHideUntil;

    boolean evading() { return state == Phase.EVADE; }
    boolean canPatrol(int now) { return state == Phase.IDLE && now >= forcedHideUntil; }
    String phase() { return state.name(); }

    void release() {
        if (squad != null) {
            squad.leave(member);
            if (squad.empty()) dimension.remove(zone, squad);
        }
        squad = null;
        dimension = null;
        targetId = null;
        duty = RaidPairs.Duty.NONE;
        viewpoint.reset();
        sweep.clear();
        searched = null;
        post = null;
        flank = null;
        peeks = 0;
        state = Phase.IDLE;
    }

    /** Called only after a successful shot, never when a trigger request failed. */
    void fired(int now) {
        if (squad == null) return;
        if (state == Phase.PEEK) cycle.fired();
        squad.fired(member, now, gap);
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

    boolean tick(TrainingBot bot, BotRole role, String zoneId, LivingEntity target, Vec3 lastSeen,
                 boolean los, int now, RaidPairs.Duty assignment, Vec3 expectedExit, boolean crossing, boolean patrolShot) {
        bot.updateMagazine(now);
        bot.updatePosture(now);
        if (role.blackFox() && dodge.tick(bot, zoneId, now)) {
            if (state != Phase.EVADE) release();
            state = Phase.EVADE;
            return false;
        }
        bot.sprint(false, now);
        // Returning to the reserved post must outlive the downed target. A new
        // contact during this time may be tracked without abandoning the return.
        if (now < forcedHideUntil && post != null) {
            targetId = target == null ? null : target.getUUID();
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
        if (!target.getUUID().equals(targetId) || !zoneId.equals(zone) || assignment != duty) {
            bot.cancelMedical(now);
            bot.brain.stop();
            release();
            targetId = target.getUUID();
            duty = assignment;
            zone = zoneId;
            if (role.blackFox()) {
                member = bot.getUUID();
                dimension = bot.raidMatch != null ? bot.raidMatch.squads
                        : ZONES.computeIfAbsent((ServerLevel) bot.level(), ignored -> new HashMap<>());
                squad = dimension.computeIfAbsent(zone, ignored -> new RaidSquad());
                squad.reserve(member, bot.position());
            }
        }
        if (!role.blackFox()) {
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
        if (patrolShot && los && now >= forcedHideUntil && (state == Phase.IDLE || state == Phase.PRESS)
                && !bot.isReloading() && !bot.emptyMagazine() && !bot.committedTreatment()) {
            // Take the first shot before choosing a post. Still share the zone's fire queue.
            state = Phase.PRESS;
            gap = boss ? 3 : 3 + bot.getRandom().nextInt(5);
            return squad.permit(member, now);
        }
        if (expectedExit != null && state != Phase.HEAL && now >= forcedHideUntil) {
            if (boss && post == null) plan(bot, lastSeen, now, false);
            var look = viewpoint.next(bot, squad, expectedExit, now, duty == RaidPairs.Duty.HOLD);
            if (look != null) {
                state = Phase.SEEK;
                squad.reserve(member, look);
                if (bot.distanceToSqr(look) <= 2.25) RaidMovement.approach(bot, look, .23, now);
                else bot.brain.moveRaid(look, now);
                if (bot.emptyMagazine()) reloadInCover(bot, role, now);
            }
            if (crossing && !bot.isReloading() && !bot.emptyMagazine()) {
                gap = boss ? 3 : 3 + bot.getRandom().nextInt(5);
                return squad.permit(member, now);
            }
            if (look != null) return false;
        }
        if (state == Phase.SEEK) {
            bot.brain.stop();
            squad.reserve(member, bot.position());
            if (duty != RaidPairs.Duty.SEARCH) {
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
        if (duty == RaidPairs.Duty.SEARCH) return advance(bot, role, lastSeen, los, now);
        if (post == null) plan(bot, lastSeen, now, false);
        boolean ready = maneuver(bot, lastSeen, los, now, role);
        if (state == Phase.HEAL) return false;
        if (state == Phase.HIDE || bot.emptyMagazine() && !post.covered()) reloadInCover(bot, role, now);
        if (!ready || !los || bot.isReloading()) return false;
        gap = boss ? 3 : 3 + bot.getRandom().nextInt(5);
        return squad.permit(member, now);
    }

    /** The searcher follows observations, never the hidden player's current position. */
    private boolean advance(TrainingBot bot, BotRole role, Vec3 observation, boolean visible, int now) {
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
        Vec3 goal;
        if (visible) {
            sweep.clear();
            searched = null;
            goal = bot.distanceToSqr(observation) > 9 || !RaidMovement.sameFloor(bot.position(), observation)
                    ? observation : null;
        } else {
            if (searched == null || searched.distanceToSqr(observation) >= 4) {
                if (sweep.offer(RaidInvestigation.Event.REPORT, observation, now)) searched = observation;
            }
            goal = sweep.next(bot.position(), bot.getId(), now, bot.brain::inArea,
                    p -> bot.brain.wasRejected(p, now));
        }
        if (goal != null && bot.brain.inArea(goal)) {
            bot.brain.moveRaid(goal, now);
            bot.getNavigation().setSpeedModifier(1.1 * bot.postureMovement(now));
        } else bot.brain.stop();
        if (!visible || bot.emptyMagazine()) reloadInCover(bot, role, now);
        if (!visible || bot.isReloading()) return false;
        gap = 3 + bot.getRandom().nextInt(5);
        return squad.permit(member, now);
    }

    private void reloadInCover(TrainingBot bot, BotRole role, int now) {
        boolean loading = bot.isReloading();
        bot.reloadIfNeeded(now, true);
        if (!loading && bot.isReloading()) BotVoice.emit(bot, zone, BotVoice.reloadCue(role));
    }

    private void plan(TrainingBot bot, Vec3 threat, int now, boolean rotate) {
        post = RaidMovement.post(bot, squad, threat, rotate);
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
            squad.endFlank(member);
            plan(bot, threat, now, false);
        }
        if (state == Phase.TAKE_COVER || state == Phase.RETURN) {
            var move = RaidMovement.approach(bot, post.hide(), state == Phase.RETURN ? .33 : .23, now);
            if (move != RaidMovement.Move.ARRIVED) {
                if (move == RaidMovement.Move.BLOCKED || now >= motionDeadline) plan(bot, threat, now, true);
                return false;
            }
            if (state == Phase.RETURN) {
                boolean healthy = bot.getHealth() > bot.getMaxHealth() * .48f && !bot.lowAmmo();
                if (healthy && !boss && duty != RaidPairs.Duty.HOLD && squad.mayFlank(now)) {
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
                    if (bot.distanceToSqr(post.hide()) > .0025) return false;
                }
            }
            int duration = boss ? PeekCycle.wedgeHide(bot.getRandom().nextInt())
                    : post.covered() || peeks > 0 ? 9 + bot.getRandom().nextInt(10) : 0;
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
            int budget = boss ? PeekCycle.wedgeBurst(bot.getRandom().nextInt()) : Integer.MAX_VALUE;
            beginPeek(now, duration, budget);
            bot.brain.trace(now, "raid_peek", "window=" + duration + " budget=" + budget, post.peek());
            if (boss) BotVoice.emit(bot, zone, BotVoice.Cue.PEEK);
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

    private void toss(TrainingBot bot, Vec3 threat, boolean boss, int now) {
        if (now < nextThrow || !squad.mayThrow(now) || bot.distanceToSqr(threat) < 36
                || bot.distanceToSqr(threat) > 36 * 36) return;
        String preferred = boss ? "teargas" : peeks % 2 == 1 ? "he" : "flash";
        var item = bot.grenade(preferred);
        if (item.isEmpty()) return;
        var id = GrenadeManager.utilityGrenadeId(item);
        // TrainingBot.grenade can return a fallback. Validate the actual stack.
        if (id == null || !RaidSquad.permittedUtility(id.getNamespace(), id.getPath())) return;
        var grenade = new BotGrenades.Throw(id.getPath(), false, item);
        var aim = BotGrenades.aim(bot, threat, grenade, 0);
        if (aim == null) return;
        aim.apply(bot);
        if (!BotGrenades.release(bot, grenade, 0)) return;
        squad.threw(now);
        nextThrow = now + 85;
        bot.swing(InteractionHand.MAIN_HAND, true);
        if (bot.raid != null) BotVoice.emit(bot, zone, BotVoice.grenadeThrowCue(bot.raid.role, grenade.kind().equals("teargas")));
        bot.brain.trace(now, "raid_throw", grenade.kind(), threat);
    }

}
