package com.sandrone.cs2coopmodels.client;

import com.sandrone.cs2coopmodels.Cs2CoopModels;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.EntityModelSet;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;

/**
 * Central registry for custom Blockbench 3D models and hot-reloadable entity textures / glow masks.
 *
 * <p>How to plug in a custom Blockbench 3D model (Modded Entity -> Mojmaps 1.21.1):
 * <ol>
 *   <li>Export your model Java class into {@code com.sandrone.cs2coopmodels.client.model} implementing {@link CoopEnemyModel}.</li>
 *   <li>Call {@link #registerCustomModel(String, ModelLayerLocation, Supplier, Function)} inside {@link #initBuiltInModels()}.</li>
 *   <li>Place textures at {@code assets/cs2coopmodels/textures/entity/<variant>.png} and optional {@code <variant>_glow.png}.</li>
 * </ol>
 */
public final class CoopModelRegistry {
    public static final ModelLayerLocation DEFAULT_BIPED_LAYER = new ModelLayerLocation(
            ResourceLocation.fromNamespaceAndPath(Cs2CoopModels.MOD_ID, "default_biped"), "main");

    private record CustomRegistration(
            ModelLayerLocation layer,
            Supplier<LayerDefinition> definition,
            Function<ModelPart, CoopEnemyModel> factory) {}

    private static final Map<String, CustomRegistration> CUSTOM_SPECS = new LinkedHashMap<>();
    private static final Map<String, CoopEnemyModel> BAKED_CUSTOM = new ConcurrentHashMap<>();
    private static final Map<ResourceLocation, Boolean> TEXTURE_EXISTS = new ConcurrentHashMap<>();
    private static volatile CoopEnemyModel defaultBiped;

    static {
        initBuiltInModels();
    }

    private CoopModelRegistry() {}

    /** Register per-variant custom Blockbench 3D models here as you create them. */
    private static void initBuiltInModels() {
        // Example once you export BossCoopModel from Blockbench:
        // registerCustomModel(CoopVariant.BOSS, BossCoopModel.LAYER_LOCATION,
        //         BossCoopModel::createBodyLayer, BossCoopModel::new);
    }

    public static void registerCustomModel(
            String variantId,
            ModelLayerLocation layer,
            Supplier<LayerDefinition> definition,
            Function<ModelPart, CoopEnemyModel> factory) {
        CUSTOM_SPECS.put(variantId, new CustomRegistration(layer, definition, factory));
    }

    public static void onRegisterLayerDefinitions(EntityRenderersEvent.RegisterLayerDefinitions event) {
        event.registerLayerDefinition(DEFAULT_BIPED_LAYER, DefaultBipedCoopModel::createBodyLayer);
        for (CustomRegistration spec : CUSTOM_SPECS.values()) {
            event.registerLayerDefinition(spec.layer(), spec.definition());
        }
    }

    /** Called on initial resource load and every F3+T hot-reload. */
    public static void onResourceReload(ResourceManager manager) {
        TEXTURE_EXISTS.clear();
        BAKED_CUSTOM.clear();
        defaultBiped = null;
        Cs2CoopModels.LOGGER.info("CS2CoopModels reloaded texture cache & model layers ({} custom 3D models registered).",
                CUSTOM_SPECS.size());
    }

    public static boolean hasCustomModel(String variantId) {
        return CUSTOM_SPECS.containsKey(variantId);
    }

    public static CoopEnemyModel modelFor(String variantId) {
        EntityModelSet models = Minecraft.getInstance().getEntityModels();
        CustomRegistration spec = CUSTOM_SPECS.get(variantId);
        if (spec != null) {
            return BAKED_CUSTOM.computeIfAbsent(variantId, key -> spec.factory().apply(models.bakeLayer(spec.layer())));
        }
        CoopEnemyModel cached = defaultBiped;
        if (cached == null) {
            cached = new DefaultBipedCoopModel(models.bakeLayer(DEFAULT_BIPED_LAYER));
            defaultBiped = cached;
        }
        return cached;
    }

    /**
     * Resolves primary texture:
     * 1) textures/entity/<variant>_phase2.png (if Boss Phase 2 and file exists)
     * 2) textures/entity/<variant>.png (if file exists)
     * Returns null if neither exists so un-drawn variants fall back cleanly to vanilla rendering.
     */
    public static ResourceLocation resolveBaseTexture(String variantId, boolean phase2) {
        if (phase2) {
            ResourceLocation p2 = entityTex(variantId + "_phase2");
            if (textureExists(p2)) return p2;
        }
        ResourceLocation base = entityTex(variantId);
        return textureExists(base) ? base : null;
    }

    /**
     * Resolves optional emissive glow mask rendered with RenderType.eyes at full brightness:
     * 1) textures/entity/<variant>_phase2_glow.png (if Boss Phase 2 and file exists)
     * 2) textures/entity/<variant>_glow.png (if file exists)
     */
    public static ResourceLocation resolveGlowTexture(String variantId, boolean phase2) {
        if (phase2) {
            ResourceLocation p2Glow = entityTex(variantId + "_phase2_glow");
            if (textureExists(p2Glow)) return p2Glow;
        }
        ResourceLocation glow = entityTex(variantId + "_glow");
        return textureExists(glow) ? glow : null;
    }

    public static ResourceLocation entityTex(String stem) {
        return ResourceLocation.fromNamespaceAndPath(Cs2CoopModels.MOD_ID, "textures/entity/" + stem + ".png");
    }

    public static boolean textureExists(ResourceLocation location) {
        return TEXTURE_EXISTS.computeIfAbsent(location,
                loc -> Minecraft.getInstance().getResourceManager().getResource(loc).isPresent());
    }

    public static int customModelCount() {
        return CUSTOM_SPECS.size();
    }
}
