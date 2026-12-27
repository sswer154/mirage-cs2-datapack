package com.sandrone.cs2pve.hunt.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.sandrone.cs2pve.hunt.HuntTelegraph;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;

/** Client translucent ground telegraph renderer (circle, cone, rect, safe zone, pillar beam). */
public final class HuntTelegraphRenderer {
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) return;
        List<HuntTelegraph> list = HuntClientState.telegraphs();
        if (list.isEmpty()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;

        Vec3 cam = event.getCamera().getPosition();
        PoseStack ps = event.getPoseStack();
        ps.pushPose();
        ps.translate(-cam.x, -cam.y, -cam.z);
        Matrix4f mat = ps.last().pose();

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.enableDepthTest();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);

        BufferBuilder bb = Tesselator.getInstance().begin(VertexFormat.Mode.DEBUG_LINES, DefaultVertexFormat.POSITION_COLOR);
        for (HuntTelegraph t : list) {
            float r = ((t.colorRgb() >> 16) & 255) / 255f;
            float g = ((t.colorRgb() >> 8) & 255) / 255f;
            float b = (t.colorRgb() & 255) / 255f;
            float a = 0.55f + 0.40f * t.progress();
            switch (t.shape()) {
                case CIRCLE, SAFE_ZONE -> drawCircle(bb, mat, t.x(), t.y(), t.z(), t.radius(), r, g, b, a);
                case CONE -> drawCone(bb, mat, t.x(), t.y(), t.z(), t.yawDeg(), t.radius(), t.angleDeg(), r, g, b, a);
                case RECT -> drawRect(bb, mat, t.x(), t.y(), t.z(), t.yawDeg(), t.width(), t.length(), r, g, b, a);
                case BEAM -> {
                    bb.addVertex(mat, (float) t.x(), (float) t.y(), (float) t.z()).setColor(r, g, b, a);
                    bb.addVertex(mat, (float) t.endX(), (float) t.endY(), (float) t.endZ()).setColor(r, g, b, a);
                }
            }
        }
        var mesh = bb.build();
        if (mesh != null) {
            com.mojang.blaze3d.vertex.BufferUploader.drawWithShader(mesh);
        }
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
        ps.popPose();
    }

    private static void drawCircle(BufferBuilder bb, Matrix4f mat, double cx, double cy, double cz,
                                   float radius, float r, float g, float b, float a) {
        int segs = 32;
        for (int i = 0; i < segs; i++) {
            double a0 = Math.PI * 2 * i / segs;
            double a1 = Math.PI * 2 * (i + 1) / segs;
            bb.addVertex(mat, (float) (cx + Math.cos(a0) * radius), (float) cy, (float) (cz + Math.sin(a0) * radius)).setColor(r, g, b, a);
            bb.addVertex(mat, (float) (cx + Math.cos(a1) * radius), (float) cy, (float) (cz + Math.sin(a1) * radius)).setColor(r, g, b, a);
        }
    }

    private static void drawCone(BufferBuilder bb, Matrix4f mat, double cx, double cy, double cz,
                                 float yawDeg, float radius, float angleDeg, float r, float g, float b, float a) {
        double center = Math.toRadians(yawDeg);
        double half = Math.toRadians(angleDeg * 0.5);
        int segs = 16;
        double start = center - half;
        double end = center + half;
        bb.addVertex(mat, (float) cx, (float) cy, (float) cz).setColor(r, g, b, a);
        bb.addVertex(mat, (float) (cx + Math.sin(start) * radius), (float) cy, (float) (cz + Math.cos(start) * radius)).setColor(r, g, b, a);
        bb.addVertex(mat, (float) cx, (float) cy, (float) cz).setColor(r, g, b, a);
        bb.addVertex(mat, (float) (cx + Math.sin(end) * radius), (float) cy, (float) (cz + Math.cos(end) * radius)).setColor(r, g, b, a);
        for (int i = 0; i < segs; i++) {
            double a0 = start + (end - start) * i / segs;
            double a1 = start + (end - start) * (i + 1) / segs;
            bb.addVertex(mat, (float) (cx + Math.sin(a0) * radius), (float) cy, (float) (cz + Math.cos(a0) * radius)).setColor(r, g, b, a);
            bb.addVertex(mat, (float) (cx + Math.sin(a1) * radius), (float) cy, (float) (cz + Math.cos(a1) * radius)).setColor(r, g, b, a);
        }
    }

    private static void drawRect(BufferBuilder bb, Matrix4f mat, double cx, double cy, double cz,
                                 float yawDeg, float width, float length, float r, float g, float b, float a) {
        double rad = Math.toRadians(yawDeg);
        double fx = Math.sin(rad), fz = Math.cos(rad);
        double rx = Math.cos(rad) * (width * 0.5), rz = -Math.sin(rad) * (width * 0.5);
        float x0 = (float) (cx - rx), z0 = (float) (cz - rz);
        float x1 = (float) (cx + rx), z1 = (float) (cz + rz);
        float x2 = (float) (cx + rx + fx * length), z2 = (float) (cz + rz + fz * length);
        float x3 = (float) (cx - rx + fx * length), z3 = (float) (cz - rz + fz * length);
        float y = (float) cy;
        bb.addVertex(mat, x0, y, z0).setColor(r, g, b, a);
        bb.addVertex(mat, x1, y, z1).setColor(r, g, b, a);
        bb.addVertex(mat, x1, y, z1).setColor(r, g, b, a);
        bb.addVertex(mat, x2, y, z2).setColor(r, g, b, a);
        bb.addVertex(mat, x2, y, z2).setColor(r, g, b, a);
        bb.addVertex(mat, x3, y, z3).setColor(r, g, b, a);
        bb.addVertex(mat, x3, y, z3).setColor(r, g, b, a);
        bb.addVertex(mat, x0, y, z0).setColor(r, g, b, a);
    }

    private HuntTelegraphRenderer() {}
}
