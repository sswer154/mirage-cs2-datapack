package com.sandrone.cs2ai;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.sandrone.cs2grenade.GrenadeManager;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

/** Per-match ownership is independent of the legacy expedition's global scoreboard. */
final class RaidZones {
    static final String SHOT = "cs2_raid_bot_shot";
    private static final String BOT = "cs2_raid_bot";
    private static final String ROOMS = "BotZoneRooms";
    private static final String ENGINE = "BotZoneEngineCenter";
    private final ServerLevel level;
    private final int partySize;
    final RaidThrowables throwables;
    final RaidDeployment deployment;
    final RaidEvents events;
    private final List<Zone> zones;
    private final List<AABB> wedgeRoamExcluded;
    private final AABB chainApproach, bendToolRoom;
    private static final String CHAIN = "BotZoneChain";
    private final java.util.Map<java.util.UUID, Integer> bendProgress = new java.util.HashMap<>();
    private boolean bendPassed;
    private final Set<Integer> spawned = new HashSet<>();
    private final Set<String> hostileGarrisons = new HashSet<>();

    void provoke(String zone) { hostileGarrisons.add(zone); }
    boolean provoked(String zone) { return hostileGarrisons.contains(zone); }

    void incident(String zone, RaidFaction victim, net.minecraft.world.damagesource.DamageSource damage) {
        if (victim != RaidFaction.RUAF && victim != RaidFaction.CIVILIAN) return;
        provoke(zone);
        if (terminal && victim == RaidFaction.RUAF && guard.record(victim, TerminalGuard.attack(damage))) {
            var run = TerminalCampaign.match();
            if (run != null && run.encounters.zones == this)
                run.broadcast("§c" + guard.response().notice);
        }
    }
    private final List<TrainingBot> units = new ArrayList<>();
    final RaidSmokeCounter counter = new RaidSmokeCounter();

    void nearMiss(ServerPlayer player, net.minecraft.world.entity.projectile.Projectile shot,
                  Vec3 from, Vec3 to, int volume, boolean prior, int now) {
        if (paused() || player.level() != level || shot.level() != level || !participating(player)) return;
        for (var bot : units) {
            if (bot.raid != null && bot.isAlive() && bot.raidMatch == this)
                bot.raid.nearMiss(player, from, to, volume, prior, now);
        }
    }
    private final Set<ServerPlayer> players = new HashSet<>();
    final RaidPairs pairs = new RaidPairs();
    private final java.util.Map<String, RaidOrders> orders = new java.util.HashMap<>();

    private final java.util.Map<String, RaidOrders> patrolOrders = new java.util.HashMap<>();
    private final java.util.Map<java.util.UUID, Integer> flashes = new java.util.HashMap<>();
    private final BlockPos origin;
    boolean archiveOpened;

    RaidOrders sightings(String zone, BotRole role, RaidFaction faction) {
        if (role.blackFox()) return orders(zone);
        String key = faction == RaidFaction.LEGACY ? zone : zone + "/" + faction.name();
        return patrolOrders.computeIfAbsent(key, ignored -> new RaidOrders());
    }

    boolean stormAt(BlockPos feet) {
        return origin != null && RaidLoop.snowing(this) && RaidLighting.Area.DECK.contains(feet.subtract(origin));
    }

    private final java.util.Map<java.util.UUID, RaidPerception.Environment> environments = new java.util.HashMap<>();
    private int environmentTick = Integer.MIN_VALUE;

    RaidPerception.Environment environment(ServerPlayer player, int now, BotWork work) {
        if (environmentTick != now) {
            environments.clear();
            environmentTick = now;
        }
        var id = player.getUUID();
        var context = environments.get(id);
        work.environment(context != null);
        if (context == null) {
            boolean storm = stormAt(player.blockPosition());
            context = RaidPerception.environment(level, player, storm,
                    storm ? RaidLighting.gust(RaidLoop.weatherTick()) : 0, flashed(id, now));
            environments.put(id, context);
        }
        return context;
    }

    void recordFlash(java.util.UUID id, int now) {
        flashes.put(id, now);
        environments.remove(id);
    }

    boolean flashed(java.util.UUID id, int now) {
        var tick = flashes.get(id);
        return tick != null && now >= tick && now - tick < 3;
    }

    RaidOrders orders(String zone) {
        return orders.computeIfAbsent(zone, ignored -> new RaidOrders());
    }
    final java.util.Map<String, RaidSquad> squads = new java.util.HashMap<>();

    record Placement(BotRole role, Vec3 pos, float yaw, RaidFaction faction) {
        Placement(BotRole role, Vec3 pos, float yaw) { this(role, pos, yaw, RaidFaction.LEGACY); }
    }
    record Zone(String id, int stage, AABB bounds, List<Placement> placements, List<Vec3> patrolPoints) {}

    final boolean terminal;
    final TerminalGuard guard;
    private boolean allAway;

    RaidZones(ServerLevel level, int party) {
        this.level = level;
        this.partySize = party;
        this.terminal = true;
        guard = new TerminalGuard();
        origin = null;
        throwables = null;
        zones = List.of();
        wedgeRoamExcluded = List.of();
        chainApproach = null;
        bendToolRoom = null;
        deployment = null;
        events = null;
    }

    boolean paused() { return terminal ? allAway : RaidLoop.paused(); }

    void terminalMember(ServerPlayer player, String zone) {
        if (!terminal) throw new IllegalStateException();
        if (!standing(player)) { disconnect(player); return; }
        players.add(player);
        allAway = false;
        String next = RaidCombat.PREFIX + zone;
        if (!player.getTags().contains(next)) {
            player.getTags().removeIf(tag -> tag.startsWith(RaidCombat.PREFIX));
            player.addTag(next);
            RaidCombat.enterZone(units, player);
        }
    }

    void deployTerminal(String zone, List<TrainingBot> added) {
        units.addAll(added);
        var line = added.stream().filter(b -> RaidPairs.eligible(b.raid.role)).toList();
        if (!line.isEmpty()) {
            pairs.form(zone, line.stream().map(b -> new RaidPairs.Member(b.getUUID(), b.raid.role, b.position())).toList());
        }
    }

    void retireTerminal(TrainingBot bot) {
        units.remove(bot);
        pairs.leave(bot.getUUID());
    }

    RaidZones(ServerLevel level, JsonObject map, int partySize, RaidThrowables throwables) {
        terminal = false;
        guard = null;
        var ship = RaidShipDoors.read(map);
        origin = ship == null ? null : ship.offset();
        this.throwables = throwables;
        this.level = level;
        this.partySize = partySize;
        zones = read(map, partySize);
        wedgeRoamExcluded = wedgeRoamExcluded(map);
        chainApproach = ship == null ? null : ship.chainApproach();
        bendToolRoom = ship == null ? null : ship.bendToolRoom();
        deployment = RaidDeployment.load(level, map, zones, RaidWorld.get(level).lootRun());
        events = new RaidEvents(level, deployment.signals());
        com.mojang.logging.LogUtils.getLogger().info("[cs2raid] {}", deployment.describe());
    }

    static List<AABB> wedgeRoamExcluded(JsonObject map) {
        var ship = RaidShipDoors.read(map);
        return ship == null ? List.of() : ship.wedgeRoamExcluded();
    }

    static List<Vec3> filterWedgePatrol(List<Vec3> points, List<AABB> excluded) {
        if (excluded == null || excluded.isEmpty()) return points;
        return points.stream().filter(p -> excluded.stream().noneMatch(box -> box.contains(p))).toList();
    }

    // An early patrol cannot bypass the cap by surviving until the chain door opens.
    boolean beforeWedge(String zoneId) {
        for (var zone : zones) if (zone.id.equals(zoneId)) return zone.stage < RaidThrowables.WEDGE_STAGE;
        return false;
    }

    private static Vec3 xyz(JsonArray coords) {
        return new Vec3(coords.get(0).getAsDouble(), coords.get(1).getAsDouble(), coords.get(2).getAsDouble());
    }

    static List<Zone> read(JsonObject map, int partySize) {
        if (partySize < 1 || partySize > 4) throw new IllegalArgumentException("破冰船仅支持 1–4 人");
        var zones = new ArrayList<Zone>();
        var ids = new HashSet<String>();
        var points = new HashSet<Vec3>();
        int bosses = 0;
        for (var raw : map.getAsJsonArray("botZones")) {
            var zone = raw.getAsJsonObject();
            String id = zone.get("zoneId").getAsString();
            int stage = zone.get("stage").getAsInt();
            var box = new RaidRules.Box(zone.getAsJsonObject("aabb"));
            var bounds = AABB.encapsulatingFullBlocks(box.min(), box.max());
            var spawns = zone.getAsJsonArray("spawns");
            int count = zone.getAsJsonArray("counts").get(partySize - 1).getAsInt();
            if (!RaidCombat.validZone(id) || !ids.add(id) || count < 1 || count > spawns.size()
                    || stage < 1 || stage > 6 || zones.stream().anyMatch(z -> z.bounds.intersects(bounds))) {
                throw new IllegalArgumentException("无效或重叠的破冰船战区 " + id);
            }
            var selected = new ArrayList<Placement>();
            for (int i = 0; i < count; i++) {
                var entry = spawns.get(i).getAsJsonObject();
                var role = switch (entry.get("role").getAsString()) {
                    case "black_division" -> BotRole.BLACK_DIV;
                    case "elite" -> BotRole.BLACK_DIV_ELITE;
                    case "rogue" -> BotRole.ROGUE;
                    case "knight" -> BotRole.KNIGHT;
                    case "wedge" -> BotRole.WEDGE;
                    case "boss_killa" -> BotRole.BOSS_KILLA;
                    case "boss_tagilla" -> BotRole.BOSS_TAGILLA;
                    case "boss_reshala" -> BotRole.BOSS_RESHALA;
                    case "guard_reshala" -> BotRole.GUARD_RESHALA;
                    case "boss_sanitar" -> BotRole.BOSS_SANITAR;
                    case "guard_sanitar" -> BotRole.GUARD_SANITAR;
                    case "boss_gluhar" -> BotRole.BOSS_GLUHAR;
                    case "guard_gluhar_assault" -> BotRole.GUARD_GLUHAR_ASSAULT;
                    case "guard_gluhar_scout" -> BotRole.GUARD_GLUHAR_SCOUT;
                    case "guard_gluhar_security" -> BotRole.GUARD_GLUHAR_SECURITY;
                    default -> throw new IllegalArgumentException("未知破冰船兵种 " + entry);
                };
                if (role == BotRole.WEDGE) bosses++;
                var pos = xyz(entry.getAsJsonArray("pos"));
                if (!bounds.contains(pos) || !points.add(pos)) throw new IllegalArgumentException("无效生成点 " + entry);
                var faction = RaidFaction.placement(entry, role);
                if (!selected.isEmpty() && (selected.getFirst().faction == RaidFaction.LEGACY) != (faction == RaidFaction.LEGACY))
                    throw new IllegalArgumentException("同一战区不能混用默认与多阵营布防 " + id);
                selected.add(new Placement(role, pos, entry.get("yaw").getAsFloat(), faction));
            }
            var patrol = new ArrayList<Vec3>();
            if (zone.has("patrolPoints")) {
                for (var rawPoint : zone.getAsJsonArray("patrolPoints")) {
                    var coords = rawPoint.getAsJsonArray();
                    var pt = new Vec3(coords.get(0).getAsDouble() + .5, coords.get(1).getAsDouble(), coords.get(2).getAsDouble() + .5);
                    if (!bounds.contains(pt)) throw new IllegalArgumentException("无效巡逻点 " + id + " " + pt);
                    patrol.add(pt);
                }
            } else {
                for (var entry : spawns) patrol.add(xyz(entry.getAsJsonObject().getAsJsonArray("pos")));
            }
            zones.add(new Zone(id, stage, bounds, List.copyOf(selected), List.copyOf(patrol)));
        }
        if (!ids.contains(ROOMS) || bosses != 1
                || points.size() != map.getAsJsonArray("enemyTotals").get(partySize - 1).getAsInt()) {
            throw new IllegalArgumentException("破冰船战区、首领或总人数配置不完整");
        }
        return List.copyOf(zones);
    }

    static ItemStack spawnArmor(BotRole role, EquipmentSlot slot, HolderLookup.Provider registries) {
        if (role.armorTier == 0) return ItemStack.EMPTY;
        var piece = RaidArmor.create(role.armorTier, slot, registries);
        piece.setDamageValue((int) Math.round(piece.getMaxDamage() * .15));
        return piece;
    }

    void spawn(int stage) {
        if (spawned.contains(stage)) return;
        var added = new ArrayList<TrainingBot>();
        try {
            for (var zone : zones) {
                if (zone.stage != stage) continue;
                var line = deployment.resolve(level, zone);
                for (int index = 0; index < line.units().size(); index++) {
                    var point = line.units().get(index);
                    level.getChunkAt(BlockPos.containing(point.pos));
                    var source = level.getServer().createCommandSourceStack().withLevel(level)
                            .withRotation(new Vec2(0, point.yaw)).withSuppressedOutput();
                    var spec = RaidWeapons.resolve(point.role, level.random);
                    if (spec == null) spec = new RaidWeapons.Spec(RaidWeapons.M4A1, java.util.Map.of());
                    var setup = new BotAuthoring.Setup(point.role.name(), BotProfile.HARD, point.role.health(partySize),
                            0, spec.gun());
                    var bot = Cs2Ai.spawnRaid(source, point.pos, setup, zone, spec.attachments());
                    RaidWeapons.equipMeleeIfNeeded(bot, point.role);
                    added.add(bot);
                    if (!zone.bounds.contains(bot.position())) {
                        throw new IllegalStateException("避让后离开战区 " + zone.id + " " + bot.position());
                    }
                    var config = new CompoundTag();
                    config.putString("zoneId", zone.id);
                    config.putString("botRole", point.role.name());
                    config.putString("raidFaction", point.faction.name());
                    bot.raidMatch = this;
                    bot.brain.setExpeditionBounds(zone.bounds);
                    bot.configureRaid(config, partySize);
                    if (ROOMS.equals(zone.id) && point.role.blackFox()) {
                        bot.raid.crew = RaidCrewStairs.at(level, origin, zone.bounds, index);
                    }
                    if ("BotZoneWedge".equals(zone.id) && point.role.blackFox()) {
                        bot.brain.setRaidApproachLimit(chainApproach);
                    } else if ("BotZoneKorr_t2".equals(zone.id) && point.role.blackFox() && bendToolRoom != null) {
                        bot.brain.setRaidApproachLimit(bendToolRoom);
                        bot.raid.bendExit = Vec3.atBottomCenterOf(origin.offset(1 + index % 2, 68, -114));
                    }
                    if (point.role == BotRole.WEDGE && !wedgeRoamExcluded.isEmpty()) {
                        bot.brain.setRoamExcluded(wedgeRoamExcluded);
                        bot.raid.setPatrolPoints(filterWedgePatrol(zone.patrolPoints, wedgeRoamExcluded));
                    } else {
                        bot.raid.setPatrolPoints(zone.patrolPoints);
                    }
                    var post = line.first().get(index);
                    if (post != null) bot.raid.opening(List.of(post));
                    for (var slot : RaidArmor.SLOTS) {
                        var piece = spawnArmor(point.role, slot, level.registryAccess());
                        if (piece.isEmpty()) continue;
                        bot.setItemSlot(slot, piece);
                        bot.setDropChance(slot, 0);
                    }
                    bot.addTag(BOT);
                    bot.addTag("cs2_role." + point.role.name());
                }
            }
            pairStage(stage, added);
        } catch (RuntimeException failure) {
            added.forEach(Entity::discard);
            throw failure;
        }
        units.addAll(added);
        spawned.add(stage);
    }

    private void pairStage(int stage, List<TrainingBot> added) {
        var deployed = new java.util.HashMap<java.util.UUID, TrainingBot>();
        for (var bot : added) deployed.put(bot.getUUID(), bot);
        for (var zone : zones) {
            if (zone.stage != stage) continue;
            pairs.form(zone.id, added.stream().filter(bot -> zone.id.equals(bot.raid.zoneId))
                    .map(bot -> new RaidPairs.Member(bot.getUUID(), bot.raid.role, bot.position())).toList(),
                    (a, b) -> supportCost(deployed.get(a.id()), deployed.get(b.id()), false));
        }
    }

    void repairPairs(String zone) {
        if (!pairs.needsRepair(zone)) return;
        var active = new java.util.HashMap<java.util.UUID, TrainingBot>();
        var survivors = new ArrayList<RaidPairs.Member>();
        for (var bot : units) {
            if (!bot.isAlive() || !RaidPairs.eligible(bot.raid.role) || !zone.equals(bot.raid.zoneId)) continue;
            active.put(bot.getUUID(), bot);
            survivors.add(new RaidPairs.Member(bot.getUUID(), bot.raid.role, bot.position()));
        }
        pairs.repair(zone, survivors, (a, b) -> supportCost(active.get(a.id()), active.get(b.id()), true),
                orders(zone)::disband);
    }

    // Never overwrite a survivor's current navigation target to measure a route.
    private static double supportCost(TrainingBot a, TrainingBot b, boolean repair) {
        var path = BotNavigation.Ground.supportPath(a, b.blockPosition());
        if (path == null || !path.canReach()) return repair ? Double.POSITIVE_INFINITY : 2000 + a.distanceTo(b);
        return path.getNodeCount() + (a.brain.blocksClear(a.getEyePosition(), b.getEyePosition()) ? 0 : 100);
    }

    // Stage 4 is pre-spawned at the landing. Its chain guards do not share the bend's alarm.
    static boolean activatedAt(int stage, String id) {
        return switch (stage) {
            case 3 -> id.equals("BotZoneStern") || id.equals("BotZoneKorr_t2");
            case 5 -> id.equals("BotZoneWedge");
            default -> false;
        };
    }

    boolean waitingForBend(String zone) {
        return CHAIN.equals(zone) && !bendPassed;
    }

    // Both B1 stairs can be used. Track the entry side, the far cross-passage and the
    // opposite stair for one participant. Progress survives a revive, never a new raid.
    static int bendStep(AABB bend, Vec3 feet, int progress) {
        double x = feet.x - bend.getCenter().x;
        int side = x > 0 ? 1 : -1;
        if (bend.contains(feet)) {
            if (feet.z < bend.getCenter().z && Math.abs(x) <= bend.getXsize() * .16)
                return progress == 0 ? 0 : Integer.signum(progress) * 2;
            if (Math.abs(x) > bend.getXsize() * .2 && progress == 0) return side;
        }
        boolean exit = Math.abs(x) > bend.getXsize() * .2 && Math.abs(x) < bend.getXsize() * .5 + 2
                && feet.z > bend.getCenter().z && feet.z < bend.maxZ + 6
                && feet.y >= bend.minY && feet.y < bend.maxY + 4
                && (feet.z >= bend.maxZ || feet.y >= bend.maxY);
        return !exit ? progress : progress == -2 * side ? 3 : 0;
    }

    static boolean engineMidpoint(AABB engine, Vec3 feet) {
        return engine.contains(feet) && feet.z <= engine.minZ + engine.getZsize() * 0.55;
    }

    private void checkEngineMid(ServerPlayer player) {
        if (spawned.contains(2)) return;
        for (var zone : zones) {
            if (!ENGINE.equals(zone.id)) continue;
            if (engineMidpoint(zone.bounds, player.position())) {
                spawn(2);
                events.cover(units);
                int now = level.getServer().getTickCount();
                for (var bot : units) {
                    if (!bot.isAlive() || !ENGINE.equals(bot.raid.zoneId)) continue;
                    bot.raid.wake();
                    bot.raid.offerEnter(player.position(), now);
                }
            }
            break;
        }
    }

    private void checkBend(ServerPlayer player) {
        if (bendPassed || !spawned.contains(4)) return;
        for (var zone : zones) {
            if (!zone.id.equals("BotZoneKorr_t2")) continue;
            var id = player.getUUID();
            int step = bendStep(zone.bounds, player.position(), bendProgress.getOrDefault(id, 0));
            bendProgress.put(id, step);
            if (step == 3) {
                bendPassed = true;
                for (var guard : units)
                    if (guard.isAlive() && CHAIN.equals(guard.raid.zoneId)) guard.raid.wake();
            }
            break;
        }
    }

    void enterStage(int stage, RaidWorld world) {
        events.enter(stage, world, units);
    }

    void activateStage(int stage) {
        for (var bot : units) {
            if (bot.isAlive() && activatedAt(stage, bot.raid.zoneId)) bot.raid.wake();
        }
    }

    static boolean standing(ServerPlayer player) {
        return player.isAlive() && !player.isSpectator() && player.getTags().contains("cs2_icebreaker")
                && !player.getTags().contains("cs2_raid_down");
    }

    boolean participating(ServerPlayer player) {
        return players.contains(player) && standing(player);
    }

    void onDown(ServerPlayer player) {
        // The health clamp and this event precede the DOWN tag on the player.
        players.remove(player);
        clearContact(player, true);
    }

    private void clearContact(ServerPlayer player, boolean downed) {
        flashes.remove(player.getUUID());
        counter.forget(player.getUUID());
        environments.remove(player.getUUID());
        for (var board : orders.values()) board.forget(player.getUUID());
        for (var board : patrolOrders.values()) board.forget(player.getUUID());
        for (var bot : units) if (bot.isAlive()) bot.raid.removeContact(player, downed);
    }

    void disconnect(ServerPlayer player) {
        clearContact(player, false);
        players.remove(player);
        if (terminal && players.isEmpty()) allAway = true;
    }

    void update(ServerPlayer player, int stage) {
        String current = "";
        if (player.level() == level && standing(player) && !player.isCreative()
                && !player.isRemoved() && !player.hasDisconnected()) {
            players.add(player);
            if (stage >= 2) checkEngineMid(player);
            checkBend(player);
            for (var zone : zones) {
                if (spawned.contains(zone.stage) && zone.bounds.contains(player.position())) {
                    current = RaidCombat.PREFIX + zone.id;
                    break;
                }
            }
        } else if (players.remove(player)) {
            // Also revoke personal and shared contact when switching to a non-combatant mode.
            clearContact(player, false);
        }
        String wanted = current;
        player.getTags().removeIf(tag -> tag.startsWith(RaidCombat.PREFIX) && !tag.equals(wanted));
        if (!wanted.isEmpty() && player.addTag(wanted)) {
            int now = level.getServer().getTickCount();
            for (var bot : units) {
                if (bot.isAlive() && bot.raid.role.blackFox() && wanted.equals(RaidCombat.PREFIX + bot.raid.zoneId)) {
                    bot.raid.wake();
                    bot.raid.offerEnter(player.position(), now);
                }
            }
            RaidCombat.enterZone(units, player);
        }
    }

    List<TrainingBot> allies(TrainingBot bot) {
        return units.stream().filter(peer -> peer != bot && peer.isAlive()).toList();
    }

    boolean wedgeDead() {
        return units.stream().anyMatch(bot -> bot.raid.role == BotRole.WEDGE && bot.confirmedDeath());
    }

    boolean roomsClear() {
        if (!spawned.contains(6)) return false;
        for (var bot : units) if (ROOMS.equals(bot.raid.zoneId) && !bot.confirmedDeath()) return false;
        return true;
    }

    void clear() {
        bendProgress.clear();
        bendPassed = false;
        players.clear();
        units.forEach(bot -> { if (!bot.isRemoved()) bot.discard(); });
        units.clear();
        orders.clear();
        hostileGarrisons.clear();
        patrolOrders.clear();
        flashes.clear();
        environments.clear();
        spawned.clear();
        if (terminal) return;
        for (var zone : zones) CorpseLoot.clear(level, zone.id);
        recover(level);
    }

    static void recover(ServerLevel level) {
        // TrainingBot, corpse interaction and display all override shouldBeSaved to return false.
        // Remove live remnants (including projectiles) before the map releases its chunk tickets.
        var remnants = new ArrayList<Entity>();
        for (var entity : level.getAllEntities()) {
            var tags = entity.getTags();
            if (tags.contains(TerminalCampaign.PLAYING)) continue;
            if (entity instanceof TrainingBot && tags.contains(BOT)
                    || entity instanceof Projectile && tags.contains(SHOT)) remnants.add(entity);
        }
        remnants.forEach(Entity::discard);
        GrenadeManager.clearRaid(level);
    }
}
