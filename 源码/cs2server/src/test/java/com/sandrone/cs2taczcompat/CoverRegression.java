package com.sandrone.cs2taczcompat;

import com.google.gson.Gson;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public final class CoverRegression {
    private static int count;
    private static void check(boolean valid, String label) {
        if (!valid) throw new AssertionError(label);
        count++;
    }

    public static void main(String[] args) throws Exception {
        for (boolean logs : new boolean[]{true, false}) {
            for (boolean he : new boolean[]{true, false}) {
                var toggles = new CoverRules(logs, he, java.util.Set.of("disabled"), java.util.Map.of());
                check(toggles.logsFor("active") == logs && toggles.doorsFor("active") == he, "independent toggles");
                check(!toggles.logsFor("disabled") && !toggles.doorsFor("disabled"), "map exclusion");
            }
        }
        var rules = new Gson().fromJson(Files.readString(Path.of(args[0])), CoverRules.class);
        check(rules.heDoors() && rules.strippedLogs() && rules.disabledMaps().isEmpty(), "PvP defaults");
        check(rules.doors().size() == 4 && rules.doors().get("nuke").size() == 5
                && rules.doors().get("inferno").size() == 2 && rules.doors().get("cache").size() == 1
                && rules.doors().get("overpass").size() == 1, "map ownership");
        var id = ResourceLocation.parse("tacz:ak47");
        check(WoodProfile.forGun(id, "sniper").retained == .75f, "sniper");
        check(WoodProfile.forGun(ResourceLocation.parse("tacz:deagle"), "pistol").retained == .65f, "deagle");
        check(WoodProfile.forGun(ResourceLocation.parse("tacz:deagle_golden"), "pistol").retained == .65f, "gold");
        check(WoodProfile.forGun(id, "rifle").retained == .55f && WoodProfile.forGun(id, "mg").retained == .55f, "rifle");
        check(WoodProfile.forGun(id, "smg").retained == .35f && WoodProfile.forGun(id, "pistol").retained == .35f, "light");
        for (var type : new String[]{"shotgun", "rpg", "unknown"})
            check(WoodProfile.forGun(id, type) == WoodProfile.STOP, "blocked " + type);
        for (int phase = 0; phase <= 10; phase++) {
            check(Arena.live(phase, 0, 0) == (phase == 3 || phase == 4 || phase == 8), "phase " + phase);
            check(!Arena.live(phase, 0, 1), "paused");
        }
        check(!Arena.live(3, 1, 0) && !Arena.live(4, 2, 0), "no practice");
        var door = new AABB(0, 0, .8125, 1, 1, 1);
        for (double distance : new double[]{2.499, 2.5, 2.501}) {
            var center = new Vec3(.5, .45, 1 + distance);
            check((ArenaDoor.nearest(door, center).distanceTo(center) <= ArenaDoor.RADIUS)
                    == (distance <= 2.5), "surface threshold");
        }
        var cell = new BlockPos(-1, 60, 10);
        var from = new Vec3(-2, 60.5, 10.5);
        var to = new Vec3(4, 60.5, 10.5);
        for (var profile : WoodProfile.values()) {
            var path = new WoodPassage(profile);
            check(path.traverse(cell, from, to) == (profile != WoodProfile.STOP), "straight " + profile);
            if (profile == WoodProfile.STOP) continue;
            check(path.before(.5) && !path.past(1.5) && path.past(2), "ordered impact");
            check(!path.reachEntry(.5) && !path.reachExit(.5), "no feedback beyond stopped bullet");
            check(!path.traverse(cell.east(), from, to) && !path.traverse(cell.east(3), from, to), "one layer");
            check(path.currentHit(new AABB(1, 60, 10, 2, 62, 11), from, to).isPresent(), "current");
            check(path.currentHit(new AABB(1, 60, 11, 2, 62, 12), from, to).isEmpty(), "history only");
            check(path.reachEntry(2) && path.reachExit(2) && !path.reachExit(3), "one exit");
            check(!path.traverse(cell, to, from), "no re-entry");
            for (int steps = 2; steps <= 9; steps++) {
                var slow = new WoodPassage(profile);
                for (int i = 0; i < steps; i++) {
                    var start = new Vec3(-1 + i / (double) steps, 60.5, 10.5);
                    var end = start.add(1.0 / steps, 0, 0);
                    check(slow.traverse(cell, start, end), "split tick");
                    check(slow.reachEntry(start.distanceTo(end)) == (i == 0), "entry once");
                    check(slow.reachExit(start.distanceTo(end)) == (i + 1 == steps), "exit once");
                }
                check(slow.retained() == profile.retained && Math.abs(slow.entry().distanceTo(slow.exit()) - 1) < 1e-6,
                        "single multiplier");
            }
        }
        var diagonal = new WoodPassage(WoodProfile.RIFLE);
        check(!diagonal.traverse(cell, new Vec3(-2, 60.5, 9), new Vec3(1, 60.5, 12)), "diagonal too deep");
        check(new WoodPassage(WoodProfile.SNIPER).traverse(cell, new Vec3(-2, 60.5, 9),
                new Vec3(1, 60.5, 12)), "higher depth");
        check(!diagonal.traverse(cell, from, from) && !diagonal.traverse(cell, cell.getCenter(), to), "inside/zero");
        check(diagonal.traverse(cell, new Vec3(-2, 60.2, 10.2), new Vec3(-.9, 60.2, 10.2)), "enter");
        check(!diagonal.traverse(cell, new Vec3(-.9, 60.2, 10.2), new Vec3(.1, 60.9, 10.9)), "carry over");
        System.out.println("CoverRegression passed " + count);
    }
}
