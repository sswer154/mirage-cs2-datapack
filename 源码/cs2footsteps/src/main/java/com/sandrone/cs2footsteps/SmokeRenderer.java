package com.sandrone.cs2footsteps;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Vector3f;

/** One depth-tested, back-to-front batch. Only the tiny radial alpha texture persists on the GPU. */
final class SmokeRenderer {
    private static final ArrayList<SmokeCloud.Puff> batch = new ArrayList<>();
    private static final Comparator<SmokeCloud.Puff> FAR = Comparator.comparingDouble(p -> -p.distance);
    private static ResourceLocation texture;

    static void clear() {
        batch.clear();
        if (texture != null) {
            Minecraft.getInstance().getTextureManager().release(texture);
            texture = null;
        }
    }

    private static ResourceLocation puffTexture() {
        if (texture != null) return texture;
        var image = new NativeImage(64, 64, false);
        for (int y = 0; y < 64; y++) for (int x = 0; x < 64; x++) {
            double dx = (x - 31.5) / 31, dy = (y - 31.5) / 31;
            double turbulence = .042 * Math.cos(9 * dx + 3 * dy) * Math.sin(7 * dy - dx)
                    + .026 * Math.sin(16 * dx - 7 * dy);
            double w = Math.clamp((.97 - Math.hypot(dx, dy) + turbulence) / .39, 0, 1);
            int alpha = (int)(255 * w * w * (3 - 2 * w));
            int grey = (int)(238 + turbulence * 172);
            image.setPixelRGBA(x, y, alpha << 24 | grey * 0x010101);
        }
        var tex = new DynamicTexture(image);
        tex.setFilter(true, false);
        texture = Minecraft.getInstance().getTextureManager().register("cs2_smoke", tex);
        return texture;
    }

    static void draw(RenderLevelStageEvent e, Collection<SmokeCloud> clouds, long tick) {
        var camera = e.getCamera();
        var eye = camera.getPosition();
        double partial = e.getPartialTick().getGameTimeDeltaPartialTick(false);
        batch.clear();
        for (var cloud : clouds) {
            var pos = cloud.volume.anchor();
            if (!e.getFrustum().isVisible(new AABB(pos).inflate(7, 5, 7))) continue;
            double age = cloud.age(tick) + partial;
            float fade = cloud.fade(age);
            fade *= fade; // Account for overlapping layers during the final fade.
            for (var p : cloud.shell) {
                double dx = p.x - eye.x, dy = p.y - eye.y, dz = p.z - eye.z;
                p.distance = dx * dx + dy * dy + dz * dz;
                // Let the immersion overlay take over before a quad crosses the near plane.
                float near = (float)Math.clamp((Math.sqrt(p.distance) - .15) / .75, 0, 1);
                p.opacity = near * fade;
                if (p.opacity > .01) batch.add(p);
            }
        }
        if (batch.isEmpty()) return;
        batch.sort(FAR);
        var pose = e.getPoseStack().last().pose();
        var right = new Vector3f(1, 0, 0).rotate(camera.rotation());
        var up = new Vector3f(0, 1, 0).rotate(camera.rotation());
        var shader = RenderSystem.getShader();
        int previous = RenderSystem.getShaderTexture(0);
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.disableCull();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        try {
            RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
            RenderSystem.setShaderTexture(0, puffTexture());
            var mesh = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
            for (var p : batch) {
                float x = (float)(p.x - eye.x), y = (float)(p.y - eye.y), z = (float)(p.z - eye.z);
                float w = p.size * (.97f + .03f * (float)Math.sin(((tick & 65535) + partial) * .073 + (p.seed & 1023)));
                int a = (int)(255 * p.opacity);
                for (int k = 0; k < 4; k++) {
                    float u = k == 1 || k == 2 ? 1 : -1, v = k < 2 ? -1 : 1;
                    float dx = (u * right.x + v * up.x) * w;
                    float dy = (u * right.y + v * up.y) * w;
                    float dz = (u * right.z + v * up.z) * w;
                    if (p.clip != 0) {
                        dx = limit(dx, p, 1);
                        dy = limit(dy, p, 4);
                        dz = limit(dz, p, 16);
                        // Crop the texture with the face. Stretching a transparent rim to
                        // every clipped edge leaves a sightline across slab-height smoke.
                        u = projected(dx, dy, dz, right, w);
                        v = projected(dx, dy, dz, up, w);
                    }
                    mesh.addVertex(pose, x + dx, y + dy, z + dz)
                            .setUv((p.seed & 1) == 0 ? (u + 1) / 2 : (1 - u) / 2, (v + 1) / 2)
                            .setColor(p.tint >> 16 & 255, p.tint >> 8 & 255, p.tint & 255, a);
                }
            }
            BufferUploader.drawWithShader(mesh.buildOrThrow());
        } finally {
            batch.clear();
            RenderSystem.setShaderTexture(0, previous);
            RenderSystem.setShader(() -> shader);
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }

    static float projected(float x, float y, float z, Vector3f axis, float width) {
        return Math.clamp(axis.dot(x, y, z) / width, -1f, 1f);
    }

    static float limit(float d, SmokeCloud.Puff p, int negative) {
        return (p.clip & (d < 0 ? negative : negative * 2)) == 0 ? d : Math.clamp(d, -p.half, p.half);
    }
}
