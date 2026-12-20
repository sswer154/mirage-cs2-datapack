package com.sandrone.scorchwing;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Locale;
import javax.imageio.ImageIO;

/** Verify packaged client resources without starting Minecraft. */
final class PortVisualRegression {
    private static InputStream asset(String path) throws IOException {
        var in = PortVisualRegression.class.getResourceAsStream("/assets/" + path);
        if (in == null) throw new IOException("Missing client resource " + path);
        return in;
    }

    private static void png(String path, int size) throws IOException {
        try (var in = asset("cs2scorchwing/textures/" + path + ".png")) {
            var image = ImageIO.read(in);
            if (image == null || image.getWidth() != size || image.getHeight() != size)
                throw new AssertionError("Unreadable or mismatched texture " + path);
        }
    }

    static void verify() throws IOException {
        var regular = new HashSet<String>();
        for (var unit : WavePlan.Unit.values()) {
            if (unit.kind != null) continue;
            String id = unit.name().toLowerCase(Locale.ROOT);
            regular.add(id);
            for (String suffix : new String[]{"", "_glow", "_parts", "_parts_glow"})
                png("entity/wave/" + id + suffix, 64);
        }
        if (regular.size() != 7 || PortTypes.modelIds().size() != 7)
            throw new AssertionError("Unexpected troop roster");
        var actors = new HashSet<>(PortTypes.modelIds());
        actors.add("scorchwing");
        for (String actor : actors) {
            for (String path : new String[]{"models/entity/" + actor + ".bin.gz",
                    "textures/entity/" + actor + ".png", "textures/entity/" + actor + "_emissive.png"}) {
                try (var in = asset("cs2scorchwing/" + path)) {
                    if (in.read() < 0) throw new IOException("Empty actor resource " + path);
                }
            }
        }
        png("item/port_frag", 16);
        try (var in = asset("minecraft/models/item/slime_ball.json")) {
            var rules = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8))
                    .getAsJsonObject().getAsJsonArray("overrides");
            if (rules.size() != 2) throw new AssertionError("Grenade override needs a vanilla fallback");
            for (int i = 0; i < 2; i++) {
                var rule = rules.get(i).getAsJsonObject();
                String item = i == 0 ? "port_frag" : "slime_ball_base";
                if (rule.getAsJsonObject("predicate").get("custom_model_data").getAsInt() != 729301 + i
                        || !rule.get("model").getAsString().equals("cs2scorchwing:item/" + item))
                    throw new AssertionError("Grenade model selection " + item);
                try (var model = asset("cs2scorchwing/models/item/" + item + ".json")) {
                    String texture = JsonParser.parseReader(new InputStreamReader(model, StandardCharsets.UTF_8))
                            .getAsJsonObject().getAsJsonObject("textures").get("layer0").getAsString();
                    if (!texture.equals(i == 0 ? "cs2scorchwing:item/port_frag" : "minecraft:item/slime_ball"))
                        throw new AssertionError("Grenade texture path " + texture);
                }
            }
        }
        System.out.println("Rainport visual assets verified (7 uniforms, 8 animated actors, grenade and fallback)");
    }

    private PortVisualRegression() {}
}
