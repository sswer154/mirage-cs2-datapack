package local.cs2radar;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.common.NeoForge;

/**
 * CS2-style top-left circular rotating PvP radar.
 * No fullscreen big map, no zoom hotkey, no smoke circles — pure high-contrast tactical clarity.
 */
final class RadarHud {
    private static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath(TeamRadar.ID, "match_map");
    static final int CENTER_X = 64;
    static final int CENTER_Y = 64;
    static final int RADIUS = 56;
    static final int TEX_SIZE = 2 * RADIUS + 1;
    static final double VIEW_RANGE = 42.0;
    static final double SCALE = RADIUS / VIEW_RANGE;
    private static final double ELEVATION_THRESHOLD = 3.0;

    // Classic CS2 5-slot teammate palette (Blue, Green, Yellow, Orange, Purple).
    private static final int[] ALLY_COLORS = {
            0xff49b6ff,
            0xff4ee48a,
            0xfff5df4d,
            0xffff9b3d,
            0xffc77dff
    };

    private static final RadarTerrain terrain = new RadarTerrain();
    private static TeamRadar.Frame frame = TeamRadar.Frame.OFF;
    private static DynamicTexture texture;
    private static ClientLevel scannedLevel;
    private static final TextureState raster = new TextureState();

    static final class TextureState {
        private double x, z;
        private float yaw;
        private boolean ready;

        boolean update(double nextX, double nextZ, float nextYaw, boolean dirty) {
            double dx = nextX - x, dz = nextZ - z;
            // Both thresholds keep the projection error below a pixel at the rim.
            if (ready && !dirty && dx * dx + dz * dz < 0.25 * 0.25
                    && Math.abs(Mth.wrapDegrees(nextYaw - yaw)) < 0.6f) return false;
            x = nextX;
            z = nextZ;
            yaw = nextYaw;
            ready = true;
            return true;
        }
    }

    static void register(IEventBus bus) {
        bus.addListener((RegisterGuiLayersEvent e) -> e.registerAboveAll(ID, RadarHud::draw));
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut e) -> receive(TeamRadar.Frame.OFF));
    }

    static void receive(TeamRadar.Frame next) {
        frame = next;
        if (!next.active()) {
            scannedLevel = null;
            if (texture != null) {
                Minecraft.getInstance().getTextureManager().release(ID);
                texture = null;
            }
        }
    }

    /** Project a world XZ point into rotated radar screen offsets (right, down) around (0,0). */
    static double[] project(double wx, double wz, double ox, double oz, double cosYaw, double sinYaw) {
        double dx = wx - ox;
        double dz = wz - oz;
        double right = dx * (-cosYaw) + dz * (-sinYaw);
        double forward = dx * (-sinYaw) + dz * cosYaw;
        return new double[]{right * SCALE, -forward * SCALE};
    }

    static boolean active(String dimension) {
        return frame.active() && frame.dimension().equals(dimension);
    }

    private static void draw(GuiGraphics gui, DeltaTracker time) {
        var mc = Minecraft.getInstance();
        if (!com.sandrone.cs2fairplay.RadarToggle.visible()) {
            scannedLevel = null;
            return;
        }
        if (mc.level == null || mc.player == null || !active(mc.level.dimension().location().toString())) {
            return;
        }
        var view = mc.getCameraEntity();
        if (view == null || view.level() != mc.level) return;

        int bx = view.getBlockX(), by = view.getBlockY(), bz = view.getBlockZ();
        int now = mc.player.tickCount;
        if (texture == null) {
            texture = new DynamicTexture(TEX_SIZE, TEX_SIZE, false);
            mc.getTextureManager().register(ID, texture);
        }
        boolean changed = terrain.scan(mc.level, bx, by, bz, now, scannedLevel != mc.level);
        scannedLevel = mc.level;

        float partial = time.getGameTimeDeltaPartialTick(false);
        var origin = view.getPosition(partial);
        float yawDeg = view.getViewYRot(partial);
        float yawRad = yawDeg * Mth.DEG_TO_RAD;
        double cosYaw = Math.cos(yawRad);
        double sinYaw = Math.sin(yawRad);

        // Markers still interpolate every frame, independently of the terrain texture.
        if (raster.update(origin.x, origin.z, yawDeg, changed)) {
            terrain.renderRotated(texture.getPixels(), RADIUS, SCALE, origin.x, origin.z, yawRad);
            texture.upload();
        }

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        gui.blit(ID, CENTER_X - RADIUS, CENTER_Y - RADIUS, TEX_SIZE, TEX_SIZE,
                0f, 0f, TEX_SIZE, TEX_SIZE, TEX_SIZE, TEX_SIZE);
        RenderSystem.disableBlend();

        // 1. Bomb site letters (A / B) — Bomb mode only.
        for (var site : frame.sites()) {
            double[] rel = project(site.x(), site.z(), origin.x, origin.z, cosYaw, sinYaw);
            double dist = Math.hypot(rel[0], rel[1]);
            double clamp = dist > RADIUS - 9 ? (RADIUS - 9) / dist : 1.0;
            int sx = CENTER_X + (int) Math.round(rel[0] * clamp);
            int sy = CENTER_Y + (int) Math.round(rel[1] * clamp);
            drawSiteBadge(gui, mc, site.label(), sx, sy);
        }

        // 2. Teammate death crosses (fading X).
        for (var death : frame.deaths()) {
            double[] rel = project(death.x(), death.z(), origin.x, origin.z, cosYaw, sinYaw);
            if (Math.hypot(rel[0], rel[1]) > RADIUS - 5) continue;
            int dx = CENTER_X + (int) Math.round(rel[0]);
            int dy = CENTER_Y + (int) Math.round(rel[1]);
            int alpha = Mth.clamp(Math.round(death.fade() * 215), 40, 220);
            drawCross(gui, dx, dy, (alpha << 24) | 0x00d94848);
        }

        // 3. Dropped or planted C4 marker.
        var bomb = frame.bomb();
        if (bomb.state() != 0) {
            double[] rel = project(bomb.x(), bomb.z(), origin.x, origin.z, cosYaw, sinYaw);
            double dist = Math.hypot(rel[0], rel[1]);
            double clamp = dist > RADIUS - 6 ? (RADIUS - 6) / dist : 1.0;
            int bxScreen = CENTER_X + (int) Math.round(rel[0] * clamp);
            int byScreen = CENTER_Y + (int) Math.round(rel[1] * clamp);
            drawBombIcon(gui, bxScreen, byScreen, bomb.state() == 2, now);
            if (dist <= RADIUS - 6) {
                drawElevation(gui, bxScreen, byScreen, bomb.y() - origin.y);
            }
        }

        // 4. Teammates (CS2 color + facing chevron + optional C4 carrier halo + elevation).
        for (var ally : frame.allies()) {
            double[] rel = project(ally.x(), ally.z(), origin.x, origin.z, cosYaw, sinYaw);
            double dist = Math.hypot(rel[0], rel[1]);
            boolean clamped = dist > RADIUS - 5;
            double factor = clamped ? (RADIUS - 5) / dist : 1.0;
            int px = CENTER_X + (int) Math.round(rel[0] * factor);
            int py = CENTER_Y + (int) Math.round(rel[1] * factor);
            int color = ALLY_COLORS[Math.floorMod(ally.color(), ALLY_COLORS.length)];
            if (ally.hasBomb()) {
                // Warm gold/orange C4 carrier ring around teammate blip.
                gui.fill(px - 4, py - 4, px + 5, py + 5, 0xffffa629);
            }
            if (clamped) {
                // Edge indicator dot when teammate is beyond radar radius.
                gui.fill(px - 2, py - 2, px + 3, py + 3, 0xff0d1319);
                gui.fill(px - 1, py - 1, px + 2, py + 2, color);
            } else {
                drawDotWithHeading(gui, px, py, color, (ally.yaw() - yawDeg) * Mth.DEG_TO_RAD);
                drawElevation(gui, px, py, ally.y() - origin.y);
            }
        }

        // 5. Shared enemies (live red dots & fading last-known '?' markers).
        for (var enemy : frame.enemies()) {
            double[] rel = project(enemy.x(), enemy.z(), origin.x, origin.z, cosYaw, sinYaw);
            double dist = Math.hypot(rel[0], rel[1]);
            boolean clamped = dist > RADIUS - 5;
            double factor = clamped ? (RADIUS - 5) / dist : 1.0;
            int px = CENTER_X + (int) Math.round(rel[0] * factor);
            int py = CENTER_Y + (int) Math.round(rel[1] * factor);
            if (enemy.live()) {
                gui.fill(px - 3, py - 2, px + 4, py + 3, 0xff160505);
                gui.fill(px - 2, py - 3, px + 3, py + 4, 0xff160505);
                gui.fill(px - 2, py - 2, px + 3, py + 3, 0xffff2e2e);
                gui.fill(px - 1, py - 1, px + 2, py + 2, 0xffff6666);
                if (!clamped) drawElevation(gui, px, py, enemy.y() - origin.y);
            } else if (!clamped) {
                int alpha = Mth.clamp(Math.round(enemy.fade() * 235), 45, 235);
                int qCol = (alpha << 24) | 0x00ff5252;
                gui.drawCenteredString(mc.font, "?", px + 1, py - 4, qCol);
            }
        }

        // 6. Rotating North tick on the outer ring.
        double[] north = project(origin.x, origin.z - VIEW_RANGE, origin.x, origin.z, cosYaw, sinYaw);
        double nDist = Math.max(1.0, Math.hypot(north[0], north[1]));
        int nx = CENTER_X + (int) Math.round(north[0] / nDist * (RADIUS - 6));
        int ny = CENTER_Y + (int) Math.round(north[1] / nDist * (RADIUS - 6));
        gui.fill(nx - 3, ny - 3, nx + 4, ny + 4, 0xb00e141b);
        gui.drawCenteredString(mc.font, "N", nx + 1, ny - 3, 0xdcebf3f8);

        // 7. Self center arrow (always facing straight UP).
        drawSelfArrow(gui, CENTER_X, CENTER_Y);
    }

    private static void drawSelfArrow(GuiGraphics gui, int cx, int cy) {
        // Dark outline behind crisp upward chevron/triangle.
        gui.fill(cx - 1, cy - 5, cx + 2, cy - 3, 0xff0a0f14);
        gui.fill(cx - 2, cy - 3, cx + 3, cy - 1, 0xff0a0f14);
        gui.fill(cx - 3, cy - 1, cx + 4, cy + 3, 0xff0a0f14);
        // Pure white forward triangle.
        gui.fill(cx, cy - 4, cx + 1, cy - 3, 0xffffffff);
        gui.fill(cx - 1, cy - 3, cx + 2, cy - 1, 0xffffffff);
        gui.fill(cx - 2, cy - 1, cx + 3, cy + 1, 0xffffffff);
        gui.fill(cx - 2, cy + 1, cx - 1, cy + 2, 0xffffffff);
        gui.fill(cx + 2, cy + 1, cx + 3, cy + 2, 0xffffffff);
    }

    private static void drawDotWithHeading(GuiGraphics gui, int px, int py, int color, float relYawRad) {
        // Heading pointer rotated relative to viewer: relYaw=0 -> straight up (0, -1).
        double dirX = Math.sin(relYawRad);
        double dirY = -Math.cos(relYawRad);
        int tipX = px + (int) Math.round(dirX * 4.5);
        int tipY = py + (int) Math.round(dirY * 4.5);
        int midX = px + (int) Math.round(dirX * 3.0);
        int midY = py + (int) Math.round(dirY * 3.0);
        gui.fill(tipX - 1, tipY - 1, tipX + 2, tipY + 2, 0xff0d1319);
        gui.fill(midX, midY, midX + 1, midY + 1, 0xffffffff);
        gui.fill(tipX, tipY, tipX + 1, tipY + 1, 0xffffffff);
        // Rounded 5x5 dot with dark outline.
        gui.fill(px - 3, py - 2, px + 4, py + 3, 0xff0d1319);
        gui.fill(px - 2, py - 3, px + 3, py + 4, 0xff0d1319);
        gui.fill(px - 2, py - 2, px + 3, py + 3, color);
    }

    private static void drawElevation(GuiGraphics gui, int px, int py, double deltaY) {
        if (Math.abs(deltaY) < ELEVATION_THRESHOLD) return;
        int ax = px + 4;
        int ay = py - 4;
        if (deltaY > 0) {
            // Up chevron (above viewer).
            gui.fill(ax, ay, ax + 1, ay + 1, 0xffffffff);
            gui.fill(ax - 1, ay + 1, ax + 2, ay + 2, 0xffffffff);
        } else {
            // Down chevron (below viewer).
            gui.fill(ax - 1, ay, ax + 2, ay + 1, 0xffffffff);
            gui.fill(ax, ay + 1, ax + 1, ay + 2, 0xffffffff);
        }
    }

    private static void drawSiteBadge(GuiGraphics gui, Minecraft mc, String label, int sx, int sy) {
        gui.fill(sx - 5, sy - 5, sx + 6, sy + 6, 0xc8161a1f);
        gui.fill(sx - 4, sy - 4, sx + 5, sy + 5, 0xccdf8b24);
        gui.drawCenteredString(mc.font, label, sx + 1, sy - 3, 0xffffffff);
    }

    private static void drawBombIcon(GuiGraphics gui, int bx, int by, boolean planted, int tick) {
        if (planted) {
            int pulse = (tick / 3) % 4;
            int r = 5 + pulse * 2;
            int ringAlpha = (210 - pulse * 45) << 24;
            int ringColor = ringAlpha | ((tick / 5) % 2 == 0 ? 0x00ff3b30 : 0x00ffd23f);
            gui.fill(bx - r, by - r, bx + r + 1, by - r + 1, ringColor);
            gui.fill(bx - r, by + r, bx + r + 1, by + r + 1, ringColor);
            gui.fill(bx - r, by - r, bx - r + 1, by + r + 1, ringColor);
            gui.fill(bx + r, by - r, bx + r + 1, by + r + 1, ringColor);
        }
        // High-contrast CS2 C4 charge silhouette (dark border + warm red/orange charge + blinking LED).
        gui.fill(bx - 4, by - 3, bx + 5, by + 4, 0xff140806);
        gui.fill(bx - 3, by - 2, bx + 4, by + 3, planted ? 0xffff382e : 0xffff8c24);
        gui.fill(bx - 2, by - 1, bx + 3, by + 2, 0xff3b1812);
        int led = ((tick / (planted ? 4 : 10)) % 2 == 0) ? 0xfffff066 : 0xffff382e;
        gui.fill(bx - 1, by, bx + 2, by + 1, led);
    }

    private static void drawCross(GuiGraphics gui, int cx, int cy, int color) {
        for (int i = -2; i <= 2; i++) {
            gui.fill(cx + i, cy + i, cx + i + 1, cy + i + 1, color);
            gui.fill(cx + i, cy - i, cx + i + 1, cy - i + 1, color);
        }
    }
}
