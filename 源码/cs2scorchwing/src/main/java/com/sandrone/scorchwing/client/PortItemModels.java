package com.sandrone.scorchwing.client;

import com.sandrone.scorchwing.PortKit;
import com.sandrone.scorchwing.ScorchwingMod;
import javax.annotation.Nullable;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.block.model.ItemOverrides;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.model.BakedModelWrapper;

import java.util.Map;
import java.util.function.Predicate;

/**
 * Resolve Rainport consumable models via baked-model wrapping instead of overriding
 * vanilla assets/minecraft/models/item/*.json, preventing conflicts with mods such as
 * Blood N' Particles that also replace slime_ball.json.
 */
@EventBusSubscriber(modid = ScorchwingMod.MOD_ID, value = Dist.CLIENT)
public final class PortItemModels {
    private static final ModelResourceLocation FRAG = ModelResourceLocation.standalone(
            ResourceLocation.fromNamespaceAndPath(ScorchwingMod.MOD_ID, "item/port_frag"));
    private static final ModelResourceLocation KIT = ModelResourceLocation.standalone(
            ResourceLocation.fromNamespaceAndPath(ScorchwingMod.MOD_ID, "item/port_kit"));
    private static final ModelResourceLocation SLIME_BALL = ModelResourceLocation.inventory(
            ResourceLocation.withDefaultNamespace("slime_ball"));
    private static final ModelResourceLocation RED_DYE = ModelResourceLocation.inventory(
            ResourceLocation.withDefaultNamespace("red_dye"));

    private PortItemModels() {}

    @SubscribeEvent
    public static void registerAdditional(ModelEvent.RegisterAdditional event) {
        event.register(FRAG);
        event.register(KIT);
    }

    @SubscribeEvent
    public static void modifyBakingResult(ModelEvent.ModifyBakingResult event) {
        var models = event.getModels();
        wrap(models, SLIME_BALL, FRAG, PortKit::isFragModel);
        wrap(models, RED_DYE, KIT, PortKit::isKitModel);
    }

    private static void wrap(Map<ModelResourceLocation, BakedModel> models,
                             ModelResourceLocation target,
                             ModelResourceLocation replacementKey,
                             Predicate<ItemStack> matcher) {
        BakedModel original = models.get(target);
        BakedModel replacement = models.get(replacementKey);
        if (original == null || replacement == null) return;
        ItemOverrides baseOverrides = original.getOverrides();
        ItemOverrides customOverrides = new ItemOverrides() {
            @Override
            public BakedModel resolve(BakedModel model, ItemStack stack, @Nullable ClientLevel level,
                                      @Nullable LivingEntity entity, int seed) {
                if (matcher.test(stack)) return replacement;
                return baseOverrides.resolve(original, stack, level, entity, seed);
            }
        };
        models.put(target, new BakedModelWrapper<>(original) {
            @Override
            public ItemOverrides getOverrides() {
                return customOverrides;
            }
        });
    }
}
