package com.sandrone.cs2shop;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

import static com.sandrone.cs2shop.LobbyMenu.*;

/** Read-only browsing. Only choosing an actual map may change the shared lobby. */
final class PveCatalog {
    static final String ROOT = "pve", EXTRACTION = "pve_extraction", STORY = "pve_story", WAVES = "pve_waves";
    static final String ICE = "icebreaker", TERMINAL = "terminal";
    private static final String LIST = "pve_maps_";
    private static final List<String> WAVE_TYPES = List.of("standard", "campaign", "endless", "weekly");

    private PveCatalog() {}

    record Entry(int slot, Item icon, String name, String action, String detail, String status, boolean selected) {
        ShopDefinition.ShopEntry card() {
            return modeIcon(slot, icon, selected, name, action, detail, status);
        }
        LobbyPickerAccess.Option option() {
            return new LobbyPickerAccess.Option(name, action, selected, status, List.of(detail, status));
        }
    }

    static boolean catalog(String page) {
        return ROOT.equals(page) || EXTRACTION.equals(page) || STORY.equals(page) || WAVES.equals(page);
    }

    static String listMode(String page) {
        if (!page.startsWith(LIST)) return "";
        String mode = page.substring(LIST.length());
        return WAVE_TYPES.contains(mode) || "expedition".equals(mode) ? mode : "";
    }

    static String pageFor(String sub, String map) {
        if (HuntLobby.MODE.equals(sub) || RainportLobby.KEY.equals(map)) return STORY;
        return "expedition".equals(sub) || WAVE_TYPES.contains(sub) ? LIST + sub : ROOT;
    }

    static String parent(String page) {
        if (ROOT.equals(page)) return "modes";
        if (catalog(page) || "expedition".equals(listMode(page))) return ROOT;
        return !listMode(page).isEmpty() ? WAVES : "home";
    }

    static String title(String page) {
        return switch (page) {
            case EXTRACTION -> "战术撤离";
            case STORY -> "推进战役 / 僵尸猎场";
            case WAVES -> "波次挑战";
            default -> "合作 PvE";
        };
    }

    static boolean ordinaryMap(String key, LobbyMaps.MapEntry map, String sub) {
        return !HuntLobby.KEY.equals(key) && !RainportLobby.KEY.equals(key)
                && mapMatches(map, Mode.PVE, sub);
    }

    static List<Entry> categories() {
        return List.of(
                new Entry(19, Items.NETHER_STAR, title(EXTRACTION), "page " + EXTRACTION,
                        "破冰船 · 终点站", "高难配装 · 小队撤离", false),
                new Entry(21, Items.LODESTONE, title(STORY), "page " + STORY,
                        "雨夜临港 · 0号封锁线", "多幕推进 · 首领战", false),
                new Entry(23, Items.ZOMBIE_SPAWN_EGG, title(WAVES), "page " + WAVES,
                        "潮汐实验室等波次地图", "标准 · 波次战役 · 无尽 · 每周", false),
                new Entry(25, Items.SPYGLASS, "地图探索", "page " + LIST + "expedition",
                        "探索已配置的自定义地图", "选择探索副本", false));
    }

    static List<Entry> entries(ServerPlayer player, String page) {
        var server = player.server;
        var map = configuration(server).getString("map");
        var sub = submode(server);
        boolean pve = mode(server) == Mode.PVE;
        if (EXTRACTION.equals(page)) {
            String ice = LobbyMenu.raidStatus(player);
            return List.of(
                    new Entry(20, Items.NETHER_STAR, "破冰船 · 黑狐突袭", ICE,
                            "1–4 人 · 高难配装 · 50 分钟", ice, RaidSeat.active(player) && !terminal(player)),
                    new Entry(24, Items.COMPASS, "终点站 · 港区撤离", TERMINAL,
                            "1–3 人 · 每人一张港口通行证", TerminalBridge.lobbyStatus(player), terminal(player)));
        }
        if (STORY.equals(page)) {
            var hunt = HuntLobby.view(server);
            boolean installed = RainportLobby.installed(server.getCommands().getDispatcher());
            String status = !installed ? "战役暂不可用" : RainportLobby.active(server) ? "战役进行中"
                    : RainportLobby.selected(server) ? "已选择 · " + difficultyName(challengeDifficulty(server)) : "选择后组队";
            return List.of(
                    new Entry(20, Items.LODESTONE, RainportLobby.NAME, "pve_map campaign " + RainportLobby.KEY,
                            "1–4 人 · 四幕 15 波 · 灼翼终战", status, RainportLobby.selected(server)),
                    new Entry(24, Items.RAIL, HuntLobby.NAME, "pve_map " + HuntLobby.MODE + " " + HuntLobby.KEY,
                            "1–4 人 · 五幕 · 双首领", hunt.members().size() + "/4 人 · " + hunt.status(), HuntLobby.mapped(server)));
        }
        if (WAVES.equals(page)) {
            var rows = new ArrayList<Entry>();
            for (var id : WAVE_TYPES) {
                String difficulty = effectiveChallengeDifficulty(id, challengeDifficulty(server));
                rows.add(new Entry(19 + 2 * rows.size(), submodeIcon(Mode.PVE, id), submodeName(id),
                        "page " + LIST + id, submodeDesc(Mode.PVE, id),
                        "weekly".equals(id) ? "固定困难" : difficultyName(difficulty) + " · 选图后可调整难度",
                        pve && id.equals(sub) && !RainportLobby.KEY.equals(map)));
            }
            return rows;
        }
        return categories();
    }

    static List<LobbyPickerAccess.Option> search(ServerPlayer p) {
        var options = new ArrayList<LobbyPickerAccess.Option>();
        for (var page : List.of(ROOT, EXTRACTION, STORY, WAVES))
            for (var row : entries(p, page)) options.add(row.option());
        var server = p.server;
        var maps = LobbyMaps.all(server);
        var current = configuration(server).getString("map");
        var sub = submode(server);
        boolean pve = mode(server) == Mode.PVE;
        for (var type : Mode.PVE.editableSubmodes) {
            maps.entrySet().stream().filter(e -> ordinaryMap(e.getKey(), e.getValue(), type))
                    .sorted(Map.Entry.comparingByKey()).forEach(e -> options.add(new LobbyPickerAccess.Option(
                            e.getValue().name() + " · " + submodeName(type), "pve_map " + type + " " + e.getKey(),
                            pve && type.equals(sub) && e.getKey().equals(current))));
        }
        return options;
    }

    private static boolean terminal(ServerPlayer player) {
        return player.getTags().contains("cs2_terminal_member");
    }

    // Keep browsing free. Re-check on selection and admission, including old picker callbacks.
    static String blocked(ServerPlayer player, String destination) {
        if (terminal(player) && !TERMINAL.equals(destination)) return "请先用 /cs2terminal leave 退出终点站";
        if (RaidSeat.active(player) && !terminal(player) && !ICE.equals(destination))
            return "请先用 /cs2raid leave 退出破冰船";
        if (!HuntLobby.MODE.equals(destination) && HuntLobby.occupied(player))
            return "请先用 /cs2hunt leave 退出猎场";
        if (RainportLobby.ownsInventory(player)) return "请先用 /rainport leave 退出雨港战役";
        return null;
    }
}
