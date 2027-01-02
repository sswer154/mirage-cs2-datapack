package local.cs2radar;

import io.netty.buffer.Unpooled;
import java.util.List;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;
import net.minecraft.util.Mth;

public final class RadarRegression {
    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }

    private static void approx(double actual, double expected, String label) {
        if (Math.abs(actual - expected) > 1.0e-4) {
            throw new AssertionError(label + ": expected=" + expected + " actual=" + actual);
        }
    }

    public static void main(String[] args) {
        var scan = new RadarTerrain.Schedule();
        var covered = new java.util.BitSet();
        int batches = 0;
        for (int tick = 0; tick < 40; tick++) {
            if (!scan.advance(tick, false, -17, 60, 14)) continue;
            check(scan.end - scan.first <= 11, "bounded columns per tick");
            check(!scan.advance(tick, false, -17, 60, 14), "no repeated scan within frame burst");
            covered.set(scan.first, scan.end);
            batches++;
        }
        check(covered.cardinality() == RadarTerrain.SAMPLE_SIZE && batches == 9, "idle scan coverage");
        check(scan.advance(40, false, -17, 60, 14) && !scan.reset, "idle refresh");
        check(scan.advance(41, false, 500, 60, 14) && scan.x == 500, "teleport recenters");
        check(scan.advance(42, false, 500, 64, 14) && scan.reset, "new floor");
        check(scan.advance(42, true, 500, 64, 14) && scan.reset, "new dimension");
        check(scan.advance(1, false, 500, 64, 14) && scan.reset, "clock rollback");
        var raster = new RadarHud.TextureState();
        check(raster.update(5, 4, 179.9f, false), "initial raster");
        for (int i = 0; i < 1000; i++) check(!raster.update(5, 4, -179.9f, false), "idle yaw wrap");
        check(!raster.update(5.2, 4, 179.9f, false) && raster.update(5.3, 4, 179.9f, false), "movement threshold");
        check(raster.update(5.3, 4, -179.2f, false), "heading threshold");
        check(raster.update(5.3, 4, -179.2f, true), "terrain changed");
        int uploads = 0;
        for (int i = 0; i < 1000; i++) if (raster.update(i * 0.05, 0, 0, false)) uploads++;
        check(uploads > 150 && uploads <= 201, "continuous walk upload budget");
        // 1. Mode filtering: PvP only (Bomb + DM), strictly exclude PvE (Challenge phase 9 + Icebreaker).
        check("cs2_t".equals(MatchRadar.resolveSide(3, 1, 0, "cs2_t", false)), "bomb T active");
        check("cs2_ct".equals(MatchRadar.resolveSide(4, 1, 0, "cs2_ct", false)), "bomb CT active");
        check(MatchRadar.resolveSide(3, 0, 0, "cs2_t", false) == null, "bomb outside match off");
        check("cs2dm_t_1".equals(MatchRadar.resolveSide(8, 0, 1, "cs2dm_t_1", false)), "team DM active");
        check("".equals(MatchRadar.resolveSide(8, 0, 1, "solo", false)), "FFA DM active with no allies");
        check(MatchRadar.resolveSide(9, 0, 0, "cs2_ct", false) == null, "challenge PvE excluded");
        check(MatchRadar.resolveSide(9, 1, 0, "cs2_t", false) == null, "challenge PvE always excluded");
        check(MatchRadar.resolveSide(3, 1, 0, "cs2_t", true) == null, "icebreaker PvE excluded");
        check(MatchRadar.resolveSide(0, 0, 0, "cs2_t", false) == null, "lobby excluded");

        // 2. Opposing team checks.
        check(MatchRadar.isOppositeTeam("cs2_t", "cs2_ct") && MatchRadar.isOppositeTeam("cs2_ct", "cs2_t"), "bomb rivals");
        check(!MatchRadar.isOppositeTeam("cs2_t", "cs2_t"), "same bomb team");
        check(MatchRadar.isOppositeTeam("cs2dm_t_a", "cs2dm_ct_b"), "dm rivals");
        check(!MatchRadar.isOppositeTeam("cs2dm_t_a", "cs2dm_t_b"), "dm same side");
        check(MatchRadar.isOppositeTeam("", "anything"), "FFA everyone is enemy");

        // Enemy positions come only from a personal or team sighting, never mere proximity.
        Vec3 forward = new Vec3(0, 0, 1);
        check(RadarSight.inView(forward, forward.scale(72)), "front at range limit");
        check(!RadarSight.inView(forward, forward.scale(72.1)), "outside range");
        check(!RadarSight.inView(forward, forward.reverse()), "behind at footstep range");
        check(!RadarSight.inView(forward, Vec3.ZERO), "coincident sample has no bearing");
        for (int sign : new int[]{-1, 1}) {
            check(RadarSight.inView(forward, forward.yRot((float)Math.toRadians(35 * sign))), "inside HUD cone");
            check(!RadarSight.inView(forward, forward.yRot((float)Math.toRadians(37 * sign))), "outside HUD cone");
            check(!RadarSight.inView(forward, new Vec3(0, 3 * sign, 2)), "outside vertical cone");
        }
        var a = new UUID(0, 1);
        var b = new UUID(0, 2);
        String solo = MatchRadar.resolveSide(8, 0, 1, "cs2dm_s_a", false);
        check("".equals(solo) && MatchRadar.isOppositeTeam(solo, "cs2dm_s_bot"), "FFA roster bot");
        check(!MatchRadar.SpotGroup.of("world", solo, a).equals(MatchRadar.SpotGroup.of("world", solo, b)),
                "FFA bot sightings stay personal");
        var ct = MatchRadar.SpotGroup.of("world", "cs2_ct", a);
        check(ct.equals(MatchRadar.SpotGroup.of("world", "cs2_ct", b)), "share with same-side observer");
        check(!ct.equals(MatchRadar.SpotGroup.of("world", "cs2_t", b)), "opponents never share");
        check(!ct.equals(MatchRadar.SpotGroup.of("other", "cs2_ct", b)), "no cross-dimension spotting");
        check(!MatchRadar.SpotGroup.of("world", "", a).equals(MatchRadar.SpotGroup.of("world", "", b)),
                "free-for-all spots are private");
        var spot = new MatchRadar.Spot(4, 64, 7, 100);
        check(spot.marker(104).live(), "last sighting grace");
        for (int tick = 105; tick <= 154; tick++) {
            var faded = spot.marker(tick);
            check(faded != null && !faded.live(), "old sighting fades");
            check(faded.x() == 4 && faded.y() == 64 && faded.z() == 7, "lost target cannot move its marker");
        }
        check(spot.marker(155) == null, "lost sighting expires without renewal");

        // 3. Heading-up rotation projection math (forward always maps to -screenY, right to +screenX).
        // Yaw=0 faces South (+Z), right is West (-X).
        double[] southFwd = RadarHud.project(0, 10, 0, 0, Math.cos(0), Math.sin(0));
        approx(southFwd[0], 0.0, "yaw=0 forward X");
        approx(southFwd[1], -10.0 * RadarHud.SCALE, "yaw=0 forward Y (up)");
        double[] southRight = RadarHud.project(-10, 0, 0, 0, Math.cos(0), Math.sin(0));
        approx(southRight[0], 10.0 * RadarHud.SCALE, "yaw=0 right X");
        approx(southRight[1], 0.0, "yaw=0 right Y");

        // Yaw=180 faces North (-Z), right is East (+X).
        double rad180 = 180.0 * Mth.DEG_TO_RAD;
        double[] northFwd = RadarHud.project(0, -10, 0, 0, Math.cos(rad180), Math.sin(rad180));
        approx(northFwd[0], 0.0, "yaw=180 forward X");
        approx(northFwd[1], -10.0 * RadarHud.SCALE, "yaw=180 forward Y (up)");
        double[] northRight = RadarHud.project(10, 0, 0, 0, Math.cos(rad180), Math.sin(rad180));
        approx(northRight[0], 10.0 * RadarHud.SCALE, "yaw=180 right X");
        approx(northRight[1], 0.0, "yaw=180 right Y");

        // Yaw=90 faces West (-X), right is North (-Z).
        double rad90 = 90.0 * Mth.DEG_TO_RAD;
        double[] westFwd = RadarHud.project(-10, 0, 0, 0, Math.cos(rad90), Math.sin(rad90));
        approx(westFwd[0], 0.0, "yaw=90 forward X");
        approx(westFwd[1], -10.0 * RadarHud.SCALE, "yaw=90 forward Y (up)");
        double[] westRight = RadarHud.project(0, -10, 0, 0, Math.cos(rad90), Math.sin(rad90));
        approx(westRight[0], 10.0 * RadarHud.SCALE, "yaw=90 right X");
        approx(westRight[1], 0.0, "yaw=90 right Y");

        // 4. Floor classification semantics: stairs/ramps/doors are walkable, never false walls.
        byte ramp = RadarTerrain.classifyColumn(true, 1, true, false, false);
        byte door = RadarTerrain.classifyColumn(true, 0, false, true, false);
        byte floor = RadarTerrain.classifyColumn(true, 0, false, false, false);
        byte lower = RadarTerrain.classifyColumn(false, 0, false, false, true);
        byte wall = RadarTerrain.classifyColumn(false, 0, false, false, false);
        check(ramp == RadarTerrain.RAMP && RadarTerrain.isWalkable(ramp), "stair/ramp walkable");
        check(door == RadarTerrain.DOOR && RadarTerrain.isWalkable(door), "door walkable");
        check(floor == 0 && RadarTerrain.isWalkable(floor), "floor walkable");
        check(lower == RadarTerrain.LOWER && !RadarTerrain.isWalkable(lower), "lower level distinct from wall");
        check(wall == RadarTerrain.WALL && !RadarTerrain.isWalkable(wall), "solid wall blocked");

        // 5. Network Frame round-trip codec test.
        var frame = new TeamRadar.Frame(
                true, "minecraft:overworld",
                List.of(new TeamRadar.Ally(12.5, 65.0, -8.25, 92.0f, 2, true)),
                List.of(new TeamRadar.Enemy(-4.0, 68.0, 14.5, true, 1.0f),
                        new TeamRadar.Enemy(2.0, 64.0, 9.0, false, 0.4f)),
                new TeamRadar.Bomb(1, 5.25, 64.0, -3.5),
                List.of(new TeamRadar.Site("A", 20.0, -15.0), new TeamRadar.Site("B", -22.0, 18.0)),
                List.of(new TeamRadar.DeathMark(1.0, 2.0, 0.7f)));
        var buf = Unpooled.buffer();
        TeamRadar.Frame.CODEC.encode(buf, frame);
        var decoded = TeamRadar.Frame.CODEC.decode(buf);
        check(frame.equals(decoded), "Frame codec round-trip");
        RadarHud.receive(decoded);
        check(RadarHud.active("minecraft:overworld") && !RadarHud.active("minecraft:the_nether"), "radar input dimension");
        RadarHud.receive(TeamRadar.Frame.OFF);
        check(!RadarHud.active("minecraft:overworld"), "no radar input outside active match");
        check(buf.readableBytes() == 0, "Frame codec exact byte consumption");

        System.out.println("RadarRegression passed (sight, sharing, expiry, PvP/PvE, rotation, terrain, packets)");
    }
}
