package com.sandrone.cs2fairplay;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.Supplier;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.ScoreHolder;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.scores.criteria.ObjectiveCriteria;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.item.ItemTossEvent;
import net.neoforged.neoforge.event.entity.living.LivingDropsEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

final class Deathmatch {
    private static final int PHASE = 8;
    private static final int DEFAULT_KILLS = 30;
    private static final int DEFAULT_TEAM_KILLS = 100;
    private static final int DURATION = 10 * 60 * 20;
    private static final int PROTECTION = 3 * 20;
    private static final ScoreHolder STATE = ScoreHolder.forNameOnly("#state");
    private static final ResourceLocation MAP = ResourceLocation.fromNamespaceAndPath("cs2", "map");
    private static final ResourceLocation POINTS = ResourceLocation.fromNamespaceAndPath("cs2", "deathmatch_spawns");
    private static final DeferredRegister<AttachmentType<?>> ATTACHMENTS =
            DeferredRegister.create(NeoForgeRegistries.Keys.ATTACHMENT_TYPES, Cs2FairPlay.MOD_ID);
    private static final Supplier<AttachmentType<CompoundTag>> RETURN_STATE =
            ATTACHMENTS.register("deathmatch_return", () -> AttachmentType.builder(() -> new CompoundTag())
                    .serialize(CompoundTag.CODEC).copyOnDeath().build());
    private static final Map<MinecraftServer, Deathmatch> GAMES = new WeakHashMap<>();

    private final Set<UUID> queue = new HashSet<>();
    private final Map<UUID, Participant> participants = new LinkedHashMap<>();
    private List<Spawn> spawns = List.of();
    private int deadline;
    private int limit;
    private boolean running;
    private boolean settled;
    private TeamMatch teams;

    static void register(IEventBus modBus) {
        ATTACHMENTS.register(modBus);
        var bus = NeoForge.EVENT_BUS;
        bus.addListener(Deathmatch::commands);
        bus.addListener(EventPriority.HIGHEST, Deathmatch::protect);
        bus.addListener(EventPriority.LOWEST, (AttackEntityEvent event) -> {
            if (event.getEntity() instanceof ServerPlayer player) releaseProtection(player);
        });
        bus.addListener((LivingDropsEvent event) -> {
            if (event.getEntity() instanceof ServerPlayer player && player.hasData(RETURN_STATE)) {
                event.getDrops().clear();
            }
        });
        bus.addListener((ItemTossEvent event) -> {
            if (event.getPlayer() instanceof ServerPlayer player && player.hasData(RETURN_STATE)) {
                event.setCanceled(true);
                player.getInventory().add(event.getEntity().getItem());
            }
        });
        bus.addListener((PlayerEvent.PlayerRespawnEvent event) -> {
            if (event.getEntity() instanceof ServerPlayer player) game(player.getServer()).respawn(player);
        });
        bus.addListener((PlayerEvent.PlayerLoggedInEvent event) -> {
            if (event.getEntity() instanceof ServerPlayer player) {
                var deathmatch = game(player.getServer());
                if (deathmatch.participant(player) == null) restore(player);
            }
        });
        bus.addListener((ServerTickEvent.Post event) -> game(event.getServer()).tick(event.getServer()));
        bus.addListener((ServerStoppingEvent event) -> {
            var deathmatch = GAMES.remove(event.getServer());
            if (deathmatch != null && deathmatch.running) deathmatch.finish(event.getServer(), false);
        });
    }

    private static Deathmatch game(MinecraftServer server) {
        return GAMES.computeIfAbsent(server, ignored -> new Deathmatch());
    }

    private static void commands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("cs2dm")
                .then(Commands.literal("join").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    return game(player.getServer()).join(player);
                }))
                .then(Commands.literal("leave").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    return game(player.getServer()).leave(player);
                }))
                .then(Commands.literal("shop").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    if (!player.isAlive() || game(player.getServer()).participant(player) == null) {
                        return fail(ctx.getSource(), "只有存活的死斗参赛者可以打开商店。");
                    }
                    return run(player, "cs2shop deathmatch");
                }))
                .then(startCommand("start", DEFAULT_KILLS, false))
                .then(startCommand("start_team", DEFAULT_TEAM_KILLS, true))
                .then(Commands.literal("stop").requires(source -> source.hasPermission(2)).executes(ctx -> {
                    var deathmatch = game(ctx.getSource().getServer());
                    if (!deathmatch.running) return fail(ctx.getSource(), "没有进行中的死斗。");
                    deathmatch.finish(ctx.getSource().getServer(), false);
                    return 1;
                }))
                .then(Commands.literal("spawn").requires(source -> source.hasPermission(2))
                        .then(Commands.literal("add").executes(ctx -> configureSpawn(ctx.getSource(), 1)))
                        .then(Commands.literal("remove").executes(ctx -> configureSpawn(ctx.getSource(), -1)))
                        .then(Commands.literal("list").executes(ctx -> configureSpawn(ctx.getSource(), 0)))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> startCommand(String command, int defaultKills, boolean team) {
        return Commands.literal(command).requires(source -> source.hasPermission(2))
                .executes(ctx -> game(ctx.getSource().getServer()).start(ctx.getSource(), defaultKills, team))
                .then(Commands.argument("kills", IntegerArgumentType.integer(1))
                        .executes(ctx -> game(ctx.getSource().getServer()).start(ctx.getSource(),
                                IntegerArgumentType.getInteger(ctx, "kills"), team)));
    }

    private int join(ServerPlayer player) {
        if (participant(player) != null) return fail(player.createCommandSourceStack(), "你已经在本场死斗中。");
        int phase = phase(player.getServer());
        if (!idle(phase) && phase != PHASE) {
            return fail(player.createCommandSourceStack(), "请等当前比赛结束后加入死斗。");
        }
        if (!eligible(player)) {
            return fail(player.createCommandSourceStack(), "请先退出当前队伍或观战，再加入死斗。");
        }
        if (running) {
            if (participants.containsKey(player.getUUID())) {
                return fail(player.createCommandSourceStack(), "已退出本场死斗，请等待下一场。");
            }
            if (finished(player.getServer().getTickCount())) {
                return fail(player.createCommandSourceStack(), "本场死斗正在结算。");
            }
            enter(player);
        } else {
            queue.add(player.getUUID());
            player.sendSystemMessage(Component.literal("已加入死斗队列。"));
        }
        return 1;
    }

    private int leave(ServerPlayer player) {
        if (queue.remove(player.getUUID())) {
            player.sendSystemMessage(Component.literal("已离开死斗队列。"));
            return 1;
        }
        var entry = participant(player);
        if (entry == null) {
            if (!player.hasData(RETURN_STATE)) return 0;
            restore(player);
            return 1;
        }
        entry.withdrawn = true;
        if (player.isAlive()) restore(player);
        return 1;
    }

    private int start(CommandSourceStack source, int kills, boolean team) {
        var server = source.getServer();
        if (!LobbyModeGate.ready(source, team ? "team_dm" : "solo_dm")) return 0;
        if (running || !idle(phase(server))) return fail(source, "请先结束当前比赛。");
        if (server.getScoreboard().getObjective("cs2_state") == null
                || server.getCommands().getDispatcher().findNode(List.of("cs2shop", "deathmatch")) == null
                || server.getFunctions().get(ResourceLocation.fromNamespaceAndPath("cs2", "deathmatch/equip")).isEmpty()) {
            return fail(source, "请先加载支持死斗的数据包和商店模组。");
        }
        var points = points(server).stream().map(tag -> Spawn.read(server, (CompoundTag) tag))
                .filter(Objects::nonNull).toList();
        if (points.isEmpty()) return fail(source, "当前地图没有死斗出生点。");
        var ready = new ArrayList<>(server.getPlayerList().getPlayers().stream()
                .filter(player -> queue.contains(player.getUUID()) && eligible(player) && LobbyModeGate.queued(player)).toList());
        if (ready.isEmpty()) return fail(source, "没有在线玩家加入死斗队列。");
        if (team && ready.size() < 2) return fail(source, "团队死斗至少需要两名在线玩家。");
        if (team) Collections.shuffle(ready);
        queue.clear();
        spawns = points;
        limit = kills;
        deadline = server.getTickCount() + DURATION;
        running = true;
        settled = false;
        teams = team ? new TeamMatch(server.getScoreboard()) : null;
        setScore(server, STATE, "cs2_state", PHASE);
        LobbyModeGate.consume(source);
        ready.forEach(this::enter);
        return 1;
    }

    private void enter(ServerPlayer player) {
        MatchInventory.save(player);
        CompoundTag original = Spawn.capture(player);
        original.putInt("mode", player.gameMode.getGameModeForPlayer().getId());
        original.putFloat("health", player.getHealth());
        original.putInt("food", player.getFoodData().getFoodLevel());
        original.putFloat("saturation", player.getFoodData().getSaturationLevel());
        var entry = new Participant(player.getScoreboardName());
        if (teams != null) {
            int preferred = MatchFairPlay.score(player.getServer(), player, "cs2_lobby_side");
            entry.side = preferred == 1 ? Side.T : preferred == 2 ? Side.CT : nextSide(player.getServer());
            var temporaryTeam = teams.team(entry.side);
            original.putString("team", temporaryTeam.getName());
            player.getScoreboard().addPlayerToTeam(entry.name, temporaryTeam);
        }
        player.setData(RETURN_STATE, original);
        participants.put(player.getUUID(), entry);
        setScore(player.getServer(), player, "cs2_dm", 1);
        player.getInventory().clearContent();
        player.setGameMode(GameType.ADVENTURE);
        run(player, "function cs2:deathmatch/equip");
        spawn(player);
        String side = entry.side == null ? "" : " · " + entry.side + " 队";
        player.sendSystemMessage(Component.literal("已进入" + modeName() + side + " · 目标 " + limit + " 杀 · ")
                .append(Component.literal("[免费选枪]").withStyle(style -> style.withClickEvent(
                        new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/cs2dm shop")))));
    }

    private Side nextSide(MinecraftServer server) {
        int tOnline = 0;
        int ctOnline = 0;
        int tTotal = 0;
        int ctTotal = 0;
        for (var slot : participants.entrySet()) {
            var entry = slot.getValue();
            if (entry.withdrawn) continue;
            boolean online = server.getPlayerList().getPlayer(slot.getKey()) != null;
            if (entry.side == Side.T) {
                tTotal++;
                if (online) tOnline++;
            } else if (entry.side == Side.CT) {
                ctTotal++;
                if (online) ctOnline++;
            }
        }
        return smallerSide(tOnline, ctOnline, tTotal, ctTotal);
    }

    private static Side smallerSide(int tOnline, int ctOnline, int tTotal, int ctTotal) {
        if (tOnline != ctOnline) return tOnline < ctOnline ? Side.T : Side.CT;
        return tTotal <= ctTotal ? Side.T : Side.CT;
    }

    private void respawn(ServerPlayer player) {
        var entry = participant(player);
        if (entry == null || settled) {
            restore(player);
            return;
        }
        if (entry.loadout != null) {
            player.getInventory().load(entry.loadout);
            entry.loadout = null;
        }
        spawn(player);
    }

    private void spawn(ServerPlayer player) {
        var entry = participants.get(player.getUUID());
        var online = player.getServer().getPlayerList().getPlayers();
        var choices = new ArrayList<Spawn>();
        double best = -1;
        var candidates = spawns.stream().filter(point -> entry.side == null || point.side == null || point.side == entry.side).toList();
        for (var point : candidates.isEmpty() ? spawns : candidates) {
            double nearest = online.stream().filter(other -> other != player && other.isAlive()
                            && other.level() == point.level && enemyOf(entry, participant(other)))
                    .mapToDouble(other -> other.position().distanceToSqr(point.position)).min()
                    .orElse(Double.POSITIVE_INFINITY);
            if (nearest > best) {
                best = nearest;
                choices.clear();
            }
            if (nearest == best) choices.add(point);
        }
        if (choices.size() > 1) choices.remove(entry.lastSpawn);
        var point = choices.get(player.getRandom().nextInt(choices.size()));
        entry.lastSpawn = point;
        entry.protect(player.getServer().getTickCount());
        point.teleport(player);
        player.setHealth(player.getMaxHealth());
        player.getFoodData().setFoodLevel(20);
        player.getFoodData().setSaturation(5);
        run(player, "scoreboard players enable @s cs2_shop");
        player.inventoryMenu.broadcastFullState();
        player.displayClientMessage(Component.literal("复活保护 3 秒 · 攻击会提前解除"), true);
    }

    private static void restore(ServerPlayer player) {
        if (!player.hasData(RETURN_STATE)) return;
        player.closeContainer();
        setScore(player.getServer(), player, "cs2_dm", 0);
        if (!player.isAlive() || MatchInventory.restore(player) != 1) return;
        var original = player.getData(RETURN_STATE);
        var team = player.getTeam();
        if (team != null && team.getName().equals(original.getString("team"))) {
            var board = player.getScoreboard();
            board.removePlayerFromTeam(player.getScoreboardName(), team);
            if (team.getPlayers().isEmpty() && phase(player.getServer()) != PHASE) board.removePlayerTeam(team);
        }
        player.removeData(RETURN_STATE);
        player.setGameMode(GameType.byId(original.getInt("mode")));
        player.setHealth(original.getFloat("health"));
        player.getFoodData().setFoodLevel(original.getInt("food"));
        player.getFoodData().setSaturation(original.getFloat("saturation"));
        var position = Spawn.read(player.getServer(), original);
        if (position != null) position.teleport(player);
    }

    private static boolean eligible(ServerPlayer player) {
        return player.isAlive() && !player.isSpectator() && !MatchInventory.hasSaved(player)
                && player.getTeam() == null;
    }

    private Participant participant(ServerPlayer player) {
        var entry = participants.get(player.getUUID());
        return running && entry != null && !entry.withdrawn ? entry : null;
    }

    private static boolean enemyOf(Participant a, Participant b) {
        return b != null && a != b && (a.side == null || a.side != b.side);
    }

    static void releaseProtection(ServerPlayer player) {
        var entry = game(player.getServer()).participant(player);
        if (entry != null) entry.breakProtection(player.getServer().getTickCount());
    }

    private static void protect(LivingIncomingDamageEvent event) {
        var victim = event.getEntity() instanceof ServerPlayer player ? player : null;
        var attacker = attacker(event.getSource()) instanceof ServerPlayer player ? player : null;
        var victimEntry = victim == null ? null : game(victim.getServer()).participant(victim);
        var attackerEntry = attacker == null ? null : game(attacker.getServer()).participant(attacker);
        boolean friendly = victimEntry != null && attackerEntry != null && attackerEntry != victimEntry
                && !enemyOf(victimEntry, attackerEntry);
        if (victimEntry != null && victimEntry.protectedAt(victim.getServer().getTickCount())
                || victim != null && attacker != null && (victimEntry == null) != (attackerEntry == null)
                || friendly) {
            event.setCanceled(true);
        }
    }

    static WeaponStats weaponStats(ServerPlayer player) {
        var game = game(player.getServer());
        var participant = game.participant(player);
        return participant != null && !game.finished(player.getServer().getTickCount()) ? participant.weapons : null;
    }

    static boolean recordWeaponHit(ServerPlayer attacker, ServerPlayer victim, DamageSource source,
                                   TaczHitAttribution.Hit hit, float damage) {
        var game = game(victim.getServer());
        var target = game.participant(victim);
        if (target == null) return false;
        var shooter = game.participant(attacker);
        if (enemyOf(target, shooter) && !game.finished(victim.getServer().getTickCount())) {
            shooter.weapons.hit(source, hit, damage);
        }
        return true;
    }

    static boolean death(ServerPlayer victim, DamageSource source, TaczHitAttribution.Hit gunHit) {
        var deathmatch = game(victim.getServer());
        var entry = deathmatch.participant(victim);
        if (entry == null) return false;
        if (!deathmatch.finished(victim.getServer().getTickCount())) entry.deaths++;
        entry.loadout = victim.getInventory().save(new ListTag());
        entry.breakProtection(victim.getServer().getTickCount());
        Entity attacker = gunHit != null ? gunHit.attacker() : attacker(source);
        if (attacker instanceof ServerPlayer killer && killer != victim) {
            var scoring = deathmatch.participant(killer);
            int now = victim.getServer().getTickCount();
            if (enemyOf(entry, scoring) && !deathmatch.finished(now)) {
                scoring.weapons.kill(source, gunHit);
                deathmatch.scoreKill(scoring, now);
            }
        }
        return true;
    }

    private static Entity attacker(DamageSource source) {
        return source.getEntity() != null ? source.getEntity() : source.getDirectEntity();
    }

    private void scoreKill(Participant participant, int now) {
        if (finished(now)) return;
        participant.kills++;
        int score = teams == null ? participant.kills : teams.increment(participant.side);
        if (score >= limit) settled = true;
    }

    private boolean finished(int now) {
        return settled || deadline - now <= 0;
    }

    private void tick(MinecraftServer server) {
        if (!running) {
            if (phase(server) == PHASE) setScore(server, STATE, "cs2_state", 0);
            return;
        }
        int remaining = deadline - server.getTickCount();
        if (finished(server.getTickCount())) {
            finish(server, true);
        } else if (remaining % 20 == 0) {
            String scores = teams == null
                    ? "领先 " + participants.values().stream().filter(entry -> !entry.withdrawn)
                            .mapToInt(entry -> entry.kills).max().orElse(0) + "/" + limit
                    : teams.scores() + " · 目标 " + limit;
            int seconds = remaining / 20;
            for (var player : server.getPlayerList().getPlayers()) {
                var entry = participant(player);
                if (entry == null) continue;
                player.displayClientMessage(Component.literal(String.format(
                        "%s %d:%02d  ·  击杀 %d  ·  %s%s",
                        modeName(), seconds / 60, seconds % 60, entry.kills, scores,
                        entry.protectedAt(server.getTickCount()) ? "  ·  复活保护" : "")), true);
            }
        }
    }

    private void finish(MinecraftServer server, boolean scoreMatch) {
        var result = Component.literal(!scoreMatch ? modeName() + "已停止。"
                : teams == null ? soloResult() : teams.result());
        if (scoreMatch) {
            String mode = teams == null ? "deathmatch" : "team_deathmatch";
            int best = participants.values().stream().filter(entry -> !entry.withdrawn)
                    .mapToInt(entry -> entry.kills).max().orElse(0);
            participants.forEach((id, entry) -> MatchStats.recordResult(server, mode, id, entry.kills, entry.deaths,
                    !entry.withdrawn && best > 0 && entry.kills == best, entry.weapons));
        }
        running = false;
        for (var player : server.getPlayerList().getPlayers()) {
            if (!participants.containsKey(player.getUUID())) continue;
            player.sendSystemMessage(result);
            restore(player);
        }
        if (teams != null) {
            teams.remove(server.getScoreboard());
            teams = null;
        }
        setScore(server, STATE, "cs2_state", 0);
        participants.clear();
        spawns = List.of();
    }

    private String modeName() {
        return teams == null ? "死斗" : "团队死斗";
    }

    private String soloResult() {
        var ranked = participants.values().stream().filter(entry -> !entry.withdrawn).toList();
        int best = ranked.stream().mapToInt(entry -> entry.kills).max().orElse(0);
        var winners = ranked.stream().filter(entry -> entry.kills == best).map(entry -> entry.name).toList();
        return best == 0 ? "死斗结束，无有效击杀。"
                : "死斗结束 · " + String.join("、", winners) + " 获胜 · " + best + " 杀";
    }

    private enum Side {
        T, CT
    }

    private static final class TeamMatch {
        private final PlayerTeam t;
        private final PlayerTeam ct;
        private int tKills;
        private int ctKills;

        TeamMatch(Scoreboard board) {
            String run;
            do {
                run = UUID.randomUUID().toString().substring(0, 6);
            } while (board.getPlayerTeam("cs2dm_t_" + run) != null || board.getPlayerTeam("cs2dm_ct_" + run) != null);
            t = createTeam(board, "cs2dm_t_" + run, Side.T, ChatFormatting.GOLD);
            ct = createTeam(board, "cs2dm_ct_" + run, Side.CT, ChatFormatting.AQUA);
        }

        private static PlayerTeam createTeam(Scoreboard board, String id, Side side, ChatFormatting color) {
            var team = board.addPlayerTeam(id);
            team.setColor(color);
            team.setPlayerPrefix(Component.literal("[" + side + "] "));
            team.setAllowFriendlyFire(false);
            return team;
        }

        PlayerTeam team(Side side) {
            return side == Side.T ? t : ct;
        }

        int increment(Side side) {
            return side == Side.T ? ++tKills : ++ctKills;
        }

        String scores() {
            return "T " + tKills + " : " + ctKills + " CT";
        }

        String result() {
            String outcome = tKills == ctKills ? "平局" : (tKills > ctKills ? "T" : "CT") + " 获胜";
            return "团队死斗结束 · " + outcome + " · " + scores();
        }

        void remove(Scoreboard board) {
            if (board.getPlayerTeam(t.getName()) == t) board.removePlayerTeam(t);
            if (board.getPlayerTeam(ct.getName()) == ct) board.removePlayerTeam(ct);
        }
    }

    private static int configureSpawn(CommandSourceStack source, int action)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        var server = source.getServer();
        String map = server.getCommandStorage().get(MAP).getString("active");
        if (map.isEmpty()) return fail(source, "请先切换到已配置的地图。");
        var storage = server.getCommandStorage().get(POINTS).copy();
        var points = storage.getList(map, Tag.TAG_COMPOUND);
        if (action == 0) {
            source.sendSuccess(() -> Component.literal("地图 " + map + " 有 " + points.size() + " 个死斗出生点。"), false);
            for (Tag tag : points) {
                var point = Spawn.read(server, (CompoundTag) tag);
                if (point != null) source.sendSuccess(() -> Component.literal(
                        point.level.dimension().location() + " " + point.position), false);
            }
            return points.size();
        }
        if (!idle(phase(server))) return fail(source, "请先结束当前比赛再调整出生点。");
        var player = source.getPlayerOrException();
        int nearby = -1;
        double distance = 4;
        for (int i = 0; i < points.size(); i++) {
            var point = Spawn.read(server, points.getCompound(i));
            if (point != null && point.level == player.level()) {
                double current = point.position.distanceToSqr(player.position());
                if (current <= distance) {
                    distance = current;
                    nearby = i;
                }
            }
        }
        if (action > 0) {
            if (distance < 0.01) return fail(source, "当前位置已设有死斗出生点。");
            points.add(Spawn.capture(player));
        } else {
            if (nearby < 0) return fail(source, "两格内没有死斗出生点。");
            points.remove(nearby);
        }
        storage.put(map, points);
        server.getCommandStorage().set(POINTS, storage);
        source.sendSuccess(() -> Component.literal(action > 0 ? "已添加死斗出生点。" : "已移除死斗出生点。"), false);
        return 1;
    }

    private static ListTag points(MinecraftServer server) {
        String map = server.getCommandStorage().get(MAP).getString("active");
        return server.getCommandStorage().get(POINTS).getList(map, Tag.TAG_COMPOUND);
    }

    private static int run(ServerPlayer player, String command) {
        var source = player.createCommandSourceStack().withPermission(2);
        player.getServer().getCommands().performPrefixedCommand(source.withSuppressedOutput(), command);
        return 1;
    }

    private static boolean idle(int state) {
        return state == 0 || state == 7;
    }

    private static int phase(MinecraftServer server) {
        var board = server.getScoreboard();
        var objective = board.getObjective("cs2_state");
        var score = objective == null ? null : board.getPlayerScoreInfo(STATE, objective);
        return score == null ? 0 : score.value();
    }

    private static void setScore(MinecraftServer server, ScoreHolder holder, String name, int value) {
        var board = server.getScoreboard();
        var objective = board.getObjective(name);
        if (objective == null) objective = board.addObjective(name, ObjectiveCriteria.DUMMY,
                Component.literal(name), ObjectiveCriteria.RenderType.INTEGER, false, null);
        board.getOrCreatePlayerScore(holder, objective).set(value);
    }

    private static int fail(CommandSourceStack source, String message) {
        source.sendFailure(Component.literal(message));
        return 0;
    }

    private static final class Participant {
        final WeaponStats weapons = new WeaponStats();
        final String name;
        Side side;
        int kills;
        int deaths;
        int protectedUntil;
        boolean withdrawn;
        ListTag loadout;
        Spawn lastSpawn;

        Participant(String name) {
            this.name = name;
        }

        void protect(int now) {
            protectedUntil = now + PROTECTION;
        }

        void breakProtection(int now) {
            protectedUntil = now;
        }

        boolean protectedAt(int now) {
            return protectedUntil - now > 0;
        }
    }

    record Spawn(ServerLevel level, Vec3 position, float yaw, float pitch, Side side) {
        static CompoundTag capture(ServerPlayer player) {
            var tag = new CompoundTag();
            tag.putString("dimension", player.level().dimension().location().toString());
            tag.putDouble("x", player.getX());
            tag.putDouble("y", player.getY());
            tag.putDouble("z", player.getZ());
            tag.putFloat("yaw", player.getYRot());
            tag.putFloat("pitch", player.getXRot());
            return tag;
        }

        static Spawn read(MinecraftServer server, CompoundTag tag) {
            var id = ResourceLocation.tryParse(tag.getString("dimension"));
            var level = id == null ? null : server.getLevel(ResourceKey.create(Registries.DIMENSION, id));
            return level == null ? null : new Spawn(level,
                    new Vec3(tag.getDouble("x"), tag.getDouble("y"), tag.getDouble("z")),
                    tag.getFloat("yaw"), tag.getFloat("pitch"), switch (tag.getString("role")) {
                        case "spawn_t" -> Side.T;
                        case "spawn_ct" -> Side.CT;
                        default -> null;
                    });
        }

        void teleport(ServerPlayer player) {
            player.teleportTo(level, position.x, position.y, position.z, yaw, pitch);
        }
    }
}
