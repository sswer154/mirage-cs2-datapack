package com.sandrone.cs2ai;

import com.sandrone.cs2ai.TerminalBossSquad.Encounter;
import com.sandrone.cs2ai.TerminalMission.Step;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

/** Finite mission squads. Distant sectors do not keep level tickets or ticking mobs. */
final class TerminalEncounters {
    private final TerminalRun run;
    private final ServerLevel level;
    final RaidZones zones;
    private record Slot(Wave wave, int index) {}
    private final List<Wave> waves;
    private final Map<TrainingBot, Slot> owners = new IdentityHashMap<>();
    private final List<TrainingBot> actors = new ArrayList<>();
    private final int party, commanderSize;
    private final Encounter commander;
    private int peak;
    private boolean commanderDeployed, transferred;
    final TerminalSignals signals = new TerminalSignals();

    TerminalEncounters(TerminalRun run) {
        this.run = run;
        level = run.level;
        party = run.campaign.size();
        zones = new RaidZones(level, party);
        commander = run.site.bosses.get(level.random.nextInt(run.site.bosses.size()));
        commanderSize = roles(commander).size();
        var orders = TerminalHorde.roll(run.site.groups, run.site.scavSurgePercent, level.random::nextInt);
        waves = run.site.groups.stream().map(g -> new Wave(g, orders.get(g.id())))
                .sorted(Comparator.comparingInt(Wave::priority)).toList();
    }

    // Reserve a first arrival before its trigger can fire. Never start a
    // timer, load a chunk or move a defender just to protect its place.
    static boolean protect(String id, Step step, boolean splitApproach) {
        return switch (id) {
            // A card found on the first column skips the station but should
            // not let a horde take the second column's seats during its delay.
            case "armory", "armory_east" -> step.compareTo(Step.OFFICE) <= 0;
            case "screening" -> step.compareTo(Step.CARD) <= 0;
            case "siding", "admin" -> during(step, Step.OFFICE, Step.SAFE);
            case "depots", "depots_west" -> during(step, Step.SAFE, Step.HEAVY);
            case "fuel" -> during(step, Step.HEAVY, Step.PIER);
            // A teammate at the lockers can keep the street active while a
            // scout reaches the fork. A solo run frees those slots en route.
            case "fork" -> during(step, splitApproach ? Step.KEY : Step.TOOLS, Step.EVAC);
            case "north", "sheds" -> during(step, Step.PIER, Step.EVAC);
            case "pier" -> step.compareTo(Step.YARD) >= 0;
            default -> false;
        };
    }

    private static boolean during(Step step, Step from, Step through) {
        return step.compareTo(from) >= 0 && step.compareTo(through) <= 0;
    }

    static final class Budget {
        private int spare, burst;

        Budget(int cap, int active, int reserved) {
            spare = cap - active - reserved;
            burst = Math.min(8, cap - active);
        }

        int unreserved() { return Math.max(0, spare); }
        int limit(int held) { return Math.min(burst, unreserved() + held); }

        void admit(int added, int first, int held) {
            burst -= added;
            spare -= added - Math.min(first, held);
        }
    }

    static List<BotRole> roles(Encounter encounter) {
        return switch (encounter) {
            case KILLA -> List.of(BotRole.BOSS_KILLA);
            case TAGILLA -> List.of(BotRole.BOSS_TAGILLA);
            case RESHALA -> List.of(BotRole.BOSS_RESHALA, BotRole.GUARD_RESHALA, BotRole.GUARD_RESHALA,
                    BotRole.GUARD_RESHALA, BotRole.GUARD_RESHALA);
            case SANITAR -> List.of(BotRole.BOSS_SANITAR, BotRole.GUARD_SANITAR, BotRole.GUARD_SANITAR);
            case GLUHAR -> List.of(BotRole.BOSS_GLUHAR, BotRole.GUARD_GLUHAR_ASSAULT, BotRole.GUARD_GLUHAR_ASSAULT,
                    BotRole.GUARD_GLUHAR_SCOUT, BotRole.GUARD_GLUHAR_SCOUT,
                    BotRole.GUARD_GLUHAR_SECURITY, BotRole.GUARD_GLUHAR_SECURITY);
            case DUO -> throw new IllegalArgumentException("duo is not a campaign roll");
        };
    }

    private boolean inRange(TerminalSite.Group group, List<TerminalCampaign.Seat> live) {
        for (var s : live) {
            var p = s.player.blockPosition();
            int zone = run.site.zone(p);
            if (switch (group.id()) {
                case "screening" -> zone != 3;
                case "siding" -> zone != 1 && zone != 4;
                default -> group.side().equals("scav") && group.index() <= 3
                        ? zone != group.index() : Math.abs(zone - group.index()) > 1;
            }) continue;
            switch (group.id()) {
                case "siding", "fuel", "pier", "garrison7" -> {
                    // Per-slot range is checked on the selected route, not
                    // on a remote encounter center or the previous zone.
                    return true;
                }
                case "civilian1", "civilian2" -> {
                    if (group.spawn().stream().anyMatch(at -> at.distSqr(p) <= group.radius() * group.radius())) return true;
                }
                default -> {
                    if (group.center().distSqr(p) <= group.radius() * group.radius()) return true;
                }
            }
        }
        return false;
    }

    private final class Wave {
        final TerminalSite.Group group;
        final RaidFaction faction;
        final List<BotRole> roles;
        final int[] eligible, lastActive;
        final float[] remaining;
        final TerminalHorde.Order order;
        int firstArrivals;
        int start = -1;

        int priority() {
            if (faction == RaidFaction.BOSS) return 0;
            if (faction == RaidFaction.FOX) return 1;
            return order == null ? 2 : 3;
        }

        int reserved(boolean splitApproach) {
            if (faction == RaidFaction.BOSS) return commanderDeployed ? 0 : commanderSize;
            if (faction != RaidFaction.FOX || !protect(group.id(), run.mission.step(), splitApproach)) return 0;
            return roles.size() - firstArrivals;
        }

        Wave(TerminalSite.Group group, TerminalHorde.Order order) {
            this.group = group;
            this.order = order;
            faction = switch (group.side()) {
                case "fox" -> RaidFaction.FOX;
                case "boss" -> RaidFaction.BOSS;
                case "garrison" -> RaidFaction.RUAF;
                case "civilian" -> RaidFaction.CIVILIAN;
                case "scav" -> RaidFaction.SCAV;
                default -> throw new IllegalArgumentException(group.side());
            };
            roles = faction == RaidFaction.BOSS ? roles(commander) :
                    java.util.Collections.nCopies(group.spawn().size(),
                            faction == RaidFaction.FOX ? BotRole.BLACK_DIV : BotRole.ROGUE);
            eligible = new int[roles.size()];
            lastActive = new int[roles.size()];
            remaining = new float[roles.size()];
        }

        // A fast party may have left a full road squad ticking behind a wall.
        // Free those slots only after everyone has passed, with no pursuit,
        // crossfire or sightline. Never spend a survivor's return twice.
        private boolean leftBehind(int slot, TrainingBot bot, List<TerminalCampaign.Seat> live) {
            if (order == null || remaining[slot] > 0 || bot.raid.engaged(level.getServer().getTickCount())) return false;
            for (var seat : live) {
                var p = seat.player;
                if (!TerminalDeployment.pastSector(group.index(), run.site.zone(p.blockPosition()), p.distanceToSqr(bot))
                        || p.hasLineOfSight(bot)) return false;
            }
            return true;
        }

        boolean dormant(int slot, TrainingBot bot, List<TerminalCampaign.Seat> live) {
            // A player can still be within 112 blocks of a long deployment
            // while the entire approach is outside the simulation radius.
            // A paused horde unit must not hold a live slot indefinitely.
            if (order == null && !group.id().equals("fuel") && !(transferred && group.id().equals("pier"))) return false;
            if (level.isPositionEntityTicking(bot.blockPosition()) && !leftBehind(slot, bot, live))
                lastActive[slot] = run.ticks;
            return run.ticks - lastActive[slot] >= 80;
        }

        void retire(int slot, TrainingBot bot) {
            // Sentries on the long pier may cross the unload boundary several
            // times before the players reach them. Reuse the same health and
            // casualty slot. Other combatants retain their one-return limit.
            boolean guard = TerminalGuard.assigned(group.id(), group.zone(), faction);
            if (faction != RaidFaction.CIVILIAN && faction != RaidFaction.BOSS
                    && (guard || remaining[slot] == 0) && !bot.confirmedDeath() && bot.getHealth() > 0
                    && (!bot.isRemoved() || bot.getRemovalReason() == net.minecraft.world.entity.Entity.RemovalReason.UNLOADED_TO_CHUNK)) {
                remaining[slot] = bot.getHealth();
                eligible[slot] = run.ticks + 100;
            }
        }

        void arm(List<TerminalCampaign.Seat> live) {
            if (start >= 0 || !signals.ready(group.id(), run.ticks)) return;
            // A geared scout can search the ATM while their squad finishes
            // at the cabinets. Only the station defenders may react early.
            if (!run.mission.reached(group.phase())
                    && !(group.id().equals("screening") && run.mission.step() == TerminalMission.Step.LOADOUT
                    && live.stream().anyMatch(s -> s.equipped && run.site.zone(s.player.blockPosition()) == 3))) return;
            if (order != null) {
                if (order.due(inRange(group, live))) start = run.ticks;
            } else if (signals.clocked(group.id()) || inRange(group, live)) {
                start = run.ticks + group.delay();
            }
        }

        int deploy(List<TerminalCampaign.Seat> live, List<BlockPos> players, java.util.Set<BlockPos> taken,
                   int budget, int unreserved) {
            if (budget <= 0 || start < 0 || run.ticks < start || !inRange(group, live)) return 0;
            if (order != null && !order.ready(run.ticks)) return 0;
            var slots = new ArrayList<Integer>();
            var positions = new ArrayList<TerminalDeployment>();
            var reserved = new java.util.HashSet<>(taken);
            Predicate<BlockPos> active = level::isPositionEntityTicking;
            if (order != null) active = active.and(at ->
                    live.stream().noneMatch(s -> TerminalDeployment.exposed(at, s.player)));
            int fresh = 0;
            for (int n = 0; n < eligible.length; n++) {
                int i = order == null ? n : (order.firstSlot() + n) % eligible.length;
                if (run.ticks < eligible[i]) continue;
                // A returning survivor cannot borrow a still-missing teammate's slot.
                if (remaining[i] > 0 && slots.size() - fresh >= unreserved) continue;
                if (order != null) {
                    if (slots.size() >= budget) break;
                    if (remaining[i] == 0 && firstArrivals + fresh >= order.size()) continue;
                    if (TerminalDeployment.nearby(group.spawn().get(i), players, 12)) continue;
                }
                // Render distance may be larger than the simulation distance.
                // Don't allocate a live slot to a frozen actor in the outer ring.
                var choice = TerminalDeployment.choose(group, i, players, transferred,
                        reserved, active, level.getServer().getPlayerList().getSimulationDistance(),
                        remaining[i] > 0, run.ticks - start);
                if (choice == null) continue;
                slots.add(i);
                positions.add(choice);
                if (remaining[i] == 0) fresh++;
            }
            if (slots.isEmpty() || slots.size() > budget || actors.size() + slots.size() > run.site.cap
                    - (commanderDeployed || faction == RaidFaction.BOSS ? 0 : commanderSize)) return 0;
            if (faction == RaidFaction.BOSS && slots.size() != roles.size()) return 0;

            var team = new ArrayList<TrainingBot>();
            try {
                for (int n = 0; n < slots.size(); n++) {
                    int i = slots.get(n);
                    var bot = spawn(group, i, faction, roles.get(i), positions.get(n));
                    team.add(bot);
                    if (remaining[i] > 0) bot.setHealth(Math.min(bot.getMaxHealth(), remaining[i]));
                }
                if (faction == RaidFaction.BOSS && team.size() > 1) {
                    var leader = team.getFirst();
                    var squad = new TerminalBossSquad(TerminalBossSquad.Kind.valueOf(commander.name()),
                            leader.getUUID(), leader.position(), team.size() - 1);
                    for (var actor : team) actor.raid.attachSquad(squad);
                }
                zones.deployTerminal(group.zone(), team);
            } catch (RuntimeException error) {
                team.forEach(TrainingBot::discard);
                throw error;
            }
            for (int n = 0; n < slots.size(); n++) {
                int i = slots.get(n);
                eligible[i] = Integer.MAX_VALUE;
                lastActive[i] = run.ticks;
                owners.put(team.get(n), new Slot(this, i));
            }
            taken.addAll(reserved);
            if (order != null) order.dispatched(run.ticks);
            firstArrivals += fresh;
            actors.addAll(team);
            if (faction == RaidFaction.BOSS) commanderDeployed = true;
            peak = Math.max(actors.size(), peak);
            return team.size();
        }
    }

    void track(ServerPlayer p) {
        int zone = run.site.zone(p.blockPosition());
        zones.terminalMember(p, zone < 10 ? "Z0" + zone : "Z10");
    }

    void tick(List<TerminalCampaign.Seat> live) {
        for (var s : live) {
            track(s.player);
            signals.visit(run.site.local(s.player.position()), run.ticks);
        }
        if (run.ticks % 5 == 0) {
            for (var actor : actors) {
                if (actor.isAlive() && owners.get(actor).wave().faction == RaidFaction.FOX) run.wire(actor);
            }
        }
        if (run.ticks % 10 != 0) return;
        for (var wave : waves) wave.arm(live);
        if (!transferred && signals.movePier(run.ticks)) {
            transferred = true;
            for (var actor : actors) {
                var slot = owners.get(actor);
                var group = slot.wave().group;
                if (!group.id().equals("pier") || !actor.isAlive()) continue;
                var route = group.paths().get(slot.index()).stream().map(Vec3::atBottomCenterOf).toList();
                actor.raid.opening(route);
                actor.raid.setPatrolPoints(List.of(route.getLast(), route.get(route.size() - 3)));
            }
        }
        actors.removeIf(bot -> {
            var owner = owners.get(bot);
            if (bot.isAlive() && !bot.isRemoved()
                    && !owner.wave().dormant(owner.index(), bot, live)
                    && live.stream().anyMatch(s -> s.player.distanceToSqr(bot)
                    <= TerminalDeployment.RETIRE * TerminalDeployment.RETIRE)) return false;
            owners.remove(bot);
            if (bot.confirmedDeath()) {
                run.mission.search.fallen(owner.wave().group.id(), owner.index(), bot.position());
            }
            owner.wave().retire(owner.index(), bot);
            if (bot.isAlive() && !bot.isRemoved()) bot.discard();
            zones.retireTerminal(bot);
            return true;
        });
        // Limit per-pass chunk and entity work in addition to the live cap.
        var players = live.stream().map(s -> s.player.blockPosition()).toList();
        var taken = new java.util.HashSet<BlockPos>();
        for (var actor : actors) taken.add(actor.blockPosition());
        boolean splitApproach = live.size() > 1 && signals.ready("armory", run.ticks);
        int reserved = 0;
        for (var wave : waves) reserved += wave.reserved(splitApproach);
        var budget = new Budget(run.site.cap, actors.size(), reserved);
        // One shared budget for every faction, including later SCAV groups
        // without horde orders. Only a first arrival spends a reserved place.
        for (var wave : waves) {
            if (budget.burst == 0) break;
            int held = wave.reserved(splitApproach);
            int limit = budget.limit(held);
            if (limit == 0) continue;
            int before = wave.firstArrivals;
            int added = wave.deploy(live, players, taken, limit, budget.unreserved());
            budget.admit(added, wave.firstArrivals - before, held);
        }
    }

    static boolean barracks(TerminalSite.Group group, RaidFaction faction) {
        return faction == RaidFaction.RUAF && group.id().equals("garrison1") && group.zone().equals("Z01");
    }

    private TerminalArsenal.Gun weapon(TerminalSite.Group group, int index, RaidFaction faction, BotRole role) {
        if (faction == RaidFaction.CIVILIAN) return null;
        boolean support = barracks(group, faction);
        var spec = support ? null : RaidWeapons.resolve(role, level.random);
        String gun = spec == null ? TerminalArsenal.AK : spec.gun().toString();
        if (support && index == 3) gun = "tacz:rpk";
        if (faction == RaidFaction.FOX) gun = List.of("tacz:m4a1", "tacz:hk416d", "tacz:scar_l").get(level.random.nextInt(3));
        if (group.id().equals("sniper")) gun = "tacz:m700";
        var variant = run.campaign.arsenal().get(gun);
        return variant != null ? variant : run.campaign.arsenal().get(TerminalArsenal.AK);
    }

    private TrainingBot spawn(TerminalSite.Group group, int index, RaidFaction faction, BotRole role,
                              TerminalDeployment deployment) {
        var at = deployment.at();
        boolean sniper = group.id().equals("sniper");
        boolean guard = TerminalGuard.assigned(group.id(), group.zone(), faction);
        boolean support = barracks(group, faction);
        var variant = weapon(group, index, faction, role);
        var setup = new BotAuthoring.Setup(role.name(), role.terminalUnit() ? BotProfile.BOSS : BotProfile.HARD,
                role.health(party), 0, variant == null ? null : net.minecraft.resources.ResourceLocation.parse(variant.id()));
        int range = Math.max(68, group.radius());
        var bounds = TerminalRoutes.bounds(run.site, group);
        var post = TerminalRoutes.post(run.site, group, deployment.path().getLast());
        var path = deployment.path().stream().map(Vec3::atBottomCenterOf).toList();
        var origin = Vec3.atBottomCenterOf(at);
        List<Vec3> patrol = faction == RaidFaction.CIVILIAN ? List.of() : List.of(path.getLast(), origin);
        if (TerminalRoutes.authored(group.id()) && path.size() >= 3)
            patrol = List.of(path.getLast(), path.get(path.size() - 3));
        var direction = path.getFirst().subtract(origin);
        float yaw = (float) Math.toDegrees(Math.atan2(-direction.x, direction.z));
        var zone = new RaidZones.Zone(group.zone(), group.index(), bounds, List.of(), patrol);
        var source = level.getServer().createCommandSourceStack().withLevel(level)
                .withRotation(new Vec2(0, yaw)).withSuppressedOutput();
        level.getChunkAt(at);
        var actor = Cs2Ai.spawnRaid(source, origin, setup, zone,
                variant == null ? Map.of() : variant.parts(), faction);
        try {
            var config = new CompoundTag();
            config.putString("zoneId", group.zone());
            config.putString("botRole", role.name());
            config.putString("raidFaction", faction.name());
            config.putBoolean("terminalGuard", guard);
            if (guard || sniper) config.putInt("aggroRange", range);
            actor.addTag(TerminalCampaign.PLAYING);
            actor.addTag("cs2_raid_bot");
            actor.addTag("cs2_role." + role.name());
            actor.raidMatch = zones;
            actor.brain.setExpeditionBounds(post == null ? bounds : post.sight());
            actor.brain.terminalPost(post);
            actor.configureRaid(config, party);
            actor.raid.wake();
            actor.raid.opening(path);
            if (faction != RaidFaction.CIVILIAN) {
                actor.raid.setPatrolPoints(patrol);
                RaidWeapons.equipMeleeIfNeeded(actor, role);
                int plate = !support && level.random.nextInt(6) == 0 ? 6 : 5;
                for (var slot : RaidArmor.SLOTS) {
                    if (faction == RaidFaction.FOX && group.index() == 10 && slot == EquipmentSlot.HEAD) continue;
                    var piece = support || faction == RaidFaction.FOX
                            ? RaidArmor.create(slot == EquipmentSlot.HEAD ? 4 : plate, slot, level.registryAccess())
                            : RaidZones.spawnArmor(role, slot, level.registryAccess());
                    if (!piece.isEmpty()) actor.setItemSlot(slot, piece);
                    actor.setDropChance(slot, 0);
                }
            }
            Cs2Ai.broadcastAppearance(actor);
            return actor;
        } catch (RuntimeException error) {
            actor.discard();
            throw error;
        }
    }

    void clear() {
        zones.clear();
        owners.clear();
        actors.clear();
    }
}
