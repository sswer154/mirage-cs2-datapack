package com.sandrone.cs2taczcompat;

import com.google.gson.Gson;
import com.mojang.logging.LogUtils;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;

/** The datapack owns the door registry. No pack or invalid rules never grant destruction. */
public record CoverRules(boolean strippedLogs, boolean heDoors, Set<String> disabledMaps,
                         Map<String, List<ArenaDoor>> doors) {
    private static final ResourceLocation FILE = ResourceLocation.fromNamespaceAndPath("cs2", "cover/rules.json");
    private static final CoverRules OFF = new CoverRules(false, false, Set.of(), Map.of());
    private static volatile CoverRules active = OFF;

    public static CoverRules current() { return active; }

    public boolean logsFor(String map) { return strippedLogs && !disabledMaps.contains(map); }
    public boolean doorsFor(String map) { return heDoors && !disabledMaps.contains(map); }

    public static void reload(ResourceManager manager) {
        var file = manager.getResource(FILE);
        if (file.isEmpty()) {
            active = OFF;
            return;
        }
        try (var reader = file.get().openAsReader()) {
            var next = new Gson().fromJson(reader, CoverRules.class);
            next.doors.forEach((map, entries) -> {
                var cells = new java.util.HashSet<net.minecraft.core.BlockPos>();
                if (map.isBlank() || entries.size() > 128) throw new IllegalArgumentException("Invalid map " + map);
                for (var door : entries) {
                    door.validate();
                    if (!cells.add(door.lower()) || !cells.add(door.lower().above()))
                        throw new IllegalArgumentException("Overlapping doors on " + map);
                }
            });
            active = new CoverRules(next.strippedLogs, next.heDoors, Set.copyOf(next.disabledMaps), Map.copyOf(next.doors));
            LogUtils.getLogger().info("[cs2] Cover: logs={}, HE={}, registered doors={}",
                    active.strippedLogs, active.heDoors, active.doors.values().stream().mapToInt(List::size).sum());
        } catch (Exception e) {
            active = OFF;
            LogUtils.getLogger().error("[cs2] Invalid {}, disabling log penetration and door breaching", FILE, e);
        }
    }
}
