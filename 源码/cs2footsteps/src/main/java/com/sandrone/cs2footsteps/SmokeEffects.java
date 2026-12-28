package com.sandrone.cs2footsteps;

import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.FogRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.FogType;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import net.neoforged.neoforge.common.NeoForge;

/** Client-only presentation. No world writes, entities, depth copies or shader-pack hooks. */
final class SmokeEffects {
    private static final Map<Integer, SmokeCloud> clouds = new LinkedHashMap<>();
    private static ClientLevel world;
    private static float inside, previous;
    private static int tint;
    private static final SmokeCloud.Scene scene = new SmokeCloud.Scene() {
        public boolean solid(BlockPos pos) {
            var block = world.getBlockState(pos);
            return !block.isAir() && !block.getCollisionShape(world, pos).isEmpty();
        }
        public int tint(BlockPos pos) {
            int light = LevelRenderer.getLightColor(world, pos);
            int block = LightTexture.block(light);
            int sky = Math.max(0, LightTexture.sky(light) - world.getSkyDarken());
            boolean red = false;
            if (block >= 3 && sky < 9) {
                for (var dir : net.minecraft.core.Direction.values()) {
                    var nearby = world.getBlockState(pos.relative(dir));
                    if ((nearby.is(Blocks.WAXED_WEATHERED_COPPER_BULB) || nearby.is(Blocks.REDSTONE_TORCH)
                            || nearby.is(Blocks.REDSTONE_WALL_TORCH)) && nearby.getLightEmission() > 0) {
                        red = true;
                        break;
                    }
                }
            }
            return color(block, sky, red);
        }
    };

    static int color(int block, int sky, boolean red) {
        int light = Math.max(block, sky);
        int lum = 26 + Math.min(15, light) * 11;
        int warm = sky >= 10 ? 12 : 0;
        return (lum + warm + (red ? 24 : 0)) << 16 | (lum + 5) << 8 | (lum + 12 - warm);
    }

    static void register() {
        var bus = NeoForge.EVENT_BUS;
        bus.addListener(SmokeEffects::tick);
        bus.addListener(SmokeEffects::render);
        bus.addListener(SmokeEffects::screen);
        // Raid blizzards may already have supplied a shorter terrain fog and cancelled the event.
        bus.addListener(EventPriority.LOWEST, true, SmokeEffects::fog);
        bus.addListener(SmokeEffects::fogColor);
        bus.addListener((net.neoforged.neoforge.event.level.LevelEvent.Unload e) -> {
            if (world == e.getLevel()) clear();
        });
        bus.addListener((ClientPlayerNetworkEvent.LoggingOut e) -> clear());
        bus.addListener((net.neoforged.neoforge.event.GameShuttingDownEvent e) -> clear());
    }

    private static void clear() {
        clouds.clear();
        world = null;
        previous = inside = 0;
        SmokeRenderer.clear();
    }

    static void accept(SmokeVolumePayload p) {
        var level = Minecraft.getInstance().level;
        if (world != level) clear();
        if (level == null || !level.dimension().location().equals(p.dimension())) return;
        world = level;
        long tick = world.getGameTime();
        switch (p.action()) {
            case SPAWN -> {
                if (clouds.size() >= 256 && !clouds.containsKey(p.id())) clouds.remove(clouds.keySet().iterator().next());
                var cloud = new SmokeCloud(p, tick);
                cloud.update(p.age(), scene);
                clouds.put(p.id(), cloud);
            }
            case HOLE -> {
                var cloud = clouds.get(p.id());
                if (cloud != null && cloud.volume.anchor().equals(p.anchor())) {
                    cloud.apply(p, tick);
                    cloud.update(p.age(), scene);
                }
            }
            case REMOVE -> {
                clouds.remove(p.id());
                if (clouds.isEmpty()) previous = inside = 0;
            }
        }
    }

    private static boolean observing() {
        var p = Minecraft.getInstance().player;
        return p != null && (p.isSpectator() || p.getTeam() != null && "cs2_cast".equals(p.getTeam().getName()));
    }

    private static void tick(ClientTickEvent.Post e) {
        var mc = Minecraft.getInstance();
        if (world != null && world != mc.level) clear();
        if (world == null || mc.isPaused()) return;
        long tick = world.getGameTime();
        clouds.values().removeIf(c -> c.expired(tick));
        if (clouds.isEmpty()) {
            previous = inside = 0;
            return;
        }
        var eye = mc.gameRenderer.getMainCamera().getPosition();
        float depth = 0;
        for (var cloud : clouds.values()) {
            int age = cloud.age(tick);
            cloud.update(age, scene);
            depth = Math.max(depth, cloud.immersion(eye, age));
        }
        if (depth > 0) tint = scene.tint(BlockPos.containing(eye));
        previous = inside;
        inside += (depth - inside) * (depth > inside ? .82f : .73f);
        if (inside < .005f) inside = 0;
    }

    private static void render(RenderLevelStageEvent e) {
        if (e.getStage() == RenderLevelStageEvent.Stage.AFTER_PARTICLES && world != null
                && world == Minecraft.getInstance().level && !clouds.isEmpty())
            SmokeRenderer.draw(e, clouds.values(), world.getGameTime());
    }

    private static boolean active() {
        return (inside > 0 || previous > 0) && world != null && world == Minecraft.getInstance().level;
    }

    static int overlayAlpha(float depth, boolean observer) {
        return Math.round((observer ? 102 : 253) * Math.clamp(depth, 0, 1));
    }

    static float fogDistance(float natural, float density) {
        if (density <= 0 || natural <= .55f) return natural;
        // Blend optical density, including at the last frame of the exit transition.
        float weight = density * density;
        return 1f / ((1 - weight) / natural + weight / .55f);
    }

    private static void screen(RenderGuiEvent.Pre e) {
        if (!active()) return;
        float partial = e.getPartialTick().getGameTimeDeltaPartialTick(false);
        int a = overlayAlpha(previous + (inside - previous) * partial, observing());
        var gui = e.getGuiGraphics();
        if (a > 0) gui.fill(0, 0, gui.guiWidth(), gui.guiHeight(), a << 24 | tint);
    }

    private static void fog(ViewportEvent.RenderFog e) {
        if (!active() || observing() || e.getType() != FogType.NONE || e.getMode() != FogRenderer.FogMode.FOG_TERRAIN) return;
        float natural = e.getFarPlaneDistance();
        float far = fogDistance(natural, inside);
        if (far >= natural) return;
        e.setNearPlaneDistance(Math.min(e.getNearPlaneDistance(), .08f + (far - .55f) * (1 - inside)));
        e.setFarPlaneDistance(far);
        e.setCanceled(true);
    }

    private static void fogColor(ViewportEvent.ComputeFogColor e) {
        if (!active() || observing()) return;
        e.setRed(e.getRed() + inside * ((tint >> 16 & 255) / 255f - e.getRed()));
        e.setGreen(e.getGreen() + inside * ((tint >> 8 & 255) / 255f - e.getGreen()));
        e.setBlue(e.getBlue() + inside * ((tint & 255) / 255f - e.getBlue()));
    }
}
