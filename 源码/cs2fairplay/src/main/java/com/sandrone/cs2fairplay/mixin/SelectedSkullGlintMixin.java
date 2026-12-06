package com.sandrone.cs2fairplay.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.SkullModelBase;
import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.SkullBlockRenderer;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(BlockEntityWithoutLevelRenderer.class)
abstract class SelectedSkullGlintMixin {
    @WrapOperation(method = "renderByItem", at = @At(value = "INVOKE", target =
            "Lnet/minecraft/client/renderer/blockentity/SkullBlockRenderer;renderSkull(Lnet/minecraft/core/Direction;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;ILnet/minecraft/client/model/SkullModelBase;Lnet/minecraft/client/renderer/RenderType;)V"))
    private void cs2fairplay$skullGlint(Direction direction, float yaw, float animation, PoseStack pose,
                                        MultiBufferSource buffers, int light, SkullModelBase model, RenderType type,
                                        Operation<Void> original, @Local(argsOnly = true) ItemStack stack,
                                        @Local(argsOnly = true) ItemDisplayContext context) {
        if (context == ItemDisplayContext.GUI && Boolean.TRUE.equals(stack.get(DataComponents.ENCHANTMENT_GLINT_OVERRIDE))) {
            var originalBuffers = buffers;
            buffers = renderType -> ItemRenderer.getFoilBuffer(originalBuffers, renderType, true, true);
        }
        original.call(direction, yaw, animation, pose, buffers, light, model, type);
    }
}
