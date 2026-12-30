package com.sandrone.cs2shop;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.component.ResolvableProfile;
import net.minecraft.world.scores.ScoreHolder;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.Consumer;

final class LobbyMenu {
    private static final net.minecraft.resources.ResourceLocation STORAGE = LobbyMaps.id("lobby");
    private static final net.minecraft.resources.ResourceLocation PAGE = LobbyMaps.id("lobby/menu");
    private static final Map<MinecraftServer, Map<UUID, Seat>> SEATS = new WeakHashMap<>();
    private static final Map<MinecraftServer, Integer> LAST_READY_NOTICE = new WeakHashMap<>();
    private static final int READY_NOTICE_COOLDOWN_TICKS = 60;
    private static final int ROWS = 6;
    private static final String TRAINING = "training";

    enum Mode {
        BOMB("bomb", "爆破", "攻防、安包与拆包", "function cs2:match/start", "standard", TRAINING),
        TEAM_DM("team_dm", "团队死斗", "双方争夺击杀分数", "cs2dm start_team", "standard", "infinite_he"),
        SOLO_DM("solo_dm", "个人死斗", "各自争夺击杀分数", "cs2dm start", "standard"),
        PVE("pve", "合作 PvE", "战术撤离、推进战役、波次挑战和探索", "cs2challenge start",
                "standard", "campaign", "endless", "weekly", "expedition");

        final String id;
        final String name;
        final String description;
        final String start;
        final List<String> submodes;
        final List<String> editableSubmodes;

        Mode(String id, String name, String description, String start, String... submodes) {
            this.id = id;
            this.name = name;
            this.description = description;
            this.start = start;
            this.editableSubmodes = List.of(submodes);
            this.submodes = id.equals("pve")
                    ? java.util.stream.Stream.concat(editableSubmodes.stream(), java.util.stream.Stream.of(HuntLobby.MODE)).toList()
                    : editableSubmodes;
        }

        // Metadata and map validation do not need the game item registry.
        Item icon() {
            return switch (this) {
                case BOMB -> Items.TNT;
                case TEAM_DM -> Items.SHIELD;
                case SOLO_DM -> Items.NETHERITE_SWORD;
                case PVE -> Items.ZOMBIE_SPAWN_EGG;
            };
        }

        static Mode byId(String id) {
            return Arrays.stream(values()).filter(mode -> mode.id.equals(id)).findFirst().orElse(null);
        }

        boolean hasSides() {
            return this == BOMB || this == TEAM_DM;
        }

        boolean deathmatch() {
            return this == TEAM_DM || this == SOLO_DM;
        }
    }

    private record Seat(int side, boolean ready) {}

    private record Selection(Mode mode, String submode, String map) {}
    private record PendingSelection(Selection before, Selection choice) {}
    private static final net.minecraft.resources.ResourceLocation AI_AUTHORING = net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("cs2ai", "map_authoring");
    private static final Map<ServerPlayer, PendingSelection> SELECTIONS = new java.util.WeakHashMap<>();
    private static final HashSet<ServerPlayer> OPENING_RAID = new HashSet<>();

    private LobbyMenu() {}

    static int state(MinecraftServer server) {
        var objective = server.getScoreboard().getObjective("cs2_state");
        if (objective == null) return 0;
        var value = server.getScoreboard().getPlayerScoreInfo(ScoreHolder.forNameOnly("#state"), objective);
        return value == null ? 0 : value.value();
    }

    static boolean idle(MinecraftServer server) {
        int state = state(server);
        return state == 0 || state == 7;
    }

    static CompoundTag configuration(MinecraftServer server) {
        return server.getCommandStorage().get(STORAGE);
    }

    static void save(MinecraftServer server, CompoundTag tag) {
        server.getCommandStorage().set(STORAGE, tag);
    }

    static Mode mode(MinecraftServer server) {
        Mode mode = Mode.byId(configuration(server).getString("mode"));
        return mode == null ? Mode.BOMB : mode;
    }

    static String submode(MinecraftServer server) {
        var selected = configuration(server).getString("submode");
        return mode(server).submodes.contains(selected) ? selected : "standard";
    }

    static final List<String> CHALLENGE_DIFFICULTIES = List.of("normal", "hard", "hell");

    static String normalizeDifficulty(String raw) {
        if (raw == null) return "normal";
        return switch (raw.trim().toLowerCase(java.util.Locale.ROOT)) {
            case "hard" -> "hard";
            case "hell" -> "hell";
            default -> "normal";
        };
    }

    static String challengeDifficulty(MinecraftServer server) {
        return normalizeDifficulty(configuration(server).getString("challenge_difficulty"));
    }

    static String effectiveChallengeDifficulty(String submode, String selected) {
        return "weekly".equals(submode) ? "hard" : normalizeDifficulty(selected);
    }

    static String difficultyName(String id) {
        return switch (normalizeDifficulty(id)) {
            case "hard" -> "困难";
            case "hell" -> "地狱";
            default -> "普通";
        };
    }

    static Item difficultyIcon(String id) {
        return switch (normalizeDifficulty(id)) {
            case "hard" -> Items.GOLD_INGOT;
            case "hell" -> Items.WITHER_SKELETON_SKULL;
            default -> Items.EMERALD;
        };
    }

    static String[] difficultyDesc(String id, String mode) {
        boolean endless = "endless".equals(mode);
        boolean campaign = "campaign".equals(mode);
        return switch (normalizeDifficulty(id)) {
            case "hard" -> new String[]{
                    (endless ? "无限波次" : "10 波") + " · 血量 ×1.25 · 伤害 ×1.35 · 赏金 ×1.10",
                    "特感提前 · 第 8 波精英突袭 · 皮肤硬化",
                    !campaign ? "孢子区 · 群隐" : "终端防守 10 秒 · 撤离伏击 · 孢子区 · 群隐"
            };
            case "hell" -> new String[]{
                    (endless ? "无限波次" : "15 波") + " · 血量 ×1.25 · 伤害 ×1.75 · 赏金 ×1.20",
                    !campaign ? "抗性 +1" : "抗性 +1 · 终端 20 秒持续刷怪，离开不停",
                    (!campaign ? "" : "撤离伏击与追兵 · ") + "孢子区扣血 · 隐匿者群体隐身"
            };
            default -> new String[]{
                    endless ? "无限波次 · 标准强度" : "10 波 · 标准强度"
            };
        };
    }

    private static String scopeLabel(String scope) {
        var parts = scope.split("/", 2);
        return Mode.byId(parts[0]).name + " · " + submodeName(parts[1]);
    }

    static String submodeName(String id) {
        return switch (id) {
            case HuntLobby.MODE -> "僵尸猎场";
            case "campaign" -> "波次战役";
            case "endless" -> "无尽挑战";
            case "weekly" -> "每周挑战";
            case "expedition" -> "地图探索";
            case TRAINING -> "训练";
            case "infinite_he" -> "无限高爆手雷";
            default -> "标准";
        };
    }

    static Item submodeIcon(Mode mode, String choice) {
        return switch (choice) {
            case TRAINING -> Items.TARGET;
            case HuntLobby.MODE -> Items.MINECART;
            case "campaign" -> Items.COMPASS;
            case "endless" -> Items.NETHER_STAR;
            case "weekly" -> Items.CLOCK;
            case "expedition" -> Items.SPYGLASS;
            default -> mode.icon();
        };
    }

    static String submodeDesc(Mode mode, String choice) {
        if (TRAINING.equals(choice)) return "可单边开局，提供训练商店和训练工具";
        if (mode != Mode.PVE) return "";
        return switch (choice) {
            case HuntLobby.MODE -> "1–4 人 · 五幕推进与双首领 · 选择狂热专精";
            case "campaign" -> "分阶段推进战役 · 在地图列表选择关卡";
            case "endless" -> "无限循环波次与成长，冲击最高波次榜";
            case "weekly" -> "每周一锁定地图、固定强化种子与周词条";
            case "expedition" -> "完成区域目标并撤离";
            default -> "10–15 波合作生存，含强化与随机事件";
        };
    }

    static boolean mapMatches(LobbyMaps.MapEntry map, Mode mode, String selected) {
        if (HuntLobby.MODE.equals(selected)) return mode == Mode.PVE && map == HuntLobby.MAP;
        return map != HuntLobby.MAP && LobbyMaps.supports(map, mode, selected);
    }

    private static Map<UUID, Seat> seats(MinecraftServer server) {
        return SEATS.computeIfAbsent(server, key -> new HashMap<>());
    }

    private static Seat seat(ServerPlayer player) {
        var players = SEATS.get(player.server);
        return players == null ? null : players.get(player.getUUID());
    }

    private static boolean rainportActive(MinecraftServer server) {
        return RainportLobby.selected(server) && RainportLobby.active(server);
    }

    private static int side(ServerPlayer player) {
        if (RaidSeat.active(player)) return 0;
        String team = teamName(player);
        if ("cs2_cast".equals(team)) return 0;
        var server = player.server;
        int phase = state(server);
        var mode = mode(server);
        if (phase == 8) {
            if (score(player, "cs2_dm") != 1) return 0;
            int color = deathmatchColor(team);
            return color == 0 ? 1 : color;
        }
        if (phase == 9) return score(player, "cs2_pve") == 1 ? 1 : 0;
        if (rainportActive(server)) return RainportLobby.inCampaign(player) ? 1 : 0;
        if (!idle(server) || mode == Mode.BOMB) {
            if (!idle(server) && score(player, "cs2_inmatch") != 1) return score(player, "cs2_queued_team");
            return switch (team) {
                case "cs2_t" -> 1;
                case "cs2_ct" -> 2;
                default -> 0;
            };
        }
        if (mode.deathmatch()) return deathmatchColor(team);
        var seat = seat(player);
        return seat == null ? 0 : seat.side;
    }

    private static String teamName(ServerPlayer player) {
        return player.getTeam() == null ? "" : player.getTeam().getName();
    }

    private static int deathmatchColor(String team) {
        if (team.equals("cs2dm_lobby_t") || team.startsWith("cs2dm_t_")) return 1;
        if (team.equals("cs2dm_lobby_ct") || team.startsWith("cs2dm_ct_")) return 2;
        return 0;
    }

    private static boolean isDeathmatchTeam(String team) {
        return deathmatchColor(team) > 0 || team.startsWith("cs2dm_s_");
    }

    static boolean bombTeam(String team) {
        return "cs2_t".equals(team) || "cs2_ct".equals(team);
    }

    private static boolean deathmatchSeat(ServerPlayer player) {
        return isDeathmatchTeam(teamName(player)) || score(player, "cs2_dm") == 1
                || mode(player.server).deathmatch() && seat(player) != null && score(player, "cs2_lobby_side") > 0;
    }

    private static boolean leaveDeathmatch(ServerPlayer player) {
        var source = player.createCommandSourceStack();
        if (executeLobbyCommand(source, "cs2dm leave") == 0) {
            LobbyMaps.reply(source, "死斗退场未完成，请重试离队或重新登录。", 0);
            return false;
        }
        forget(player);
        return true;
    }

    private static void clearStaleJoinScores(ServerPlayer player, boolean clearInMatch, boolean clearLobbySide) {
        var board = player.getScoreboard();
        for (String trigger : List.of("cs2_join_t", "cs2_join_ct")) {
            var obj = board.getObjective(trigger);
            if (obj == null) continue;
            board.resetSinglePlayerScore(player, obj);
            board.getOrCreatePlayerScore(player, obj).unlock();
        }
        var dm = board.getObjective("cs2_dm");
        if (dm != null) board.getOrCreatePlayerScore(player, dm).set(0);
        if (clearLobbySide) {
            var lobbySide = board.getObjective("cs2_lobby_side");
            if (lobbySide != null) board.getOrCreatePlayerScore(player, lobbySide).set(0);
        }
        if (clearInMatch) {
            var inMatch = board.getObjective("cs2_inmatch");
            if (inMatch != null) board.getOrCreatePlayerScore(player, inMatch).set(0);
        }
    }

    private static boolean ready(ServerPlayer player) {
        var seat = seat(player);
        return seat != null && seat.ready && seat.side == side(player) && seat.side > 0
                && (mode(player.server) == Mode.BOMB || player.isAlive() && !player.isSpectator());
    }

    private static boolean onlinePlayer(ServerPlayer player) {
        return !player.isFakePlayer() && !player.hasDisconnected();
    }

    private static int rosterSide(ServerPlayer player) {
        int side = side(player);
        var seat = seat(player);
        return seat == null || !idle(player.server) || rainportActive(player.server)
                ? side : LobbyAdmission.rosterSide(mode(player.server), side, seat.side);
    }

    private static List<ServerPlayer> roster(MinecraftServer server) {
        return server.getPlayerList().getPlayers().stream().filter(LobbyMenu::onlinePlayer)
                .filter(player -> rosterSide(player) > 0)
                .sorted(Comparator.comparing(ServerPlayer::getScoreboardName, String.CASE_INSENSITIVE_ORDER)).toList();
    }

    private static List<ServerPlayer> participants(MinecraftServer server) {
        return server.getPlayerList().getPlayers().stream().filter(player -> side(player) > 0)
                .sorted(Comparator.comparingInt(LobbyMenu::side).thenComparing(ServerPlayer::getScoreboardName,
                        String.CASE_INSENSITIVE_ORDER)).toList();
    }

    static boolean startButton(int slot, int button, List<String> commands) {
        if (commands.size() != 1) return false;
        return switch (commands.getFirst()) {
            case "cs2lobby click ready", "cs2lobby click hunt ready" -> slot == 32 && button == 1;
            case "cs2lobby click start", "cs2lobby click hunt start" -> slot == 34 && (button == 0 || button == 1);
            default -> false;
        };
    }

    static void startFromMenu(ServerPlayer viewer, String command) {
        if (command.startsWith("cs2lobby click hunt ") != HuntLobby.selected(viewer.server)) {
            LobbyMaps.reply(viewer.createCommandSourceStack(), "模式已变化，请核对队伍后重新发起。", 0);
            open(viewer);
            return;
        }
        start(viewer.createCommandSourceStack());
    }

    static int open(ServerPlayer viewer) {
        var pending = SELECTIONS.get(viewer);
        if (pending != null) {
            // Return from the raid preview (including Esc + reopening the lobby) without
            // applying a draft just because the previous menu was replaced.
            if (!RaidSeat.active(viewer) && idle(viewer.server) && pending.before().equals(currentSelection(viewer.server)))
                return page(viewer, "modes", "");
            discardSelection(viewer);
        }
        return page(viewer, "home", "");
    }

    static boolean isPage(net.minecraft.resources.ResourceLocation id) {
        return PAGE.equals(id);
    }

    private static int page(ServerPlayer viewer, String name, String argument) {
        LobbyPickerAccess.forget(viewer);
        // Switching to the PvE browser supersedes any unconfirmed PvP choice.
        // Closing a read-only preview must never commit the old choice for everyone.
        if (PveCatalog.catalog(name) || !PveCatalog.listMode(name).isEmpty()) discardSelection(viewer);
        var displayed = displayedSelection(viewer);
        if (displayed.mode() == Mode.PVE) {
            if (name.equals("submodes")) return page(viewer, PveCatalog.ROOT, "");
            if (name.equals("maps")) return page(viewer, PveCatalog.pageFor(displayed.submode(), displayed.map()), argument);
        }
        String browse = PveCatalog.listMode(name);
        boolean catalog = PveCatalog.catalog(name);
        boolean selecting = catalog || !browse.isEmpty() || name.equals("modes") || name.equals("submodes") || name.equals("maps");
        if (!selecting) commitSelection(viewer);
        if (!name.equals("edit_delete")) LobbyMapEditor.forgetDelete(viewer);
        var server = viewer.server;
        if (!List.of("rules", "presets", "structure", "timing", "economy", "equipment", "combat").contains(name)) {
            LobbyRules.flushPendingReset(server);
        }
        var selection = !browse.isEmpty() ? new Selection(Mode.PVE, browse,
                displayed.mode() == Mode.PVE && browse.equals(displayed.submode()) && !RainportLobby.KEY.equals(displayed.map())
                        ? displayed.map() : "") : selecting ? displayed : currentSelection(server);
        var mode = selection.mode();
        var maps = name.startsWith("edit_") ? LobbyMaps.all(server) : HuntLobby.choices(server);
        String mapKey = selection.map();
        boolean rainport = RainportLobby.selected(mode, selection.submode(), mapKey);
        String activity = rainport ? "推进战役" : submodeName(selection.submode());
        boolean hunt = mode == Mode.PVE && HuntLobby.MODE.equals(selection.submode());
        var currentMap = maps.get(mapKey);
        List<ShopDefinition.ShopEntry> entries = new ArrayList<>();
        String title = "大厅";
        switch (catalog ? "catalog" : !browse.isEmpty() ? "maps" : name) {
            case "catalog" -> {
                if (!catalog) return 0;
                entries.add(icon(4, Items.COMPASS, PveCatalog.title(name), "page " + name));
                for (var row : PveCatalog.entries(viewer, name)) entries.add(row.card());
            }
            case "modes" -> {
                title = "选择模式";
                entries.add(modeIcon(4, mode.icon(), true, "当前模式 · " + mode.name, "page submodes",
                        "子模式 · " + activity, "点击这里选择子模式"));
                entries.addAll(liveModes(viewer));
            }
            case "submodes" -> {
                title = "选择子模式";
                entries.add(modeIcon(4, mode.icon(), true, "当前模式 · " + mode.name, "", "子模式 · " + activity));
                int count = mode.submodes.size();
                int[] slots = switch (count) {
                    case 1 -> new int[]{22};
                    case 2 -> new int[]{20, 24};
                    case 3 -> new int[]{20, 22, 24};
                    case 4 -> new int[]{19, 21, 23, 25};
                    case 5 -> new int[]{19, 21, 23, 25, 31};
                    default -> new int[]{19, 21, 23, 25, 30, 32};
                };
                for (int idx = 0; idx < count; idx++) {
                    String choice = mode.submodes.get(idx);
                    int slot = idx < slots.length ? slots[idx] : 27 + idx;
                    entries.add(modeIcon(slot, submodeIcon(mode, choice), selection.submode().equals(choice),
                            submodeName(choice), "submode " + choice, submodeDesc(mode, choice)));
                }
            }
            case "difficulty" -> {
                if (mode != Mode.PVE || "expedition".equals(selection.submode())) return page(viewer, "home", "");
                title = "选择挑战难度";
                boolean locked = "weekly".equals(selection.submode());
                String activeDiff = effectiveChallengeDifficulty(selection.submode(), challengeDifficulty(server));
                if (hunt) {
                    var view = HuntLobby.view(server);
                    activeDiff = view.difficulty(activeDiff);
                    locked = view.locked();
                }
                entries.add(modeIcon(4, difficultyIcon(activeDiff), true,
                        "当前挑战难度 · " + difficultyName(activeDiff), "",
                        hunt ? "0号封锁线 · 五幕与双首领" : rainport ? "雨夜临港 · 四幕战役与灼翼终战"
                                : locked ? "每周挑战锁定为困难难度" : "影响生存 / 战役 / 无尽的敌人强度与机制",
                        hunt ? "首人入队后锁定难度，清空队伍后可重选" : rainport ? "分难度记录个人最佳 · /rainport result" : "各难度独立排行"));
                int[] diffSlots = {20, 22, 24};
                for (int i = 0; i < CHALLENGE_DIFFICULTIES.size(); i++) {
                    String id = CHALLENGE_DIFFICULTIES.get(i);
                    boolean chosen = activeDiff.equals(id);
                    var lore = new ArrayList<>(List.of(hunt ? HuntLobby.difficultyDesc(id)
                            : rainport ? RainportLobby.difficultyDesc(id) : difficultyDesc(id, selection.submode())));
                    if (locked) {
                        lore.add(hunt ? "猎场组队期间难度已锁定" : id.equals("hard") ? "每周挑战固定使用此难度" : "每周挑战不可切换此难度");
                    } else {
                        lore.add(chosen ? "当前已选" : "点击切换并重置准备状态");
                    }
                    entries.add(modeIcon(diffSlots[i], difficultyIcon(id), chosen,
                            difficultyName(id), "difficulty " + id, lore.toArray(String[]::new)));
                }
            }
            case "maps", "edit_maps" -> {
                boolean editing = name.equals("edit_maps");
                if (editing && !LobbyMapEditor.canEdit(viewer)) return LobbyMapEditor.denied(viewer);
                title = editing ? "选择要编辑的地图" : "选择地图";
                entries.add(icon(4, Items.MAP, "当前地图 · " + (currentMap == null ? "未选择" : currentMap.name()), "",
                        mode.name + " · " + activity));
                String selected = selection.submode();
                var filtered = maps.entrySet().stream().filter(entry -> editing || (browse.isEmpty()
                        ? mapMatches(entry.getValue(), mode, selected)
                        : PveCatalog.ordinaryMap(entry.getKey(), entry.getValue(), selected)))
                        .sorted(Map.Entry.comparingByKey()).toList();
                int page = pageIndex(argument, filtered.size(), 28);
                int start = page * 28;
                for (int i = start; i < Math.min(start + 28, filtered.size()); ++i) {
                    var entry = filtered.get(i);
                    var map = entry.getValue();
                    var shownMap = editing ? map : LobbyMaps.forMode(map, mode, selected);
                    String issue = LobbyMaps.issue(server, shownMap);
                    boolean chosen = mapKey.equals(entry.getKey());
                    var lore = new ArrayList<String>();
                    if (editing) {
                        var labels = LobbyMaps.supportedScopes(map).stream().map(LobbyMenu::scopeLabel).toList();
                        lore.add(labels.getFirst() + (labels.size() == 1 ? "" : " 等 " + labels.size() + " 种"));
                        if (labels.size() > 1) lore.addAll(labels);
                    } else {
                        lore.add(mode.name + " · " + submodeName(selected));
                    }
                    if (editing) {
                        lore.add("点位 · " + shownMap.points().size());
                        lore.add(LobbyMaps.boundary(map) == null ? "待选择范围" : "已登记范围");
                        lore.add(issue.isEmpty() ? "可用" : issue);
                    } else if (!issue.isEmpty()) lore.add("地图暂不可用，请联系管理员");
                    var item = icon(innerSlot(i - start), Items.MAP,
                            map.name(), editing ? "page edit_map " + entry.getKey() + ":" + page + ":0"
                                    : browse.isEmpty() ? "map " + entry.getKey() + " " + page : "pve_map " + browse + " " + entry.getKey(),
                            lore.toArray(String[]::new));
                    if (chosen) item.display().set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
                    entries.add(item);
                }
                if (filtered.isEmpty()) entries.add(editing
                        ? icon(22, Items.BARRIER, "此模式没有已登记地图", "", "管理员可用 /cs2map add 登记")
                        : icon(22, Items.BARRIER, "此模式暂无地图", ""));
                arrows(entries, name, page, filtered.size(), 28);
                if (!editing && !browse.isEmpty() && !"expedition".equals(browse)) {
                    boolean active = mode(server) == Mode.PVE && browse.equals(submode(server)) && !RainportLobby.selected(server);
                    var difficulty = effectiveChallengeDifficulty(browse, challengeDifficulty(server));
                    entries.add(icon(46, difficultyIcon(difficulty), "挑战难度 · " + difficultyName(difficulty),
                            active ? "page difficulty" : "", "weekly".equals(browse) ? "每周挑战固定为困难"
                                    : active ? "点击切换难度" : "选图后可切换难度"));
                }
                if (editing) {
                    entries.add(icon(49, Items.ARROW, "返回地图列表", "page maps " + page));
                    var tool = icon(48, Items.PAPER, "获取地图编辑工具", "mapedit tool",
                            "创造模式和地图编辑白名单专用");
                    tool.display().set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
                    entries.add(tool);
                    entries.add(icon(50, Items.EMERALD, "新增地图", "mapedit newmap " + page,
                            "自动生成 ID · 模式取当前大厅选择"));
                }
                else if (!hunt && LobbyMapEditor.canEdit(viewer)
                        && (browse.isEmpty() || mode(server) == Mode.PVE && browse.equals(submode(server)))) {
                    entries.add(icon(50, Items.WRITABLE_BOOK, "编辑地图", "page edit_maps " + page));
                }
            }
            case "edit_map", "edit_point", "edit_add", "edit_map_mode", "edit_map_submode", "edit_delete", "edit_scope", "edit_range_copy" -> {
                if (!LobbyMapEditor.canEdit(viewer)) return LobbyMapEditor.denied(viewer);
                title = LobbyMapEditor.render(viewer, name, argument, entries);
            }
            case "team" -> {
                title = "队伍";
                if (hunt) {
                    HuntLobby.render(viewer, true, entries);
                    break;
                }
                boolean showColors = mode.hasSides() || mode == Mode.SOLO_DM;
                entries.add(icon(2, Items.RED_WOOL, showColors ? "加入 T" : "加入队伍", "team 1"));
                if (showColors) entries.add(icon(6, Items.BLUE_WOOL, "加入 CT", "team 2"));
                entries.add(icon(4, Items.BARRIER, "离开队伍", "team 0"));
                var roster = roster(server);
                var t = roster.stream().filter(player -> rosterSide(player) == 1).toList();
                var ct = roster.stream().filter(player -> rosterSide(player) == 2).toList();
                var bots = rainport ? List.<LobbyBots.Entry>of() : LobbyBots.list(server);
                int tBots = (int) bots.stream().filter(bot -> bot.side() == 1).count();
                int ctBots = bots.size() - tBots;
                int pages = Math.max(1, Math.max((t.size() + tBots + 15) / 16, (ct.size() + ctBots + 15) / 16));
                int page = Math.min(pages - 1, Math.max(0, rawPage(argument)));
                teamColumn(entries, t, bots, mode, 1, page);
                teamColumn(entries, ct, bots, mode, 2, page);
                if (rainport) {
                    boolean running = RainportLobby.active(server);
                    entries.add(icon(50, Items.LODESTONE,
                            (running ? "雨夜临港 · 战役进行中 · " : "雨夜临港 · ") + roster.size() + "/4", "",
                            running ? "当前展示本局参战队员" : "加入队伍后返回首页准备",
                            running ? "请等待本局结束后再组队" : "全员准备后任一队员都可开赛"));
                } else {
                    entries.add(icon(47, Items.CARVED_PUMPKIN, "添加 T Bot", "bot add 1", "加入 T 阵营 · 点击添加"));
                    entries.add(icon(51, Items.CARVED_PUMPKIN, "添加 CT Bot", "bot add 2", "加入 CT 阵营 · 点击添加"));
                }
                if (!bots.isEmpty()) entries.add(icon(52, Items.COMPARATOR, "Bot 全局难度", "page bot_global",
                        LobbyBots.difficultyName(LobbyBots.globalDifficulty(server))));
                arrows(entries, "team", page, pages * 16, 16);
            }
            case "bot_custom" -> {
                var authoring = server.getCommandStorage().get(AI_AUTHORING);
                var profiles = authoring.getCompound("difficulties").getAllKeys().stream().sorted().toList();
                int index = pageIndex(argument, profiles.size(), 28);
                int first = index * 28;
                for (int i = first; i < Math.min(first + 28, profiles.size()); i++) {
                    String key = profiles.get(i);
                    String id = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(key.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    entries.add(modeIcon(innerSlot(i-first), Items.WRITABLE_BOOK, key.equals(authoring.getString("lobby_difficulty")),
                            key, "bot global_custom " + id, "下次生成时生效"));
                }
                arrows(entries, "bot_custom", index, profiles.size(), 28);
                entries.add(icon(49, Items.ARROW, "返回全局难度", "page bot_global"));
            }
            case "bot_global", "bot_detail" -> {
                boolean global = name.equals("bot_global");
                var bot = LobbyBots.list(server).stream().filter(entry -> entry.id().toString().equals(argument))
                        .findFirst().orElse(null);
                if (!global && bot == null) return page(viewer, "team", "");
                if (global && LobbyBots.list(server).isEmpty()) return page(viewer, "team", "");
                int selected = global ? LobbyBots.globalDifficulty(server) : bot.difficulty();
                for (int value = 1; value <= 4; value++) {
                    var choice = LobbyBots.difficultyName(value);
                    entries.add(icon(18 + value * 2, value == selected ? Items.LIME_WOOL : Items.GRAY_WOOL,
                            choice, global ? "bot global " + value : "bot difficulty " + argument + " " + value,
                            value == selected ? "当前选项" : "点击选择", "下次生成时生效"));
                }
                if (global && !server.getCommandStorage().get(AI_AUTHORING).getCompound("difficulties").isEmpty()) {
                    var current = server.getCommandStorage().get(AI_AUTHORING).getString("lobby_difficulty");
                    entries.add(icon(31, Items.WRITABLE_BOOK, "自定义难度", "page bot_custom",
                            current.isEmpty() ? "使用内置难度" : current));
                }
                if (!global) {
                    entries.add(icon(31, Items.COMPARATOR, "跟随全局", "bot difficulty " + argument + " 0",
                            "全局当前为 " + LobbyBots.difficultyName(LobbyBots.globalDifficulty(server)),
                            selected == 0 ? "当前选项" : "点击选择"));
                    entries.add(icon(53, Items.BARRIER, "移除 " + bot.name(), "bot remove " + argument));
                    entries.add(icon(4, Items.PLAYER_HEAD, bot.name(), ""));
                }
            }
            case "rules", "presets", "structure", "timing", "economy", "equipment", "combat" -> {
                title = LobbyRules.render(viewer, name, entries);
            }
            default -> {
                if (hunt) {
                    HuntLobby.render(viewer, false, entries);
                    break;
                }
                entries.add(head(10, viewer, "我的战绩", "history", sideName(viewer), rosterStatus(viewer)));
                String pveDiff = mode == Mode.PVE && !"expedition".equals(selection.submode())
                        ? effectiveChallengeDifficulty(selection.submode(), challengeDifficulty(server)) : "";
                boolean inPort = rainport && RainportLobby.active(server);
                entries.add(icon(12, mode.icon(), mode.name, "page modes",
                        activity + (pveDiff.isEmpty() ? "" : " · " + difficultyName(pveDiff)),
                        rainport ? (inPort ? "战役进行中 · " : "大厅候场 · ") + roster(server).size() + "/4 人"
                                : "已加入 · " + (roster(server).size() + LobbyBots.list(server).size()) + " 人"));
                entries.add(icon(14, rainport ? Items.LODESTONE : Items.MAP,
                        currentMap == null ? "选择地图" : currentMap.name(), rainport ? "page " + PveCatalog.STORY : "page maps",
                        mode.name + " · " + activity,
                        inPort ? "战役进行中" : idle(server) ? "等待开赛" : "比赛进行中"));
                entries.add(icon(16, Items.PLAYER_HEAD, "队伍", "page team", sideName(viewer)));
                if (!pveDiff.isEmpty()) {
                    boolean locked = "weekly".equals(selection.submode());
                    entries.add(icon(28, difficultyIcon(pveDiff),
                            "挑战难度 · " + difficultyName(pveDiff) + (locked ? "（锁定）" : ""),
                            "page difficulty",
                            locked ? "每周挑战固定为困难难度" : "点击切换 普通 / 困难 / 地狱",
                            rainport ? RainportLobby.difficultyDesc(pveDiff)[0] : difficultyDesc(pveDiff, selection.submode())[0]));
                }
                if (rainport) {
                    entries.add(icon(30, Items.WRITABLE_BOOK, "雨港战报", "rainport_result",
                            "查看最近一场和个人最佳", "开局后在港区选择主副武器"));
                } else entries.add(icon(30, Items.BOOK, "规则", "page rules", LobbyRules.name(server)));
                if (inPort) {
                    entries.add(icon(32, Items.GRAY_WOOL, "雨港战役进行中", "", "请等待本局结束"));
                    break;
                }
                int side = side(viewer);
                boolean ready = ready(viewer);
                if (!idle(server)) {
                    entries.add(icon(32, Items.GRAY_WOOL, rosterStatus(viewer), ""));
                    break;
                }
                var reserved = seat(viewer);
                boolean cancel = reserved != null && reserved.ready;
                entries.add(icon(32, side == 0 ? Items.GRAY_WOOL : ready ? Items.LIME_WOOL : Items.RED_WOOL,
                        ready ? "已准备" : "未准备", "ready",
                        cancel ? "左键取消准备" : side == 0 ? "请先加入队伍" : "左键准备",
                        "全员准备后，任一队员可右键开赛"));
                entries.add(icon(34, Items.MINECART, "开始比赛", "start",
                        "全员准备后，任一队员或管理员都可发起"));
            }
        }
        if (catalog || !browse.isEmpty()) {
            entries.add(icon(49, Items.ARROW, "返回", "page " + PveCatalog.parent(name)));
            entries.add(icon(51, Items.CLOCK, "返回大厅", "page home"));
        } else if (!name.equals("home") && !name.startsWith("edit_")) entries.add(icon(49, Items.ARROW, "返回", "page "
                + (List.of("presets", "structure", "timing", "economy", "combat", "equipment").contains(name) ? "rules"
                        : name.equals("submodes") ? "modes" : name.startsWith("bot_") ? "team" : "home")));
        if ((name.equals("modes") || catalog || ((selecting || name.equals("bot_custom")) && idle(server)))
                && LobbyPickerAccess.supported(viewer)) {
            entries.add(icon(48, Items.SPYGLASS, "搜索选项", "picker " + name));
        }
        // 统一标题为「大厅」，翻页时复用同一容器，避免重开界面把鼠标拉回中心。
        var def = new ShopDefinition(PAGE, "大厅", ROWS, -1, entries);
        if (viewer.containerMenu instanceof ShopMenu menu && menu.displays(PAGE)) {
            menu.switchTo(def);
            return 1;
        }
        return ShopCommand.open(viewer, def);
    }

    /** 每个阵营一列：T 在第 3 列、CT 在第 7 列，从第二行往下排，人不满时 Bot 补在后面。 */
    private static void teamColumn(List<ShopDefinition.ShopEntry> entries, List<ServerPlayer> players,
                                   List<LobbyBots.Entry> bots, Mode mode, int side, int page) {
        int[] slots = new int[16];
        int base = side == 1 ? 0 : 5;
        for (int row = 0; row < 4; row++) {
            for (int col = 0; col < 4; col++) slots[row * 4 + col] = 9 + row * 9 + base + col;
        }
        int start = page * slots.length;
        String label = (mode == Mode.SOLO_DM ? "外观 · " : "阵营 · ") + (side == 1 ? "T" : "CT");
        for (int i = 0; i < slots.length; i++) {
            int index = start + i;
            if (index < players.size()) {
                var player = players.get(index);
                entries.add(head(slots[i], player, player.getScoreboardName(),
                        "history " + player.getScoreboardName(), sideName(player), rosterStatus(player)));
                continue;
            }
            int botIndex = index - players.size();
            var sideBots = bots.stream().filter(bot -> bot.side() == side).toList();
            if (botIndex >= sideBots.size()) continue;
            var bot = sideBots.get(botIndex);
            entries.add(icon(slots[i], Items.PLAYER_HEAD, bot.name(), "page bot_detail " + bot.id(),
                    label, "Bot · " + LobbyBots.difficultyName(bot.difficulty()), "点击查看设置"));
        }
    }

    private static void roster(List<ShopDefinition.ShopEntry> entries, List<ServerPlayer> players,
                               int page, int count, int firstColumn, int columns) {
        for (int i = 0; i < count && page * count + i < players.size(); ++i) {
            var player = players.get(page * count + i);
            entries.add(head((1 + i / columns) * 9 + firstColumn + i % columns, player, player.getScoreboardName(),
                    "history " + player.getScoreboardName(), sideName(player), rosterStatus(player)));
        }
    }

    private static String sideName(ServerPlayer player) {
        int side = side(player);
        if (side != 0) {
            var mode = mode(player.server);
            if (mode == Mode.SOLO_DM) return side == 1 ? "外观 · T" : "外观 · CT";
            return mode.hasSides() ? side == 1 ? "阵营 · T" : "阵营 · CT" : "已加入队伍";
        }
        return player.getTeam() != null && player.getTeam().getName().equals("cs2_cast") ? "身份 · 解说" : "身份 · 观战";
    }

    private static String rosterStatus(ServerPlayer player) {
        if (rainportActive(player.server)) {
            return RainportLobby.inCampaign(player) ? "正在比赛" : sideName(player);
        }
        int phase = state(player.server);
        if (idle(player.server) && mode(player.server) != Mode.BOMB && rosterSide(player) > 0) {
            if (player.isSpectator()) return "未准备 · 请先退出观战";
            if (!player.isAlive()) return "未准备 · 请先复活";
            if (side(player) == 0) return "未准备 · 请重新选边或离队";
        }
        if (idle(player.server)) return ready(player) ? "已准备" : side(player) > 0 ? "未准备" : sideName(player);
        String objective = switch (phase) {
            case 8 -> "cs2_dm";
            case 9 -> "cs2_pve";
            default -> "cs2_inmatch";
        };
        if (score(player, objective) == 1) return "正在比赛";
        if (score(player, "cs2_queued_team") > 0) return "排队中 · 加入下一回合";
        return sideName(player);
    }

    private static int score(ServerPlayer player, String objective) {
        var board = player.getScoreboard();
        var target = board.getObjective(objective);
        var value = target == null ? null : board.getPlayerScoreInfo(player, target);
        return value == null ? 0 : value.value();
    }

    private static int innerSlot(int index) {
        return 10 + index / 7 * 9 + index % 7;
    }

    private static int rawPage(String arg) {
        try {
            return Math.max(0, Integer.parseInt(arg));
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    private static int pageIndex(String arg, int size, int count) {
        return Math.min(rawPage(arg), Math.max(0, (size - 1) / count));
    }

    private static void arrows(List<ShopDefinition.ShopEntry> entries, String page, int index, int size, int count) {
        if (index > 0) entries.add(icon(45, Items.ARROW, "上一页", "page " + page + " " + (index - 1)));
        if ((index + 1) * count < size) entries.add(icon(53, Items.ARROW, "下一页", "page " + page + " " + (index + 1)));
    }

    static List<ShopDefinition.ShopEntry> modeEntries(Mode selected) {
        return modeEntries(selected, Map.of());
    }

    static List<ShopDefinition.ShopEntry> liveModes(ServerPlayer viewer) {
        var server = viewer.server;
        var players = roster(server);
        var active = mode(server);
        var sub = submode(server);
        var waiting = players.stream().filter(p -> !ready(p)).count();
        var current = displayedSelection(viewer);
        var status = new java.util.EnumMap<Mode, List<String>>(Mode.class);
        var root = server.getCommands().getDispatcher().getRoot();
        for (var choice : Mode.values()) {
            var lines = new ArrayList<String>();
            boolean chosen = active == choice;
            boolean training = chosen && choice == Mode.BOMB && TRAINING.equals(sub);
            lines.add(switch (choice) {
                case BOMB -> training ? "训练 · 可单人 · 支持中途加入" : "竞技 · 双方各 1 人起 · 中途排队";
                case TEAM_DM -> "团队对抗 · 双方各 1 人起 · 可中途加入";
                case SOLO_DM -> "自由对抗 · 建议 2 人起 · 可中途加入";
                case PVE -> "合作 · 1–4 人 · 开局后不可加入";
            });
            lines.add(LobbyRules.duration(server, choice, chosen ? sub : "standard"));
            if (chosen && choice == Mode.PVE && HuntLobby.MODE.equals(sub)) {
                var view = HuntLobby.view(server);
                lines.add(view.members().size() + "/4 人 · " + (HuntLobby.mapped(server) ? view.status() : "请选择地图"));
                lines.add("僵尸猎场 · " + difficultyName(view.difficulty(challengeDifficulty(server))));
                status.put(choice, lines);
                continue;
            }
            boolean port = chosen && RainportLobby.selected(choice, sub, current.map());
            var needed = choice.deathmatch() ? "cs2dm" : choice == Mode.PVE
                    ? (port ? "rainport" : "cs2challenge") : null;
            String condition;
            if (needed != null && root.getChild(needed) == null) condition = "未加载对应模组 · " + needed;
            else if (RaidSeat.active(viewer)) condition = raidLeaveHint(viewer);
            else if (!idle(server)) condition = !chosen ? "其他比赛进行中" : switch (choice) {
                case BOMB -> training ? "训练中 · 可加入" : "比赛中 · 按阵营排队";
                case PVE -> "对局进行中 · 请等下一局";
                default -> "比赛中 · 可加入";
            };
            else if (!chosen) condition = "切换模式后重新组队";
            else if (port && !RainportLobby.installed(server.getCommands().getDispatcher())) condition = "请更新雨夜临港模组";
            else if (port && RainportLobby.active(server)) condition = "战役进行中 · 请等下一局";
            else if (players.size() >= 4 && choice == Mode.PVE && rosterSide(viewer) == 0) condition = "挑战队伍已满";
            else if (current.mode() != active || !current.submode().equals(sub)) condition = "待确认模式变更";
            else if (current.map().isEmpty()) condition = "开局前请选择地图";
            else if (port) condition = players.isEmpty() ? "等待加入队伍"
                    : waiting > 0 ? "待准备 " + waiting + " 人" : "大厅已就绪 · 等待开赛";
            else {
                var map = LobbyMaps.all(server).get(current.map());
                String issue = LobbyMaps.issue(server, LobbyMaps.forMode(map, choice, sub));
                if (!issue.isEmpty()) condition = "地图暂不可用，请联系管理员";
                else if (!mapMatches(map, choice, sub)) condition = "地图与模式不匹配";
                else if (players.isEmpty() && LobbyBots.list(server).isEmpty()) condition = "等待加入队伍";
                else if (waiting > 0) condition = "待准备 " + waiting + " 人";
                else {
                    String sides = choice.hasSides() && !training ? sidesIssue(server, players) : "";
                    condition = sides.isEmpty() ? "大厅已就绪 · 等待开赛" : sides;
                }
            }
            lines.add((chosen ? players.size() : 0) + (choice == Mode.PVE ? "/4 人" : " 人") + " · " + condition);
            lines.add(port ? "雨夜临港 · 15 波 · " + difficultyName(challengeDifficulty(server))
                    : choice == Mode.PVE ? "难度随波次和挑战规则变化" : training
                    ? "训练难度按所选目标调整" : "对抗难度取决于对手与 Bot 设置");
            status.put(choice, lines);
        }
        return modeEntries(current.mode(), status);
    }

    static String raidStatus(ServerPlayer viewer) {
        var reason = raidUnavailable(viewer.server.getCommands().getDispatcher());
        if (reason != null) return reason;
        try {
            return (String) Class.forName("com.sandrone.cs2ai.RaidStatus")
                    .getMethod("status", ServerPlayer.class).invoke(null, viewer);
        } catch (ReflectiveOperationException | LinkageError unavailable) {
            return "小队状态暂不可用，请稍后重试";
        }
    }

    private static String raidLeaveHint(ServerPlayer player) {
        return player.getTags().contains("cs2_terminal_member")
                ? "请先用 /cs2terminal leave 退出终点站" : "请先用 /cs2raid leave 退出破冰船";
    }

    static List<ShopDefinition.ShopEntry> modeEntries(Mode selected, Map<Mode, List<String>> status) {
        var entries = new ArrayList<ShopDefinition.ShopEntry>();
        int slot = 19;
        for (Mode choice : Mode.values()) {
            var lore = new ArrayList<String>();
            lore.add(choice.description);
            lore.addAll(status.getOrDefault(choice, List.of()));
            if (choice != Mode.PVE) for (int i = 0; i < choice.submodes.size(); i += 3) {
                lore.add((i == 0 ? "子模式 · " : "          ") + choice.submodes.stream().skip(i).limit(3)
                        .map(LobbyMenu::submodeName).reduce((a, b) -> a + " / " + b).orElse("标准"));
            }
            entries.add(modeIcon(slot, choice.icon(), selected == choice, choice.name,
                    "mode " + choice.id, lore.toArray(String[]::new)));
            slot += 2;
        }
        return entries;
    }

    static List<LobbyPickerAccess.Option> modeOptions(Mode selected) {
        var options = new ArrayList<LobbyPickerAccess.Option>();
        for (var mode : Mode.values()) {
            options.add(new LobbyPickerAccess.Option(mode.name, "mode " + mode.id, selected == mode));
        }
        return options;
    }

    static List<LobbyPickerAccess.Option> modeOptions(Mode selected, List<ShopDefinition.ShopEntry> entries) {
        var options = modeOptions(selected);
        for (int i = 0; i < options.size(); i++) {
            var base = options.get(i);
            var lines = entries.get(i).display().get(DataComponents.LORE).lines().stream().map(Component::getString).toList();
            String status = lines.size() > 3 ? lines.get(3) : "";
            options.set(i, new LobbyPickerAccess.Option(base.name(), base.action(), base.selected(), status, lines));
        }
        return options;
    }

    static ShopDefinition.ShopEntry icon(int slot, Item item, String name, String action, String... lore) {
        return entry(slot, new ItemStack(item), name, action, lore);
    }

    static ShopDefinition.ShopEntry modeIcon(int slot, Item item, boolean selected, String name, String action, String... lore) {
        var stack = new ItemStack(item);
        var result = entry(slot, stack, name, action, lore);
        if (selected) {
            stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
            stack.set(DataComponents.CUSTOM_NAME, Component.literal(name).withStyle(ChatFormatting.GREEN));
        }
        return result;
    }

    static ShopDefinition.ShopEntry head(int slot, ServerPlayer player, String name, String action, String... lore) {
        var head = new ItemStack(Items.PLAYER_HEAD);
        head.set(DataComponents.PROFILE, new ResolvableProfile(player.getGameProfile()));
        return entry(slot, head, name, action, lore);
    }

    private static ShopDefinition.ShopEntry entry(int slot, ItemStack item, String name, String action, String... lore) {
        ChatFormatting color = item.is(Items.LIME_WOOL) ? ChatFormatting.GREEN
                : item.is(Items.RED_WOOL) && action.equals("ready") ? ChatFormatting.RED
                : item.is(Items.GRAY_WOOL) ? ChatFormatting.GRAY : ChatFormatting.WHITE;
        item.set(DataComponents.CUSTOM_NAME, Component.literal(name).withStyle(color));
        item.set(DataComponents.LORE, new ItemLore(Arrays.stream(lore)
                .<Component>map(line -> Component.literal(line).withStyle(ChatFormatting.GRAY)).toList()));
        return new ShopDefinition.ShopEntry(slot, item, action.isEmpty() ? List.of() : List.of("cs2lobby click " + action),
                List.of(), 0, "");
    }

    private static ItemStack menuItem() {
        var item = new ItemStack(Items.CLOCK);
        var tag = new CompoundTag();
        tag.putBoolean("cs2_shop_item", true);
        tag.putString("cs2_shop_id", PAGE.toString());
        item.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        item.set(DataComponents.CUSTOM_NAME, Component.literal("大厅菜单 · 右键打开"));
        item.set(DataComponents.LORE, new ItemLore(List.of(Component.literal("选择模式、地图、队伍并准备"))));
        item.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        return item;
    }

    static boolean isMenuItem(ItemStack stack) {
        var data = stack.get(DataComponents.CUSTOM_DATA);
        return data != null && PAGE.toString().equals(data.copyTag().getString("cs2_shop_id"));
    }

    static void migrateLegacyItems(ServerPlayer player) {
        var inventory = player.getInventory();
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            var stack = inventory.getItem(slot);
            if (stack.is(Items.COMPASS) && isMenuItem(stack)) {
                inventory.setItem(slot, stack.transmuteCopy(Items.CLOCK));
            }
        }
    }

    private static int giveMenuItem(CommandSourceStack source) throws CommandSyntaxException {
        var player = source.getPlayerOrException();
        return player.getInventory().add(menuItem()) ? 1 : LobbyMaps.reply(source, "背包已满", 0);
    }

    static void commands(RegisterCommandsEvent event) {
        event.getDispatcher().register(RainportLobby.queries(Commands.literal("cs2lobby"))
                .executes(ctx -> open(ctx.getSource().getPlayerOrException()))
                .then(Commands.literal("pve")
                        .executes(ctx -> page(ctx.getSource().getPlayerOrException(), PveCatalog.ROOT, ""))
                        .then(Commands.literal("extraction").executes(ctx ->
                                page(ctx.getSource().getPlayerOrException(), PveCatalog.EXTRACTION, ""))))
                .then(Commands.literal("click").then(Commands.argument("action", StringArgumentType.greedyString()).executes(ctx -> {
                    var player = ctx.getSource().getPlayerOrException();
                    if (!(player.containerMenu instanceof ShopMenu shop) || !shop.displays(PAGE)) return 0;
                    return click(player, StringArgumentType.getString(ctx, "action"));
                })))
                .then(Commands.literal("clock").requires(src -> src.hasPermission(2))
                        .executes(ctx -> giveMenuItem(ctx.getSource())))
                .then(Commands.literal("compass").requires(src -> src.hasPermission(2))
                        .executes(ctx -> giveMenuItem(ctx.getSource())))
                .then(Commands.literal("start").executes(ctx -> start(ctx.getSource())))
                .then(Commands.literal("check_start").requires(src -> src.hasPermission(2)).executes(ctx ->
                        checkExistingStart(ctx.getSource(), Mode.BOMB))
                        .then(Commands.literal("pve")
                                .executes(ctx -> checkExistingStart(ctx.getSource(), Mode.PVE))
                                .then(Commands.argument("challenge", StringArgumentType.word()).executes(ctx ->
                                        checkExistingStart(ctx.getSource(), Mode.PVE, StringArgumentType.getString(ctx, "challenge")))))
                        .then(Commands.argument("mode", StringArgumentType.word()).executes(ctx ->
                                checkExistingStart(ctx.getSource(), Mode.byId(StringArgumentType.getString(ctx, "mode"))))))
                .then(Commands.literal("roster_size").requires(src -> src.hasPermission(2)).executes(ctx -> {
                    var server = ctx.getSource().getServer();
                    return LobbyAdmission.configured(configuration(server)) ? roster(server).size() : -1;
                }))
                .then(Commands.literal("queued").requires(src -> src.hasPermission(2)).executes(ctx -> {
                    var player = ctx.getSource().getPlayerOrException();
                    var config = configuration(player.server);
                    return onlinePlayer(player) && !RaidSeat.active(player)
                            && (!LobbyAdmission.configured(config) || ready(player)) ? 1 : 0;
                }))
                .then(Commands.literal("consume_ready").requires(src -> src.hasPermission(2)).executes(ctx -> {
                    resetReady(ctx.getSource().getServer());
                    return 1;
                }))
                .then(Commands.literal("can_hunt").requires(src -> src.hasPermission(2)).executes(ctx -> {
                    var p = ctx.getSource().getPlayerOrException();
                    return idle(p.server) && seat(p) == null && side(p) == 0
                            && PveCatalog.blocked(p, HuntLobby.MODE) == null ? 1 : 0;
                }))
                .then(Commands.literal("clear_seat").requires(src -> src.hasPermission(2)).executes(ctx -> {
                    var player = ctx.getSource().getPlayerOrException();
                    // RaidOwnership.claim sets the tag only after a successful join.
                    if (RaidSeat.active(player)) discardSelection(player);
                    forget(player);
                    return 1;
                }))
                .then(Commands.literal("difficulty").requires(src -> src.hasPermission(2))
                        .then(Commands.argument("level", StringArgumentType.word()).executes(ctx -> {
                            var server = ctx.getSource().getServer();
                            if (!idle(server)) return LobbyMaps.reply(ctx.getSource(), "比赛已开始，无法更换难度", 0);
                            String raw = StringArgumentType.getString(ctx, "level").toLowerCase(java.util.Locale.ROOT);
                            if (!CHALLENGE_DIFFICULTIES.contains(raw))
                                return LobbyMaps.reply(ctx.getSource(), "无效难度，可选：normal / hard / hell", 0);
                            if (HuntLobby.selected(server) && HuntLobby.view(server).locked())
                                return LobbyMaps.reply(ctx.getSource(), "猎场组队期间难度已锁定。", 0);
                            var config = configuration(server).copy();
                            config.putString("challenge_difficulty", raw);
                            save(server, config);
                            resetReady(server, "挑战难度已切换为 " + difficultyName(raw));
                            return 1;
                        })))
                .then(LobbyRules.command()));
    }

    static String teamAction(List<String> commands) {
        if (commands.size() != 1) return null;
        return switch (commands.getFirst()) {
            case "cs2lobby click team 0" -> "team 0";
            case "cs2lobby click team 1" -> "team 1";
            case "cs2lobby click team 2" -> "team 2";
            default -> null;
        };
    }

    static int click(ServerPlayer player, String raw) {
        String[] args = raw.split(" ", 3);
        String arg = args.length > 1 ? args[1] : "";
        String more = args.length > 2 ? args[2] : "";
        var server = player.server;
        var source = player.createCommandSourceStack();
        if (RainportLobby.ownsInventory(player))
            return LobbyMaps.reply(source, "请先用 /rainport leave 退出雨港战役。", 0);
        return switch (args[0]) {
            case "hunt" -> HuntLobby.click(player, arg, more);
            case "rainport_result" -> {
                if (!RainportLobby.selected(server) || !RainportLobby.installed(server.getCommands().getDispatcher()))
                    yield LobbyMaps.reply(source, "当前未选择雨夜临港。", 0);
                player.closeContainer();
                yield run(source, "rainport result");
            }
            case "page" -> page(player, arg, more);
            case "picker" -> openPicker(player, arg);
            case "pve_map" -> choosePveMap(player, arg, more);
            case PveCatalog.TERMINAL, PveCatalog.ICE -> {
                var reason = PveCatalog.blocked(player, args[0]);
                if (reason != null) yield LobbyMaps.reply(source, reason, 0);
                // Replacing the current menu synchronously closes it. A preview must
                // neither apply a pending mode nor queue a member on its own.
                if (!OPENING_RAID.add(player)) yield 0;
                try {
                    int result = PveCatalog.TERMINAL.equals(args[0])
                            ? openTerminalLobby(server.getCommands().getDispatcher(), source, player::sendSystemMessage)
                            : openRaidLobby(server.getCommands().getDispatcher(), source, player::sendSystemMessage);
                    if (result != 0) {
                    discardSelection(player);
                    LobbyPickerAccess.forget(player);
                }
                    yield result;
                } finally {
                    OPENING_RAID.remove(player);
                }
            }
            case "history" -> arg.isEmpty() ? run(source, "cs2history")
                    : participants(server).stream().anyMatch(p -> p.getScoreboardName().equals(arg))
                            ? run(source.withPermission(2), "cs2history player " + arg) : 0;
            case "ready" -> {
                if (HuntLobby.selected(server)) yield 0;
                if (!idle(server) || rainportActive(server)) yield LobbyMaps.reply(source, "比赛进行中", 0);
                var current = seat(player);
                if (current != null && current.ready) {
                    seats(server).put(player.getUUID(), new Seat(current.side, false));
                    yield open(player);
                }
                var blocked = PveCatalog.blocked(player, "lobby");
                if (blocked != null) yield LobbyMaps.reply(source, blocked, 0);
                int side = side(player);
                if (side == 0) yield LobbyMaps.reply(source, "你没有队伍", 0);
                String reason = rejection(player, mode(server));
                if (reason != null) yield LobbyMaps.reply(source, "无法准备 · " + reason, 0);
                seats(server).put(player.getUUID(), new Seat(side, true));
                yield open(player);
            }
            case "team" -> HuntLobby.selected(server) ? 0 : chooseTeam(player, rawPage(arg));
            case "start" -> start(source);
            case "mode", "submode", "map" -> select(player, args[0], arg, more);
            case "difficulty" -> selectDifficulty(player, arg);
            case "bot" -> HuntLobby.selected(server) ? 0 : bot(player, arg, more);
            case "mapedit" -> LobbyMapEditor.click(player, arg, more);
            case "rule" -> LobbyRules.click(player, arg, more);
            default -> 0;
        };
    }

    private static <S> String raidUnavailable(CommandDispatcher<S> dispatcher) {
        var raid = dispatcher.getRoot().getChild("cs2raid");
        if (raid == null) return "破冰船暂未开放，请联系管理员。";
        if (raid.getChild("lobby") == null || raid.getChild("lobby").getCommand() == null)
            return "破冰船大厅需要升级 cs2ai。";
        return null;
    }

    static <S> int openRaidLobby(CommandDispatcher<S> dispatcher, S source, Consumer<Component> feedback) {
        var unavailable = raidUnavailable(dispatcher);
        if (unavailable != null) {
            feedback.accept(Component.literal(unavailable));
            return 0;
        }
        return openCampaignLobby(dispatcher, source, feedback, "cs2raid lobby");
    }

    static <S> int openTerminalLobby(CommandDispatcher<S> dispatcher, S source, Consumer<Component> feedback) {
        var root = dispatcher.getRoot().getChild("cs2terminal");
        if (root == null || root.getChild("lobby") == null || root.getChild("lobby").getCommand() == null) {
            feedback.accept(Component.literal("终点站暂未开放"));
            return 0;
        }
        return openCampaignLobby(dispatcher, source, feedback, "cs2terminal lobby");
    }

    private static <S> int openCampaignLobby(CommandDispatcher<S> dispatcher, S source,
                                            Consumer<Component> feedback, String command) {
        try {
            return dispatcher.execute(command, source);
        } catch (CommandSyntaxException error) {
            feedback.accept(Component.literal(error.getRawMessage().getString()));
            return 0;
        }
    }

    private static int openPicker(ServerPlayer player, String page) {
        var server = player.server;
        if (!page.equals("modes") && !PveCatalog.catalog(page) && !idle(server)) return LobbyMaps.reply(player.createCommandSourceStack(), "比赛已开始，无法更换选择", 0);
        var selection = displayedSelection(player);
        var options = new ArrayList<LobbyPickerAccess.Option>();
        String title;
        if (PveCatalog.catalog(page) || !PveCatalog.listMode(page).isEmpty()
                || selection.mode() == Mode.PVE && (page.equals("submodes") || page.equals("maps"))) {
            return LobbyPickerAccess.open(player, "合作 PvE", PveCatalog.search(player));
        }
        switch (page) {
            case "modes" -> {
                title = "选择模式";
                options.addAll(modeOptions(selection.mode(), liveModes(player)));
                options.addAll(PveCatalog.search(player));
            }
            case "submodes" -> {
                title = "选择子模式";
                for (String mode : selection.mode().submodes)
                    options.add(new LobbyPickerAccess.Option(submodeName(mode), "submode " + mode, selection.submode().equals(mode)));
            }
            case "maps" -> {
                title = "选择地图";
                var entries = HuntLobby.choices(server).entrySet().stream()
                        .filter(entry -> mapMatches(entry.getValue(), selection.mode(), selection.submode()))
                        .sorted(Map.Entry.comparingByKey()).toList();
                for (int i = 0; i < entries.size(); i++) {
                    var entry = entries.get(i);
                    options.add(new LobbyPickerAccess.Option(entry.getValue().name(),
                            "map " + entry.getKey() + " " + i / 28, selection.map().equals(entry.getKey())));
                }
            }
            case "bot_custom" -> {
                title = "选择 Bot 自定义难度";
                var authoring = server.getCommandStorage().get(AI_AUTHORING);
                for (String name : authoring.getCompound("difficulties").getAllKeys().stream().sorted().toList()) {
                    String key = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(name.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    options.add(new LobbyPickerAccess.Option(name, "bot global_custom " + key, authoring.getString("lobby_difficulty").equals(name)));
                }
            }
            default -> { return 0; }
        }
        if (options.isEmpty()) return LobbyMaps.reply(player.createCommandSourceStack(), "没有可搜索的选项", 0);
        return LobbyPickerAccess.open(player, title, options);
    }

    private static int bot(ServerPlayer player, String action, String id) {
        var server = player.server;
        var source = player.createCommandSourceStack();
        boolean deathmatch = state(server) == 8;
        if ("add".equals(action)) {
            int side;
            try { side = Integer.parseInt(id); } catch (NumberFormatException error) { return 0; }
            var entry = LobbyBots.add(server, side);
            if (entry == null) return LobbyMaps.reply(source, "Bot 已达上限", 0);
            if (deathmatch && executeLobbyCommand(source.withPermission(2),
                    "cs2dm bot_join " + entry.side() + " " + entry.id() + " " + entry.name()) == 0) {
                LobbyBots.remove(server, entry.id());
                return LobbyMaps.reply(source, "本场无法添加 Bot", 0);
            }
            return page(player, "team", "");
        }
        if ("global_custom".equals(action)) {
            if (!idle(server)) return LobbyMaps.reply(source, "比赛已开始，无法更换全局难度", 0);
            try {
                String key = new String(java.util.Base64.getUrlDecoder().decode(id), java.nio.charset.StandardCharsets.UTF_8);
                var authoring = server.getCommandStorage().get(AI_AUTHORING).copy();
                if (!authoring.getCompound("difficulties").contains(key)) return 0;
                authoring.putString("lobby_difficulty", key);
                server.getCommandStorage().set(AI_AUTHORING, authoring);
                return page(player, "bot_custom", "");
            } catch (IllegalArgumentException malformed) { return 0; }
        }
        if ("global".equals(action)) {
            int value = rawPage(id);
            if (value < 1 || value > 4 || LobbyBots.list(server).isEmpty()) return 0;
            LobbyBots.setGlobalDifficulty(server, value);
            var authoring = server.getCommandStorage().get(AI_AUTHORING).copy();
            if (authoring.contains("lobby_difficulty")) {
                authoring.remove("lobby_difficulty");
                server.getCommandStorage().set(AI_AUTHORING, authoring);
            }
            return page(player, "bot_global", "");
        }
        if ("difficulty".equals(action)) {
            String[] parts = id.split(" ", 2);
            if (parts.length != 2 || !parts[1].matches("[0-4]")) return 0;
            java.util.UUID uuid;
            try { uuid = java.util.UUID.fromString(parts[0]); } catch (IllegalArgumentException error) { return 0; }
            if (!LobbyBots.setDifficulty(server, uuid, Integer.parseInt(parts[1]))) return page(player, "team", "");
            return page(player, "bot_detail", parts[0]);
        }
        if ("remove".equals(action)) {
            java.util.UUID uuid;
            try { uuid = java.util.UUID.fromString(id); } catch (IllegalArgumentException error) { return 0; }
            if (deathmatch && executeLobbyCommand(source.withPermission(2), "cs2dm bot_remove " + uuid) == 0) {
                return LobbyMaps.reply(source, "该 Bot 已不在当前对局", 0);
            }
            LobbyBots.remove(server, uuid);
            return page(player, "team", "");
        }
        return 0;
    }

    private static Selection currentSelection(MinecraftServer server) {
        return new Selection(mode(server), submode(server), configuration(server).getString("map"));
    }

    private static Selection displayedSelection(ServerPlayer player) {
        var pending = SELECTIONS.get(player);
        return pending == null ? currentSelection(player.server) : pending.choice();
    }

    static Mode displayedMode(ServerPlayer player) { return displayedSelection(player).mode(); }

    private static int selectDifficulty(ServerPlayer player, String raw) {
        var server = player.server;
        var source = player.createCommandSourceStack();
        var conflict = PveCatalog.blocked(player, submode(server));
        if (conflict != null) return LobbyMaps.reply(source, conflict, 0);
        if (!idle(server) || RainportLobby.active(server)) return LobbyMaps.reply(source, "比赛已开始，无法更换难度", 0);
        if (mode(server) != Mode.PVE || "expedition".equals(submode(server))) return page(player, "home", "");
        if ("weekly".equals(submode(server))) {
            LobbyMaps.reply(source, "每周挑战固定锁定为困难难度。", 0);
            return page(player, "difficulty", "");
        }
        String normalized = raw == null ? "" : raw.trim().toLowerCase(java.util.Locale.ROOT);
        if (!CHALLENGE_DIFFICULTIES.contains(normalized)) return 0;
        if (HuntLobby.selected(server) && HuntLobby.view(server).locked())
            return LobbyMaps.reply(source, "猎场组队期间难度已锁定，请先清空小队。", 0);
        if (!normalized.equals(challengeDifficulty(server))) {
            var config = configuration(server).copy();
            config.putString("challenge_difficulty", normalized);
            save(server, config);
            resetReady(server, "挑战难度已切换为 " + difficultyName(normalized));
        }
        return page(player, "difficulty", "");
    }

    private static int choosePveMap(ServerPlayer player, String sub, String key) {
        var source = player.createCommandSourceStack();
        var server = player.server;
        if (!Mode.PVE.submodes.contains(sub) || key.isBlank()) return 0;
        var reason = PveCatalog.blocked(player, sub);
        if (reason != null) return LobbyMaps.reply(source, reason, 0);
        if (!idle(server) || RainportLobby.active(server)) return LobbyMaps.reply(source, "对局进行中，暂时不能换图", 0);
        var before = currentSelection(server);
        var pending = SELECTIONS.get(player);
        if (pending != null && !pending.before().equals(before)) {
            discardSelection(player);
            return LobbyMaps.reply(source, "大厅选择已变化，请重新选图", 0);
        }
        var map = HuntLobby.choices(server).get(key);
        if (map == null || !mapMatches(map, Mode.PVE, sub))
            return LobbyMaps.reply(source, "地图暂不可用，请重新选择", 0);
        var choice = new Selection(Mode.PVE, sub, key);
        discardSelection(player);
        if (!choice.equals(before)) {
            SELECTIONS.put(player, new PendingSelection(before, choice));
            commitSelection(player);
            if (!currentSelection(server).equals(choice)) return 0;
        }
        return page(player, "home", "");
    }

    private static int select(ServerPlayer player, String action, String arg, String pageIndex) {
        var server = player.server;
        var source = player.createCommandSourceStack();
        if ("mode".equals(action) && Mode.PVE.id.equals(arg)) return page(player, PveCatalog.ROOT, "");
        if ("submode".equals(action) && displayedMode(player) == Mode.PVE && Mode.PVE.submodes.contains(arg))
            return page(player, PveCatalog.pageFor(arg, ""), "");
        if ("map".equals(action) && displayedMode(player) == Mode.PVE)
            return choosePveMap(player, displayedSelection(player).submode(), arg);
        var reason = PveCatalog.blocked(player, "lobby");
        if (reason != null) return LobbyMaps.reply(source, reason, 0);
        if (!idle(server)) return LobbyMaps.reply(source, "比赛已开始，无法更换选择", 0);
        var before = currentSelection(server);
        var pending = SELECTIONS.get(player);
        if (pending != null && !pending.before().equals(before)) {
            SELECTIONS.remove(player);
            return LobbyMaps.reply(source, "大厅选择已被其他玩家更新，请重新选择", 0);
        }
        var choice = pending == null ? before : pending.choice();
        var maps = HuntLobby.choices(server);
        String page;
        switch (action) {
            case "mode" -> {
                Mode next = Mode.byId(arg);
                if (next == null) return 0;
                if (next != choice.mode()) choice = next == before.mode() ? before : new Selection(next, "standard", "");
                page = "modes";
            }
            case "submode" -> {
                if (!choice.mode().submodes.contains(arg)) return 0;
                String key = choice.map().isEmpty() && before.mode() == choice.mode() ? before.map() : choice.map();
                var map = maps.get(key);
                choice = new Selection(choice.mode(), arg, map != null && mapMatches(map, choice.mode(), arg) ? key : "");
                if (HuntLobby.MODE.equals(arg)) {
                    choice = new Selection(choice.mode(), arg, HuntLobby.KEY);
                    page = "maps";
                } else page = "submodes";
            }
            default -> {
                var map = maps.get(arg);
                if (map == null || !mapMatches(map, choice.mode(), choice.submode())) return 0;
                choice = new Selection(choice.mode(), choice.submode(), arg);
                page = "maps";
            }
        }
        if (choice.equals(before)) SELECTIONS.remove(player);
        else SELECTIONS.put(player, new PendingSelection(before, choice));
        return page(player, page, pageIndex);
    }

    static void discardSelection(ServerPlayer player) {
        SELECTIONS.remove(player);
    }

    static void commitSelection(ServerPlayer player) {
        if (OPENING_RAID.contains(player)) return;
        var pending = SELECTIONS.remove(player);
        if (pending == null) return;
        var blocked = PveCatalog.blocked(player, pending.choice().submode());
        if (blocked != null) {
            LobbyMaps.reply(player.createCommandSourceStack(), blocked, 0);
            return;
        }
        var server = player.server;
        var source = player.createCommandSourceStack();
        if (!idle(server) || RainportLobby.active(server) || !pending.before().equals(currentSelection(server))) {
            LobbyMaps.reply(source, "大厅状态已变化，本次选择未应用", 0);
            return;
        }
        var before = pending.before();
        var choice = pending.choice();
        if (HuntLobby.MODE.equals(before.submode()) && HuntLobby.KEY.equals(before.map())
                && !HuntLobby.MODE.equals(choice.submode())) {
            var view = HuntLobby.view(server);
            if (!view.other() && view.locked()) {
                LobbyMaps.reply(source, "猎场已组队或正在进行，请先退队或结束本局。", 0);
                return;
            }
        }
        if (HuntLobby.MODE.equals(choice.submode())) {
            String problem = HuntLobby.view(server).problem();
            if (rainportActive(server)) problem = "请先结束雨港战役。";
            if (!problem.isEmpty()) {
                LobbyMaps.reply(source, problem, 0);
                return;
            }
        }
        var map = HuntLobby.choices(server).get(choice.map());
        if (!choice.map().isEmpty() && (map == null || !mapMatches(map, choice.mode(), choice.submode()))) {
            LobbyMaps.reply(source, "所选地图已变更，本次选择未应用", 0);
            return;
        }
        var config = configuration(server).copy();
        config.putString("mode", choice.mode().id);
        config.putString("submode", choice.submode());
        if (choice.map().isEmpty()) config.remove("map");
        else config.putString("map", choice.map());
        if (choice.mode() != before.mode()) {
            for (var online : server.getPlayerList().getPlayers()) {
                if (RaidSeat.active(online)) continue;
                if (deathmatchSeat(online)) {
                    if (!leaveDeathmatch(online)) {
                        LobbyMaps.reply(source, online.getScoreboardName() + " 尚未退出死斗，未切换模式。", 0);
                        return;
                    }
                } else if (bombTeam(teamName(online))) {
                    run(online.createCommandSourceStack().withPermission(2), "function cs2:join/leave");
                }
            }
            LobbyAdmission.clearBombWaiting(server.getScoreboard());
            seats(server).clear();
            server.getPlayerList().broadcastSystemMessage(
                    Component.literal("模式已切换，所有人的阵营与准备状态已重置。").withStyle(ChatFormatting.YELLOW), false);
        } else if (HuntLobby.MODE.equals(choice.submode()) != HuntLobby.MODE.equals(before.submode())) {
            // Hunt keeps its own party. A previous campaign seat must not reappear after switching back.
            seats(server).clear();
            server.getPlayerList().broadcastSystemMessage(Component.literal("猎场单独组队，请重新加入队伍。")
                    .withStyle(ChatFormatting.YELLOW), false);
        } else {
            resetReady(server, choice.submode().equals(before.submode()) ? "地图已更换" : "子模式已切换");
        }
        save(server, config);
    }

    static void resetReady(MinecraftServer server) {
        seats(server).replaceAll((uuid, seat) -> new Seat(seat.side, false));
    }

    static void resetReady(MinecraftServer server, String reason) {
        resetReady(server);
        server.getPlayerList().broadcastSystemMessage(
                Component.literal(reason + "，所有人的准备状态已重置。").withStyle(ChatFormatting.YELLOW), false);
    }

    private static int chooseTeam(ServerPlayer player, int side) {
        var source = player.createCommandSourceStack();
        var blocked = PveCatalog.blocked(player, "lobby");
        if (blocked != null && side != 0) return LobbyMaps.reply(source, blocked, 0);
        if (RaidSeat.active(player)) return LobbyMaps.reply(source, raidLeaveHint(player), 0);
        var server = player.server;
        var mode = mode(server);
        boolean inLobby = idle(server);
        int phase = state(server);
        if (side < 0 || side > (mode.hasSides() || mode == Mode.SOLO_DM ? 2 : 1)) return 0;
        if (inLobby && side != 0 && rainportActive(server))
            return LobbyMaps.reply(source, "雨港战役进行中，请等待本局结束", 0);
        if (inLobby && side != 0 && RainportLobby.selected(server)) {
            // Reject before dropping another seat or taking the player out of spectator mode.
            String problem = RainportLobby.clientProblem(player);
            if (problem != null) return LobbyMaps.reply(source, problem, 0);
        }
        if (inLobby && side != 0 && mode == Mode.PVE && rosterSide(player) == 0 && roster(server).size() >= 4)
            return LobbyMaps.reply(source, "挑战队伍已满，最多 4 人", 0);
        if (side == 0) {
            String currentTeam = teamName(player);
            if (deathmatchSeat(player)) {
                if (!leaveDeathmatch(player)) return 0;
            } else if (bombTeam(currentTeam) || "cs2_cast".equals(currentTeam) || score(player, "cs2_team") > 0
                    || score(player, "cs2_pve") == 1
                    || score(player, "cs2_inmatch") == 1 || score(player, "cs2_queued_team") > 0) {
                run(quiet(source), "function cs2:join/leave");
            }
            clearStaleJoinScores(player, inLobby || score(player, "cs2_inmatch") == 0, true);
            forget(player);
            return page(player, "team", "");
        }
        if (!inLobby && (phase == 9 || (phase == 8 && !mode.deathmatch()) || (phase < 8 && mode != Mode.BOMB))) {
            return LobbyMaps.reply(source, "当前对局不支持从该模式加入", 0);
        }
        var counts = server.getScoreboard().getObjective("cs2_counts");
        var solo = counts == null ? null : server.getScoreboard().getPlayerScoreInfo(ScoreHolder.forNameOnly("#solo"), counts);
        boolean training = mode == Mode.BOMB && !inLobby && solo != null && solo.value() >= 1 && solo.value() <= 2;
        if (mode == Mode.BOMB && !inLobby && !training && !canQueueBomb(player, side)) {
            return LobbyMaps.reply(source, "该阵营人数较多，请选择另一阵营", 0);
        }
        String team = teamName(player);
        boolean wasCaster = team.equals("cs2_cast");
        if (wasCaster || (inLobby && mode != Mode.BOMB && bombTeam(team))) {
            run(quiet(source), "function cs2:join/leave");
            if (team.equals(teamName(player))) return LobbyMaps.reply(source, "退出原队伍失败，仍保留原身份", 0);
            if (wasCaster) {
                player.setGameMode(net.minecraft.world.level.GameType.ADVENTURE);
                source = player.createCommandSourceStack();
            }
        } else if (inLobby && ((!mode.deathmatch() && deathmatchSeat(player))
                || (mode.deathmatch() && team.startsWith("cs2dm_s_")))) {
            if (!leaveDeathmatch(player)) return 0;
        }
        if (inLobby) {
            clearStaleJoinScores(player, true, !mode.deathmatch());
        }
        if (mode == Mode.BOMB) {
            String suffix = side == 1 ? "t" : "ct";
            String command = inLobby || training ? "function cs2:join/" + suffix : "function cs2:join/lobby_queue_" + suffix;
            run(quiet(source), command);
            boolean joined = inLobby || training ? side(player) == side : score(player, "cs2_queued_team") == side;
            if (training) joined &= score(player, "cs2_inmatch") == 1;
            if (!joined) return restoreCasterOnFailedJoin(player, wasCaster);
            if (!inLobby) return page(player, "team", "");
        } else if (mode.deathmatch()) {
            if (executeLobbyCommand(source.withPermission(2), "cs2dm lobby_join " + side) == 0) {
                return restoreCasterOnFailedJoin(player, wasCaster);
            }
            if (!inLobby) return page(player, "team", "");
        }
        seats(server).put(player.getUUID(), new Seat(side, false));
        return page(player, "team", "");
    }

    /** 静默执行：隐藏函数运行与返回值反馈，只保留函数内部的 tellraw。 */
    private static CommandSourceStack quiet(CommandSourceStack source) {
        return source.withPermission(2).withSuppressedOutput();
    }

    private static int restoreCasterOnFailedJoin(ServerPlayer player, boolean wasCaster) {
        if (wasCaster) {
            var source = player.createCommandSourceStack();
            run(quiet(source), "function cs2:join/cast");
            if (teamName(player).equals("cs2_cast")) LobbyMaps.reply(source, "未加入阵营，已恢复解说身份", 0);
            else LobbyMaps.reply(source, "未加入阵营，恢复解说身份也失败", 0);
        } else LobbyMaps.reply(player.createCommandSourceStack(), "加入失败，请检查队伍和观战状态，或重新登录后再试。", 0);
        return 0;
    }

    private static boolean canQueueBomb(ServerPlayer player, int desiredSide) {
        if (side(player) == desiredSide || score(player, "cs2_queued_team") == desiredSide) return true;
        int same = 0;
        int other = 0;
        for (var online : player.server.getPlayerList().getPlayers()) {
            if (online == player || RaidSeat.active(online)) continue;
            int queued = score(online, "cs2_queued_team");
            int side = queued > 0 ? queued : side(online);
            if (side == desiredSide) same++;
            else if (side > 0) other++;
        }
        return same <= other;
    }

    static int executeLobbyCommand(CommandSourceStack source, String command) {
        try {
            return source.getServer().getCommands().getDispatcher().execute(command, source);
        } catch (CommandSyntaxException error) {
            return LobbyMaps.reply(source, error.getRawMessage().getString(), 0);
        }
    }

    private static int checkExistingStart(CommandSourceStack source, Mode wanted) {
        String selected = submode(source.getServer());
        return checkExistingStart(source, wanted, wanted == Mode.PVE ? plainChallengeMode(selected) : selected);
    }

    static String plainChallengeMode(String selected) {
        return "expedition".equals(selected) ? "expedition" : "standard";
    }

    private static int checkExistingStart(CommandSourceStack source, Mode wanted, String requested) {
        var config = configuration(source.getServer());
        if (!LobbyAdmission.configured(config)) {
            if (wanted != Mode.BOMB) return 1;
            if (!idle(source.getServer())) return LobbyMaps.reply(source, "请先结束当前比赛", 0);
            var roster = participants(source.getServer());
            if (roster.stream().noneMatch(player -> side(player) == 1)
                    || roster.stream().noneMatch(player -> side(player) == 2)) {
                return LobbyMaps.reply(source, "爆破双方各需 1 人，单边练习请选择训练", 0);
            }
            return 1;
        }
        if (mode(source.getServer()) != wanted) return LobbyMaps.reply(source, "所选模式与开赛指令不一致", 0);
        if (!wanted.submodes.contains(requested)) return LobbyMaps.reply(source, "子模式无效", 0);
        if (HuntLobby.selected(source.getServer()) || HuntLobby.MODE.equals(requested)
                || HuntLobby.KEY.equals(config.getString("map")))
            return LobbyMaps.reply(source, "僵尸猎场请从大厅出发，不能使用挑战开赛指令。", 0);
        if (RainportLobby.KEY.equals(config.getString("map")))
            return LobbyMaps.reply(source, "雨夜临港请从大厅开赛，不能使用旧挑战指令。", 0);
        if (checkSeats(source) == 0) return 0;
        String key = config.getString("map");
        var entry = LobbyMaps.all(source.getServer()).get(key);
        var scoped = LobbyMaps.forMode(entry, wanted, requested);
        String issue = LobbyMaps.issue(source.getServer(), scoped);
        if (!issue.isEmpty()) return LobbyMaps.reply(source, issue, 0);
        if (!mapMatches(entry, wanted, requested)) {
            return LobbyMaps.reply(source, "地图与当前模式不匹配", 0);
        }
        // Both the lobby button and direct challenge commands pass through this gate.
        LobbyMaps.activate(source.getServer(), key, scoped);
        if (wanted == Mode.BOMB) {
            LobbyRules.apply(source.getServer(), true);
        } else if (wanted == Mode.TEAM_DM || wanted == Mode.SOLO_DM) {
            var server = source.getServer();
            var cfg = server.getScoreboard().getObjective("cs2_cfg");
            if (cfg != null) server.getScoreboard().getOrCreatePlayerScore(ScoreHolder.forNameOnly("infinite_dm"), cfg)
                    .set(wanted == Mode.TEAM_DM && submode(server).equals("infinite_he") ? 1 : 0);
            LobbyRules.applyDeathmatch(server);
        }
        return 1;
    }

    private static String rejection(ServerPlayer player, Mode mode) {
        if (RaidSeat.active(player)) return raidLeaveHint(player);
        if (RainportLobby.ownsInventory(player)) return "请先退出雨港战役";
        if (mode == Mode.PVE && RainportLobby.selected(player.server)) {
            String error = RainportLobby.rejection(player);
            if (error != null || player.server.getCommands().getDispatcher().getRoot().getChild("cs2challenge") == null)
                return error;
            // Existing challenge entry checks also detect unreturned inventories.
        }
        // 入场资格只通过固定的只读查询获取。
        return LobbyAdmission.rejection(player.server.getCommands().getDispatcher(),
                quiet(player.createCommandSourceStack()), mode);
    }

    private static String seatRejection(ServerPlayer player, Mode mode) {
        String reason = rejection(player, mode);
        if (reason != null) return reason;
        var seat = seat(player);
        int side = side(player);
        return side == 0 || seat != null && seat.side != side ? "队伍已变更，请重新选边或退出大厅席位。" : null;
    }

    private static int checkSeats(CommandSourceStack source) {
        var server = source.getServer();
        if (!idle(server) || rainportActive(server)) return LobbyMaps.reply(source, "请先结束当前比赛", 0);
        var players = roster(server);
        var mode = mode(server);
        if (players.isEmpty() && (mode == Mode.PVE || LobbyBots.list(server).isEmpty() && LobbyRules.botCount(server) == 0)) {
            return LobbyMaps.reply(source, "人数不足，没有玩家加入队伍", 0);
        }
        if (mode == Mode.PVE && players.size() > 4) return LobbyMaps.reply(source, "挑战队伍最多 4 人", 0);
        Map<ServerPlayer, String> failures = mode == Mode.BOMB ? Map.of()
                : LobbyAdmission.failures(players, player -> seatRejection(player, mode));
        failures.forEach((player, reason) -> {
            LobbyMaps.reply(source, player.getScoreboardName() + " 无法入场 · " + reason, 0);
            if (source.getEntity() != player)
                player.sendSystemMessage(Component.literal("无法入场 · " + reason).withStyle(ChatFormatting.RED));
        });
        var waiting = players.stream().filter(player -> failures.containsKey(player) || !ready(player))
                .map(ServerPlayer::getScoreboardName).toList();
        if (!waiting.isEmpty()) {
            notifyUnready(source, players, waiting);
            return 0;
        }
        boolean training = mode == Mode.BOMB && submode(server).equals(TRAINING);
        return mode.hasSides() && !training ? checkSides(source, players) : 1;
    }

    private static void notifyUnready(CommandSourceStack source, List<ServerPlayer> players, List<String> waiting) {
        var server = source.getServer();
        int tick = server.getTickCount();
        var last = LAST_READY_NOTICE.get(server);
        if (last != null && tick - last < READY_NOTICE_COOLDOWN_TICKS) return;
        LAST_READY_NOTICE.put(server, tick);

        var message = Component.literal("暂未开赛 · 已准备 " + (players.size() - waiting.size()) + "/" + players.size()
                + " · 未准备 " + String.join("、", waiting)).withStyle(ChatFormatting.YELLOW);
        var audience = new HashSet<>(players);
        for (var player : server.getPlayerList().getPlayers()) {
            var team = player.getTeam();
            if (player.isSpectator() || (team != null && "cs2_cast".equals(team.getName()))) audience.add(player);
        }
        for (var player : audience) player.sendSystemMessage(message);
        if (!audience.contains(source.getEntity())) source.sendFailure(message);
    }

    private static int botCount(MinecraftServer server, int side) {
        return (int) LobbyBots.list(server).stream().filter(bot -> bot.side() == side).count();
    }

    private static int checkSides(CommandSourceStack source, List<ServerPlayer> players) {
        String issue = sidesIssue(source.getServer(), players);
        return issue.isEmpty() ? 1 : LobbyMaps.reply(source, issue, 0);
    }

    private static String sidesIssue(MinecraftServer server, List<ServerPlayer> players) {
        boolean teamDeathmatch = mode(server) == Mode.TEAM_DM;
        boolean usesBots = !teamDeathmatch || !submode(server).equals("infinite_he");
        long t = players.stream().filter(player -> side(player) == 1).count() + (usesBots ? botCount(server, 1) : 0);
        long ct = players.stream().filter(player -> side(player) == 2).count() + (usesBots ? botCount(server, 2) : 0);
        int bots = usesBots ? LobbyRules.botCount(server) : 0;
        if (teamDeathmatch) {
            return (t == 0 || ct == 0) && bots < (t == 0 && ct == 0 ? 2 : 1)
                    ? "双方至少各需一名参战者" : "";
        }
        if ((t == 0 || ct == 0) && bots == 0) return "双方至少各需一名参战者";
        if (Math.abs(t - ct) > bots + 1) return "双方人数不平衡 · T " + t + " / CT " + ct;
        return "";
    }

    static boolean rainportRosterUnchanged(MinecraftServer server, List<ServerPlayer> players, String difficulty) {
        return idle(server) && RainportLobby.selected(server) && challengeDifficulty(server).equals(difficulty)
                && roster(server).equals(players) && players.stream().allMatch(LobbyMenu::ready);
    }

    private static int start(CommandSourceStack source) {
        if (source.getEntity() instanceof ServerPlayer owner && RainportLobby.ownsInventory(owner))
            return LobbyMaps.reply(source, "请先退出雨港战役。", 0);
        if (source.getEntity() instanceof ServerPlayer actor && RaidSeat.active(actor))
            return LobbyMaps.reply(source, raidLeaveHint(actor), 0);
        var server = source.getServer();
        var mode = mode(server);
        if (HuntLobby.selected(server)) return HuntLobby.startHunt(source);
        if (!source.hasPermission(2) && (!(source.getEntity() instanceof ServerPlayer player)
                || !onlinePlayer(player) || !player.isAlive() || player.isSpectator()
                || player.getTags().contains("cs2_hunt_member") || !ready(player)
                || !roster(server).contains(player)))
            return LobbyMaps.reply(source, "请先加入本局队伍并准备，观战者不能发起开赛。", 0);
        if (checkSeats(source) == 0) return 0;
        // Only dispatch the selected, fixed start command. Never grant access to arbitrary
        // commands, raw user arguments, the administrative entry points or their suggestions.
        var launch = source.withPermission(2);
        if (mode != Mode.BOMB) {
            // 模式端会调用 check_start 统一激活地图，使用同一批席位完成开赛。
            try {
                String diff = mode == Mode.PVE
                        ? effectiveChallengeDifficulty(submode(server), challengeDifficulty(server))
                        : "normal";
                boolean port = RainportLobby.selected(server);
                if (!port && RainportLobby.KEY.equals(configuration(server).getString("map")))
                    return LobbyMaps.reply(source, "请重新选择波次战役地图。", 0);
                int result = port ? RainportLobby.start(launch, roster(server), diff)
                        : LobbyAdmission.launch(server.getCommands().getDispatcher(), launch, mode, submode(server), diff);
                if (result > 0 && source.getEntity() instanceof ServerPlayer player
                        && player.containerMenu instanceof ShopMenu shop && shop.displays(PAGE)) player.closeContainer();
                return result;
            } catch (CommandSyntaxException error) {
                return LobbyMaps.reply(source, error.getRawMessage().getString(), 0);
            }
        }
        String key = configuration(server).getString("map");
        var map = LobbyMaps.all(server).get(key);
        var scoped = LobbyMaps.forMode(map, mode, submode(server));
        String issue = LobbyMaps.issue(server, scoped);
        if (!issue.isEmpty()) return LobbyMaps.reply(source, issue, 0);
        if (!mapMatches(map, mode, submode(server))) {
            return LobbyMaps.reply(source, "地图与当前模式不匹配", 0);
        }
        var board = server.getScoreboard();
        var cfg = board.getObjective("cs2_cfg");
        if (cfg != null) board.getOrCreatePlayerScore(ScoreHolder.forNameOnly("infinite_dm"), cfg).set(0);
        var side = board.getObjective("cs2_lobby_side");
        if (side != null) {
            for (var player : server.getPlayerList().getPlayers()) {
                board.getOrCreatePlayerScore(player, side).set(0);
            }
        }
        if (source.getEntity() instanceof ServerPlayer player && player.containerMenu instanceof ShopMenu menu
                && menu.displays(PAGE)) {
            discardSelection(player);
            player.closeContainer();
        }
        if (mode(server) != Mode.BOMB || !key.equals(configuration(server).getString("map")) || !idle(server)) return 0;
        return run(launch, mode.start);
    }

    static int run(CommandSourceStack source, String command) {
        var actual = command.startsWith("function ") || command.contains(" function ")
                ? source.withSuppressedOutput() : source;
        source.getServer().getCommands().performPrefixedCommand(actual, command);
        return 1;
    }

    static int show(ServerPlayer player, String page) {
        return page(player, page, "");
    }

    static int show(ServerPlayer player, String page, String argument) {
        return page(player, page, argument);
    }

    static void protect(net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer victim)
                || !(event.getSource().getEntity() instanceof ServerPlayer attacker) || attacker == victim
                || state(victim.server) != 5 || side(victim) == 0 || side(attacker) == 0) return;
        var board = victim.getScoreboard();
        var objective = board.getObjective("cs2_cfg");
        if (objective == null) return;
        var rule = board.getPlayerScoreInfo(ScoreHolder.forNameOnly(side(victim) == side(attacker) ? "end_friendly" : "end_enemy"), objective);
        var match = board.getObjective("cs2_inmatch");
        if (match == null) return;
        var victimMatch = board.getPlayerScoreInfo(victim, match);
        var attackerMatch = board.getPlayerScoreInfo(attacker, match);
        if (rule != null && rule.value() == 0 && victimMatch != null && victimMatch.value() == 1
                && attackerMatch != null && attackerMatch.value() == 1) event.setCanceled(true);
    }

    static void forget(ServerPlayer player) {
        var players = SEATS.get(player.server);
        if (players != null) players.remove(player.getUUID());
    }
}
