package com.sandrone.cs2ai;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.imageio.ImageIO;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.Potions;

/** Offline contracts for the shipped site, roles, objectives, resource IDs and consumables. */
public final class TerminalCampaignRegression {
    private static void check(boolean value, String reason) {
        if (!value) throw new AssertionError(reason);
    }

    private static JsonObject anchor(int x, int y, int z) {
        var site = new JsonObject();
        site.addProperty("layout", "terminal-2.1");
        site.addProperty("dimension", "minecraft:overworld");
        var point = new JsonArray();
        for (var n : List.of(x, y, z)) point.add(n);
        site.add("anchor", point);
        return site;
    }

    private static void invalid(JsonObject plan, JsonObject site) {
        try {
            new TerminalSite(plan, site);
            throw new AssertionError("unsafe placement accepted " + site);
        } catch (IllegalArgumentException expected) { }
    }

    private static void placement() throws Exception {
        var path = Path.of("../../数据包/cs2_bomb_datapack/data/cs2/terminal/campaign.json");
        var plan = JsonParser.parseString(Files.readString(path)).getAsJsonObject();
        var original = new TerminalSite(plan, anchor(910, 65, 375));
        for (var origin : List.of(new BlockPos(3982, 65, -2697), new BlockPos(-4721, 70, 3377))) {
            var port = new TerminalSite(plan, anchor(origin.getX(), origin.getY(), origin.getZ()));
            var delta = origin.subtract(original.point("spawn"));
            check(port.ticks == 54000 && port.boardingTicks == 3600 && port.cap == 26, "clock or active cap");
            check(port.zone(origin) == 1 && port.zone(origin.below(8)) == 0, "spawn floor boundary");
            check(port.zone(port.point("exit")) == 10 && port.aboard(port.feet("exit"))
                    && !port.aboard(port.feet("exit").add(4, 0, 0)), "extraction radius");
            for (var key : plan.getAsJsonObject("points").keySet()) {
                check(port.point(key).equals(original.point(key).offset(delta)), "target " + key);
                check(port.approach(key).equals(original.approach(key).offset(delta)), "interaction " + key);
                check(port.zone(port.approach(key)) > 0, "unreachable " + key);
            }
            var used = new HashSet<BlockPos>();
            var count = new java.util.HashMap<String, Integer>();
            for (int i = 0; i < port.groups.size(); i++) {
                var wave = port.groups.get(i);
                var source = original.groups.get(i);
                for (int j = 0; j < wave.spawn().size(); j++) {
                    var feet = wave.spawn().get(j);
                    check(used.add(feet) && feet.equals(source.spawn().get(j).offset(delta)), "spawn collision");
                    check(port.zone(feet) == wave.index() && feet.distSqr(wave.center()) < 62 * 62, "spawn sector");
                }
                count.merge(wave.side(), wave.spawn().size(), Integer::sum);
            }
            check(count.equals(Map.of("fox", 36, "scav", 9, "garrison", 7, "civilian", 3, "boss", 7)), "roster " + count);
            check(port.bosses.size() == 5 && port.bosses.containsAll(TerminalBossSquad.Z08_POOL), "single commander roll");
        }
        var site = anchor(3982, 65, -2697);
        invalid(plan, anchor(3982, 240, -2697));
        invalid(plan, anchor(3982, -52, -2697));
        invalid(plan, anchor(30000000, 65, -2697));
        var broken = plan.deepCopy();
        broken.getAsJsonObject("gates").remove("heavy");
        invalid(broken, site);
        broken = plan.deepCopy();
        broken.getAsJsonArray("bosses").remove(1);
        invalid(broken, site);
        broken = plan.deepCopy();
        broken.getAsJsonArray("groups").get(0).getAsJsonObject().getAsJsonArray("spawn").remove(6);
        invalid(broken, site);
        site.addProperty("dimension", "minecraft:the_end");
        invalid(plan, site);
    }

    private static void supplies() {
        check(TerminalKit.SIZE == 36, "inventory limit");
        var allowed = Map.of("heal", Potions.STRONG_HEALING, "regen", Potions.REGENERATION,
                "speed", Potions.SWIFTNESS, "strength", Potions.STRENGTH);
        var other = Set.of("he", "impact", "flash", "smoke", "teargas", "medkit", "bandage", "repair_kit");
        check(TerminalKit.SUPPLIES.size() == allowed.size() + other.size()
                && TerminalKit.SUPPLIES.containsAll(other) && TerminalKit.SUPPLIES.containsAll(allowed.keySet()), "supply pool");
        for (var key : TerminalKit.SUPPLIES) {
            var stack = TerminalKit.supply(key);
            check(stack.getCount() == 1 && stack.get(DataComponents.CUSTOM_DATA).copyTag()
                    .getString(TerminalArt.TAG).equals(key), "supply model " + key);
            if (allowed.containsKey(key)) {
                check(stack.is(Items.POTION) && stack.get(DataComponents.POTION_CONTENTS)
                        .potion().orElseThrow().equals(allowed.get(key)), "potion type " + key);
            } else check(stack.get(DataComponents.CUSTOM_DATA).copyTag().getBoolean("cs2_raid"), "inert item " + key);
        }
        for (var key : List.of("fire", "night_vision", "invisibility", "jump", "c4", "ammo")) {
            try {
                TerminalKit.supply(key);
                throw new AssertionError("unexpected supply " + key);
            } catch (IllegalArgumentException expected) { }
        }
    }

    private static void assets() throws Exception {
        var base = Path.of("src/main/resources/assets/cs2ai");
        var textures = base.resolve("textures");
        check(new HashSet<>(TerminalArt.KEYS).size() == 26, "distinct assets");
        for (var key : TerminalArt.KEYS) {
            String ref = "item/terminal/" + key;
            var model = JsonParser.parseString(Files.readString(base.resolve("models/" + ref + ".json"))).getAsJsonObject();
            check(model.getAsJsonObject("textures").get("layer0").getAsString().equals("cs2ai:" + ref), ref);
            var icon = ImageIO.read(textures.resolve(ref + ".png").toFile());
            check(icon.getWidth() == 32 && icon.getHeight() == 32, key);
        }
        var uniforms = new HashSet<>(List.of("civilian", "ruaf", "scav", "fox"));
        for (var commander : TerminalBossSquad.Z08_POOL) {
            var roles = TerminalEncounters.roles(commander);
            check(roles.getFirst().terminalBoss() && roles.size() <= 7, "invalid commander");
            for (var role : roles) uniforms.add(role.name().toLowerCase(java.util.Locale.ROOT));
        }
        check(uniforms.size() == 14, "missing faction");
        for (var name : uniforms) {
            var skin = ImageIO.read(textures.resolve("entity/terminal/" + name + ".png").toFile());
            check(skin.getWidth() == 64 && skin.getHeight() == 64, name);
        }
    }

    public static void main(String[] args) throws Exception {
        RaidDoorRegression.bootstrap();
        placement();
        supplies();
        assets();
        System.out.println("TerminalCampaignRegression PASS (placement, 62 slots, 5 bosses, consumables, 40 textures)");
    }
}
