package com.sandrone.cs2ai;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.ParticleStatus;
import net.minecraft.client.renderer.FogRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.FogType;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.joml.Matrix4f;

final class RaidSceneClient {
    private static RaidScene scene = new RaidScene();
    private static float exposure;
    private static long tick;

    static void register() {
        var bus = NeoForge.EVENT_BUS;
        bus.addListener(RaidSceneClient::step);
        bus.addListener(RaidSceneClient::beacons);
        bus.addListener(EventPriority.HIGHEST, RaidSceneClient::shade);
        bus.addListener(RaidSceneClient::fog);
    }

    static void clear() {
        scene = new RaidScene();
        exposure = 0;
        tick = 0;
    }

    private static boolean inWorld(Minecraft mc) {
        return mc.level != null && mc.level.dimension() == Level.OVERWORLD && mc.player != null;
    }

    private static BlockPos participant(Minecraft mc) {
        return inWorld(mc) && mc.getCameraEntity() == mc.player && mc.player.isAlive() && !mc.player.isSpectator()
                ? mc.player.blockPosition() : null;
    }

    static void receive(CompoundTag data) {
        if (!data.contains("origin")) clear();
        else {
            if (data.contains("weatherTick")) tick = data.getInt("weatherTick");
            scene.receive(data, participant(Minecraft.getInstance()));
        }
    }

    // Apply before vanilla HUD and menus. Leave gamma, effects and the light texture alone.
    private static void shade(RenderGuiEvent.Pre event) {
        if (scene.origin == null) return;
        var mc = Minecraft.getInstance();
        float shade = scene.shade(participant(mc), mc.options.hideLightningFlash().get(),
                event.getPartialTick().getGameTimeDeltaPartialTick(false));
        shade = RaidVision.shade(shade, RaidVisionClient.enabled());
        int alpha = Math.round(255 * Math.abs(shade));
        if (alpha == 0) return;
        var gui = event.getGuiGraphics();
        gui.fill(0, 0, gui.guiWidth(), gui.guiHeight(), alpha << 24 | (shade < 0 ? 0xffffff : 0));
        gui.flush();
    }

    private static void step(ClientTickEvent.Post event) {
        if (scene.origin == null) return;
        var mc = Minecraft.getInstance();
        if (!inWorld(mc)) {
            clear();
            return;
        }
        if (mc.isPaused()) return;
        scene.step(participant(mc));
        var camera = mc.getCameraEntity();
        if (camera == null) { exposure = 0; return; }
        if (!scene.paused) ++tick;
        var p = camera.blockPosition();
        var sky = BlockPos.containing(camera.getEyePosition());
        var level = mc.level;
        boolean deck = scene.snow && scene.inside(RaidLighting.Area.DECK, p)
                && level.hasChunkAt(sky) && level.canSeeSky(sky);
        exposure = Math.clamp(exposure + (deck ? .06f : -.12f), 0, 1);
        if (scene.paused) return;
        if (scene.inside(RaidLighting.Area.BEND, p) && tick % 220 == 34) {
            level.playLocalSound(camera.getX(), camera.getY(), camera.getZ(), SoundEvents.PISTON_CONTRACT,
                    SoundSource.AMBIENT, .16f, .55f, false);
        }
        if (!deck) return;
        float gust = RaidScene.gust(tick);
        if (tick % 240 == 42) {
            level.playLocalSound(camera.getX(), camera.getY(), camera.getZ(), SoundEvents.BREEZE_IDLE_AIR,
                    SoundSource.WEATHER, .36f * exposure, .68f, false);
        }
        var particles = mc.options.particles().get();
        if (particles == ParticleStatus.MINIMAL) return;
        int count = particles == ParticleStatus.DECREASED ? 1 : 2 + Math.round(4 * gust);
        var random = level.random;
        for (int i = 0; i < count; ++i) {
            double x = camera.getX() + random.nextDouble() * 27 - 18;
            double z = camera.getZ() + random.nextDouble() * 26 - 13;
            double y = camera.getEyeY() + random.nextDouble() * 5;
            var at = BlockPos.containing(x, y, z);
            if (!level.hasChunkAt(at) || !level.canSeeSky(at) || !level.isEmptyBlock(at)) continue;
            var flake = mc.particleEngine.createParticle(ParticleTypes.SNOWFLAKE, x, y, z, 0, 0, 0);
            if (flake != null) {
                flake.setParticleSpeed((.26 + .45 * gust) * exposure, -.09, -.09);
                flake.setLifetime(20 + random.nextInt(12));
            }
        }
    }

    private static void fog(ViewportEvent.RenderFog event) {
        if (exposure <= 0 || !inWorld(Minecraft.getInstance()) || event.getType() != FogType.NONE
                || event.getMode() != FogRenderer.FogMode.FOG_TERRAIN) return;
        float far = event.getFarPlaneDistance();
        float target = 68 - 20 * RaidScene.gust(tick);
        // Preserve shorter vanilla view distances and existing status-effect fog.
        if (far <= target || event.getNearPlaneDistance() <= 0) return;
        float near = event.getNearPlaneDistance();
        event.setFarPlaneDistance(far + (target - far) * exposure);
        event.setNearPlaneDistance(near + (Math.min(near, target * .48f) - near) * exposure);
        event.setCanceled(true);
    }

    // Depth-tested small lenses on the installed bulbs. Keep collision and light data server-side.
    private static void beacons(RenderLevelStageEvent event) {
        if (scene.marks.length == 0 || event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES) return;
        var mc = Minecraft.getInstance();
        if (!inWorld(mc)) return;
        var camera = event.getCamera().getPosition();
        var buffers = mc.renderBuffers().bufferSource();
        var type = RenderType.debugQuads();
        var poses = event.getPoseStack();
        boolean reduced = mc.options.hideLightningFlash().get();
        for (var p : scene.marks) {
            if (p.distToCenterSqr(camera) > 48 * 48 || !mc.level.hasChunkAt(p)
                    || mc.level.getBlockState(p) != RaidLighting.replacement(true)) continue;
            int light = 226;
            if (scene.inside(RaidLighting.Area.ENGINE, p) && scene.flicker(reduced)) light = 75;
            if (scene.inside(RaidLighting.Area.BEND, p) && !reduced && !scene.paused
                    && Math.floorMod(tick + p.asLong(), 183) < 8) light = 100;
            var vertices = buffers.getBuffer(type);
            poses.pushPose();
            poses.translate(p.getX() + .5 - camera.x, p.getY() + .5 - camera.y, p.getZ() + .5 - camera.z);
            var pose = poses.last().pose();
            for (int axis = 0; axis < 3; ++axis) {
                // Only the three faces on the camera side can be visible.
                double d = switch (axis) {
                    case 0 -> camera.x - p.getX();
                    case 1 -> camera.y - p.getY();
                    default -> camera.z - p.getZ();
                };
                float sign = d < .5 ? -1 : 1;
                corner(vertices, pose, axis, sign, -.32f, -.19f, light);
                corner(vertices, pose, axis, sign,  .32f, -.19f, light);
                corner(vertices, pose, axis, sign,  .32f,  .19f, light);
                corner(vertices, pose, axis, sign, -.32f,  .19f, light);
            }
            poses.popPose();
        }
        buffers.endBatch(type);
    }

    private static void corner(VertexConsumer v, Matrix4f pose, int axis, float sign, float u, float w, int red) {
        float f = .502f * sign;
        u *= sign;
        switch (axis) {
            case 0 -> v.addVertex(pose, f, u, w).setColor(red, 8, 5, 235);
            case 1 -> v.addVertex(pose, w, f, u).setColor(red, 8, 5, 235);
            default -> v.addVertex(pose, u, w, f).setColor(red, 8, 5, 235);
        }
    }
}
