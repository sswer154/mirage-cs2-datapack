package com.sandrone.cs2coopmodels.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.world.entity.LivingEntity;

/**
 * Contract for any custom Blockbench 3D Co-op enemy model (NeoForge 1.21.1 Mojmaps).
 * Implement this interface for custom-sculpted models (e.g. Boss, Spore, Screamer)
 * and register the layer + factory in {@link CoopModelRegistry}.
 */
public interface CoopEnemyModel {
    void setupAnim(
            LivingEntity entity,
            ClientEnemyState.Entry state,
            float limbSwing,
            float limbSwingAmount,
            float ageInTicks,
            float netHeadYaw,
            float headPitch,
            float attackTime);

    void renderToBuffer(PoseStack poseStack, VertexConsumer buffer, int packedLight, int packedOverlay, int argbColor);
}
