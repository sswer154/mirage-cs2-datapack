package com.sandrone.cs2ai;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.block.model.ItemOverrides;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.model.BakedModelWrapper;

@EventBusSubscriber(modid = "cs2ai", value = Dist.CLIENT)
public final class TerminalItemModels {
    private TerminalItemModels() {}

    private static ModelResourceLocation key(String name) {
        return ModelResourceLocation.standalone(ResourceLocation.fromNamespaceAndPath("cs2ai", "item/terminal/" + name));
    }

    @SubscribeEvent
    public static void register(ModelEvent.RegisterAdditional event) {
        for (var name : TerminalArt.KEYS) event.register(key(name));
    }

    @SubscribeEvent
    public static void bake(ModelEvent.ModifyBakingResult event) {
        var models = event.getModels();
        Map<String, BakedModel> sprites = new HashMap<>();
        for (var name : TerminalArt.KEYS) sprites.put(name, models.get(key(name)));
        for (var item : List.of("paper", "snowball", "iron_ingot", "recovery_compass", "name_tag", "potion",
                "dried_kelp", "cooked_salmon", "cooked_beef", "golden_carrot", "bread", "baked_potato")) {
            var target = ModelResourceLocation.inventory(ResourceLocation.withDefaultNamespace(item));
            var original = models.get(target);
            if (original == null) continue;
            var base = original.getOverrides();
            var overrides = new ItemOverrides() {
                @Override public BakedModel resolve(BakedModel model, ItemStack stack, ClientLevel level, LivingEntity entity, int seed) {
                    var data = stack.get(DataComponents.CUSTOM_DATA);
                    if (data != null && data.contains(TerminalArt.TAG)) {
                        var sprite = sprites.get(data.copyTag().getString(TerminalArt.TAG));
                        if (sprite != null) return sprite;
                    }
                    return base.resolve(original, stack, level, entity, seed);
                }
            };
            models.put(target, new BakedModelWrapper<>(original) {
                @Override public ItemOverrides getOverrides() { return overrides; }
            });
        }
    }
}
