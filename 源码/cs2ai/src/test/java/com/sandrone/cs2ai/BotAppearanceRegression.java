package com.sandrone.cs2ai;

import io.netty.buffer.Unpooled;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.Team;

public final class BotAppearanceRegression {
    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }

    public static void main(String[] args) throws Exception {
        RaidDoorRegression.bootstrap();
        // 1. Verify only Wedge requests YSM model "黑色酒狐"; all other roles use skin + 3D gear.
        for (BotRole role : BotRole.values()) {
            var raidId = UUID.randomUUID();
            var tracked = Map.of(raidId, role);
            check(BotAppearanceWire.hideLabel(tracked, raidId), role + " live raid label or proxy");
            check(!BotAppearanceWire.hideLabel(tracked, UUID.randomUUID())
                    && !BotAppearanceWire.hideLabel(Map.of(), raidId), "loot, training, untracked labels preserved");
            String ysm = BotAppearanceWire.ysmModelFor(role);
            if (role == BotRole.WEDGE) {
                check("黑色酒狐".equals(ysm), "Wedge YSM model name");
            } else {
                check(ysm.isEmpty(), role + " must not use YSM");
            }
        }

        // 2. Verify BotAppearanceWire codec round-trip.
        var wire = new BotAppearanceWire(UUID.randomUUID(), BotRole.WEDGE.name(), BotAppearanceWire.WEDGE_YSM_MODEL);
        var buf = Unpooled.buffer();
        BotAppearanceWire.CODEC.encode(buf, wire);
        var decoded = BotAppearanceWire.CODEC.decode(buf);
        check(wire.equals(decoded) && buf.readableBytes() == 0, "BotAppearanceWire round-trip");

        // YSM's player renderer can decide visibility separately from RenderNameTagEvent.
        var proxy = WedgeYsmBridge.proxyProfile(wire.entity());
        var team = WedgeYsmBridge.newProxyTeam();
        check(proxy.getId().equals(wire.entity()) && proxy.getName().isEmpty(), "anonymous proxy retains bot UUID");
        check(team.getNameTagVisibility() == Team.Visibility.NEVER, "YSM must hide the proxy from every team");
        check(team.getScoreboard().getDisplayObjective(DisplaySlot.BELOW_NAME) == null
                && team.getScoreboard().getPlayerTeams().isEmpty(), "no live score line or team registration");

        // 3. Verify YSM model matching across custom/ysm paths, .ysm suffix, and display names.
        Map<String, String> catalog1 = new LinkedHashMap<>();
        catalog1.put("builtin/default", "Default");
        catalog1.put("custom/ysm/黑色酒狐", "黑色酒狐");
        check("custom/ysm/黑色酒狐".equals(WedgeYsmBridge.matchModelId(catalog1, "黑色酒狐")), "custom/ysm path match");

        Map<String, String> catalog2 = new LinkedHashMap<>();
        catalog2.put("ysm/black_wine_fox.ysm", "黑色酒狐");
        check("ysm/black_wine_fox.ysm".equals(WedgeYsmBridge.matchModelId(catalog2, "黑色酒狐")), "display name match");

        Map<String, String> catalog3 = new LinkedHashMap<>();
        catalog3.put("custom/ysm/黑色酒狐_v2.ysm", "黑色酒狐 V2");
        check("custom/ysm/黑色酒狐_v2.ysm".equals(WedgeYsmBridge.matchModelId(catalog3, "黑色酒狐")), "substring fallback match");
        check(WedgeYsmBridge.matchModelId(Map.of("builtin/steve", "Steve"), "黑色酒狐") == null, "absent model returns null");

        // 4. Verify all 5 built-in raid skins and 3D gear atlas exist and are valid 64x64 PNGs.
        Path texDir = Path.of("src/main/resources/assets/cs2ai/textures/entity/raid");
        for (String name : List.of("rogue.png", "knight.png", "black_div.png", "black_div_elite.png", "wedge.png",
                "boss_killa.png", "boss_tagilla.png",
                "boss_reshala.png", "guard_reshala.png",
                "boss_sanitar.png", "guard_sanitar.png",
                "boss_gluhar.png", "guard_gluhar_assault.png", "guard_gluhar_scout.png", "guard_gluhar_security.png",
                "gear_atlas.png")) {
            Path p = texDir.resolve(name);
            check(Files.isRegularFile(p), "missing texture " + p);
            byte[] bytes = Files.readAllBytes(p);
            check(BotSkins.valid(bytes), "valid 64x64 PNG: " + name);
        }

        System.out.println("BotAppearanceRegression passed (15 skins, gear atlas, wire codec, Wedge YSM matcher and proxy)");
    }
}
