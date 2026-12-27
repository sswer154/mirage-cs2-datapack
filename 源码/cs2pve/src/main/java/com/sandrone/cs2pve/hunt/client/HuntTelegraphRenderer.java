package com.sandrone.cs2pve.hunt.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.sandrone.cs2pve.hunt.HuntTelegraph;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;

/** Depth-tested attack warnings. The outer edge is the damage limit; the inner band shows time left. */
public final class HuntTelegraphRenderer {
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) return;
        List<HuntTelegraph> warnings = HuntClientState.telegraphs();
        if (warnings.isEmpty() || Minecraft.getInstance().level == null) return;
        Vec3 camera = event.getCamera().getPosition();
        Matrix4f matrix = event.getPoseStack().last().pose();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(false);
        try {
            RenderSystem.setShader(GameRenderer::getPositionColorShader);
            BufferBuilder buffer = Tesselator.getInstance().begin(
                    VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION_COLOR);
            for (HuntTelegraph warning : warnings) new Painter(buffer, matrix, camera, warning).draw();
            var mesh = buffer.build();
            if (mesh != null) BufferUploader.drawWithShader(mesh);
        } finally {
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }

    private static final class Painter {
        private final BufferBuilder buffer;
        private final Matrix4f matrix;
        private final HuntTelegraph t;
        private final float r, g, b, opacity;
        private final Vec3 origin;

        Painter(BufferBuilder buffer, Matrix4f matrix, Vec3 camera, HuntTelegraph t) {
            this.buffer = buffer;
            this.matrix = matrix;
            this.t = t;
            this.origin = new Vec3(t.x(), t.y(), t.z()).subtract(camera);
            r = ((t.colorRgb() >> 16) & 255) / 255f;
            g = ((t.colorRgb() >> 8) & 255) / 255f;
            b = (t.colorRgb() & 255) / 255f;
            opacity = 0.62f + t.progress() * 0.32f;
        }

        void draw() {
            switch (t.shape()) {
                case CIRCLE, SAFE_ZONE -> sector(360);
                case CONE -> sector(t.angleDeg());
                case RECT -> lane();
                case BEAM -> {
                    Vec3 tip = origin.add(t.endX() - t.x(), t.endY() - t.y(), t.endZ() - t.z());
                    Vec3 side = tip.subtract(origin).cross(new Vec3(0, 1, 0)).normalize().scale(0.075);
                    if (side.lengthSqr() < 1e-8) side = new Vec3(0.075, 0, 0);
                    Vec3 up = tip.subtract(origin).cross(side).normalize().scale(0.075);
                    quad(origin.subtract(side), origin.add(side), tip.add(side), tip.subtract(side), opacity);
                    quad(origin.subtract(up), origin.add(up), tip.add(up), tip.subtract(up), opacity);
                }
            }
        }

        private Vec3 radial(double angle, double radius) {
            return origin.add(HuntTelegraph.forwardX(angle) * radius, 0, HuntTelegraph.forwardZ(angle) * radius);
        }

        private void sector(float angle) {
            int segments = Math.max(16, (int) Math.ceil(angle / 5.0));
            double start = t.yawDeg() - angle * 0.5;
            double radius = t.radius();
            double inner = radius * t.progress();
            double rim = Math.max(0, radius - 0.15);
            for (int i = 0; i < segments; i++) {
                double a = start + angle * i / segments, b = start + angle * (i + 1) / segments;
                Vec3 left = radial(a, radius), right = radial(b, radius);
                triangle(origin, left, right, 0.14f * opacity);
                quad(left, right, radial(b, rim), radial(a, rim), opacity);
                if (inner > 0.1) quad(radial(a, inner), radial(b, inner),
                        radial(b, inner - 0.09), radial(a, inner - 0.09), opacity * 0.75f);
                if (angle < 360 && (i == 0 || i == segments - 1)) {
                    border(origin, i == 0 ? left : right, 0.065, opacity);
                }
            }
        }

        private void lane() {
            double fx = HuntTelegraph.forwardX(t.yawDeg()), fz = HuntTelegraph.forwardZ(t.yawDeg());
            Vec3 side = new Vec3(fz, 0, -fx).scale(t.width() * 0.5);
            Vec3 forward = new Vec3(fx, 0, fz);
            Vec3 end = origin.add(forward.scale(t.length()));
            Vec3 a = origin.subtract(side), b = origin.add(side), c = end.add(side), d = end.subtract(side);
            quad(a, b, c, d, opacity * 0.18f);
            border(a, b, 0.055, opacity);
            border(b, c, 0.055, opacity);
            border(c, d, 0.055, opacity);
            border(d, a, 0.055, opacity);
            Vec3 line = origin.add(forward.scale(t.length() * t.progress()));
            border(line.subtract(side), line.add(side), 0.08, opacity);
            for (double k = 2; k < t.length() - 0.3; k += 2.6) {
                Vec3 base = origin.add(forward.scale(k - 0.67)), tip = origin.add(forward.scale(k));
                border(base.subtract(side.scale(0.52)), tip, 0.07, opacity);
                border(base.add(side.scale(0.52)), tip, 0.07, opacity);
            }
        }

        private void border(Vec3 from, Vec3 to, double half, float alpha) {
            Vec3 delta = to.subtract(from);
            Vec3 right = new Vec3(delta.z, 0, -delta.x).normalize().scale(half);
            quad(from.subtract(right), from.add(right), to.add(right), to.subtract(right), alpha);
        }

        private void quad(Vec3 a, Vec3 b, Vec3 c, Vec3 d, float alpha) {
            triangle(a, b, c, alpha);
            triangle(a, c, d, alpha);
        }

        private void triangle(Vec3 a, Vec3 b, Vec3 c, float alpha) {
            vertex(a, alpha);
            vertex(b, alpha);
            vertex(c, alpha);
        }

        private void vertex(Vec3 p, float alpha) {
            buffer.addVertex(matrix, (float) p.x, (float) p.y, (float) p.z).setColor(r, g, b, alpha);
        }
    }

    private HuntTelegraphRenderer() {}
}
