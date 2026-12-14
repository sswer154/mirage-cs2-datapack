package com.sandrone.cs2coopmodels.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.sandrone.cs2coopmodels.CoopProfile;
import com.sandrone.cs2coopmodels.CoopVariant;
import java.util.UUID;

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

    public static void run() {
        if (CoopModelRegistry.customModelCount() != 10) throw new AssertionError("missing model registration");
        for (var p : CoopProfile.defaultProfiles().values()) {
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
    }
}
