package com.sandrone.cs2shop;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.PreparableReloadListener;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.server.MinecraftServer;

import java.io.Reader;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/** 从数据包 data/<命名空间>/shop/<id>.json 读取所有菜单。 */
public class ShopLoader implements PreparableReloadListener {

    public static final String DIRECTORY = "shop";
    private static final Map<ResourceLocation, ShopDefinition> MENUS = new HashMap<>();

    public static ShopDefinition get(ResourceLocation id) {
        return MENUS.get(id);
    }

    public static Map<ResourceLocation, ShopDefinition> all() {
        return MENUS;
    }

    @Override
    public CompletableFuture<Void> reload(PreparationBarrier barrier, ResourceManager manager,
                                          ProfilerFiller prepareProfiler, ProfilerFiller applyProfiler,
                                          Executor backgroundExecutor, Executor gameExecutor) {
        return CompletableFuture.supplyAsync(() -> loadAll(manager), backgroundExecutor)
                .thenCompose(barrier::wait)
                .thenAcceptAsync(loaded -> {
                    MENUS.clear();
                    MENUS.putAll(loaded.menus());
                    ChallengeShop.install(loaded.offers());
                    Cs2Shop.LOGGER.info("[cs2shop] 已读取 {} 个商店菜单", MENUS.size());
                }, gameExecutor);
    }

    private record Loaded(Map<ResourceLocation, ShopDefinition> menus, java.util.List<ChallengeCatalog.Offer> offers) {}

    private static Loaded loadAll(ResourceManager manager) {
        Map<ResourceLocation, ShopDefinition> out = new HashMap<>();
        try {
            Map<ResourceLocation, Resource> found = manager.listResources(DIRECTORY,
                    loc -> loc.getPath().endsWith(".json"));
            for (Map.Entry<ResourceLocation, Resource> e : found.entrySet()) {
                ResourceLocation fileId = e.getKey();
                String path = fileId.getPath();
                String name = path.substring(DIRECTORY.length() + 1, path.length() - ".json".length());
                ResourceLocation menuId = ResourceLocation.fromNamespaceAndPath(fileId.getNamespace(), name);
                // Old packs still contain priced challenge categories. Only the new catalogue may serve these IDs.
                if (DeathmatchShop.challengePage(menuId)) continue;
                try (Reader reader = e.getValue().openAsReader()) {
                    JsonObject obj = JsonParser.parseReader(reader).getAsJsonObject();
                    out.put(menuId, ShopDefinition.fromJson(menuId, obj));
                } catch (Exception ex) {
                    Cs2Shop.LOGGER.warn("菜单 {} 读取失败: {}", fileId, ex.toString());
                }
            }
        } catch (Exception ex) {
            Cs2Shop.LOGGER.warn("扫描商店菜单失败: {}", ex.toString());
        }
        try {
            return new Loaded(out, ChallengeCatalog.load(path -> {
                var id = ResourceLocation.fromNamespaceAndPath("cs2", path);
                try (var reader = manager.getResourceOrThrow(id).openAsReader()) {
                    return reader.lines().collect(java.util.stream.Collectors.joining("\n"));
                }
            }));
        } catch (Exception ex) {
            Cs2Shop.LOGGER.warn("挑战商品加载失败，仅保留基础补给: {}", ex.toString());
            return new Loaded(out, java.util.List.of());
        }
    }

    public static void ensureLoaded(MinecraftServer server) {
        if (MENUS.isEmpty()) {
            var loaded = loadAll(server.getResourceManager());
            MENUS.putAll(loaded.menus());
            ChallengeShop.install(loaded.offers());
            Cs2Shop.LOGGER.info("[cs2shop] 首次按需读取了 {} 个商店菜单", MENUS.size());
        }
    }
}
