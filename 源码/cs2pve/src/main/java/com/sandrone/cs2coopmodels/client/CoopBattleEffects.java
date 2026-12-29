package com.sandrone.cs2coopmodels.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.sandrone.cs2coopmodels.CoopVariant;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;

/**
 * Short, local-space effects. No global particles or timers survive an interrupt, invisibility,
 * tracking loss or dimension change. Every coordinate here is in unscaled model pixels.
 */
final class CoopBattleEffects {
    private static final ResourceLocation WHITE = CoopModelRegistry.entityTex("effects");
    private static final int LIGHT = LightTexture.FULL_BRIGHT;
    private static final int OVERLAY = OverlayTexture.NO_OVERLAY;
    private static final int SEGMENTS = 24;
    private static final float[] COS = new float[SEGMENTS + 1];
    private static final float[] SIN = new float[SEGMENTS + 1];

    static {
        for (int i = 0; i <= SEGMENTS; i++) {
            float angle = i * Mth.TWO_PI / SEGMENTS;
            COS[i] = Mth.cos(angle);
            SIN[i] = Mth.sin(angle);
        }
    }

    private CoopBattleEffects() {}

    static int partTint(ClientEnemyState.Entry state) {
        if (state.isShielded()) return 0xffb2ffff;
        if (CoopVariant.SHADE.equals(state.variantId())) return 0xa8ff9797;
        if (!CoopVariant.BOSS.equals(state.variantId())) return 0xffffffff;
        return switch (state.phase()) {
            case 1 -> 0xffffd75a;
            case 2 -> 0xffff6433;
            case 3 -> 0xffff224e;
            default -> 0xff39ecff;
        };
    }

    static void draw(ClientEnemyState.Entry state, CoopEnemyModel model, boolean parts,
                     PoseStack pose, MultiBufferSource buffers, float partial, float ticks) {
        int resistance = state.resistance();
        boolean casting = state.isPulsing() || state.isCasting();
        if (resistance == 0 && !state.isFrozen() && !state.isShielded() && !casting) return;
        if (!CoopModelRegistry.textureExists(WHITE)) return;
        VertexConsumer output = buffers.getBuffer(RenderType.entityTranslucentEmissive(WHITE, false));
        if (resistance > 0 || state.isFrozen()) {
            int tint = switch (resistance) {
                case 1 -> 0x20d9eeff;
                case 2 -> 0x2effc03c;
                default -> 0x3bb475ff;
            };
            if (state.isFrozen()) tint = 0x725edbff;
            // Slight enlargement about the waist creates a luminous hard edge without a through-wall outline.
            pose.pushPose();
            pose.translate(0, 0.5, 0);
            pose.scale(1.04f, 1.012f, 1.04f);
            pose.translate(0, -0.5, 0);
            model.renderToBuffer(pose, output, LIGHT, OVERLAY, tint);
            if (parts) model.renderParts(pose, output, LIGHT, OVERLAY, tint);
            pose.popPose();
        }
        pose.pushPose();
        pose.scale(1f / 16, 1f / 16, 1f / 16);
        Geometry g = new Geometry(pose.last(), output);
        if (resistance > 0) {
            int rim = resistance == 1 ? 0xbde2edff : 0xeaffd557;
            g.ring(22.8f, 0, 6.6f, 0.48f, rim);
            if (resistance == 3) g.ring(21.9f, 0, 6.8f, 0.6f, 0xeab26aff);
        }
        if (state.isShielded()) {
            g.sphere(8, 0, 13, 18, 0x3560dbff);
            float sweep = 14 * Mth.sin(ticks * 0.3f);
            float radius = 13 * Mth.sqrt(1 - sweep * sweep / (18 * 18));
            g.ring(8 + sweep, 0, radius, 0.78f, 0xeaabffff);
            g.ring(8 - sweep, 0, radius, 0.46f, 0xa16bceff);
        }
        if (state.isFrozen()) {
            g.ring(19, 0, 7.7f, 0.65f, 0xc7a4efff);
            g.ring(12, 0, 8.5f, 0.38f, 0xb57ddcff);
        } else if (casting) {
            float age = state.skillAge(partial);
            float duration = CoopVariant.SPORE.equals(state.variantId()) || CoopVariant.HUNT_SPITTER.equals(state.variantId()) ? 20 : 16;
            float t = state.isDummy() ? age % duration / duration : Mth.clamp(age / duration, 0, 1);
            switch (state.variantId()) {
                case CoopVariant.SPORE, CoopVariant.HUNT_SPITTER -> g.spore(t, age);
                case CoopVariant.SCREAMER -> g.wave(t, 1, -5, 0xff3734);
                case CoopVariant.HEALER -> g.wave(t, 22, 0, 0x49ffa2);
                default -> { }
            }
        }
        pose.popPose();
    }

    private record Geometry(PoseStack.Pose transform, VertexConsumer buffer) {
        private void vertex(float x, float y, float z, int color) {
            buffer.addVertex(transform, x, y, z).setColor(color).setUv(0.5f, 0.5f)
                    .setOverlay(OVERLAY).setLight(LIGHT).setNormal(transform, 0, 1, 0);
        }

        /** Connect two horizontal circles, optionally changing radius to form a curved shell. */
        private void band(float y0, float y1, float z, float r0, float r1, int color) {
            for (int i = 0; i < SEGMENTS; i++) {
                vertex(r0 * COS[i], y0, z + r0 * SIN[i], color);
                vertex(r0 * COS[i + 1], y0, z + r0 * SIN[i + 1], color);
                vertex(r1 * COS[i + 1], y1, z + r1 * SIN[i + 1], color);
                vertex(r1 * COS[i], y1, z + r1 * SIN[i], color);
            }
        }

        void ring(float y, float z, float radius, float width, int color) {
            band(y, y + width, z, radius, radius + width * 0.65f, color);
        }

        void sphere(float y, float z, float radius, float height, int color) {
            for (int i = 0; i < SEGMENTS / 2; i++) {
                band(y + height * COS[i], y + height * COS[i + 1], z,
                        radius * SIN[i], radius * SIN[i + 1], color);
            }
        }

        void wave(float t, float y, float z, int rgb) {
            for (int i = 0; i < 3; i++) {
                float progress = (t - i * 0.18f) / (1 - i * 0.18f);
                if (progress < 0) continue;
                int alpha = (int) (220 * (1 - progress));
                ring(y - progress * 3, z, 4 + 36 * progress, 1.2f, (alpha << 24) | rgb);
            }
        }

        void spore(float progress, float age) {
            float radius = 7 - 5.4f * progress;
            sphere(3, -10, radius, radius, 0x5b2afdeb);
            ring(3, -10, radius + 0.5f, 0.52f, 0xe5acffff);
            // Orbiting, inward-moving luminous particles. The second plane stays visible side-on.
            for (int i = 0; i < 12; i++) {
                float a = age * 0.31f + i * Mth.TWO_PI / 12;
                float x = (radius + 2) * Mth.cos(a);
                float z = -10 + (radius + 2) * Mth.sin(a);
                float y = 3 + radius * Mth.sin(2 * a) * 0.75f;
                int c = 0xe1c6ffff;
                vertex(x - 0.55f, y, z, c);
                vertex(x, y - 0.8f, z, c);
                vertex(x + 0.55f, y, z, c);
                vertex(x, y + 0.8f, z, c);
                vertex(x, y, z - 0.55f, c);
                vertex(x, y - 0.8f, z, c);
                vertex(x, y, z + 0.55f, c);
                vertex(x, y + 0.8f, z, c);
            }
        }
    }
}
