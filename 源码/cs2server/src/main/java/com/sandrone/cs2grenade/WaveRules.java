package com.sandrone.cs2grenade;

import com.google.gson.Gson;
import java.util.List;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.phys.Vec3;

/** A data pack reload publishes the complete rules together or keeps the last known good set. */
record WaveRules(double[] damage, double armor, double wall, double floor, int visualRange,
                 int soundRange, double shake, double distortion, double ring, List<String> separateSites, List<Isolation> isolations) {
    private static final int[] DISTANCE = {0,10,15,20,25,28,30,32,35,40,45,50,55,60};
    private static final WaveRules DEFAULT = new WaveRules(new double[]{50,50,44,37,30,25,23,20,17,13,10,5,2,0},
            .8, .35, .08, 80, 120, 1, 1, 1, List.of("nuke"), List.of());
    private static volatile WaveRules rules = DEFAULT;
    static WaveRules current() { return rules; }

    record Isolation(String map, String dimension, int[] a, int[] b) {
        private static boolean contains(int[] box, Vec3 p) {
            return p.x >= box[0] && p.x < box[3] + 1.0 && p.y >= box[1] && p.y < box[4] + 1.0
                    && p.z >= box[2] && p.z < box[5] + 1.0;
        }
        private static boolean valid(int[] box) {
            return box != null && box.length == 6 && box[0] <= box[3] && box[1] <= box[4] && box[2] <= box[5];
        }
        boolean separates(String active, String level, Vec3 from, Vec3 to) {
            return map.equals(active) && dimension.equals(level)
                    && (contains(a, from) && contains(b, to) || contains(b, from) && contains(a, to));
        }
    }

    double hp(double distance, boolean vest, double cover) {
        if (!(distance >= 0 && distance < 60)) return 0;
        int i = 1;
        while (distance > DISTANCE[i]) i++;
        double t = (distance - DISTANCE[i-1]) / (DISTANCE[i] - DISTANCE[i-1]);
        double base = damage[i-1] + t * (damage[i] - damage[i-1]);
        return base * (vest ? armor : 1) * cover;
    }

    void validate() {
        if (damage == null || damage.length != DISTANCE.length || damage[damage.length - 1] != 0
                || visualRange < 1 || visualRange > 160 || soundRange < 1 || soundRange > 256
                || separateSites == null || isolations == null || floor > wall) throw new IllegalArgumentException("curve, range or isolation");
        double previous = 1000;
        for (double hp : damage) {
            if (!(hp >= 0 && hp <= previous)) throw new IllegalArgumentException("damage must not increase");
            previous = hp;
        }
        for (double x : new double[]{armor,wall,floor,shake,distortion,ring}) {
            if (!(x >= 0 && x <= 1)) throw new IllegalArgumentException("multiplier outside 0..1");
        }
        for (var pair : isolations) {
            if (pair.map == null || pair.map.isBlank() || pair.dimension == null
                    || ResourceLocation.tryParse(pair.dimension) == null
                    || !Isolation.valid(pair.a) || !Isolation.valid(pair.b))
                throw new IllegalArgumentException("invalid isolation pair");
        }
    }

    static void reload(ResourceManager manager) {
        var resource = manager.getResource(ResourceLocation.fromNamespaceAndPath("cs2", "c4/wave.json"));
        if (resource.isEmpty()) {
            rules = DEFAULT;
            return;
        }
        try (var reader = resource.get().openAsReader()) {
            var next = new Gson().fromJson(reader, WaveRules.class);
            next.validate();
            rules = next;
        } catch (Exception e) {
            Cs2Grenade.LOGGER.error("Invalid cs2:c4/wave.json, retaining previous C4 settings", e);
        }
    }
}
