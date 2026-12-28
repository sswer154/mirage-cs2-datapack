package com.sandrone.cs2shop;

import com.google.gson.JsonParser;
import com.sandrone.cs2shop.LobbyMaps.MapEntry;
import com.sandrone.cs2shop.LobbyMaps.Point;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class LobbyMapsRegression {
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static Point point(String role, int x) {
        return new Point(role, "minecraft:overworld", x, 64, 0, 0, 0);
    }

    private static void campaign() {
        var map = new MapEntry("Arena", "pve", "standard", List.of(point("player", 0), point("enemy", 1),
                point("exit", 2), point("exit", 3), point("stage3", 4), point("horde3", 5), point("relay2", 6)));
        LobbyMaps.validate("arena", map);
        check(LobbyMenu.Mode.PVE.submodes.contains("hunt") && !LobbyMenu.Mode.PVE.editableSubmodes.contains("hunt"),
                "hunt is a lobby submode, not an editable challenge scope");
        check(LobbyMenu.mapMatches(HuntLobby.MAP, LobbyMenu.Mode.PVE, "hunt")
                && !LobbyMenu.mapMatches(map, LobbyMenu.Mode.PVE, "hunt")
                && !LobbyMenu.mapMatches(HuntLobby.MAP, LobbyMenu.Mode.PVE, "campaign"), "hunt map isolation");
        check(!LobbyMaps.scopeAllowed(point("player", 0), "pve/hunt"), "no challenge points for hunt");
        var offline = new HuntLobby.View(new CompoundTag());
        check(!offline.problem().isEmpty() && !offline.locked(), "missing optional provider is not a lobby lock");
        var data = new CompoundTag();
        data.putBoolean("loaded", true);
        var view = new HuntLobby.View(data);
        check(!view.problem().isEmpty(), "unbound map");
        data.putBoolean("bound", true);
        check(view.problem().isEmpty(), "bound map");
        data.putBoolean("other", true);
        check(view.locked() && !view.problem().isEmpty(), "private arena busy");
        check(LobbyMenu.plainChallengeMode("weekly").equals("standard"), "plain start uses survival points");
        check(LobbyMenu.plainChallengeMode("expedition").equals("expedition"), "expedition routing");
        var campaign = LobbyMaps.forMode(map, LobbyMenu.Mode.PVE, "campaign");
        LobbyMaps.validate("arena", campaign);
        check(campaign.points().equals(map.points()), "campaign keeps stage, horde, relay and both exits");
        for (var mode : List.of("standard", "endless", "weekly"))
            check(LobbyMaps.forMode(map, LobbyMenu.Mode.PVE, mode).points().equals(map.points().subList(0, 2)),
                    "campaign points excluded from " + mode);
        for (String name : List.of("exit", "stage1", "stage99", "horde10", "relay100")) {
            var p = point(name, 2);
            check(LobbyMaps.campaignRole(name), "missing campaign role " + name);
            check(LobbyMaps.scopes(map, p).equals(List.of("pve/campaign")), "campaign default scope");
            check(LobbyMaps.scopeAllowed(p, "pve/campaign"), "explicit campaign scope");
            for (var scope : List.of("pve/weekly", "pve/endless", "pve/standard", "pve/expedition", "bomb/standard"))
                check(!LobbyMaps.scopeAllowed(p, scope), "unexpected campaign point in " + scope);
        }
        for (String name : List.of("exit2", "stage", "stage0", "stage01", "horde101", "relay-1", "relay2a"))
            check(!LobbyMaps.campaignRole(name), "accepted invalid role " + name);
        check(LobbyMaps.scopes(map, map.points().getFirst()).equals(
                List.of("pve/standard", "pve/campaign", "pve/endless", "pve/weekly")), "old PvE map");

        var storage = new CompoundTag();
        var manual = new ListTag();
        var exit = point("exit", 42).tag();
        exit.remove("role");
        manual.add(exit);
        storage.put("arena/exit", manual);
        storage.put("arena2/exit", manual.copy());
        var enemies = new ListTag();
        var added = point("enemy", 17).tag();
        added.remove("role");
        enemies.add(added);
        enemies.add(point("enemy", 99).tag());
        storage.put("arena/enemy", enemies);
        var players = new ListTag();
        var existing = point("player", 0).tag();
        existing.remove("role");
        players.add(existing);
        storage.put("arena/player", players);
        for (int i = 0; i < 2; i++) {
            LobbyMaps.exportChallengePoints(storage, "arena", campaign);
            check(storage.getList("arena/exit", Tag.TAG_COMPOUND).size() == 3, "retain manual exit without duplicating exports");
            check(storage.getList("arena2/exit", Tag.TAG_COMPOUND).size() == 1, "other map untouched");
            var exported = storage.getList("arena/enemy", Tag.TAG_COMPOUND);
            check(exported.size() == 2 && exported.contains(added) && exported.getCompound(1).getDouble("x") == 1,
                    "refresh old lobby enemies, retain command points");
            check(storage.getList("arena/player", Tag.TAG_COMPOUND).size() == 1, "no duplicate map spawn");
            for (String name : List.of("stage3", "horde3", "relay2"))
                check(storage.getList("arena/" + name, Tag.TAG_COMPOUND).size() == 1, "export " + name);
        }
        LobbyMaps.exportChallengePoints(storage, "arena", LobbyMaps.forMode(map, LobbyMenu.Mode.PVE, "weekly"));
        check(storage.contains("arena/stage3"), "weekly activation leaves campaign points intact");
        LobbyMaps.exportChallengePoints(storage, "arena", new MapEntry("Arena", "pve", "campaign", List.of()));
        var remaining = storage.getList("arena/exit", Tag.TAG_COMPOUND);
        check(remaining.size() == 1 && remaining.getFirst().equals(exit), "keep only manual exit after removal");
        check(!storage.contains("arena/stage3"), "clear obsolete campaign stage");
    }

    private static LobbyMapFile load(String raw, Map<String, MapEntry> packaged, List<String> rejected) throws IOException {
        return LobbyMapFile.read(new StringReader(raw), packaged, LobbyMaps::validate,
                (key, error) -> rejected.add(key));
    }

    private static void edits() throws IOException {
        String raw = """
                {
                  "broken": {"points": 7, "custom": {"version": 3}},
                  "invalid": {"name": "Invalid", "mode": "pve", "submode": "campaign",
                              "points": [{"role": "stage101", "dimension": "minecraft:overworld"}]},
                  "hidden": null,
                  "valid": {"name": "Good", "mode": "pve", "submode": "campaign", "points": []},
                  "spare": {"name": "Keep", "mode": "pve", "submode": "standard", "points": [], "custom": 42}
                }
                """;
        var original = new MapEntry("Pack", "pve", "standard", List.of());
        var packaged = Map.of("broken", original, "hidden", original, "pack", original);
        var rejected = new ArrayList<String>();
        var file = load(raw, packaged, rejected);
        check(rejected.equals(List.of("broken", "invalid")), "isolate decoding and validation failures");
        check(file.maps().keySet().equals(java.util.Set.of("valid", "spare", "pack")), "keep other maps");
        var next = new LinkedHashMap<>(file.maps());
        next.put("valid", new MapEntry("New", "pve", "campaign", List.of(point("exit", 9))));
        next.remove("pack");
        String edited = file.edited(next);
        var saved = JsonParser.parseString(edited).getAsJsonObject();
        var before = JsonParser.parseString(raw).getAsJsonObject();
        for (var key : List.of("broken", "invalid", "hidden", "spare"))
            check(before.get(key).equals(saved.get(key)), "unrelated map rewritten: " + key);
        check(saved.get("pack").isJsonNull(), "packaged deletion");
        check(load(edited, packaged, rejected).maps().equals(next), "round trip");
        next.put("broken", original);
        try {
            file.edited(next);
            throw new AssertionError("overwriting a rejected map");
        } catch (IllegalArgumentException expected) {
            check(expected.getMessage().contains("broken"), "report conflicting key");
        }
        for (var malformed : List.of("{", "[]", "{\"a\": null, \"a\": null}", "{} {}")) {
            try {
                load(malformed, packaged, rejected);
                throw new AssertionError("accepted broken map file " + malformed);
            } catch (IOException | RuntimeException expected) { }
        }
    }

    private static void historyFilter() {
        var byMode = new java.util.EnumMap<MatchHistory.Mode, MatchHistory.Totals>(MatchHistory.Mode.class);
        byMode.put(MatchHistory.Mode.BOMB, MatchHistory.Totals.basic(2, 10, 5, 16, 10, 1));
        byMode.put(MatchHistory.Mode.TEAM_DEATHMATCH, MatchHistory.Totals.basic(1, 15, 8, 0, 0, 0));
        byMode.put(MatchHistory.Mode.DEATHMATCH, MatchHistory.Totals.basic(3, 40, 20, 0, 0, 1));
        byMode.put(MatchHistory.Mode.CHALLENGE, MatchHistory.Totals.basic(5, 200, 3, 0, 0, 4));
        var all = HistoryPage.totals(byMode, null);
        check(all.matches() == 6 && all.kills() == 65 && all.deaths() == 33 && all.topKills() == 2,
                "all totals exclude PvE: " + all);
        var pve = HistoryPage.totals(byMode, MatchHistory.Mode.CHALLENGE);
        check(pve.matches() == 5 && pve.kills() == 200 && pve.deaths() == 3 && pve.topKills() == 4,
                "PvE tab retains standalone stats: " + pve);
        check(HistoryPage.matchesFilter(null, MatchHistory.Mode.BOMB)
                && HistoryPage.matchesFilter(null, MatchHistory.Mode.TEAM_DEATHMATCH)
                && HistoryPage.matchesFilter(null, MatchHistory.Mode.DEATHMATCH)
                && !HistoryPage.matchesFilter(null, MatchHistory.Mode.CHALLENGE)
                && HistoryPage.matchesFilter(MatchHistory.Mode.CHALLENGE, MatchHistory.Mode.CHALLENGE)
                && !HistoryPage.matchesFilter(MatchHistory.Mode.BOMB, MatchHistory.Mode.CHALLENGE),
                "recent match filter separates PvE from competitive totals");
    }

    public static void main(String[] args) throws IOException {
        campaign();
        edits();
        historyFilter();
        System.out.println("Lobby map regression passed");
    }
}
