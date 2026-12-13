package com.sandrone.cs2footsteps;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

/** Depth-tested translucent shell plus a short screen-space refraction before the HUD. */
final class WaveRenderer {
    private static TextureTarget snapshot;
    private static final int SIDES = 64;
    private static final Vec3[][] sphere = new Vec3[25][SIDES + 1];
    static {
        for (int i = 0; i < sphere.length; i++) {
            double pitch = (i - 12) * Math.PI / 24;
            for (int j = 0; j <= SIDES; j++) {
                double yaw = j * Math.PI * 2 / SIDES;
                sphere[i][j] = new Vec3(Math.cos(pitch) * Math.cos(yaw), Math.sin(pitch),
                        Math.cos(pitch) * Math.sin(yaw));
            }
        }
    }

    static void release() {
        if (snapshot != null) {
            snapshot.destroyBuffers();
            snapshot = null;
        }
    }

    static void shell(Matrix4f pose, Vec3 center, double radius, float intensity) {
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.disableCull();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        var shader = RenderSystem.getShader();
        try {
            RenderSystem.setShader(GameRenderer::getPositionColorShader);
            var mesh = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
            for (int i = 0; i < sphere.length - 1; i++) {
                for (int j = 0; j < SIDES; j++) {
                    vertex(mesh, pose, center, radius, intensity, sphere[i][j]);
                    vertex(mesh, pose, center, radius, intensity, sphere[i+1][j]);
                    vertex(mesh, pose, center, radius, intensity, sphere[i+1][j+1]);
                    vertex(mesh, pose, center, radius, intensity, sphere[i][j+1]);
                }
            }
            BufferUploader.drawWithShader(mesh.buildOrThrow());
        } finally {
            RenderSystem.setShader(() -> shader);
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }

    private static void vertex(BufferBuilder out, Matrix4f pose, Vec3 center, double r, float power, Vec3 n) {
        double x = center.x + n.x*r, y = center.y + n.y*r, z = center.z + n.z*r;
        double rim = 1 - Math.abs((n.dot(center) + r) / Math.max(.001, Math.sqrt(x*x + y*y + z*z)));
        int alpha = (int)(power * (10 + 145 * rim * rim * rim));
        out.addVertex(pose, (float)x, (float)y, (float)z).setColor(255, 231, 194, alpha);
    }

    static void ripple(GuiGraphics gui, double t, float intensity) {
        var main = Minecraft.getInstance().getMainRenderTarget();
        int bound = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        // Leave custom shader framebuffers alone.
        if (bound != main.frameBufferId || main.width < 1 || main.height < 1) return;
        gui.flush();
        int previous = RenderSystem.getShaderTexture(0);
        var shader = RenderSystem.getShader();
        int read = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        boolean depth = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
        try {
            if (snapshot == null || snapshot.width != main.width || snapshot.height != main.height) {
                release();
                snapshot = new TextureTarget(main.width, main.height, false, Minecraft.ON_OSX);
                snapshot.setFilterMode(GL11.GL_LINEAR);
            }
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, bound);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, snapshot.frameBufferId);
            GL30.glBlitFramebuffer(0, 0, main.width, main.height, 0, 0, main.width, main.height,
                    GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, bound);
            RenderSystem.disableDepthTest();
            RenderSystem.setShader(GameRenderer::getPositionTexShader);
            RenderSystem.setShaderTexture(0, snapshot.getColorTextureId());
            var mesh = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX);
            for (int y = 0; y < 18; y++) for (int x = 0; x < 32; x++) {
                uv(mesh, gui, x, y, t, intensity);
                uv(mesh, gui, x, y+1, t, intensity);
                uv(mesh, gui, x+1, y+1, t, intensity);
                uv(mesh, gui, x+1, y, t, intensity);
            }
            BufferUploader.drawWithShader(mesh.buildOrThrow());
        } finally {
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, bound);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read);
            RenderSystem.setShaderTexture(0, previous);
            RenderSystem.setShader(() -> shader);
            if (depth) RenderSystem.enableDepthTest();
        }
    }

    private static void uv(BufferBuilder out, GuiGraphics gui, int x, int y, double t, float power) {
        float u = x / 32f, v = y / 18f;
        double r = Math.hypot(u - .5, v - .5);
        double front = (r - t * .82) * 11;
        float warp = (float)(.055 * power * Math.sin(t * Math.PI) * Math.exp(-front * front));
        out.addVertex(gui.pose().last().pose(), u * gui.guiWidth(), v * gui.guiHeight(), 0)
                .setUv(u - (u - .5f) * warp, 1 - v + (v - .5f) * warp);
    }
}
