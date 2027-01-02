package com.sandrone.cs2footsteps;

import com.google.gson.JsonParser;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;

public final class FootstepRegression {
    private static void check(boolean result, String description) {
        if (!result) throw new AssertionError(description);
    }

    private static ClientFootsteps.State standing() {
        var state = new ClientFootsteps.State();
        state.lastGroundY = 80;
        state.lastGroundTick = 40;
        return state;
    }

    private static void verifySneakClips() throws Exception {
        String root = "/assets/cs2footsteps/";
        var materials = new HashSet<String>();
        try (var stream = FootstepRegression.class.getResourceAsStream(root + "sounds.json");
                var reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            var sounds = JsonParser.parseReader(reader).getAsJsonObject();
            for (var entry : sounds.entrySet()) {
                var parts = entry.getKey().split("\\.");
                if (parts.length != 4 || !parts[0].equals("step") || !parts[2].equals("sneak")) continue;
                materials.add(parts[1]);
                int variant = Integer.parseInt(parts[3]);
                var sound = entry.getValue().getAsJsonObject().getAsJsonArray("sounds").get(0).getAsJsonObject();
                var clip = ClientFootsteps.clipPath(parts[1], parts[2], variant);
                check(sound.get("attenuation_distance").getAsInt() == 4, entry.getKey() + " range");
                check(clip.equals("sounds/" + sound.get("name").getAsString().split(":")[1] + ".ogg")
                        && FootstepRegression.class.getResource(root + clip) != null, entry.getKey() + " clip");
                check(variant <= ClientFootsteps.variantCount(parts[1], parts[2]), "unreachable " + entry.getKey());
            }
            for (String mat : materials) {
                for (int i = 1; i <= ClientFootsteps.variantCount(mat, "sneak"); i++)
                    check(sounds.has("step." + mat + ".sneak." + i), "missing sneak variant " + mat + " " + i);
            }
            check(materials.contains("stone") && materials.contains("metal2"), "sneak sound table");
        }
    }

    public static void main(String[] args) throws Exception {
        verifySneakClips();
        check(ClientFootsteps.metalStep(new String("block.chain.step"))
                && !ClientFootsteps.metalStep("block.stone.step"), "custom chain uses content equality");
        com.sandrone.cs2footsteps.audio.AudioRegression.run();
        var remote = standing();
        check(!remote.takeoff(41, 80.14, true), "wait for enough rise");
        check(remote.takeoff(42, 80.28, true), "interpolated jump still audible");
        check(!remote.takeoff(43, 80.42, true), "one jump sound");
        check(standing().takeoff(41, 80.42, false), "local jump");
        check(!standing().takeoff(42, 80.28, false), "local takeoff still requires first airborne tick");
        check(!standing().takeoff(41, 79.8, true), "falling from edge");
        check(!standing().takeoff(44, 80.7, true), "already airborne");
        check(!new ClientFootsteps.State().takeoff(1, 80.7, true), "first sight in midair");
        System.out.println("FootstepRegression passed");
    }
}
