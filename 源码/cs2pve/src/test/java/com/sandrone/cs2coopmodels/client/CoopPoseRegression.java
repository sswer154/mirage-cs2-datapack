package com.sandrone.cs2coopmodels.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.sandrone.cs2coopmodels.CoopProfile;
import com.sandrone.cs2coopmodels.CoopVariant;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import javax.imageio.ImageIO;

/** Bakes client geometry on the CPU. No GL context or running client required. */
public final class CoopPoseRegression {
    private static final class Sink implements VertexConsumer {
        int count;
        double sx, sy, sz;

        public VertexConsumer addVertex(float x, float y, float z) {
            if (!Float.isFinite(x + y + z)) throw new AssertionError("non-finite vertex");
            count++;
            sx += x;
            sy += y;
            sz += z;
            return this;
        }

        public VertexConsumer setColor(int r, int g, int b, int a) { return this; }
        public VertexConsumer setUv(float u, float v) {
            if (u < 0 || v < 0 || u > 1 || v > 1) throw new AssertionError("UV outside atlas");
            return this;
        }
        public VertexConsumer setUv1(int u, int v) { return this; }
        public VertexConsumer setUv2(int u, int v) { return this; }
        public VertexConsumer setNormal(float x, float y, float z) { return this; }
    }

    public static void run() throws IOException {
        int expectedModels = CoopVariant.BUILT_IN.size() + CoopVariant.HUNT_VARIANTS.size();
        if (CoopModelRegistry.customModelCount() != expectedModels) throw new AssertionError("missing model registration");
        var profiles = new java.util.ArrayList<>(CoopProfile.defaultProfiles().values());
        for (String id : CoopVariant.HUNT_VARIANTS) profiles.add(CoopProfile.defaultBiped(id));
        for (var p : profiles) {
            if (!CoopModelRegistry.hasCustomModel(p.id())) throw new AssertionError(p.id());
            var model = new VariantCoopModel(VariantCoopModel.createVariantLayer().bakeRoot(), p.id());
            for (int state : new int[]{0, CoopVariant.FLAG_CASTING, CoopVariant.FLAG_CHARGING,
                    CoopVariant.FLAG_PULSE, CoopVariant.FLAG_FROZEN}) {
                var entry = new ClientEnemyState.Entry(45, UUID.randomUUID(), p, state, 0);
                model.setupAnim(null, entry, 1, 1, 10, 44, 21, .6f);
                PoseStack pose = new PoseStack();
                Sink head = new Sink();
                model.head.render(pose, head, 0, 0, -1);
                if (head.count != 24 || Math.abs(head.sx) > .001 || Math.abs(head.sz) > .001
                        || Math.abs(head.sy / head.count + .25) > .001)
                    throw new AssertionError("head moved while posing " + p.id() + " state " + state);
                Sink parts = new Sink();
                model.renderParts(pose, parts, 0, 0, -1);
                if (parts.count == 0 || !pose.clear()) throw new AssertionError("missing or unbalanced parts " + p.id());
            }
        }
        verifyBossPhaseColorAlignment();
    }

    private static void verifyBossPhaseColorAlignment() throws IOException {
        CoopProfile boss = CoopProfile.defaultBiped(CoopVariant.BOSS);
        String[] stems = {"boss_glow", "boss_phase1_glow", "boss_phase2_glow", "boss_phase3_glow"};
        for (int phase = 0; phase < stems.length; phase++) {
            int expectedTint = CoopBattleEffects.partTint(
                    new ClientEnemyState.Entry(99, UUID.randomUUID(), boss, CoopVariant.withPhase(0, phase), 0));
            String path = "/assets/cs2coopmodels/textures/entity/" + stems[phase] + ".png";
            try (var in = CoopPoseRegression.class.getResourceAsStream(path)) {
                if (in == null) throw new AssertionError("missing " + path);
                var img = ImageIO.read(in);
                Map<Integer, Integer> counts = new HashMap<>();
                for (int y = 0; y < img.getHeight(); y++) {
                    for (int x = 0; x < img.getWidth(); x++) {
                        int argb = img.getRGB(x, y);
                        if ((argb >>> 24) == 0 || (argb & 0x00ffffff) == 0x00f3fffa) continue;
                        counts.merge(argb, 1, Integer::sum);
                    }
                }
                int dominant = counts.entrySet().stream()
                        .max(Map.Entry.comparingByValue())
                        .map(Map.Entry::getKey)
                        .orElseThrow(() -> new AssertionError("no emissive pixels in " + path));
                if (dominant != expectedTint) {
                    throw new AssertionError("Boss phase " + phase + " glow/partTint mismatch: texture=0x"
                            + Integer.toHexString(dominant) + ", partTint=0x" + Integer.toHexString(expectedTint));
                }
            }
        }
    }
}
