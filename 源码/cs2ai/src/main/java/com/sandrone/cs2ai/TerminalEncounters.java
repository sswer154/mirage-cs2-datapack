package com.sandrone.cs2ai;

import com.sandrone.cs2ai.TerminalBossSquad.Encounter;
import com.sandrone.cs2ai.TerminalMission.Step;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

/** Proximity triggers are consumed once. Distant sectors do not keep level tickets or ticking mobs. */
final class TerminalEncounters {
    private final TerminalRun run;
    private final ServerLevel level;
    final RaidZones zones;
    private final Set<TerminalSite.Group> fired = new HashSet<>();
    private final List<TrainingBot> actors = new ArrayList<>();
    private final int party;
    private final Encounter commander;
    private int peak;
    private boolean commanderDeployed;

    TerminalEncounters(TerminalRun run) {
        this.run = run;
        level = run.level;
        party = run.campaign.size();
        zones = new RaidZones(level, party);
        commander = run.site.bosses.get(level.random.nextInt(run.site.bosses.size()));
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

    private static Step trigger(String id) {
        return switch (id) {
            case "armory" -> Step.CARD;
            case "screening" -> Step.CARD;
            case "admin", "siding" -> Step.OFFICE;
            case "depots" -> Step.CHARGE;
            case "fuel" -> Step.TOOLS;
            case "fork", "command" -> Step.YARD;
            case "north", "sheds" -> Step.EVAC;
            case "pier" -> Step.RAMP;
            default -> Step.KEY;
        };
    }

    private boolean inRange(TerminalSite.Group group, List<TerminalCampaign.Seat> live) {
        if (!run.mission.reached(trigger(group.id()))) return false;
        for (var s : live) {
            var p = s.player.blockPosition();
            if (Math.abs(run.site.zone(p) - group.index()) > 1) continue;
            if (group.center().distSqr(p) <= 62 * 62) return true;
        }
        return false;
    }

    void track(ServerPlayer p) {
        int zone = run.site.zone(p.blockPosition());
        zones.terminalMember(p, zone < 10 ? "Z0" + zone : "Z10");
    }

    void tick(List<TerminalCampaign.Seat> live) {
        for (var s : live) track(s.player);
        if (run.ticks % 10 != 0) return;
        actors.removeIf(bot -> {
            if (bot.isAlive() && !bot.isRemoved()) {
                if (live.stream().anyMatch(s -> s.player.distanceToSqr(bot) <= 112 * 112)) return false;
                bot.discard();
            }
            zones.retireTerminal(bot);
            return true;
        });
        // A split party can keep several sectors active. The commander and all
        // escorts must fit together even if other squads are still alive.
        int reserved = commanderDeployed ? 0 : roles(commander).size();
        for (var group : run.site.groups) {
            if (fired.contains(group) || !inRange(group, live)) continue;
            var faction = switch (group.side()) {
                case "fox" -> RaidFaction.FOX;
                case "boss" -> RaidFaction.BOSS;
                case "garrison" -> RaidFaction.RUAF;
                case "civilian" -> RaidFaction.CIVILIAN;
                case "scav" -> RaidFaction.SCAV;
                default -> throw new IllegalArgumentException(group.side());
            };
            var roles = faction == RaidFaction.BOSS ? roles(commander) :
                    java.util.Collections.nCopies(group.spawn().size(),
                            faction == RaidFaction.FOX ? BotRole.BLACK_DIV : BotRole.ROGUE);
            int limit = faction == RaidFaction.BOSS ? run.site.cap : run.site.cap - reserved;
            if (actors.size() + roles.size() > limit) continue;
            var team = new ArrayList<TrainingBot>();
            try {
                for (int i = 0; i < roles.size(); i++)
                    team.add(spawn(group, group.spawn().get(i), faction, roles.get(i)));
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
            actors.addAll(team);
            fired.add(group);
            if (faction == RaidFaction.BOSS) {
                commanderDeployed = true;
                reserved = 0;
            }
            peak = Math.max(actors.size(), peak);
        }
    }

    private TrainingBot spawn(TerminalSite.Group group, BlockPos at, RaidFaction faction, BotRole role) {
        var spec = RaidWeapons.resolve(role, level.random);
        String gun = spec == null ? TerminalArsenal.AK : spec.gun().toString();
        if (faction == RaidFaction.FOX) gun = List.of("tacz:m4a1", "tacz:hk416d", "tacz:scar_l").get(level.random.nextInt(3));
        var variant = run.campaign.arsenal().get(gun);
        if (variant == null) variant = run.campaign.arsenal().get(TerminalArsenal.AK);
        var setup = new BotAuthoring.Setup(role.name(), role.terminalUnit() ? BotProfile.BOSS : BotProfile.HARD,
                role.health(party), 0, net.minecraft.resources.ResourceLocation.parse(variant.id()));
        var bounds = new AABB(group.center()).inflate(68, 13, 68);
        var patrol = group.spawn().stream().map(Vec3::atBottomCenterOf).toList();
        var zone = new RaidZones.Zone(group.zone(), group.index(), bounds, List.of(), patrol);
        var source = level.getServer().createCommandSourceStack().withLevel(level)
                .withRotation(new Vec2(0, level.random.nextInt(360))).withSuppressedOutput();
        level.getChunkAt(at);
        var actor = Cs2Ai.spawnRaid(source, Vec3.atBottomCenterOf(at), setup, zone, variant.parts());
        try {
            var config = new CompoundTag();
            config.putString("zoneId", group.zone());
            config.putString("botRole", role.name());
            config.putString("raidFaction", faction.name());
            config.putBoolean("terminalGuard", TerminalGuard.assigned(group.id(), group.zone(), faction));
            actor.addTag(TerminalCampaign.PLAYING);
            actor.addTag("cs2_raid_bot");
            actor.addTag("cs2_role." + role.name());
            actor.raidMatch = zones;
            actor.brain.setExpeditionBounds(bounds);
            actor.configureRaid(config, party);
            actor.raid.setPatrolPoints(patrol);
            actor.raid.wake();
            if (faction == RaidFaction.CIVILIAN) {
                actor.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
            } else {
                RaidWeapons.equipMeleeIfNeeded(actor, role);
                int plate = level.random.nextInt(6) == 0 ? 6 : 5;
                for (var slot : RaidArmor.SLOTS) {
                    if (faction == RaidFaction.FOX && group.index() == 10 && slot == EquipmentSlot.HEAD) continue;
                    var piece = faction == RaidFaction.FOX
                            ? RaidArmor.create(slot == EquipmentSlot.HEAD ? 4 : plate, slot, level.registryAccess())
                            : RaidZones.spawnArmor(role, slot, level.registryAccess());
                    if (!piece.isEmpty()) actor.setItemSlot(slot, piece);
                    actor.setDropChance(slot, 0);
                }
            }
            return actor;
        } catch (RuntimeException error) {
            actor.discard();
            throw error;
        }
    }

    void clear() {
        zones.clear();
        actors.clear();
    }
}
