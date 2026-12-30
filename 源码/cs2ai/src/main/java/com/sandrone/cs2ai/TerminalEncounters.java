package com.sandrone.cs2ai;

import com.sandrone.cs2ai.TerminalBossSquad.Encounter;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.phys.AABB;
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
        waves = run.site.groups.stream().map(Wave::new).toList();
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
        if (!run.mission.reached(group.phase())) return false;
        for (var s : live) {
            var p = s.player.blockPosition();
            if (Math.abs(run.site.zone(p) - group.index()) > 1) continue;
            if (group.side().equals("civilian")) {
                if (group.spawn().stream().anyMatch(at -> at.distSqr(p) <= group.radius() * group.radius())) return true;
            } else if (group.center().distSqr(p) <= group.radius() * group.radius()) return true;
        }
        return false;
    }

    private final class Wave {
        final TerminalSite.Group group;
        final RaidFaction faction;
        final List<BotRole> roles;
        final int[] eligible;
        final float[] remaining;
        int start = -1;

        Wave(TerminalSite.Group group) {
            this.group = group;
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
            remaining = new float[roles.size()];
        }

        void retire(int slot, TrainingBot bot) {
            // Only a living non-boss leaving the simulation can return, once, with
            // its old health. A slain slot never enters the deployment queue again.
            // A civilian who left the sector must not run the same escape twice.
            if (faction != RaidFaction.CIVILIAN && faction != RaidFaction.BOSS && remaining[slot] == 0 && bot.getHealth() > 0
                    && (!bot.isRemoved() || bot.getRemovalReason() == net.minecraft.world.entity.Entity.RemovalReason.UNLOADED_TO_CHUNK)) {
                remaining[slot] = bot.getHealth();
                eligible[slot] = run.ticks + 100;
            }
        }

        int deploy(List<TerminalCampaign.Seat> live, int budget) {
            if (budget == 0 || !inRange(group, live)) return 0;
            if (start < 0) start = run.ticks + group.delay();
            if (run.ticks < start) return 0;
            var slots = new ArrayList<Integer>();
            for (int i = 0; i < eligible.length; i++) {
                if (run.ticks < eligible[i]) continue;
                var pos = group.spawn().get(i);
                if (live.stream().anyMatch(s -> pos.distSqr(s.player.blockPosition()) < 16)) continue;
                slots.add(i);
            }
            if (slots.isEmpty() || slots.size() > budget || actors.size() + slots.size() > run.site.cap
                    - (commanderDeployed || faction == RaidFaction.BOSS ? 0 : roles(commander).size())) return 0;
            if (faction == RaidFaction.BOSS && slots.size() != roles.size()) return 0;

            var team = new ArrayList<TrainingBot>();
            try {
                for (int i : slots) {
                    var bot = spawn(group, i, faction, roles.get(i));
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
                owners.put(team.get(n), new Slot(this, i));
            }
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
        for (var s : live) track(s.player);
        if (run.ticks % 10 != 0) return;
        actors.removeIf(bot -> {
            if (bot.isAlive() && !bot.isRemoved()
                    && live.stream().anyMatch(s -> s.player.distanceToSqr(bot) <= 112 * 112)) return false;
            var owner = owners.remove(bot);
            owner.wave().retire(owner.index(), bot);
            if (bot.isAlive() && !bot.isRemoved()) bot.discard();
            zones.retireTerminal(bot);
            return true;
        });
        // Limit per-pass chunk and entity work in addition to the live cap.
        int budget = 8;
        for (var wave : waves) budget -= wave.deploy(live, budget);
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

    private TrainingBot spawn(TerminalSite.Group group, int index, RaidFaction faction, BotRole role) {
        var at = group.spawn().get(index);
        boolean sniper = group.id().equals("sniper");
        boolean guard = TerminalGuard.assigned(group.id(), group.zone(), faction);
        boolean support = barracks(group, faction);
        var variant = weapon(group, index, faction, role);
        var setup = new BotAuthoring.Setup(role.name(), role.terminalUnit() ? BotProfile.BOSS : BotProfile.HARD,
                role.health(party), 0, variant == null ? null : net.minecraft.resources.ResourceLocation.parse(variant.id()));
        int range = Math.max(68, group.radius());
        var bounds = new AABB(group.center()).inflate(range, 13, range);
        var path = group.paths().get(index).stream().map(Vec3::atBottomCenterOf).toList();
        var origin = Vec3.atBottomCenterOf(at);
        List<Vec3> patrol = faction == RaidFaction.CIVILIAN ? List.of() : List.of(path.getLast(), origin);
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
            actor.brain.setExpeditionBounds(bounds);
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
