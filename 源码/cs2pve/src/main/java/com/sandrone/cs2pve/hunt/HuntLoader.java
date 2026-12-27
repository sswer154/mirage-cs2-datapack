package com.sandrone.cs2pve.hunt;

import com.sandrone.cs2coopmodels.Cs2CoopModels;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;

/** Loads unified Hunt JSON configs from data/cs2/hunt/ inside cs2_bomb_datapack. */
public final class HuntLoader implements ResourceManagerReloadListener {
    private static volatile HuntConfig.ShopConfig shop = HuntConfig.ShopConfig.defaults();
    private static volatile HuntUpgrades upgrades = HuntUpgrades.defaults();
    private static volatile Map<String, HuntConfig.EnemyDef> enemies = HuntConfig.EnemyDef.defaults();
    private static volatile Map<String, HuntMapDef> maps = Map.of();

    public static HuntConfig.ShopConfig shop() { return shop; }
    public static HuntUpgrades upgrades() { return upgrades; }
    public static Map<String, HuntConfig.EnemyDef> enemies() { return enemies; }
    public static Map<String, HuntMapDef> maps() { return maps; }
    public static Set<String> mapIds() { return Collections.unmodifiableSet(maps.keySet()); }
    public static HuntMapDef map(String id) { return maps.get(id); }

    @Override
    public void onResourceManagerReload(ResourceManager manager) {
        try {
            var shopRes = manager.getResource(ResourceLocation.fromNamespaceAndPath("cs2", "hunt/shop.json"));
            shop = shopRes.isPresent() ? HuntConfig.ShopConfig.fromJson(read(shopRes.get()))
                    : HuntConfig.ShopConfig.defaults();
        } catch (RuntimeException | IOException e) {
            Cs2CoopModels.LOGGER.warn("[cs2hunt] Failed to load hunt/shop.json, using defaults", e);
            shop = HuntConfig.ShopConfig.defaults();
        }
        try {
            var upRes = manager.getResource(ResourceLocation.fromNamespaceAndPath("cs2", "hunt/upgrades.json"));
            upgrades = upRes.isPresent() ? HuntUpgrades.fromJson(read(upRes.get())) : HuntUpgrades.defaults();
        } catch (RuntimeException | IOException e) {
            Cs2CoopModels.LOGGER.warn("[cs2hunt] Failed to load hunt/upgrades.json, using defaults", e);
            upgrades = HuntUpgrades.defaults();
        }
        try {
            var enRes = manager.getResource(ResourceLocation.fromNamespaceAndPath("cs2", "hunt/enemies.json"));
            enemies = enRes.isPresent() ? HuntConfig.EnemyDef.fromJson(read(enRes.get()))
                    : HuntConfig.EnemyDef.defaults();
        } catch (RuntimeException | IOException e) {
            Cs2CoopModels.LOGGER.warn("[cs2hunt] Failed to load hunt/enemies.json, using defaults", e);
            enemies = HuntConfig.EnemyDef.defaults();
        }
        Map<String, HuntMapDef> loaded = new LinkedHashMap<>();
        Map<ResourceLocation, Resource> found = manager.listResources("hunt/maps",
                rl -> rl.getNamespace().equals("cs2") && rl.getPath().endsWith(".json"));
        for (var entry : found.entrySet()) {
            try {
                HuntMapDef def = HuntMapDef.fromJson(read(entry.getValue()));
                HuntStageGraph.ValidationResult vr = HuntStageGraph.validate(def);
                if (!vr.valid()) {
                    Cs2CoopModels.LOGGER.error("[cs2hunt] Map {} validation failed: {}", entry.getKey(), vr.errors());
                    continue;
                }
                loaded.put(def.id(), def);
            } catch (RuntimeException | IOException e) {
                Cs2CoopModels.LOGGER.error("[cs2hunt] Failed to parse map {}", entry.getKey(), e);
            }
        }
        maps = Map.copyOf(loaded);
        Cs2CoopModels.LOGGER.info("[cs2hunt] Loaded {} Hunt maps, {} enemy archetypes, {} shop items",
                maps.size(), enemies.size(), shop.items().size());
    }

    private static String read(Resource res) throws IOException {
        try (var reader = new InputStreamReader(res.open(), StandardCharsets.UTF_8)) {
            StringBuilder sb = new StringBuilder();
            char[] buf = new char[2048];
            int n;
            while ((n = reader.read(buf)) >= 0) sb.append(buf, 0, n);
            return sb.toString();
        }
    }
}
