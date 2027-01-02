package com.sandrone.cs2fairplay;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HashMap;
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
import net.minecraft.network.protocol.game.ClientboundSetCarriedItemPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.portal.DimensionTransition;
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
import net.neoforged.neoforge.event.entity.living.LivingDropsEvent;
import net.neoforged.neoforge.event.entity.living.LivingExperienceDropEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerRespawnPositionEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

public final class Deathmatch {
    private Deathmatch() {}
    private static final int PHASE = 8;
    public static final String PROTECTED_TAG = "cs2dm_protected";
    private static final ResourceLocation SPEED_BONUS = ResourceLocation.fromNamespaceAndPath("cs2fairplay", "deathmatch_speed");
    private static final ResourceLocation EFFECT_SPEED = ResourceLocation.withDefaultNamespace("effect.speed");
    private static final double SPEED_II = 0.2F * 2;
    private static final int DEFAULT_KILLS = 30;
    private static final int DEFAULT_TEAM_KILLS = 50;
    private static final ResourceLocation LOBBY_BOTS = ResourceLocation.fromNamespaceAndPath("cs2", "lobby_bots");
    private static final TicketType<ChunkPos> BOT_CHUNK = TicketType.create("cs2_deathmatch_bot",
            Comparator.comparingLong(ChunkPos::toLong));
    private static final int BOT_TICKET_DISTANCE = 3;
    // Keep a player spawn and its neighbours loaded for the lifetime of the
    // match, independently of a moving bot ticket in the same chunk.
    private static final TicketType<ChunkPos> SPAWN_CHUNK = TicketType.create("cs2_deathmatch_spawn",
            Comparator.comparingLong(ChunkPos::toLong));
    private static final int SPAWN_TICKET_DISTANCE = 2;
    private static final int BOT_START_TIMEOUT = 200;
    private static final ResourceLocation RULES = ResourceLocation.fromNamespaceAndPath("cs2", "deathmatch_rules");
    private static final String SHOP_SCORE = "cs2_dm_shop";
    private static final int DEFAULT_SHOP_SECONDS = 15;
    private static final ScoreHolder STATE = ScoreHolder.forNameOnly("#state");
    private static final ResourceLocation MAP = ResourceLocation.fromNamespaceAndPath("cs2", "map");
    private static final ResourceLocation POINTS = ResourceLocation.fromNamespaceAndPath("cs2", "deathmatch_spawns");
    private static final ResourceLocation BOT_MAP_POINTS = ResourceLocation.fromNamespaceAndPath("cs2", "bot_map_points");
    private static final DeferredRegister<AttachmentType<?>> ATTACHMENTS =
            DeferredRegister.create(NeoForgeRegistries.Keys.ATTACHMENT_TYPES, Cs2FairPlay.MOD_ID);
    private static final Supplier<AttachmentType<CompoundTag>> RETURN_STATE =
            ATTACHMENTS.register("deathmatch_return", () -> AttachmentType.builder(() -> new CompoundTag())
                    .serialize(CompoundTag.CODEC).copyOnDeath().build());
    private static final Supplier<AttachmentType<CompoundTag>> LOBBY_RETURN =
            ATTACHMENTS.register("deathmatch_lobby_return", () -> AttachmentType.builder(() -> new CompoundTag())
                    .serialize(CompoundTag.CODEC).copyOnDeath().build());
    private static final Map<MinecraftServer, Deathmatch> GAMES = new WeakHashMap<>();

    private final Set<UUID> queue = new HashSet<>();
    private final Map<UUID, Participant> participants = new LinkedHashMap<>();
    private List<Spawn> spawns = List.of();
    private final Map<UUID, BotSlot> liveBots = new HashMap<>();
    private final List<BotSlot> bots = new ArrayList<>();
    private final Set<MatchChunk> botChunks = new HashSet<>();
    private final Set<MatchChunk> spawnChunks = new HashSet<>();
    private int initialSpawnDeadline;
    private boolean generatedBotRoster;
    private final ListTag botEvents = new ListTag();
    private int deadline;
    private int limit;
    private int startingTickets;
    private int respawnTicks;
    private int protectionTicks;
    private int headshotBonus;
    private int tkPenalty;
    private int shopSeconds;
    private int friendlyFirePercent;
    private static final double SHOP_DISTANCE_SQUARED = 4;
    private boolean infiniteGrenades;
    private boolean ticketEnding;
    private boolean timed;
    private UUID lastKiller;
    private UUID wipeLeader;
    private UUID defender;
    private int initialPlayers;
    private int startedAt;
    private int killSequence;
    private long startedMillis;
    private String firstKill;
    private String preset;
    private boolean standardPreset;
    private boolean running;
    private boolean settled;
    private MatchReview.Config reviewConfig;
    private TeamMatch teams;

    static void register(IEventBus modBus) {
        ATTACHMENTS.register(modBus);
        var bus = NeoForge.EVENT_BUS;
        bus.addListener(Deathmatch::commands);
        bus.addListener(EventPriority.LOWEST, (LivingDeathEvent event) -> {
            if (event.getEntity().level() instanceof ServerLevel level) {
                game(level.getServer()).botDeath(event.getEntity(), event.getSource());
            }
        });
        bus.addListener(EventPriority.HIGHEST, Deathmatch::protect);
        bus.addListener(EventPriority.HIGH, Deathmatch::scaleFriendlyDamage);
        bus.addListener(EventPriority.LOWEST, (AttackEntityEvent event) -> {
            if (event.getEntity() instanceof ServerPlayer player) releaseProtection(player);
        });
        bus.addListener((LivingDropsEvent event) -> {
            if (event.getEntity() instanceof ServerPlayer player && player.hasData(RETURN_STATE)) {
                event.getDrops().clear();
            }
        });
        bus.addListener(EventPriority.LOWEST, (LivingExperienceDropEvent event) -> {
            if (event.getEntity() instanceof ServerPlayer player && player.hasData(RETURN_STATE)
                    && game(player.getServer()).infiniteGrenades) event.setCanceled(true);
        });
        bus.addListener(Deathmatch::respawnPosition);
        bus.addListener((PlayerEvent.PlayerRespawnEvent event) -> {
            if (event.getEntity() instanceof ServerPlayer player) {
                var deathmatch = game(player.getServer());
                var entry = deathmatch.participant(player);
                if (entry != null && !deathmatch.settled) {
                    restoreRespawnInventory(player);
                }
                deathmatch.respawn(player);
            }
        });
        bus.addListener((PlayerEvent.PlayerLoggedInEvent event) -> {
            if (event.getEntity() instanceof ServerPlayer player) {
                var deathmatch = game(player.getServer());
                var entry = deathmatch.participant(player);
                if (entry == null) deathmatch.cleanupDetachedPlayer(player);
                else if (MatchFairPlay.require(player) == 0) deathmatch.leave(player);
                else closeShop(player, entry);
            }
        });
        bus.addListener((PlayerEvent.PlayerLoggedOutEvent event) -> {
            if (event.getEntity() instanceof ServerPlayer player) {
                var match = GAMES.get(player.server);
                // The lobby forgets its seat at logout. An active match keeps participant ownership.
                if (match != null) match.queue.remove(player.getUUID());
            }
        });
        bus.addListener((ServerTickEvent.Post event) -> {
            var server = event.getServer();
            game(server).tick(server);
            RoundBloodDecals.tickDeathmatch(server);
            VisibilityTracking.refreshBombLabels(server);
        });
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
                .then(Commands.literal("check_join").requires(src -> src.hasPermission(2)).executes(ctx -> {
                    var player = ctx.getSource().getPlayerOrException();
                    String reason = checkJoin(player);
                    if (reason != null) throw new SimpleCommandExceptionType(Component.literal(reason)).create();
                    return 1;
                }))
                .then(Commands.literal("release_queue").requires(src -> src.hasPermission(2)).executes(ctx -> {
                    var player = ctx.getSource().getPlayerOrException();
                    game(player.server).queue.remove(player.getUUID());
                    return 1;
                }))
                .then(Commands.literal("join").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    return game(player.getServer()).join(player);
                }))
                .then(Commands.literal("leave").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    return game(player.getServer()).leave(player);
                }))
                .then(Commands.literal("lobby_join").requires(source -> source.hasPermission(2))
                        .then(Commands.argument("side", IntegerArgumentType.integer(1, 2)).executes(ctx -> {
                            var player = ctx.getSource().getPlayerOrException();
                            return game(player.getServer()).lobbyJoin(player, IntegerArgumentType.getInteger(ctx, "side"));
                        })))
                .then(Commands.literal("bot_join").requires(source -> source.hasPermission(2))
                        .then(Commands.argument("side", IntegerArgumentType.integer(1, 2))
                                .then(Commands.argument("id", net.minecraft.commands.arguments.UuidArgument.uuid())
                                .then(Commands.argument("name", com.mojang.brigadier.arguments.StringArgumentType.greedyString()).executes(ctx -> {
                                    var match = game(ctx.getSource().getServer());
                                    if (!match.running || match.finished(ctx.getSource().getServer().getTickCount())) return 0;
                                    String name = com.mojang.brigadier.arguments.StringArgumentType.getString(ctx, "name");
                                    int side = IntegerArgumentType.getInteger(ctx, "side");
                                    if (match.infiniteGrenades || match.bots.size() >= 16) return 0;
                                    int slot = java.util.stream.IntStream.range(0, 16)
                                            .filter(index -> match.bots.stream().noneMatch(bot -> bot.index == index))
                                            .findFirst().orElseThrow();
                                    UUID id = net.minecraft.commands.arguments.UuidArgument.getUuid(ctx, "id");
                                    if (match.bots.stream().anyMatch(bot -> bot.rosterId.equals(id))) return 0;
                                    var bot = new BotSlot(slot, match.teams == null ? null : side == 1 ? Side.T : Side.CT,
                                            match.startingTickets, name, id);
                                    if (match.spawnBot(ctx.getSource().getServer(), bot) == BotSpawn.FAILED) return 0;
                                    match.bots.add(bot);
                                    match.updateBotChunks();
                                    return 1;
                                })))))
                .then(Commands.literal("bot_remove").requires(source -> source.hasPermission(2))
                        .then(Commands.argument("id", net.minecraft.commands.arguments.UuidArgument.uuid())
                                .executes(ctx -> {
                                    var match = game(ctx.getSource().getServer());
                                    var id = net.minecraft.commands.arguments.UuidArgument.getUuid(ctx, "id");
                                    for (var bot : new java.util.ArrayList<>(match.bots)) {
                                        if (!bot.rosterId.equals(id)) continue;
                                        if (bot.entity != null) {
                                            match.liveBots.remove(bot.entity.getUUID());
                                            removeBotTeam(bot.entity);
                                            bot.entity.discard();
                                            bot.entity = null;
                                        }
                                        match.bots.remove(bot);
                                        match.updateBotChunks();
                                        return 1;
                                    }
                                    return 0;
                                })))
                .then(Commands.literal("bot_event").requires(source -> source.hasPermission(2) && source.getEntity() == null)
                        .then(Commands.argument("entity", IntegerArgumentType.integer(1))
                                .then(Commands.literal("shot").executes(ctx -> recordBotAttack(ctx.getSource(),
                                        IntegerArgumentType.getInteger(ctx, "entity"), "shot", "")))
                                .then(Commands.literal("grenade")
                                        .executes(ctx -> recordBotAttack(ctx.getSource(),
                                                IntegerArgumentType.getInteger(ctx, "entity"), "grenade", ""))
                                        .then(Commands.argument("kind", com.mojang.brigadier.arguments.StringArgumentType.word())
                                                .executes(ctx -> recordBotAttack(ctx.getSource(),
                                                        IntegerArgumentType.getInteger(ctx, "entity"), "grenade",
                                                        com.mojang.brigadier.arguments.StringArgumentType.getString(ctx, "kind")))))))
                .then(Commands.literal("shop").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    if (!game(player.getServer()).shopOpen(player)) {
                        return fail(ctx.getSource(), "死斗选购窗口已结束。");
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
                        .then(Commands.literal("add").executes(ctx -> configureSpawn(ctx.getSource(), 1, null))
                                .then(Commands.literal("t").executes(ctx -> configureSpawn(ctx.getSource(), 1, Side.T)))
                                .then(Commands.literal("ct").executes(ctx -> configureSpawn(ctx.getSource(), 1, Side.CT))))
                        .then(Commands.literal("remove").executes(ctx -> configureSpawn(ctx.getSource(), -1, null)))
                        .then(Commands.literal("list").executes(ctx -> configureSpawn(ctx.getSource(), 0, null)))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> startCommand(String command, int defaultKills, boolean team) {
        return Commands.literal(command).requires(source -> source.hasPermission(2))
                .executes(ctx -> game(ctx.getSource().getServer()).start(ctx.getSource(), defaultKills, team, false))
                .then(Commands.argument("kills", IntegerArgumentType.integer(1))
                        .executes(ctx -> game(ctx.getSource().getServer()).start(ctx.getSource(),
                                IntegerArgumentType.getInteger(ctx, "kills"), team, true)));
    }

    private int join(ServerPlayer player) {
        if (participant(player) != null) return fail(player.createCommandSourceStack(), "你已经在本场死斗中。");
        int phase = phase(player.getServer());
        if (!idle(phase) && phase != PHASE) {
            return fail(player.createCommandSourceStack(), "请等当前比赛结束后加入死斗。");
        }
        if (running) {
            if (!canEnter(player)) {
                return fail(player.createCommandSourceStack(), "本场已经淘汰，无法重新入场。");
            }
            if (finished(player.getServer().getTickCount())) {
                return fail(player.createCommandSourceStack(), "本场死斗正在结算。");
            }
        }
        if (!prepareJoin(player)) return 0;
        if (running) {
            if (!saveBeforeSwitch(player)) return 0;
            enter(player, true);
        } else {
            queue.add(player.getUUID());
            player.sendSystemMessage(Component.literal("已加入死斗队列。"));
        }
        return 1;
    }

    private int leave(ServerPlayer player) {
        var server = player.getServer();
        boolean queued = queue.remove(player.getUUID());
        if (lobbyTeam(player) && !player.hasData(RETURN_STATE)) {
            if (!restoreWaiting(player)) return 0;
            player.sendSystemMessage(Component.literal("已离开死斗队伍。"));
            return 1;
        }
        var entry = participant(player);
        if (entry != null) {
            entry.withdrawn = true;
            entry.endLife(server.getTickCount());
            if (player.isAlive()) return restore(player) ? 1 : 0;
            clearDeathmatchScores(server, player);
            return 1;
        }
        if (player.hasData(RETURN_STATE)) {
            return restore(player) ? 1 : 0;
        }
        boolean hadStale = isDeathmatchTeam(player.getTeam() == null ? "" : player.getTeam().getName())
                || player.hasData(LOBBY_RETURN)
                || MatchFairPlay.score(server, player, "cs2_dm") != 0
                || MatchFairPlay.score(server, player, "cs2_lobby_side") != 0;
        if (!hadStale) return queued ? 1 : 0;
        if (!restoreWaiting(player)) return 0;
        player.sendSystemMessage(Component.literal("已离开死斗队列。"));
        return 1;
    }

    private int lobbyJoin(ServerPlayer player, int side) {
        var server = player.getServer();
        int phase = phase(server);
        var source = player.createCommandSourceStack();
        if (!idle(phase) && phase != PHASE) return fail(source, "当前比赛不是死斗。");
        if (running && (finished(server.getTickCount()) || !canEnter(player))) {
            return fail(source, "当前无法再次加入本场死斗。");
        }
        var previous = participants.get(player.getUUID());
        if (running && previous != null && previous.side != null && (previous.side == Side.T ? 1 : 2) != side) {
            return fail(source, "请重新加入本场原来的阵营。");
        }
        if (!prepareJoin(player)) return 0;
        boolean prepared = lobbyTeam(player);
        if (!saveBeforeSwitch(player)) return 0;
        String name = side == 1 ? "cs2dm_lobby_t" : "cs2dm_lobby_ct";
        var board = player.getScoreboard();
        var color = board.getPlayerTeam(name);
        if (color == null) {
            color = board.addPlayerTeam(name);
            // Personal deathmatch uses these teams for color only.
            color.setAllowFriendlyFire(true);
        }
        color.setColor(side == 1 ? Side.T.color(board) : Side.CT.color(board));
        if (player.getTeam() != color) board.addPlayerToTeam(player.getScoreboardName(), color);
        setScore(server, player, "cs2_lobby_side", side);
        if (running) {
            enter(player, true);
        } else {
            if (!prepared) {
                var original = Spawn.capture(player);
                original.putInt("mode", player.gameMode.getGameModeForPlayer().getId());
                player.setData(LOBBY_RETURN, original);
                player.getInventory().clearContent();
                run(player, "function cs2:lobby/compass");
                run(player, "cs2inventory sync");
            }
            player.setGameMode(GameType.ADVENTURE);
            MatchFairPlay.sendToLobby(player, side == 1 ? "cs2_lobby_t" : "cs2_lobby_ct");
        }
        return 1;
    }

    private int start(CommandSourceStack source, int kills, boolean team, boolean explicitKills) {
        var server = source.getServer();
        if (!LobbyModeGate.ready(source, team ? "team_dm" : "solo_dm")) return 0;
        if (running || !idle(phase(server))) return fail(source, "请先结束当前比赛。");
        if (server.getScoreboard().getObjective("cs2_state") == null
                || server.getCommands().getDispatcher().findNode(List.of("cs2shop", "deathmatch")) == null
                || server.getFunctions().get(ResourceLocation.fromNamespaceAndPath("cs2", "deathmatch/equip")).isEmpty()) {
            return fail(source, "请先加载支持死斗的数据包和商店模组。");
        }
        var points = points(server).stream().map(tag -> Spawn.read(server, (CompoundTag) tag))
                .filter(Objects::nonNull).filter(point -> team == (point.side != null))
                .filter(Spawn::valid).toList();
        if (team && java.util.Arrays.stream(Side.values()).anyMatch(side -> points.stream().noneMatch(point -> point.side == side))) {
            return fail(source, "当前地图必须分别设置 T 和 CT 的团队死斗出生点。");
        }
        if (points.isEmpty()) return fail(source, "当前地图没有个人死斗出生点。");
        var rosterPlayers = LobbyModeGate.roster(source, queue);
        if (rosterPlayers == null) return 0;
        var ready = new ArrayList<>(rosterPlayers);
        var seen = new HashSet<UUID>();
        for (var player : ready) {
            if (!seen.add(player.getUUID())) return fail(source, "死斗名单重复，请重新确认队伍。");
            String issue = entryProblem(player);
            if (issue != null) return fail(source, player.getScoreboardName() + " · " + issue);
        }
        var lobbyBots = lobbyBots(server);
        if (ready.isEmpty() && lobbyBots.isEmpty()) return fail(source, "没有在线玩家加入死斗队列。");
        if (!MatchFairPlay.admitRoster(source, ready)) return 0;
        var rules = server.getCommandStorage().get(RULES);
        int killTarget = explicitKills ? kills : option(rules, "kills", kills, 300);
        int minutes = option(rules, "minutes", 0, 60);
        int tickets = option(rules, "tickets", 0, 300);
        if (killTarget == 0 && minutes == 0 && tickets == 0) {
            return fail(source, "请启用至少一种死斗结算条件。");
        }
        boolean wantsInfiniteGrenades = team && MatchFairPlay.score(server, ScoreHolder.forNameOnly("infinite_dm"), "cs2_cfg") == 1;
        int botCount = wantsInfiniteGrenades ? 0 : option(rules, "bots", 0, 16);
        int totalBots = wantsInfiniteGrenades ? 0 : lobbyBots.isEmpty() ? botCount : lobbyBots.size();
        if (totalBots > 0 && server.getCommands().getDispatcher().findNode(List.of("cs2ai", "match_spawn")) == null) {
            return fail(source, "启用 Bot 需要安装支持死斗的 CS2 AI 模组。");
        }
        if (team && !hasBothTeams(server, ready, lobbyBots, totalBots)) {
            return fail(source, "团队死斗双方至少各需一名参战者。");
        }
        for (var player : ready) {
            if (!MatchInventory.preflight(player))
                return fail(source, "无法完整保存 " + player.getScoreboardName() + " 的背包，死斗未开始。");
        }
        // All identity and inventory checks have finished. Capture every direct entrant before
        // assigning any temporary team, consuming readiness or touching phase/sides.
        var staged = new ArrayList<ServerPlayer>();
        for (var player : ready) {
            if (!saveBeforeSwitch(player)) {
                for (var direct : staged) rollbackEntry(direct);
                return fail(source, "无法保存 " + player.getScoreboardName() + " 的原队伍或背包，死斗未开始。");
            }
            if (!lobbyTeam(player)) staged.add(player);
        }
        if (team) {
            Collections.shuffle(ready);
            assignUnselectedTeams(server, ready, totalBots > 0 ? lobbyBots : List.of());
        }
        resetPauseScores(server);
        participants.clear();
        for (var online : server.getPlayerList().getPlayers()) {
            if (online.hasData(RETURN_STATE)) restore(online);
        }
        queue.clear();
        spawns = points;
        limit = killTarget;
        timed = minutes > 0;
        deadline = server.getTickCount() + minutes * 60 * 20;
        startingTickets = tickets;
        respawnTicks = option(rules, "respawn", 3, 15) * 20;
        protectionTicks = option(rules, "protection", 5, 15) * 20;
        tkPenalty = option(rules, "team_tk", 1, 5);
        friendlyFirePercent = rules.contains("team_friendly_pct") ? option(rules, "team_friendly_pct", 100, 100)
                : option(rules, "team_friendly", 1, 1) * 100;
        infiniteGrenades = wantsInfiniteGrenades;
        shopSeconds = Math.max(1, option(rules, "shop_seconds", DEFAULT_SHOP_SECONDS, 120));
        setScore(server, STATE, "cs2_dm_weapon", option(rules, "weapon", 0, 6));
        setScore(server, STATE, "cs2_dm_armor", option(rules, "armor", 0, 3));
        setScore(server, STATE, "cs2_dm_grenades", option(rules, "grenade_limit", 1, 1));
        ticketEnding = false;
        initialPlayers = ready.size() + totalBots;
        botEvents.clear();
        startedAt = server.getTickCount();
        startedMillis = System.currentTimeMillis();
        firstKill = "";
        killSequence = 0;
        preset = rules.contains("name") ? rules.getString("name") : "标准比赛";
        standardPreset = !rules.contains("standard") || rules.getBoolean("standard");
        headshotBonus = standardPreset ? 0 : option(rules, "headshot", 1, 3);
        lastKiller = wipeLeader = defender = null;
        running = true;
        settled = false;
        reviewConfig = null;
        teams = team ? new TeamMatch(server.getScoreboard(), startingTickets, friendlyFirePercent > 0) : null;
        setScore(server, STATE, "cs2_state", PHASE);
        var bombBar = server.getCustomBossEvents().get(ResourceLocation.fromNamespaceAndPath("cs2", "bomb"));
        if (bombBar != null) bombBar.removeAllPlayers();
        LobbyModeGate.consume(source);
        retainSpawnChunks();
        for (var player : ready) enter(player, false);
        InputAuditServer.begin(server);
        for (int index = 0; index < totalBots; index++) {
            Side side;
            String name;
            UUID rosterId;
            if (lobbyBots.isEmpty()) {
                rosterId = UUID.randomUUID();
                side = teams == null ? null : nextSide(server);
                name = "Bot " + (index + 1);
            } else {
                var entry = lobbyBots.get(index);
                side = teams == null ? null : entry.side == 1 ? Side.T : Side.CT;
                name = entry.name;
                rosterId = entry.id;
            }
            var bot = new BotSlot(index, side, startingTickets, name, rosterId);
            bots.add(bot);
            if (spawnBot(server, bot) == BotSpawn.FAILED) {
                finish(server, false, false);
                return fail(source, "无法生成配置的 Bot，请核对死斗出生点与 CS2 AI 枪械配置。");
            }
        }
        if (bots.stream().anyMatch(bot -> !bot.spawned)) {
            initialSpawnDeadline = server.getTickCount() + BOT_START_TIMEOUT;
        }
        if (lobbyBots.isEmpty() && !bots.isEmpty()) {
            generatedBotRoster = true;
            var entries = new ListTag();
            for (var bot : bots) {
                var entry = new CompoundTag();
                entry.putUUID("Id", bot.rosterId);
                entry.putString("Name", bot.entry.name);
                entry.putInt("Side", bot.entry.side == Side.CT ? 2 : 1);
                entries.add(entry);
            }
            var roster = server.getCommandStorage().get(LOBBY_BOTS).copy();
            roster.put("bots", entries);
            server.getCommandStorage().set(LOBBY_BOTS, roster);
        }
        updateBotChunks();
        if (team) {
            long t = participants.values().stream().filter(entry -> entry.side == Side.T).count()
                    + bots.stream().filter(bot -> bot.entry.side == Side.T).count();
            long ct = initialPlayers - t;
            var message = Component.literal("团队死斗开赛 · T " + t + " / CT " + ct
                    + (t == ct ? "" : " · 不平衡开局"));
            server.getPlayerList().broadcastSystemMessage(message, false);
        }
        return 1;
    }

    private static boolean hasBothTeams(MinecraftServer server, List<ServerPlayer> players,
                                        List<LobbyBot> roster, int totalBots) {
        int t = 0;
        int ct = 0;
        int auto = roster.isEmpty() ? totalBots : 0;
        for (var player : players) {
            int side = MatchFairPlay.score(server, player, "cs2_lobby_side");
            if (side == 1) t++;
            else if (side == 2) ct++;
            else auto++;
        }
        if (totalBots > 0) {
            for (var bot : roster) {
                if (bot.side == 1) t++;
                else ct++;
            }
        }
        return auto >= (t == 0 ? 1 : 0) + (ct == 0 ? 1 : 0);
    }

    private static void assignUnselectedTeams(MinecraftServer server, List<ServerPlayer> players, List<LobbyBot> roster) {
        long t = roster.stream().filter(bot -> bot.side == 1).count();
        long ct = roster.size() - t;
        for (var player : players) {
            int side = MatchFairPlay.score(server, player, "cs2_lobby_side");
            if (side == 1) t++;
            else if (side == 2) ct++;
        }
        for (var player : players) {
            int side = MatchFairPlay.score(server, player, "cs2_lobby_side");
            if (side == 1 || side == 2) continue;
            if (t <= ct) {
                setScore(server, player, "cs2_lobby_side", 1);
                t++;
            } else {
                setScore(server, player, "cs2_lobby_side", 2);
                ct++;
            }
        }
    }

    private record LobbyBot(UUID id, String name, int side) {}

    private static java.util.List<LobbyBot> lobbyBots(MinecraftServer server) {
        var root = server.getCommandStorage().get(LOBBY_BOTS);
        var list = root.getList("bots", net.minecraft.nbt.Tag.TAG_COMPOUND);
        var out = new java.util.ArrayList<LobbyBot>();
        for (int i = 0; i < list.size(); i++) {
            var entry = list.getCompound(i);
            if (!entry.hasUUID("Id") || entry.getInt("Side") < 1 || entry.getInt("Side") > 2) continue;
            out.add(new LobbyBot(entry.getUUID("Id"), entry.getString("Name"), entry.getInt("Side")));
        }
        return out;
    }

    private enum BotSpawn { SPAWNED, WAITING, FAILED }

    private BotSpawn spawnBot(MinecraftServer server, BotSlot bot) {
        var points = new ArrayList<>(spawns.stream()
                .filter(point -> point.side == bot.entry.side).toList());
        var allocations = new HashMap<Spawn, Integer>();
        for (var other : bots) {
            if (other == bot) continue;
            var assigned = other.entity == null ? other.pendingSpawn : other.assignedSpawn;
            if (assigned != null) allocations.merge(assigned, 1, Integer::sum);
        }
        Collections.shuffle(points);
        var previous = bot.pendingSpawn;
        points.sort(java.util.Comparator.<Spawn>comparingInt(point -> allocations.getOrDefault(point, 0))
                .thenComparing(point -> !point.equals(previous)));
        var dispatcher = server.getCommands().getDispatcher();
        var spawnCommand = "cs2ai match_spawn " + bot.index;
        if (dispatcher.findNode(List.of("cs2ai", "match_spawn", "slot", "difficulty")) != null) {
            spawnCommand += " " + botDifficulty(server, bot.rosterId);
        }
        bot.pendingSpawn = null;
        int loadingAllocation = Integer.MAX_VALUE;
        for (var spawn : points) {
            int allocation = allocations.getOrDefault(spawn, 0);
            if (allocation > loadingAllocation) break;
            var position = BlockPos.containing(spawn.position);
            if (spawn.level.isOutsideBuildHeight(position) || !spawn.level.getWorldBorder().isWithinBounds(position)) continue;
            if (!spawn.level.isPositionEntityTicking(position)) {
                if (bot.pendingSpawn == null) bot.pendingSpawn = spawn;
                loadingAllocation = allocation;
                continue;
            }
            var source = server.createCommandSourceStack().withLevel(spawn.level).withPosition(spawn.position)
                    .withRotation(new net.minecraft.world.phys.Vec2(spawn.pitch, spawn.yaw)).withSuppressedOutput();
            int id;
            try {
                id = dispatcher.execute(spawnCommand, source);
            } catch (com.mojang.brigadier.exceptions.CommandSyntaxException ignored) {
                return BotSpawn.FAILED;
            }
            if (id == -1) {
                // The AI found a valid landing area that is temporarily occupied.
                if (bot.pendingSpawn == null) bot.pendingSpawn = spawn;
                continue;
            }
            if (id <= 0 || !(spawn.level.getEntity(id) instanceof LivingEntity entity)
                    || !entity.getTags().contains("cs2_training_bot")) continue;
            bot.assignedSpawn = spawn;
            bot.entity = entity;
            applyMovementSpeed(entity);
            bot.pendingSpawn = null;
            bot.spawned = true;
            var botName = Component.literal(bot.entry.name);
            if (bot.entry.side != null) botName.withStyle(bot.entry.side.color(spawn.level.getScoreboard()));
            entity.setCustomName(botName);
            bot.entry.protectedUntil = server.getTickCount() + protectionTicks;
            syncProtectionTag(entity, bot.entry.protectedAt(server.getTickCount()));
            liveBots.put(entity.getUUID(), bot);
            if (teams == null) hideSoloName(server.getScoreboard(), entity.getScoreboardName(), null);
            else server.getScoreboard().addPlayerToTeam(entity.getScoreboardName(), teams.team(bot.entry.side));
            setBotRoute(server, source, id, spawn, bot);
            bot.lastKillerPosition = bot.lastDeathPosition = null;
            return BotSpawn.SPAWNED;
        }
        return bot.pendingSpawn == null ? BotSpawn.FAILED : BotSpawn.WAITING;
    }

    private static int botDifficulty(MinecraftServer server, UUID id) {
        var lobby = server.getCommandStorage().get(LOBBY_BOTS);
        var records = lobby.getList("bots", net.minecraft.nbt.Tag.TAG_COMPOUND);
        for (int i = 0; i < records.size(); i++) {
            var record = records.getCompound(i);
            if (!record.hasUUID("Id") || !record.getUUID("Id").equals(id)) continue;
            int specific = record.getInt("Difficulty");
            if (specific >= 1 && specific <= 4) return specific;
            break;
        }
        int global = lobby.getInt("difficulty");
        return global >= 1 && global <= 4 ? global : 2;
    }

    private void setBotRoute(MinecraftServer server, CommandSourceStack source, int id, Spawn spawn, BotSlot bot) {
        var dispatcher = server.getCommands().getDispatcher();
        if (dispatcher.findNode(List.of("cs2ai", "match_route")) == null) return;
        Side side = bot.entry.side;
        String map = server.getCommandStorage().get(MAP).getString("active");
        var stored = server.getCommandStorage().get(BOT_MAP_POINTS).getList(map, net.minecraft.nbt.Tag.TAG_COMPOUND);
        boolean configuredRoute = false;
        boolean hasSpawnDestinations = false;
        if (dispatcher.findNode(List.of("cs2ai", "match_point")) != null) {
            String matchPoint = "match_point " + id + " ";
            var death = bot.lastDeathPosition;
            if (death != null && death.level == spawn.level) {
                sendBotPoint(source, dispatcher, matchPoint + "last_death", death.position);
            }
            var killer = bot.lastKillerPosition;
            if (killer != null && killer.level == spawn.level) {
                sendBotPoint(source, dispatcher, matchPoint + "last_killer", killer.position);
            }
            for (var point : spawns) {
                if (point.level == spawn.level && point.position.distanceToSqr(spawn.position) > 1) {
                    String kind = side != null && point.side != side ? "enemy_spawn" : "spawn";
                    hasSpawnDestinations |= sendBotPoint(source, dispatcher, matchPoint + kind, point.position);
                }
            }
            if (hasSpawnDestinations) sendBotPoint(source, dispatcher, matchPoint + "spawn", spawn.position);
            int teammate = (int) bots.stream().filter(other -> other.index < bot.index && other.entry.side == side).count();
            boolean hasMain = hasBotRoute(stored, spawn, "bot_route");
            boolean hasAlternate = hasBotRoute(stored, spawn, "bot_route_alt");
            String route = hasAlternate && (!hasMain || teammate % 2 == 1) ? "bot_route_alt" : "bot_route";
            for (int i = 0; i < stored.size(); i++) {
                var tag = stored.getCompound(i);
                if (!tag.getString("dimension").equals(spawn.level.dimension().location().toString())) continue;
                String role = tag.getString("role");
                String kind = switch (role) {
                    case "bot_patrol" -> "patrol";
                    case "bot_cover" -> "cover";
                    default -> role.equals(route) ? "route" : "";
                };
                if (kind.isEmpty()) continue;
                var position = new Vec3(tag.getDouble("x"), tag.getDouble("y"), tag.getDouble("z"));
                if (sendBotPoint(source, dispatcher, "match_point " + id + " " + kind, position)
                        && kind.equals("route")) configuredRoute = true;
            }
        }
        if (configuredRoute || hasSpawnDestinations) return;
        var destinations = spawns.stream().filter(point -> point.level == spawn.level
                && (side == null || point.side == null || point.side != side)
                && point.position.distanceToSqr(spawn.position) >= 16
                && point.position.distanceToSqr(spawn.position) <= 160 * 160)
                .map(Spawn::position).distinct()
                .sorted(java.util.Comparator.comparingDouble(spawn.position::distanceToSqr)).limit(4).toList();
        if (destinations.size() > 1) {
            var center = destinations.stream().reduce(Vec3.ZERO, Vec3::add).scale(1.0 / destinations.size());
            sendBotPoint(source, dispatcher, "match_route " + id, center);
        }
        for (var point : destinations) {
            sendBotPoint(source, dispatcher, "match_route " + id, point);
        }
    }

    private static boolean hasBotRoute(ListTag points, Spawn spawn, String role) {
        for (int i = 0; i < points.size(); i++) {
            var tag = points.getCompound(i);
            if (tag.getString("role").equals(role)
                    && tag.getString("dimension").equals(spawn.level.dimension().location().toString())
                    && spawn.position.distanceToSqr(tag.getDouble("x"), tag.getDouble("y"), tag.getDouble("z")) <= 160 * 160) {
                return true;
            }
        }
        return false;
    }

    private static boolean sendBotPoint(CommandSourceStack source,
            com.mojang.brigadier.CommandDispatcher<CommandSourceStack> dispatcher, String command, Vec3 point) {
        try {
            return dispatcher.execute(String.format(java.util.Locale.ROOT, "cs2ai %s %.5f %.5f %.5f",
                    command, point.x, point.y, point.z), source) > 0;
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException ignored) {
            return false;
        }
    }

    private void retainSpawnChunks() {
        for (var spawn : spawns) {
            var chunk = new MatchChunk(spawn.level, new ChunkPos(BlockPos.containing(spawn.position)));
            if (spawnChunks.add(chunk)) chunk.level.getChunkSource().addRegionTicket(
                    SPAWN_CHUNK, chunk.pos, SPAWN_TICKET_DISTANCE, chunk.pos);
        }
    }

    private void releaseSpawnChunks() {
        for (var chunk : spawnChunks) {
            chunk.level.getChunkSource().removeRegionTicket(
                    SPAWN_CHUNK, chunk.pos, SPAWN_TICKET_DISTANCE, chunk.pos);
        }
        spawnChunks.clear();
    }

    private void updateBotChunks() {
        var needed = new HashSet<MatchChunk>();
        for (var bot : bots) {
            if (bot.entity != null) {
                needed.add(new MatchChunk((ServerLevel) bot.entity.level(), bot.entity.chunkPosition()));
            } else if (bot.pendingSpawn != null) {
                var spawn = bot.pendingSpawn;
                needed.add(new MatchChunk(spawn.level, new ChunkPos(BlockPos.containing(spawn.position))));
            }
        }
        // Add the new ticket before releasing the old one when a bot crosses a chunk boundary.
        for (var chunk : needed) {
            if (botChunks.add(chunk)) chunk.level.getChunkSource().addRegionTicket(
                    BOT_CHUNK, chunk.pos, BOT_TICKET_DISTANCE, chunk.pos, true);
            chunk.level.resetEmptyTime();
        }
        botChunks.removeIf(chunk -> {
            if (needed.contains(chunk)) return false;
            chunk.level.getChunkSource().removeRegionTicket(BOT_CHUNK, chunk.pos, BOT_TICKET_DISTANCE, chunk.pos, true);
            return true;
        });
    }

    private record MatchChunk(ServerLevel level, ChunkPos pos) {}

    private void botDeath(LivingEntity victim, DamageSource source) {
        var bot = liveBots.remove(victim.getUUID());
        if (bot == null) return;
        var server = ((ServerLevel) victim.level()).getServer();
        int now = server.getTickCount();
        bot.entity = null;
        syncProtectionTag(victim, false);
        bot.entry.respawnAt = now + Math.max(1, respawnTicks);
        if (finished(now)) {
            removeBotTeam(victim);
            return;
        }
        var gunHit = TaczHitAttribution.consume(victim, source);
        Entity killer = gunHit != null ? gunHit.attacker() : attacker(source);
        var scoring = killer == null ? null : participant(killer);
        bot.lastDeathPosition = new BotLocation((ServerLevel) victim.level(), victim.position());
        bot.lastKillerPosition = enemyOf(bot.entry, scoring) && killer.level() == victim.level()
                ? new BotLocation((ServerLevel) killer.level(), killer.position()) : null;
        botEvent(now, "bot_death", bot.entry.name, killer == null ? "" : killer.getName().getString());
        bot.entry.deaths++;
        recordDeath(victim, bot.entry, killer == victim ? null : killer, source, gunHit, now);
        removeBotTeam(victim);
    }

    private static int recordBotAttack(CommandSourceStack source, int entityId, String action, String grenade) {
        var entity = source.getLevel().getEntity(entityId);
        var match = game(source.getServer());
        var bot = entity == null ? null : match.liveBots.get(entity.getUUID());
        if (bot == null) return 0;
        int now = source.getServer().getTickCount();
        bot.entry.breakProtection(now);
        syncProtectionTag(bot.entity, false);
        match.botEvent(now, action, bot.entry.name, "", grenade);
        return 1;
    }

    private void botEvent(int now, String action, String bot, String player) {
        botEvent(now, action, bot, player, "");
    }

    private void botEvent(int now, String action, String bot, String player, String grenade) {
        if (botEvents.size() >= 2048) return;
        var event = new CompoundTag();
        event.putInt("Tick", now - startedAt);
        event.putString("Action", action);
        event.putString("Bot", bot);
        event.putString("Other", player);
        if (!grenade.isEmpty()) event.putString("Grenade", grenade);
        botEvents.add(event);
    }

    private static int option(CompoundTag rules, String name, int fallback, int max) {
        return rules.contains(name) ? Math.clamp(rules.getInt(name), 0, max) : fallback;
    }

    private boolean canEnter(ServerPlayer player) {
        var entry = participants.get(player.getUUID());
        return entry == null || entry.withdrawn && !entry.eliminated;
    }

    private void enter(ServerPlayer player, boolean lateJoin) {
        boolean hadReturn = player.hasData(RETURN_STATE);
        CompoundTag original = hadReturn ? player.getData(RETURN_STATE).copy()
                : player.hasData(LOBBY_RETURN) ? player.getData(LOBBY_RETURN).copy() : Spawn.capture(player);
        original.remove("respawn_inventory");
        original.remove("shop_displaced");
        player.removeData(LOBBY_RETURN);
        if (!hadReturn) {
            if (!original.contains("mode")) original.putInt("mode", player.gameMode.getGameModeForPlayer().getId());
            original.putFloat("health", player.getHealth());
            original.putInt("food", player.getFoodData().getFoodLevel());
            original.putFloat("saturation", player.getFoodData().getSaturationLevel());
            var effects = new ListTag();
            player.getActiveEffects().forEach(effect -> effects.add(effect.save()));
            original.put("previous_effects", effects);
        }
        var entry = participants.get(player.getUUID());
        if (entry == null) {
            entry = new Participant(player.getScoreboardName());
            entry.tickets = startingTickets;
            entry.lateJoin = lateJoin;
        }
        entry.withdrawn = false;
        entry.respawnSlot = -1;
        if (teams != null) {
            int preferred = MatchFairPlay.score(player.getServer(), player, "cs2_lobby_side");
            if (entry.side == null) {
                entry.side = preferred == 1 ? Side.T : preferred == 2 ? Side.CT : nextSide(player.getServer());
            }
            var temporaryTeam = teams.team(entry.side);
            original.putString("team", temporaryTeam.getName());
            player.getScoreboard().addPlayerToTeam(entry.name, temporaryTeam);
        } else {
            original.putString("team", hideSoloName(player.getScoreboard(), entry.name,
                    lobbyTeam(player) ? player.getTeam() : null).getName());
        }
        if (!hadReturn) {
            var board = player.getScoreboard();
            var killsObjective = board.getObjective("cs2_kills");
            var oldKills = killsObjective == null ? null : board.getPlayerScoreInfo(player, killsObjective);
            if (oldKills != null) original.putInt("kills_before_dm", oldKills.value());
            original.putBoolean("restore_kills", true);
        }
        setScore(player.getServer(), player, "cs2_kills", entry.kills);
        player.setData(RETURN_STATE, original);
        participants.put(player.getUUID(), entry);
        setScore(player.getServer(), player, "cs2_dm", 1);
        player.getInventory().clearContent();
        player.setGameMode(GameType.ADVENTURE);
        spawn(player, true);
        String side = entry.side == null ? "" : " · " + entry.side + " 队";
        var joined = Component.literal("已进入" + modeName() + side);
        if (!infiniteGrenades) joined.append(Component.literal(" · [免费选枪]").withStyle(style -> style.withClickEvent(
                new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/cs2dm shop"))));
        if (lateJoin && teams != null) {
            long t = participants.values().stream().filter(p -> !p.withdrawn && p.side == Side.T).count();
            long ct = participants.values().stream().filter(p -> !p.withdrawn && p.side == Side.CT).count();
            joined.append(Component.literal(" · 玩家 T " + t + " / CT " + ct));
        }
        player.sendSystemMessage(joined);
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
        for (var bot : bots) {
            if (bot.entry.side == Side.T) {
                tOnline++;
                tTotal++;
            } else {
                ctOnline++;
                ctTotal++;
            }
        }
        return smallerSide(tOnline, ctOnline, tTotal, ctTotal);
    }

    private static Side smallerSide(int tOnline, int ctOnline, int tTotal, int ctTotal) {
        if (tOnline != ctOnline) return tOnline < ctOnline ? Side.T : Side.CT;
        return tTotal <= ctTotal ? Side.T : Side.CT;
    }

    // The vanilla respawn packet precedes PlayerRespawnEvent. Leaving its destination at
    // world spawn streams the lobby for the whole countdown, then unloads it immediately.
    private static void respawnPosition(PlayerRespawnPositionEvent event) {
        if (event.isFromEndFight() || !(event.getEntity() instanceof ServerPlayer player)) return;
        var server = player.getServer();
        var match = GAMES.get(server);
        if (match == null || match.finished(server.getTickCount())) return;
        var entry = match.participant(player);
        if (entry == null || entry.eliminated || entry.respawnSlot < 0 || entry.lastSpawn == null) return;

        // Keep the view at the death site until the usual spawn selection runs. In the
        // void, fall back to our last valid spawn, never reveal the next spawn early.
        var level = entry.lastSpawn.level;
        var at = player.blockPosition();
        boolean loaded = level == player.level() && level.isInWorldBounds(at)
                && level.getWorldBorder().isWithinBounds(at) && level.hasChunkAt(at);
        var position = loaded ? player.position() : entry.lastSpawn.position;
        event.setDimensionTransition(new DimensionTransition(level, position, Vec3.ZERO,
                player.getYRot(), player.getXRot(), DimensionTransition.DO_NOTHING));
    }

    private void respawn(ServerPlayer player) {
        var entry = participant(player);
        if (entry == null) {
            cleanupDetachedPlayer(player);
            return;
        }
        if (settled) {
            restore(player);
            return;
        }
        // PlayerList fires this event before the connection switches from the dead
        // entity. Even with no countdown, let the normal end-of-tick path spawn
        // the replacement once the connection can teleport the right player.
        if (player.connection.player != player || entry.eliminated
                || entry.respawnAt - player.getServer().getTickCount() > 0) {
            player.setGameMode(GameType.SPECTATOR);
        } else {
            spawn(player);
        }
    }

    private void spawn(ServerPlayer player) {
        spawn(player, false);
    }

    private void spawn(ServerPlayer player, boolean entering) {
        var entry = participants.get(player.getUUID());
        var choices = spawns.stream().filter(point -> point.side == entry.side).toList();
        // A very early death can precede asynchronous ticket propagation.
        // Prefer an already ticking destination in that short window.
        if (!entering && entry.respawns > 0) {
            var loaded = choices.stream().filter(spawn -> spawn.level.isPositionEntityTicking(
                    BlockPos.containing(spawn.position))).toList();
            if (!loaded.isEmpty()) choices = loaded;
        }
        var point = choices.get(player.getRandom().nextInt(choices.size()));
        entry.lastSpawn = point;
        int now = player.getServer().getTickCount();
        entry.protectedUntil = now + protectionTicks;
        syncProtectionTag(player, entry.protectedAt(now));
        entry.respawnAt = now;
        entry.aliveSince = now;
        boolean initialSpawn = entry.respawns++ == 0 || entering;
        if (entry.respawnSlot >= 0) {
            player.getInventory().selected = entry.respawnSlot;
            player.connection.send(new ClientboundSetCarriedItemPacket(entry.respawnSlot));
            entry.respawnSlot = -1;
        }
        player.setGameMode(GameType.ADVENTURE);
        player.setCamera(player);
        point.teleport(player);
        // This may run at the end of the server tick, after the connection captured
        // its old position. The first move after the teleport must use the new origin.
        player.connection.resetPosition();
        if (infiniteGrenades) {
            entry.shopOrigin = null;
            setScore(player.getServer(), player, SHOP_SCORE, 0);
            if (initialSpawn) run(player, "function cs2:util/give_test_infinite_he");
        } else {
            entry.shopUntil = now + shopSeconds * 20;
            entry.shopOrigin = player.position();
            setScore(player.getServer(), player, SHOP_SCORE, 1);
            if (initialSpawn) run(player, "function cs2:deathmatch/equip");
            else {
                reissueFullAmmoGuns(player);
                giveRespawnShopEntry(player);
                player.sendSystemMessage(Component.literal("复活选购 · [打开商店]").withStyle(style -> style.withClickEvent(
                        new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/cs2dm shop"))));
            }
        }
        player.setHealth(player.getMaxHealth());
        refillFood(player);
        player.removeAllEffects();
        run(player, "function cs2:util/speed");
        applyMovementSpeed(player);
        run(player, "scoreboard players enable @s cs2_shop");
        player.inventoryMenu.broadcastFullState();
        ProneTaCZ.refreshBoundGun(player);
        if (protectionTicks > 0) player.displayClientMessage(Component.literal(
                "复活保护 " + protectionTicks / 20 + " 秒 · 攻击会提前解除"), true);
    }

    private static final ResourceLocation TACZ_GUN = ResourceLocation.fromNamespaceAndPath("tacz", "modern_kinetic_gun");

    private static void reissueFullAmmoGuns(ServerPlayer player) {
        var inventory = player.getInventory();
        boolean changed = false;
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            if (slot >= net.minecraft.world.entity.player.Inventory.INVENTORY_SIZE
                    && slot != net.minecraft.world.entity.player.Inventory.SLOT_OFFHAND) {
                continue;
            }
            ItemStack old = inventory.getItem(slot);
            ItemStack fresh = rebuildFullAmmoGun(old);
            if (fresh == null) continue;
            inventory.setItem(slot, ItemStack.EMPTY);
            inventory.setItem(slot, fresh);
            changed = true;
        }
        if (changed) {
            inventory.setChanged();
            ProneTaCZ.refreshBoundGun(player);
        }
    }

    private static ItemStack rebuildFullAmmoGun(ItemStack old) {
        if (old.isEmpty() || !TACZ_GUN.equals(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(old.getItem()))) {
            return null;
        }
        var oldCustom = old.get(net.minecraft.core.component.DataComponents.CUSTOM_DATA);
        if (oldCustom == null) return null;
        CompoundTag oldTag = oldCustom.copyTag();
        String rawGunId = oldTag.getString("GunId");
        ResourceLocation gunId = ResourceLocation.tryParse(rawGunId);
        if (gunId == null) return null;

        ItemStack fresh = new ItemStack(old.getItem(), 1);
        var customName = old.get(net.minecraft.core.component.DataComponents.CUSTOM_NAME);
        if (customName != null) fresh.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME, customName);
        var lore = old.get(net.minecraft.core.component.DataComponents.LORE);
        if (lore != null) fresh.set(net.minecraft.core.component.DataComponents.LORE, lore);

        CompoundTag clean = new CompoundTag();
        clean.putString("GunId", rawGunId);
        if (oldTag.contains("GunFireMode", Tag.TAG_STRING)) clean.putString("GunFireMode", oldTag.getString("GunFireMode"));
        if (oldTag.contains("GunDisplayId", Tag.TAG_STRING)) clean.putString("GunDisplayId", oldTag.getString("GunDisplayId"));
        if (oldTag.contains("HasAttachmentLock")) clean.putBoolean("HasAttachmentLock", oldTag.getBoolean("HasAttachmentLock"));
        if (oldTag.getBoolean("cs2_primary_gun")) clean.putBoolean("cs2_primary_gun", true);
        if (oldTag.getBoolean("cs2_secondary_gun")) clean.putBoolean("cs2_secondary_gun", true);
        if (oldTag.contains("UseDummyAmmo")) clean.putBoolean("UseDummyAmmo", oldTag.getBoolean("UseDummyAmmo"));
        if (oldTag.contains("DummyAmmo", Tag.TAG_INT)) clean.putInt("DummyAmmo", oldTag.getInt("DummyAmmo"));
        if (oldTag.contains("MaxDummyAmmo", Tag.TAG_INT)) clean.putInt("MaxDummyAmmo", oldTag.getInt("MaxDummyAmmo"));

        for (String key : oldTag.getAllKeys()) {
            if (!key.startsWith("Attachment") || !oldTag.contains(key, Tag.TAG_COMPOUND)) continue;
            CompoundTag attachment = oldTag.getCompound(key).copy();
            if (attachment.contains("components", Tag.TAG_COMPOUND)) {
                CompoundTag components = attachment.getCompound("components");
                for (String compKey : Set.copyOf(components.getAllKeys())) {
                    if (compKey.startsWith("cmagic:")) components.remove(compKey);
                }
            }
            clean.put(key, attachment);
        }

        // Preserve original ammo/barrel as fallback before querying TaCZ capacity.
        if (oldTag.contains("GunCurrentAmmoCount", Tag.TAG_INT)) {
            clean.putInt("GunCurrentAmmoCount", oldTag.getInt("GunCurrentAmmoCount"));
        }
        if (oldTag.contains("HasBulletInBarrel")) {
            clean.putBoolean("HasBulletInBarrel", oldTag.getBoolean("HasBulletInBarrel"));
        }
        fresh.set(net.minecraft.core.component.DataComponents.CUSTOM_DATA,
                net.minecraft.world.item.component.CustomData.of(clean));

        TaCZGunReissue.applyFullAmmo(fresh, gunId, clean);
        fresh.set(net.minecraft.core.component.DataComponents.CUSTOM_DATA,
                net.minecraft.world.item.component.CustomData.of(clean));
        return fresh;
    }

    private static final class TaCZGunReissue {
        private static final java.lang.reflect.Method GET_COMMON_GUN_INDEX;
        private static final java.lang.reflect.Method GET_AMMO_WITH_ATTACHMENT;
        private static boolean warned;

        static {
            java.lang.reflect.Method idx = null;
            java.lang.reflect.Method ammo = null;
            try {
                Class<?> api = Class.forName("com.tacz.guns.api.TimelessAPI");
                idx = api.getMethod("getCommonGunIndex", ResourceLocation.class);
                Class<?> gunDataClass = Class.forName("com.tacz.guns.resource.pojo.data.gun.GunData");
                Class<?> attUtils = Class.forName("com.tacz.guns.util.AttachmentDataUtils");
                ammo = attUtils.getMethod("getAmmoCountWithAttachment", ItemStack.class, gunDataClass);
            } catch (ReflectiveOperationException | LinkageError ignored) {
                // TaCZ may not be loaded in isolated environments.
            }
            GET_COMMON_GUN_INDEX = idx;
            GET_AMMO_WITH_ATTACHMENT = ammo;
        }

        private static void applyFullAmmo(ItemStack fresh, ResourceLocation gunId, CompoundTag clean) {
            if (GET_COMMON_GUN_INDEX == null || GET_AMMO_WITH_ATTACHMENT == null) return;
            try {
                var optional = (java.util.Optional<?>) GET_COMMON_GUN_INDEX.invoke(null, gunId);
                if (optional == null || optional.isEmpty()) return;
                Object gunIndex = optional.get();
                Object gunData = gunIndex.getClass().getMethod("getGunData").invoke(gunIndex);
                if (gunData == null) return;
                int capacity = (Integer) GET_AMMO_WITH_ATTACHMENT.invoke(null, fresh, gunData);
                Object bolt = gunData.getClass().getMethod("getBolt").invoke(gunData);
                boolean chambered = bolt == null || !"OPEN_BOLT".equals(bolt.toString());
                clean.putInt("GunCurrentAmmoCount", Math.max(0, capacity));
                clean.putBoolean("HasBulletInBarrel", chambered);
            } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
                if (!warned) {
                    warned = true;
                    Cs2FairPlay.LOGGER.warn("[cs2fairplay] Failed to refill TaCZ gun {} on deathmatch respawn", gunId, e);
                }
            }
        }
    }

    private static void giveRespawnShopEntry(ServerPlayer player) {
        var inventory = player.getInventory();
        // Renew the existing token first. If the hotbar needs a temporary slot, keep its item in the match snapshot.
        if (inventory.getFreeSlot() < 0) run(player, "function cs2:deathmatch/close_shop");
        if (inventory.getFreeSlot() < 0) {
            int slot = inventory.selected == 8 ? 7 : 8;
            var saved = player.getData(RETURN_STATE);
            var displaced = saved.getList("shop_displaced", Tag.TAG_COMPOUND);
            displaced.add(inventory.removeItemNoUpdate(slot).save(player.registryAccess()));
            saved.put("shop_displaced", displaced);
            player.setData(RETURN_STATE, saved);
        }
        run(player, "function cs2:deathmatch/shop_entry");
    }

    private static void returnShopItems(ServerPlayer player) {
        if (!player.hasData(RETURN_STATE)) return;
        var saved = player.getData(RETURN_STATE);
        var displaced = saved.getList("shop_displaced", Tag.TAG_COMPOUND);
        if (displaced.isEmpty()) return;
        var remaining = new ListTag();
        for (var item : displaced) {
            var decoded = ItemStack.parse(player.registryAccess(), item);
            if (decoded.isEmpty()) {
                remaining.add(item);
                continue;
            }
            var stack = decoded.get();
            player.getInventory().add(stack);
            if (!stack.isEmpty()) remaining.add(stack.save(player.registryAccess()));
        }
        if (remaining.isEmpty()) saved.remove("shop_displaced");
        else saved.put("shop_displaced", remaining);
        player.setData(RETURN_STATE, saved);
    }

    private static void refillFood(ServerPlayer player) {
        var food = player.getFoodData();
        if (food.getFoodLevel() < 20) food.setFoodLevel(20);
        if (food.getSaturationLevel() < 20) food.setSaturation(20);
    }

    private static void applyMovementSpeed(LivingEntity entity) {
        var speed = entity.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed == null) return;
        var potion = speed.getModifier(EFFECT_SPEED);
        double potionBonus = potion == null ? 0 : potion.amount();
        // Vanilla Speed uses ADD_MULTIPLIED_TOTAL. Fill the difference to Speed II without stacking with it.
        double amount = Math.max(0, (1 + SPEED_II) / (1 + potionBonus) - 1);
        var match = speed.getModifier(SPEED_BONUS);
        if (amount == 0) {
            if (match != null) speed.removeModifier(SPEED_BONUS);
        } else if (match == null || match.amount() != amount) {
            speed.addOrUpdateTransientModifier(new AttributeModifier(SPEED_BONUS, amount,
                    AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
        }
    }

    static boolean paused(MinecraftServer server) {
        var board = server.getScoreboard();
        var objective = board.getObjective("cs2_counts");
        if (objective == null) return false;
        var score = board.getPlayerScoreInfo(net.minecraft.world.scores.ScoreHolder.forNameOnly("#paused"), objective);
        return score != null && score.value() == 1;
    }

    private boolean shopOpen(ServerPlayer player) {
        var entry = participant(player);
        if (entry == null || entry.shopOrigin == null) return false;
        return player.isAlive() && player.level() == entry.lastSpawn.level
                && entry.shopUntil - player.getServer().getTickCount() > 0
                && player.position().distanceToSqr(entry.shopOrigin) <= SHOP_DISTANCE_SQUARED;
    }

    private static void closeShop(ServerPlayer player, Participant entry) {
        if (entry.shopOrigin == null) return;
        entry.shopOrigin = null;
        setScore(player.getServer(), player, SHOP_SCORE, 0);
        run(player, "function cs2:deathmatch/close_shop");
        returnShopItems(player);
        if (player.isAlive()) entry.weapons.recordStartingLoadout(player);
        ProneTaCZ.recoverUndrawnGun(player);
    }

    static boolean hasPendingReturn(ServerPlayer player) {
        return player.hasData(RETURN_STATE) || player.hasData(LOBBY_RETURN);
    }

    // A pre-upgrade MatchInventory record did not contain the entry mode.
    static GameType originalMode(ServerPlayer player) {
        if (player.hasData(RETURN_STATE)) return GameType.byId(player.getData(RETURN_STATE).getInt("mode"));
        if (player.hasData(LOBBY_RETURN)) return GameType.byId(player.getData(LOBBY_RETURN).getInt("mode"));
        return player.gameMode.getGameModeForPlayer();
    }

    private static boolean restore(ServerPlayer player) {
        if (ModeOwnership.occupied(player)) return false;
        if (!player.hasData(RETURN_STATE)) {
            syncProtectionTag(player, false);
            return true;
        }
        syncProtectionTag(player, false);
        var server = player.getServer();
        var speed = player.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed != null) speed.removeModifier(SPEED_BONUS);
        setScore(server, player, "cs2_dm", 0);
        setScore(server, player, SHOP_SCORE, 0);
        if (!player.isAlive()) return false;
        var inventoryResult = MatchInventory.restoreResult(player);
        if (inventoryResult == MatchInventory.RestoreResult.FAILED) return false;
        if (inventoryResult == MatchInventory.RestoreResult.NO_SAVED) {
            // Original inventory was already restored once; do not leak match loadout or deadlock RETURN_STATE.
            player.closeContainer();
            player.getInventory().clearContent();
            player.setGameMode(originalMode(player));
            player.inventoryMenu.broadcastFullState();
        }
        var original = player.getData(RETURN_STATE);
        if (original.contains("previous_effects", Tag.TAG_LIST)) {
            player.removeAllEffects();
            var saved = original.getList("previous_effects", Tag.TAG_COMPOUND);
            for (int i = 0; i < saved.size(); i++) {
                var effect = net.minecraft.world.effect.MobEffectInstance.load(saved.getCompound(i));
                if (effect != null) player.addEffect(effect);
            }
        }
        var team = player.getTeam();
        if (team != null && (team.getName().equals(original.getString("team")) || isDeathmatchTeam(team.getName()))) {
            var board = player.getScoreboard();
            board.removePlayerFromTeam(player.getScoreboardName(), team);
            if (team.getPlayers().isEmpty() && (team.getName().startsWith("cs2dm_s_")
                    || phase(server) != PHASE)) board.removePlayerTeam(team);
        }
        if (original.getBoolean("restore_kills")) {
            if (original.contains("kills_before_dm")) {
                setScore(server, player, "cs2_kills", original.getInt("kills_before_dm"));
            } else {
                var board = player.getScoreboard();
                var objective = board.getObjective("cs2_kills");
                if (objective != null) board.resetSinglePlayerScore(player, objective);
            }
        }
        player.removeData(RETURN_STATE);
        player.removeData(LOBBY_RETURN);
        clearDeathmatchScores(server, player);
        float health = original.getFloat("health");
        player.setHealth(health > 0 ? Math.min(health, player.getMaxHealth()) : player.getMaxHealth());
        player.getFoodData().setFoodLevel(original.getInt("food"));
        player.getFoodData().setSaturation(original.getFloat("saturation"));
        var position = Spawn.read(server, original);
        if (position != null) position.teleport(player);
        return restoreActivityTeam(player);
    }

    private void cleanupDetachedPlayer(ServerPlayer player) {
        if (ModeOwnership.occupied(player)) return;
        syncProtectionTag(player, false);
        // A waiting seat is not valid after logout, even if a new deathmatch has started.
        // Only an actual participant of the same running match keeps the temporary team.
        var team = player.getTeam();
        var action = Recovery.plan(participant(player) != null, player.hasData(RETURN_STATE),
                player.hasData(LOBBY_RETURN), team != null && isDeathmatchTeam(team.getName()),
                MatchFairPlay.score(player.server, player, "cs2_dm") != 0);
        if (action == Recovery.MATCH) restore(player);
        else if (action == Recovery.WAITING) restoreWaiting(player);
    }

    enum Recovery {
        NONE, MATCH, WAITING;

        static Recovery plan(boolean participant, boolean matchReturn, boolean lobbyReturn,
                             boolean temporaryTeam, boolean deathmatchScore) {
            if (participant) return NONE;
            if (matchReturn) return MATCH;
            return lobbyReturn || temporaryTeam || deathmatchScore ? WAITING : NONE;
        }
    }

    static void clearTransientStateForBombStart(ServerPlayer player) {
        var server = player.getServer();
        game(server).queue.remove(player.getUUID());
        player.removeData(RETURN_STATE);
        player.removeData(LOBBY_RETURN);
        var speed = player.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed != null) speed.removeModifier(SPEED_BONUS);
        setScore(server, player, "cs2_dm", 0);
        setScore(server, player, SHOP_SCORE, 0);
        setScore(server, player, "cs2_lobby_side", 0);
        MatchFairPlay.resetJoinTriggers(server, player);
    }

    static void cleanupIdlePlayer(ServerPlayer player) {
        game(player.getServer()).cleanupDetachedPlayer(player);
    }

    private static boolean restoreWaiting(ServerPlayer player) {
        if (!player.isAlive() || MatchFairPlay.onTeam(player) || ModeOwnership.occupied(player)
                || ChallengeMode.hasReturn(player)) return false;
        if (!teamOnly(player) && MatchInventory.restoreResult(player) == MatchInventory.RestoreResult.FAILED)
            return false;
        leaveAnyDeathmatchTeam(player);
        clearDeathmatchScores(player.server, player);
        return restoreLobbyReturn(player);
    }

    private static boolean teamOnly(ServerPlayer player) {
        return player.hasData(LOBBY_RETURN) && player.getData(LOBBY_RETURN).getBoolean("team_only");
    }

    private static boolean restoreActivityTeam(ServerPlayer player) {
        if (ActivityTeams.restore(player)) return true;
        // The inventory has already been returned. Never replay a cleared match snapshot
        // on the next login merely because the external scoreboard team could not be restored.
        var retry = new CompoundTag();
        retry.putBoolean("team_only", true);
        player.setData(LOBBY_RETURN, retry);
        player.sendSystemMessage(Component.literal("原队伍暂未恢复，已保留记录。请重新登录或退出死斗重试。"));
        return false;
    }

    private static boolean restoreLobbyReturn(ServerPlayer player) {
        if (!player.hasData(LOBBY_RETURN)) return restoreActivityTeam(player);
        boolean onlyTeam = teamOnly(player);
        var saved = player.getData(LOBBY_RETURN);
        player.removeData(LOBBY_RETURN);
        if (onlyTeam) return restoreActivityTeam(player);
        GameType mode = GameType.byId(saved.getInt("mode"));
        if (player.gameMode.getGameModeForPlayer() != mode) player.setGameMode(mode);
        var original = Spawn.read(player.getServer(), saved);
        if (original != null) original.teleport(player);
        return restoreActivityTeam(player);
    }

    private static void leaveAnyDeathmatchTeam(ServerPlayer player) {
        var team = player.getTeam();
        if (team == null || !isDeathmatchTeam(team.getName())) return;
        var board = player.getScoreboard();
        board.removePlayerFromTeam(player.getScoreboardName(), team);
        if (team.getPlayers().isEmpty() && !lobbyTeamName(team.getName())
                && (team.getName().startsWith("cs2dm_s_") || phase(player.getServer()) != PHASE)) {
            board.removePlayerTeam(team);
        }
    }

    private static void clearDeathmatchScores(MinecraftServer server, ServerPlayer player) {
        setScore(server, player, "cs2_dm", 0);
        setScore(server, player, SHOP_SCORE, 0);
        setScore(server, player, "cs2_lobby_side", 0);
        if (!MatchFairPlay.active(server)) {
            setScore(server, player, "cs2_inmatch", 0);
        }
        MatchFairPlay.resetJoinTriggers(server, player);
    }

    static void resetPauseScores(MinecraftServer server) {
        var board = server.getScoreboard();
        var counts = board.getObjective("cs2_counts");
        if (counts == null) return;
        for (String holder : List.of("#paused", "#pause_kind", "#pause_timer", "#pause_state", "#mpause_t", "#mpause_c")) {
            board.getOrCreatePlayerScore(ScoreHolder.forNameOnly(holder), counts).set(0);
        }
    }

    // A lobby color already owns the pre-lobby snapshot. Switching color or entering the
    // actual match must not recapture that temporary team as the player's outside team.
    private static boolean saveBeforeSwitch(ServerPlayer player) {
        boolean prepared = lobbyTeam(player);
        if (!ActivityTeams.capture(player)) {
            fail(player.createCommandSourceStack(), "无法记录原队伍，请先完成上一场的队伍恢复。");
            return false;
        }
        if (MatchInventory.save(player) == 1) return true;
        if (!prepared) rollbackEntry(player);
        fail(player.createCommandSourceStack(), "无法保存入队前的背包。");
        return false;
    }

    private static void rollbackEntry(ServerPlayer player) {
        if (MatchInventory.restoreResult(player) != MatchInventory.RestoreResult.FAILED)
            restoreActivityTeam(player);
    }

    record EntryCheck(boolean online, boolean otherMode, boolean alive, boolean spectator,
                      boolean returning, boolean lobby, boolean compatible, boolean lobbyReturn, boolean saved) {
        String problem() {
            if (!online) return "玩家已离线，请重新确认名单。";
            if (otherMode) return "请先退出当前模式并完成背包返还。";
            if (!alive) return "请先复活再参加死斗。";
            if (spectator) return "请先退出观战再参加死斗。";
            if (returning) return "上次死斗尚未完成返还，请先退出死斗或重新登录。";
            if (lobby) return saved ? null : "死斗等待队伍缺少背包记录，请先退出并重新选队。";
            if (!compatible) return "请先退出当前比赛队伍或解说席。";
            if (lobbyReturn || saved) return "仍有未返还的背包或等待记录，请先退出原玩法。";
            return null;
        }
    }

    private static String entryProblem(ServerPlayer player) {
        return new EntryCheck(!player.hasDisconnected() && player.server.getPlayerList().getPlayer(player.getUUID()) == player,
                ModeOwnership.occupied(player) || ChallengeMode.hasReturn(player), player.isAlive(), player.isSpectator(),
                player.hasData(RETURN_STATE), lobbyTeam(player), ActivityTeams.compatible(player),
                player.hasData(LOBBY_RETURN), MatchInventory.hasSaved(player)).problem();
    }

    /** Unlike prepareJoin this command never restores, assigns, queues or consumes a seat. */
    private static String checkJoin(ServerPlayer player) {
        if (!idle(phase(player.server))) return "请先结束当前比赛再准备死斗。";
        String issue = entryProblem(player);
        if (issue != null) return issue + (ActivityTeams.compatible(player) || lobbyTeam(player)
                ? "" : " 当前队伍为 " + ActivityTeams.team(player));
        issue = MatchFairPlay.admissionRestriction(player);
        if (issue != null) return issue;
        return MatchInventory.preflight(player) ? null : "背包预检失败，请关闭外部容器并检查返还记录。";
    }

    private boolean prepareJoin(ServerPlayer player) {
        var source = player.createCommandSourceStack();
        if (ModeOwnership.occupied(player) || ChallengeMode.hasReturn(player)) {
            fail(source, "请先退出当前模式并完成背包返还。");
            return false;
        }
        if (player.hasData(RETURN_STATE) && !running && !restore(player)) return false;
        if (!running && player.getTeam() != null && isDeathmatchTeam(player.getTeam().getName()) && !lobbyTeam(player)) {
            if (!restoreWaiting(player)) return false;
        }
        if (!player.isAlive() || player.isSpectator() || !lobbyTeam(player) && !ActivityTeams.compatible(player)) {
            fail(source, !player.isAlive() ? "请先复活再参加死斗。" : player.isSpectator()
                    ? "当前处于旁观游戏模式，请先返回大厅。" : "仍在比赛队伍 " + ActivityTeams.team(player) + "，请先离队。");
            return false;
        }
        // Both /cs2dm join and lobby_join reach here before inventory or team changes.
        if (running && MatchFairPlay.require(player) == 0) return false;
        if (lobbyTeam(player)) {
            if (entryProblem(player) == null) return true;
            if (MatchInventory.hasSaved(player) || player.hasData(RETURN_STATE)) return false;
            // Stale lobby team without inventory backup: leave cleanly so player can re-join.
            leaveAnyDeathmatchTeam(player);
            if (!restoreLobbyReturn(player)) return false;
            clearDeathmatchScores(player.getServer(), player);
            return MatchInventory.recoverUnassigned(player) && entryProblem(player) == null;
        }

        // A previous mode can leave the original inventory saved even after the
        // lobby role has been cleared. Recover it before taking a new snapshot.
        if (player.hasData(RETURN_STATE) && !restore(player)) return false;
        if (player.hasData(LOBBY_RETURN) && !restoreWaiting(player)) return false;
        return MatchInventory.recoverUnassigned(player) && entryProblem(player) == null;
    }

    private static boolean lobbyTeam(ServerPlayer player) {
        var team = player.getTeam();
        return team != null && lobbyTeamName(team.getName());
    }

    private static boolean lobbyTeamName(String name) {
        return name.equals("cs2dm_lobby_t") || name.equals("cs2dm_lobby_ct");
    }

    static boolean isDeathmatchTeam(String name) {
        return lobbyTeamName(name) || name.startsWith("cs2dm_t_")
                || name.startsWith("cs2dm_ct_") || name.startsWith("cs2dm_s_");
    }

    private Participant participant(ServerPlayer player) {
        var entry = participants.get(player.getUUID());
        return running && entry != null && !entry.withdrawn ? entry : null;
    }

    private Participant participant(Entity entity) {
        if (entity instanceof ServerPlayer player) return participant(player);
        var bot = liveBots.get(entity.getUUID());
        return bot == null ? null : bot.entry;
    }

    private static boolean enemyOf(Participant a, Participant b) {
        return b != null && a != b && (a.side == null || a.side != b.side);
    }

    static boolean protectionActive(int protectedUntil, int now) {
        return protectedUntil - now > 0;
    }

    static void syncProtectionTag(LivingEntity entity, boolean active) {
        if (entity == null) return;
        if (active) entity.addTag(PROTECTED_TAG);
        else entity.removeTag(PROTECTED_TAG);
    }

    public static boolean isProtected(LivingEntity entity) {
        return entity != null && entity.getTags().contains(PROTECTED_TAG);
    }

    static void releaseProtection(ServerPlayer player) {
        var entry = game(player.getServer()).participant(player);
        if (entry != null) entry.breakProtection(player.getServer().getTickCount());
        syncProtectionTag(player, false);
    }

    private static void protect(LivingIncomingDamageEvent event) {
        var victim = event.getEntity();
        if (!(victim.level() instanceof ServerLevel level)) return;
        var match = GAMES.get(level.getServer());
        if (match == null || !match.running) return;
        var attacker = damageAttacker(victim, event.getSource());
        var received = match.combatant(victim);
        var dealt = match.combatant(attacker);
        if (received != null && received.protectedAt(level.getServer().getTickCount())
                || victim instanceof ServerPlayer && attacker instanceof ServerPlayer && (received == null) != (dealt == null)
                || sameSide(received, dealt) && match.friendlyFirePercent == 0) {
            event.setCanceled(true);
        }
    }

    private static void scaleFriendlyDamage(net.neoforged.neoforge.event.entity.living.LivingDamageEvent.Pre event) {
        var victim = event.getEntity();
        if (!(victim.level() instanceof ServerLevel level)) return;
        var match = GAMES.get(level.getServer());
        if (match == null || !match.running) return;
        if (sameSide(match.combatant(victim), match.combatant(damageAttacker(victim, event.getSource())))) {
            event.setNewDamage(event.getNewDamage() * match.friendlyFirePercent / 100f);
        }
    }

    private static boolean sameSide(Participant a, Participant b) {
        return a != null && b != null && a != b && a.side != null && a.side == b.side;
    }

    private static Entity damageAttacker(LivingEntity victim, DamageSource source) {
        var gun = victim instanceof ServerPlayer player ? TaczHitAttribution.peek(player, source) : null;
        return gun == null ? attacker(source) : gun.attacker();
    }

    private Participant combatant(Entity entity) {
        if (entity instanceof ServerPlayer player) return participant(player);
        var bot = entity == null ? null : liveBots.get(entity.getUUID());
        return bot == null ? null : bot.entry;
    }

    static WeaponStats weaponStats(ServerPlayer player) {
        var game = game(player.getServer());
        var participant = game.participant(player);
        return participant != null && !game.finished(player.getServer().getTickCount()) ? participant.weapons : null;
    }

    static void recordBotHit(LivingEntity target, DamageSource source) {
        if (!(target.level() instanceof ServerLevel level)) return;
        var match = game(level.getServer());
        Entity attacker = attacker(source);
        var bot = attacker == null ? null : match.liveBots.get(attacker.getUUID());
        var victim = match.liveBots.get(target.getUUID());
        int now = level.getServer().getTickCount();
        if (bot != null) match.botEvent(now, "bot_hit", bot.entry.name, target.getName().getString());
        else if (victim != null && attacker instanceof ServerPlayer) {
            match.botEvent(now, "player_hit_bot", victim.entry.name, attacker.getName().getString());
        }
    }

    static boolean recordWeaponHit(ServerPlayer attacker, ServerPlayer victim, DamageSource source,
                                   TaczHitAttribution.Hit hit, float damage) {
        var game = game(victim.getServer());
        var target = game.participant(victim);
        if (target == null) return false;
        var shooter = game.participant(attacker);
        if (enemyOf(target, shooter) && !game.finished(victim.getServer().getTickCount())) {
            shooter.weapons.hit(source, hit, damage);
            shooter.damage += damage;
            if (hit != null) {
                InputAuditServer.onShootDamageSettled(attacker, victim, hit.bullet().getId(),
                        hit.gunId().toString(), damage, hit.headshot());
                if (hit.countForAudit()) {
                    InputAuditServer.confirmedGunHit(attacker, victim, damage);
                }
            }
        }
        return true;
    }

    static boolean death(ServerPlayer victim, DamageSource source, TaczHitAttribution.Hit gunHit) {
        var deathmatch = game(victim.getServer());
        var entry = deathmatch.participant(victim);
        if (entry == null) return false;
        int now = victim.getServer().getTickCount();
        closeShop(victim, entry);
        var saved = victim.getData(RETURN_STATE);
        saved.put("respawn_inventory", victim.getInventory().save(new ListTag()));
        entry.respawnSlot = victim.getInventory().selected;
        victim.setData(RETURN_STATE, saved);
        entry.breakProtection(now);
        syncProtectionTag(victim, false);
        entry.respawnAt = now + deathmatch.respawnTicks;
        entry.endLife(now);
        if (!deathmatch.finished(now)) {
            Entity attacker = gunHit != null ? gunHit.attacker() : attacker(source);
            entry.deaths++;
            deathmatch.recordDeath(victim, entry, attacker != victim ? attacker : null, source, gunHit, now);
        }
        return true;
    }

    private static void restoreRespawnInventory(ServerPlayer player) {
        if (!player.hasData(RETURN_STATE)) return;
        var saved = player.getData(RETURN_STATE);
        if (!saved.contains("respawn_inventory", Tag.TAG_LIST)) return;
        player.getInventory().load(saved.getList("respawn_inventory", Tag.TAG_COMPOUND));
        saved.remove("respawn_inventory");
        player.setData(RETURN_STATE, saved);
    }

    private static Entity attacker(DamageSource source) {
        return KillFeedHandler.sourceAttacker(source);
    }

    private void recordDeath(LivingEntity victimPlayer, Participant victim, Entity killer,
                             DamageSource source, TaczHitAttribution.Hit gunHit, int now) {
        var server = ((ServerLevel) victimPlayer.level()).getServer();
        var botKiller = killer == null ? null : liveBots.get(killer.getUUID());
        var scoring = killer == null ? null : participant(killer);
        boolean againstBot = victim.bot || scoring != null && scoring.bot;
        boolean friendly = victim.side != null && scoring != null && scoring != victim && victim.side == scoring.side;
        var message = KillFeedHandler.deathmatchMessage(source, victimPlayer, scoring == null ? null : killer, friendly, gunHit);
        for (var receiver : server.getPlayerList().getPlayers()) {
            if (participant(receiver) != null || MatchFairPlay.competitiveCaster(receiver)) receiver.sendSystemMessage(message);
        }
        if (botKiller != null) botEvent(now, "bot_kill", botKiller.entry.name, victim.name);
        boolean enemyKill = enemyOf(victim, scoring);
        int points = 1 + (enemyKill && gunHit != null && gunHit.headshot() ? headshotBonus : 0);
        if (startingTickets > 0) {
            if (teams == null) {
                victim.tickets = Math.max(0, victim.tickets - points);
                victim.eliminated = victim.tickets == 0;
            } else {
                teams.deduct(victim.side, points + (scoring != null && !enemyKill ? tkPenalty : 0));
            }
        }
        if (victimPlayer instanceof ServerPlayer deadPlayer) {
            InputAuditServer.action(deadPlayer, "death", scoring == null ? "environment" : scoring.name);
        }
        if (enemyKill) {
            if (!againstBot && firstKill.isEmpty()) firstKill = scoring.name;
            scoring.kills++;
            if (victim.bot) scoring.botKills++;
            if (killer instanceof ServerPlayer player) {
                setScore(server, player, "cs2_kills", scoring.kills);
                InputAuditServer.action(player, "kill", victim.name + (victim.bot ? ",bot" : ",player"));
                if (!victim.bot) {
                    scoring.weapons.kill(source, gunHit);
                    if (gunHit != null && gunHit.headshot()) scoring.headshots++;
                }
            }
            if (!againstBot) lastKiller = killer.getUUID();
            if (!againstBot && (KillFeedHandler.isHighExplosiveDamage(source) || KillFeedHandler.isFireDamage(source))) {
                scoring.grenadeKills++;
            } else if (!againstBot && source.getWeaponItem() != null && source.getWeaponItem().is(net.minecraft.tags.ItemTags.SWORDS)) {
                scoring.meleeKills++;
            }
            if (!againstBot && killer.level() == victimPlayer.level()) {
                scoring.longestKill = Math.max(scoring.longestKill, killer.distanceTo(victimPlayer));
            }
            scoring.score += points;
            scoring.lastScoreAt = ++killSequence;
            if (!againstBot) {
                scoring.streak++;
                scoring.longestStreak = Math.max(scoring.longestStreak, scoring.streak);
                if (scoring.tickets == 1) scoring.oneTicketKill = true;
            }
            if (teams != null) {
                teams.increment(scoring.side, points);
                var opposing = teams.opponent(scoring.side);
                if (!againstBot && scoring.streak >= 3 && server.getPlayerList().getPlayers().stream()
                        .filter(player -> {
                            var entry = participant(player);
                            return entry != null && entry.side == opposing;
                        }).noneMatch(player -> player.isAlive() && !player.isSpectator())) wipeLeader = lastKiller;
                if (!againstBot && (teams.tickets(scoring.side) == 1 || limit > 0 && teams.score(opposing) == limit - 1)) {
                    defender = lastKiller;
                }
            }
        } else if (scoring != null && teams != null) {
            scoring.teamKills++;
            teams.increment(teams.opponent(scoring.side), tkPenalty);
        }
        victim.multikill();
        if (teams != null) teams.death(victim.side, scoring != null && !enemyKill);
        if (startingTickets > 0 && teams != null && (teams.tTickets == 0 || teams.ctTickets == 0)) {
            ticketEnding = true;
            settled = true;
        } else if (limit > 0 && (teams == null ? scoring != null && scoring.score >= limit
                : Math.max(teams.tKills, teams.ctKills) >= limit)) {
            settled = true;
        }
    }

    static boolean usesMapDimension(ServerLevel level) {
        var match = GAMES.get(level.getServer());
        return match != null && match.running && match.spawns.stream().anyMatch(point -> point.level == level);
    }

    static boolean inProgress(MinecraftServer server) {
        var match = GAMES.get(server);
        return match != null && match.running;
    }

    static boolean isAuditActive(MinecraftServer server) {
        var match = GAMES.get(server);
        return match != null && match.running;
    }

    static boolean isAuditCombat(MinecraftServer server) {
        var match = GAMES.get(server);
        return match != null && match.running && !match.finished(server.getTickCount()) && !paused(server);
    }

    static void sampleReview(MinecraftServer server) {
        int tick = server.getTickCount();
        if (tick % OccludedTracking.INTERVAL != 0 || !isAuditCombat(server)) return;
        var match = GAMES.get(server);
        if (match == null) return;
        var config = match.reviewConfig();
        if (!config.enabled()) return;
        var activePlayers = server.getPlayerList().getPlayers().stream()
                .filter(player -> match.participant(player) != null && player.isAlive() && !player.isSpectator())
                .toList();
        for (var player : activePlayers) {
            var entry = match.participant(player);
            if (entry == null) continue;
            var episode = entry.occludedTracking.sample(player, activePlayers, tick, config);
            if (episode != null) {
                if (entry.occludedEvidence.size() < OccludedTracking.MAX_EVIDENCE) {
                    entry.occludedEvidence.add(episode);
                }
                var target = server.getPlayerList().getPlayer(episode.target());
                if (target != null) {
                    InputAuditServer.onOccludedEpisode(server, player, target, episode, config);
                }
            }
        }
    }

    private MatchReview.Config reviewConfig() {
        if (reviewConfig == null) reviewConfig = MatchReview.loadConfig();
        return reviewConfig;
    }

    private void writeReview(MinecraftServer server) {
        try {
            var match = InputAuditServer.takeReviewMatch(server);
            var config = reviewConfig();
            var findings = new ArrayList<MatchReview.Subject>();
            for (var item : participants.entrySet()) {
                var id = item.getKey();
                var entry = item.getValue();
                if (!config.enabled() || entry.occludedEvidence.size() < config.minEpisodes()) continue;
                findings.add(new MatchReview.Subject(id, entry.name, "occluded_target_tracking",
                        List.copyOf(entry.occludedEvidence), match.reviewFiles(id, entry.name)));
            }
            MatchReview.write(match.path, match.start, config, findings, match.evidenceFiles());
            match.timeline.write(match.path, match.start);
            match.screening.write(match.path, match.start, config);
        } catch (java.io.IOException error) {
            Cs2FairPlay.LOGGER.warn("Could not prepare CS2 deathmatch review directory", error);
        }
    }

    static boolean blocksManualDrop(ServerPlayer player) {
        return player.hasData(RETURN_STATE);
    }

    static int boardSide(ServerPlayer player) {
        var match = GAMES.get(player.getServer());
        var entry = match == null ? null : match.participant(player);
        return entry == null || match.teams == null ? 0 : entry.side == Side.T ? 1 : 2;
    }

    static boolean hasParticipant(ServerPlayer player) {
        var match = GAMES.get(player.getServer());
        return match != null && match.participant(player) != null;
    }

    static boolean canFight(ServerPlayer player) {
        var match = game(player.getServer());
        var entry = match.participant(player);
        int now = player.getServer().getTickCount();
        return entry != null && !match.finished(now) && !entry.eliminated
                && entry.shopOrigin == null && entry.respawnAt <= now;
    }

    /** Stable roster for an authorized caster, independent of transient scoreboard team packets. */
    static List<Integer> outlineIds(ServerPlayer viewer) {
        var match = GAMES.get(viewer.getServer());
        if (match == null || !match.running) return List.of();
        var ids = new java.util.ArrayList<Integer>();
        for (var player : viewer.serverLevel().players()) {
            if (player != viewer && player.isAlive() && !player.isSpectator() && match.participant(player) != null)
                ids.add(player.getId());
        }
        for (var slot : match.liveBots.values()) {
            var entity = slot.entity;
            if (entity != null && entity.isAlive() && !entity.isRemoved() && entity.level() == viewer.level())
                ids.add(entity.getId());
        }
        ids.sort(Integer::compare);
        return List.copyOf(ids);
    }

    /** Candidate list only. The radar still checks team, tracking, smoke and line of sight per observer. */
    public static List<LivingEntity> radarBots(ServerLevel level) {
        var match = GAMES.get(level.getServer());
        if (match == null || !match.running || match.liveBots.isEmpty()) return List.of();
        var candidates = new ArrayList<LivingEntity>(match.liveBots.size());
        for (var slot : match.liveBots.values()) {
            var bot = slot.entity;
            if (bot != null && bot.level() == level && bot.isAlive() && !bot.isRemoved()
                    && !bot.getTags().contains("cs2_icebreaker")) candidates.add(bot);
        }
        return candidates;
    }

    static boolean isMatchBot(LivingEntity target) {
        return target.level() instanceof ServerLevel level && game(level.getServer()).liveBots.containsKey(target.getUUID());
    }

    private static PlayerTeam hideSoloName(Scoreboard board, String name, PlayerTeam previous) {
        String id;
        do {
            id = "cs2dm_s_" + UUID.randomUUID().toString().substring(0, 8);
        } while (board.getPlayerTeam(id) != null);
        var team = board.addPlayerTeam(id);
        if (previous != null) team.setColor(previous.getColor());
        team.setNameTagVisibility(net.minecraft.world.scores.Team.Visibility.NEVER);
        board.addPlayerToTeam(name, team);
        return team;
    }

    private static void removeBotTeam(LivingEntity bot) {
        var board = bot.level().getScoreboard();
        var team = bot.getTeam();
        if (team == null) return;
        board.removePlayerFromTeam(bot.getScoreboardName(), team);
        if (team.getName().startsWith("cs2dm_s_")) board.removePlayerTeam(team);
    }

    private boolean finished(int now) {
        return settled || timed && deadline - now <= 0;
    }

    private void tick(MinecraftServer server) {
        if (!running) {
            if (phase(server) == PHASE) setScore(server, STATE, "cs2_state", 0);
            return;
        }
        int now = server.getTickCount();
        if (!settled && teams == null && startingTickets > 0) {
            long survivors = java.util.stream.Stream.concat(participants.values().stream(), bots.stream().map(bot -> bot.entry))
                    .filter(entry -> !entry.withdrawn && !entry.eliminated).count();
            if (survivors == 0 || survivors == 1 && initialPlayers > 1) {
                ticketEnding = true;
                settled = true;
            }
        }
        for (var player : server.getPlayerList().getPlayers()) {
            var entry = participant(player);
            if (entry == null) continue;
            if (player.isAlive() && !player.isSpectator() && !entry.eliminated) {
                refillFood(player);
                applyMovementSpeed(player);
                syncProtectionTag(player, entry.protectedAt(now));
            } else {
                syncProtectionTag(player, false);
            }
            if (paused(server) && entry.shopOrigin != null && entry.shopUntil > 0) entry.shopUntil++;
            if (entry.shopOrigin != null && !shopOpen(player)) closeShop(player, entry);
            else if (entry.shopOrigin == null && player.isAlive() && !player.isSpectator()
                    && player.getInventory().getFreeSlot() >= 0) returnShopItems(player);
            if (!finished(now) && player.isAlive() && player.isSpectator() && !entry.eliminated
                    && entry.respawnAt - now <= 0) spawn(player);
        }
        if (!finished(now)) for (var bot : bots) {
            if (bot.entity != null) {
                applyMovementSpeed(bot.entity);
                syncProtectionTag(bot.entity, bot.entity.isAlive() && bot.entry.protectedAt(now));
            }
            if (bot.entity == null && !bot.entry.eliminated && bot.entry.respawnAt - now <= 0) {
                var result = spawnBot(server, bot);
                if (result == BotSpawn.FAILED && !bot.spawned && initialSpawnDeadline != 0) {
                    abortBotStart(server);
                    return;
                }
                if (result != BotSpawn.SPAWNED) bot.entry.respawnAt = now + 10;
                else if (initialSpawnDeadline != 0) initialSpawnDeadline = now + BOT_START_TIMEOUT;
            }
        }
        updateBotChunks();
        if (initialSpawnDeadline != 0) {
            if (bots.stream().allMatch(bot -> bot.spawned)) initialSpawnDeadline = 0;
            else if (now - initialSpawnDeadline >= 0) {
                abortBotStart(server);
                return;
            } else if (timed) deadline++;
        }
        int remaining = deadline - now;
        if (finished(server.getTickCount())) {
            finish(server, true);
        } else if (now % 20 == 0) {
            String scores = teams == null
                    ? "领先 " + java.util.stream.Stream.concat(participants.values().stream(), bots.stream().map(bot -> bot.entry))
                            .filter(entry -> !entry.withdrawn).mapToInt(entry -> entry.score).max().orElse(0)
                    : teams.scores();
            if (limit > 0) scores += " · 目标 " + limit;
            int seconds = remaining / 20;
            for (var player : server.getPlayerList().getPlayers()) {
                boolean caster = MatchFairPlay.competitiveCaster(player);
                var entry = participant(player);
                if (entry == null && !caster) continue;
                String hud = modeName() + (timed ? String.format(" %d:%02d", seconds / 60, seconds % 60) : "");
                if (!caster) hud += "  ·  击杀 " + entry.kills;
                hud += "  ·  " + scores;
                if (!caster && teams == null && startingTickets > 0) hud += " · 剩余票数 " + entry.tickets;
                if (!caster && entry.protectedAt(now)) hud += "  ·  复活保护";
                player.displayClientMessage(Component.literal(hud), true);
            }
        }
    }

    private void abortBotStart(MinecraftServer server) {
        var message = Component.literal("死斗 Bot 生成失败，请核对出生点和区块加载状态。");
        server.getPlayerList().getPlayers().stream().filter(player -> participants.containsKey(player.getUUID()))
                .forEach(player -> player.sendSystemMessage(message));
        Cs2FairPlay.LOGGER.warn(message.getString());
        finish(server, false, false);
    }

    private void finish(MinecraftServer server, boolean scoreMatch) {
        finish(server, scoreMatch, true);
    }

    private void finish(MinecraftServer server, boolean scoreMatch, boolean clearRoster) {
        releaseSpawnChunks();
        var result = Component.literal(!scoreMatch ? modeName() + "已停止。"
                : teams == null ? soloResult() : teams.result(ticketEnding));
        if (scoreMatch) {
            String mode = teams == null ? "deathmatch" : "team_deathmatch";
            var winners = winningPlayers();
            Side teamWinner = teams == null ? null : teams.winner(ticketEnding);
            var ranks = rankPlayers();
            int mostPvpKills = participants.values().stream().filter(entry -> !entry.withdrawn)
                    .mapToInt(Participant::pvpKills).max().orElse(0);
            if (!botEvents.isEmpty()) saveBotAudit(server);
            int now = server.getTickCount();
            participants.forEach((id, entry) -> {
                var player = server.getPlayerList().getPlayer(id);
                if (player != null) closeShop(player, entry);
                entry.endLife(now);
                entry.multikill();
                int rank = ranks.getOrDefault(entry, 0);
                var details = details(entry, now, rank, winners, teamWinner);
                boolean topKills = !entry.withdrawn && mostPvpKills >= MatchAward.KILLS.minimum
                        && entry.pvpKills() == mostPvpKills;
                MatchStats.recordResult(server, mode, id, entry.pvpKills(), entry.deaths, topKills, entry.weapons, details);
            });
            announceAwards(server, winners);
            var kdRows = new ArrayList<KdRow>();
            for (var entry : participants.values()) {
                if (entry.withdrawn) continue;
                kdRows.add(new KdRow(entry.name, entry.side, entry.pvpKills(), entry.botKills, entry.deaths, entry.score, false, winners.contains(entry)));
            }
            for (var bot : bots) {
                var entry = bot.entry;
                kdRows.add(new KdRow(entry.name, entry.side, entry.pvpKills(), entry.botKills, entry.deaths, entry.score, true, winners.contains(entry)));
            }
            var summary = buildKdSummary(teams != null, teamWinner, result.getString(), kdRows);
            for (var player : server.getPlayerList().getPlayers()) {
                boolean isCast = MatchFairPlay.competitiveCaster(player);
                var self = participants.get(player.getUUID());
                if (!isCast && self == null) continue;
                for (var line : summary) player.sendSystemMessage(line);
                if (self != null && !self.withdrawn) {
                    var mine = Component.literal("[查看个人战绩]").withStyle(style -> style
                        .withColor(ChatFormatting.AQUA)
                        .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/cs2history")));
                player.sendSystemMessage(mine);
                }
            }
        }
        if (InputAuditServer.hasActiveSession() || InputAuditServer.hasPendingReview()) {
            InputAuditServer.finish(server);
            writeReview(server);
        }
        RoundBloodDecals.endDeathmatch(server);
        running = false;
        for (var bot : bots) {
            if (bot.entity != null) {
                syncProtectionTag(bot.entity, false);
                removeBotTeam(bot.entity);
                bot.entity.discard();
            }
        }
        bots.clear();
        initialSpawnDeadline = 0;
        updateBotChunks();
        if (clearRoster || generatedBotRoster) {
            var roster = server.getCommandStorage().get(LOBBY_BOTS).copy();
            roster.remove("bots");
            server.getCommandStorage().set(LOBBY_BOTS, roster);
        }
        generatedBotRoster = false;
        liveBots.clear();
        botEvents.clear();
        resetPauseScores(server);
        for (var player : server.getPlayerList().getPlayers()) {
            syncProtectionTag(player, false);
            if (MatchFairPlay.competitiveCaster(player)) {
                player.sendSystemMessage(result);
            } else if (participants.containsKey(player.getUUID())) {
                player.sendSystemMessage(result);
                restore(player);
                clearDeathmatchScores(server, player);
                run(player, "cs2lobby clear_seat");
            } else if (player.hasData(RETURN_STATE)) {
                restore(player);
                run(player, "cs2lobby clear_seat");
            } else if (player.getTeam() != null && isDeathmatchTeam(player.getTeam().getName())
                    || player.hasData(LOBBY_RETURN)
                    || MatchFairPlay.score(server, player, "cs2_dm") != 0) {
                if (!restoreWaiting(player)) continue;
                run(player, "cs2lobby clear_seat");
            }
        }
        MatchFairPlay.returnCast(server);
        if (teams != null) {
            teams.remove(server.getScoreboard());
            teams = null;
        }
        setScore(server, STATE, "cs2_state", 0);
        participants.clear();
        queue.clear();
        spawns = List.of();
    }

    private String modeName() {
        return teams == null ? "死斗" : "团队死斗";
    }

    private List<Participant> winningPlayers() {
        var players = participants.values().stream().filter(entry -> !entry.withdrawn).toList();
        if (teams != null) {
            Side winner = teams.winner(ticketEnding);
            return players.stream().filter(entry -> winner != null && entry.side == winner).toList();
        }
        var eligible = java.util.stream.Stream.concat(players.stream(), bots.stream().map(bot -> bot.entry)).toList();
        if (ticketEnding) return eligible.stream().filter(entry -> !entry.eliminated).toList();
        int best = eligible.stream().mapToInt(entry -> entry.score).max().orElse(0);
        return eligible.stream().filter(entry -> best > 0 && entry.score == best).toList();
    }

    private String soloResult() {
        var winners = winningPlayers();
        if (ticketEnding) return winners.isEmpty() ? "无人生还" : winners.getFirst().name + " 活到了最后";
        return winners.isEmpty() ? "死斗结束，无有效击杀。"
                : "死斗结束 · " + String.join("、", winners.stream().map(entry -> entry.name).toList())
                + " 获胜 · " + winners.getFirst().score + " 分";
    }

    private void saveBotAudit(MinecraftServer server) {
        var payload = new CompoundTag();
        payload.putLong("Started", startedMillis);
        payload.putString("Mode", modeName());
        payload.put("Events", botEvents.copy());
        try {
            var dir = server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).resolve("cs2-bot-audit");
            java.nio.file.Files.createDirectories(dir);
            net.minecraft.nbt.NbtIo.writeCompressed(payload, dir.resolve(startedMillis + ".nbt"));
        } catch (java.io.IOException e) {
            Cs2FairPlay.LOGGER.warn("Could not save bot audit", e);
        }
    }

    private CompoundTag details(Participant entry, int now, int rank, List<Participant> winners, Side teamWinner) {
        var details = new CompoundTag();
        details.putString("Preset", preset);
        details.putBoolean("Standard", standardPreset);
        details.putLong("Started", startedMillis);
        details.putInt("Duration", (now - startedAt) / 20);
        details.putString("Reason", ticketEnding ? "票数制" : settled ? "目标击杀" : "倒计时");
        details.putInt("Players", participants.size());
        details.putInt("Bots", bots.size());
        details.putBoolean("SeparateKills", true);
        details.putInt("Kills", entry.pvpKills());
        details.putInt("BotKills", entry.botKills);
        details.putInt("TotalKills", entry.kills);
        details.putInt("Deaths", entry.deaths);
        details.putInt("HeadshotKills", entry.headshots);
        details.putInt("GrenadeKills", entry.grenadeKills);
        details.putInt("MeleeKills", entry.meleeKills);
        details.putInt("TeamKills", entry.teamKills);
        details.putDouble("TotalDamage", entry.damage);
        details.putDouble("LongestKill", entry.longestKill);
        details.putInt("Streak", entry.longestStreak);
        details.putInt("Multi2K", entry.multi2k);
        details.putInt("Multi3K", entry.multi3k);
        details.putInt("Multi4K", entry.multi4k);
        details.putInt("Multi5K", entry.multi5k);
        details.putInt("Respawns", Math.max(0, entry.respawns - 1));
        details.putInt("AliveSeconds", entry.aliveTicks / 20);
        details.putInt("LongestLife", entry.longestLife / 20);
        details.putInt("Rank", rank);
        details.putInt("Score", entry.score);
        details.putInt("Tickets", entry.tickets);
        details.putBoolean("HasTickets", startingTickets > 0);
        details.putBoolean("LateJoin", entry.lateJoin);
        details.putString("FirstKill", firstKill);
        boolean draw = teams == null ? winners.isEmpty() : teamWinner == null;
        boolean win = teams == null ? winners.contains(entry) : !entry.withdrawn && entry.side == teamWinner;
        details.putString("Outcome", draw ? "draw" : win ? "win" : "loss");
        details.putBoolean("NoSurvivors", teams == null && ticketEnding && winners.isEmpty());
        details.putString("Awards", String.join(" · ", awards(entry, winners)));
        if (teams != null) {
            details.putString("Team", entry.side.name());
            details.putString("TeamScore", teams.scores());
            details.putInt("TeamDeaths", teams.deaths(entry.side));
            details.putInt("TeamTk", teams.teamKills(entry.side));
            details.putInt("TeamRank", draw || win ? 1 : 2);
            details.putInt("TkPenalty", startingTickets > 0 ? entry.teamKills * tkPenalty : 0);
        }
        return details;
    }

    private List<String> awards(Participant entry, List<Participant> winners) {
        var awards = new ArrayList<String>();
        if (teams != null) {
            if (entry == participants.get(lastKiller)) awards.add("终结者");
            if (entry == participants.get(wipeLeader)) awards.add("团灭发动机");
            if (defender != null && defender.equals(lastKiller)
                    && entry == participants.get(defender) && winners.contains(entry)) awards.add("守门员");
        } else {
            if (winners.contains(entry)) {
                if (ticketEnding) awards.add("最后赢家");
                if (entry.oneTicketKill) awards.add("绝境求生");
                if (entry.deaths == 0) awards.add("清场");
            }
            var active = participants.values().stream().filter(player -> !player.withdrawn).toList();
            if (active.stream().noneMatch(player -> player.deaths < entry.deaths)) awards.add("独狼");
            if (entry.longestStreak > 0 && active.stream().noneMatch(player -> player.longestStreak > entry.longestStreak)) {
                awards.add("猎杀机器");
            }
        }
        return awards;
    }

    private Map<Participant, Integer> rankPlayers() {
        var ranked = participants.values().stream().filter(entry -> !entry.withdrawn)
                .sorted(Comparator.comparingInt((Participant entry) -> entry.kills).reversed()
                        .thenComparing(Comparator.comparingInt((Participant entry) -> entry.lastScoreAt).reversed())
                        .thenComparing(entry -> entry.name)).toList();
        var ranks = new LinkedHashMap<Participant, Integer>();
        int rank = 0;
        for (int i = 0; i < Math.min(3, ranked.size()); i++) {
            if (i == 0 || ranked.get(i).kills != ranked.get(i - 1).kills) rank = i;
            ranks.put(ranked.get(i), rank + 1);
        }
        return ranks;
    }

    record KdRow(String name, Side side, int pvpKills, int botKills, int deaths, int score, boolean bot,
                 boolean winner) {}

    static String formatKd(int kills, int deaths) {
        return deaths == 0
                ? (kills == 0 ? "0.00" : String.format(java.util.Locale.ROOT, "%d.00", kills))
                : String.format(java.util.Locale.ROOT, "%.2f", (double) kills / deaths);
    }

    static List<Component> buildKdSummary(boolean teamMode, Side winningSide, String headline, List<KdRow> rows) {
        var lines = new ArrayList<Component>();
        String header = teamMode ? "========== 团队死斗 K/D 结算 ==========" : "========== 死斗 K/D 结算 ==========";
        lines.add(Component.literal(header).withStyle(ChatFormatting.GOLD));
        if (headline != null && !headline.isBlank()) {
            lines.add(Component.literal(headline).withStyle(ChatFormatting.YELLOW));
        }
        Comparator<KdRow> order = Comparator.comparingInt(KdRow::score).reversed()
                .thenComparing(Comparator.comparingInt(KdRow::pvpKills).reversed())
                .thenComparingInt(KdRow::deaths)
                .thenComparing(KdRow::name, String.CASE_INSENSITIVE_ORDER);
        if (teamMode) {
            List<Side> sides = winningSide == Side.CT ? List.of(Side.CT, Side.T) : List.of(Side.T, Side.CT);
            for (Side side : sides) {
                var group = rows.stream().filter(r -> r.side() == side).sorted(order).toList();
                if (group.isEmpty()) continue;
                int kills = group.stream().mapToInt(KdRow::pvpKills).sum();
                int botKills = group.stream().mapToInt(KdRow::botKills).sum();
                int deaths = group.stream().mapToInt(KdRow::deaths).sum();
                String teamLine = "[" + side.name() + " 队] 击杀 " + kills + " / 死亡 " + deaths
                        + " · K/D " + formatKd(kills, deaths)
                        + (botKills > 0 ? "（AI 击杀 " + botKills + "）" : "");
                lines.add(Component.literal(teamLine).withStyle(side.fallback, ChatFormatting.BOLD));
                for (var r : group) {
                    lines.add(Component.literal("  " + formatKdEntry(r, false))
                            .withStyle(r.bot() ? ChatFormatting.GRAY : ChatFormatting.WHITE));
                }
            }
        } else {
            // Ticket survival can beat a higher score. Joint winners must not get conflicting ranks.
            var ranked = rows.stream().sorted(Comparator.comparing(KdRow::winner).reversed().thenComparing(order)).toList();
            int rank = 1;
            for (int i = 0; i < ranked.size(); i++) {
                var r = ranked.get(i);
                if (i > 0 && (r.winner() != ranked.get(i - 1).winner()
                        || !r.winner() && r.score() != ranked.get(i - 1).score())) rank = i + 1;
                lines.add(Component.literal("#" + rank + " " + formatKdEntry(r, true))
                        .withStyle(r.winner() ? ChatFormatting.GOLD : r.bot() ? ChatFormatting.GRAY : ChatFormatting.WHITE));
            }
        }
        return lines;
    }

    private static String formatKdEntry(KdRow r, boolean showScore) {
        String label = r.bot() ? r.name() + " [AI]" : r.name();
        String kd = formatKd(r.pvpKills(), r.deaths());
        String stats = r.botKills() > 0
                ? "玩家杀 " + r.pvpKills() + " · AI杀 " + r.botKills() + " · 死亡 " + r.deaths() + " · K/D " + kd
                : "击杀 " + r.pvpKills() + " / 死亡 " + r.deaths() + " · K/D " + kd;
        return showScore ? label + "  " + r.score() + "分 | " + stats : label + " | " + stats;
    }

    private void announceAwards(MinecraftServer server, List<Participant> winners) {
        var eligible = participants.values().stream().filter(entry -> !entry.withdrawn).toList();
        announceAward(server, eligible, MatchAward.KILLS, Participant::pvpKills);
        announceAward(server, eligible, MatchAward.GRENADE, entry -> entry.grenadeKills);
        announceAward(server, eligible, MatchAward.MELEE, entry -> entry.meleeKills);
        announceAward(server, eligible, MatchAward.HEADSHOT, entry -> entry.headshots);
        announceAward(server, eligible, MatchAward.FIRST_KILL, entry -> entry.name.equals(firstKill) ? 1 : 0);
        announceAward(server, eligible, MatchAward.MULTIKILL,
                entry -> entry.multi2k + entry.multi3k + entry.multi4k + entry.multi5k);
        announceAward(server, eligible, MatchAward.TEAM_KILL, entry -> entry.teamKills);
        announceAward(server, eligible, MatchAward.SNIPER, entry -> Math.round(entry.longestKill));
        for (var entry : eligible) {
            for (String title : awards(entry, winners)) announceAward(server, title, List.of(entry.name), "");
        }
    }

    private void announceAward(MinecraftServer server, List<Participant> eligible, MatchAward award,
                               java.util.function.ToLongFunction<Participant> metric) {
        var leaders = MatchAward.leaders(eligible, metric, award.minimum);
        if (leaders.entries().isEmpty()) return;
        var names = leaders.entries().stream().map(entry -> entry.name).sorted().toList();
        announceAward(server, award.label, names, award.suffix(leaders.value()));
    }

    private void announceAward(MinecraftServer server, String title, List<String> names, String suffix) {
        MatchAward.broadcast(server, player -> participant(player) != null
                        && MatchFairPlay.score(server, player, "cs2_dm") == 1,
                MatchAward.message(server, title + "：", names, suffix));
    }

    enum Side {
        T("cs2_t", ChatFormatting.RED), CT("cs2_ct", ChatFormatting.BLUE);

        private final String bombTeam;
        private final ChatFormatting fallback;

        Side(String bombTeam, ChatFormatting fallback) {
            this.bombTeam = bombTeam;
            this.fallback = fallback;
        }

        ChatFormatting color(Scoreboard board) {
            var team = board.getPlayerTeam(bombTeam);
            return team == null ? fallback : team.getColor();
        }
    }

    private static final class TeamMatch {
        private final PlayerTeam t;
        private final PlayerTeam ct;
        private int tKills;
        private int ctKills;

        private int tTickets;
        private int ctTickets;
        private int tDeaths;
        private int ctDeaths;
        private int tTk;
        private int ctTk;

        TeamMatch(Scoreboard board, int tickets, boolean friendlyFire) {
            tTickets = ctTickets = tickets;
            String run;
            do {
                run = UUID.randomUUID().toString().substring(0, 6);
            } while (board.getPlayerTeam("cs2dm_t_" + run) != null || board.getPlayerTeam("cs2dm_ct_" + run) != null);
            t = createTeam(board, "cs2dm_t_" + run, Side.T);
            ct = createTeam(board, "cs2dm_ct_" + run, Side.CT);
            t.setAllowFriendlyFire(friendlyFire);
            ct.setAllowFriendlyFire(friendlyFire);
        }

        private static PlayerTeam createTeam(Scoreboard board, String id, Side side) {
            var team = board.addPlayerTeam(id);
            team.setColor(side.color(board));
            team.setPlayerPrefix(Component.literal("[" + side + "] "));
            team.setAllowFriendlyFire(false);
            team.setNameTagVisibility(net.minecraft.world.scores.Team.Visibility.HIDE_FOR_OTHER_TEAMS);
            return team;
        }

        PlayerTeam team(Side side) {
            return side == Side.T ? t : ct;
        }

        void increment(Side side, int points) {
            if (side == Side.T) tKills += points;
            else ctKills += points;
        }

        void death(Side side, boolean teamKill) {
            if (side == Side.T) {
                tDeaths++;
                if (teamKill) tTk++;
            } else {
                ctDeaths++;
                if (teamKill) ctTk++;
            }
        }

        int deaths(Side side) { return side == Side.T ? tDeaths : ctDeaths; }
        int teamKills(Side side) { return side == Side.T ? tTk : ctTk; }

        void deduct(Side side, int tickets) {
            if (side == Side.T) tTickets = Math.max(0, tTickets - tickets);
            else ctTickets = Math.max(0, ctTickets - tickets);
        }

        Side opponent(Side side) {
            return side == Side.T ? Side.CT : Side.T;
        }

        int score(Side side) {
            return side == Side.T ? tKills : ctKills;
        }

        int tickets(Side side) {
            return side == Side.T ? tTickets : ctTickets;
        }

        String scores() {
            return "T " + tKills + " : " + ctKills + " CT"
                    + (tTickets > 0 || ctTickets > 0 ? " · 票数 " + tTickets + " : " + ctTickets : "");
        }

        Side winner(boolean byTickets) {
            int tScore = byTickets ? tTickets : tKills;
            int ctScore = byTickets ? ctTickets : ctKills;
            return tScore == ctScore ? null : tScore > ctScore ? Side.T : Side.CT;
        }

        String result(boolean byTickets) {
            Side winner = winner(byTickets);
            return "团队死斗结束 · " + (winner == null ? "平局" : winner + " 获胜") + " · " + scores();
        }

        void remove(Scoreboard board) {
            if (board.getPlayerTeam(t.getName()) == t) board.removePlayerTeam(t);
            if (board.getPlayerTeam(ct.getName()) == ct) board.removePlayerTeam(ct);
        }
    }

    private static int configureSpawn(CommandSourceStack source, int action, Side side)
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
                        (point.side == null ? "个人" : point.side.name()) + " · "
                        + point.level.dimension().location() + " " + point.position), false);
            }
            return points.size();
        }
        if (!idle(phase(server))) return fail(source, "请先结束当前比赛再调整出生点。");
        var player = source.getPlayerOrException();
        int nearby = -1;
        double distance = 4;
        for (int i = 0; i < points.size(); i++) {
            var point = Spawn.read(server, points.getCompound(i));
            if (point != null && point.level == player.level() && (action < 0 || point.side == side)) {
                double current = point.position.distanceToSqr(player.position());
                if (current <= distance) {
                    distance = current;
                    nearby = i;
                }
            }
        }
        if (action > 0) {
            if (distance < 0.01) return fail(source, "当前位置已设有死斗出生点。");
            var point = Spawn.capture(player);
            point.putString("role", side == null ? "spawn" : side == Side.T ? "spawn_t" : "spawn_ct");
            points.add(point);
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

    private record BotLocation(ServerLevel level, Vec3 position) {}

    private static final class BotSlot {
        final int index;
        final UUID rosterId;
        final Participant entry;
        LivingEntity entity;
        Spawn pendingSpawn;
        Spawn assignedSpawn;
        BotLocation lastKillerPosition;
        BotLocation lastDeathPosition;
        boolean spawned;

        BotSlot(int index, Side side, int tickets, String name, UUID rosterId) {
            this.index = index;
            this.rosterId = rosterId;
            entry = new Participant(name);
            entry.bot = true;
            entry.side = side;
            entry.tickets = tickets;
        }
    }

    private static final class Participant {
        final WeaponStats weapons = new WeaponStats();
        final OccludedTracking occludedTracking = new OccludedTracking();
        final List<OccludedTracking.Episode> occludedEvidence = new ArrayList<>();
        final String name;
        Side side;
        int kills;
        int deaths;
        int score;
        int tickets;
        int lastScoreAt;
        int respawnAt;
        int respawns;
        int respawnSlot = -1;
        int aliveSince = -1;
        int aliveTicks;
        int longestLife;
        int streak;
        int longestStreak;
        int multi2k;
        int multi3k;
        int multi4k;
        int multi5k;
        int teamKills;
        int botKills;

        int pvpKills() {
            return kills - botKills;
        }
        int headshots;
        int grenadeKills;
        int meleeKills;
        double damage;
        double longestKill;
        boolean lateJoin;
        boolean bot;
        boolean eliminated;
        boolean oneTicketKill;
        int protectedUntil;
        boolean withdrawn;
        int shopUntil;
        Vec3 shopOrigin;
        Spawn lastSpawn;

        Participant(String name) {
            this.name = name;
        }

        void multikill() {
            switch (streak) {
                case 0, 1 -> {}
                case 2 -> multi2k++;
                case 3 -> multi3k++;
                case 4 -> multi4k++;
                default -> multi5k++;
            }
            streak = 0;
        }

        void endLife(int now) {
            if (aliveSince < 0) return;
            int life = Math.max(0, now - aliveSince);
            aliveTicks += life;
            longestLife = Math.max(longestLife, life);
            aliveSince = -1;
        }

        void breakProtection(int now) {
            protectedUntil = now;
        }

        boolean protectedAt(int now) {
            return protectionActive(protectedUntil, now);
        }
    }

    record Spawn(ServerLevel level, Vec3 position, float yaw, float pitch, Side side) {
        boolean valid() {
            var pos = BlockPos.containing(position);
            return Double.isFinite(position.x) && Double.isFinite(position.y) && Double.isFinite(position.z)
                    && !level.isOutsideBuildHeight(pos) && level.getWorldBorder().isWithinBounds(pos);
        }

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
