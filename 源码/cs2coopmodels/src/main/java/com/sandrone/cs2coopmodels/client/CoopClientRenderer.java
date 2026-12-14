package com.sandrone.cs2coopmodels.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.client.event.RenderLivingEvent;
import org.joml.Matrix4f;

/**
 * Renders custom Co-op enemy models, emissive glow overlays, hurt flash, death tilt, and nametags.
 * Falls back gracefully to vanilla Zombie/Husk rendering whenever an enemy has no custom texture yet,
 * so artists can paint and test variants one at a time without seeing missing-texture checkerboards.
 */
public final class CoopClientRenderer {
    private CoopClientRenderer() {}

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onRenderLivingPre(RenderLivingEvent.Pre<?, ?> event) {
        LivingEntity entity = event.getEntity();
        ClientEnemyState.Entry state = ClientEnemyState.get(entity.getId());
        if (state == null) return;

        ResourceLocation baseTexture = CoopModelRegistry.resolveBaseTexture(state.variantId(), state.isBossPhase2());
        if (baseTexture == null) {
            // Artist has not supplied a texture for this variant yet; keep vanilla rendering cleanly.
            return;
        }

        Minecraft mc = Minecraft.getInstance();
        boolean invisible = entity.isInvisible() || state.isInvisibleFlag();
        boolean translucentForViewer = invisible && mc.player != null && !entity.isInvisibleTo(mc.player);
        if (invisible && !translucentForViewer) {
            // Fully hidden (e.g. Shade beyond 6 blocks)
            event.setCanceled(true);
            return;
        }

        CoopEnemyModel model = CoopModelRegistry.modelFor(state.variantId());
        PoseStack poseStack = event.getPoseStack();
        MultiBufferSource buffers = event.getMultiBufferSource();
        float partialTick = event.getPartialTick();
        int packedLight = event.getPackedLight();

        event.setCanceled(true);
        poseStack.pushPose();

        float entityScale = entity.getScale();
        poseStack.scale(entityScale, entityScale, entityScale);

        float bodyYaw = Mth.rotLerp(partialTick, entity.yBodyRotO, entity.yBodyRot);
        float headYaw = Mth.rotLerp(partialTick, entity.yHeadRotO, entity.yHeadRot);
        float netHeadYaw = Mth.wrapDegrees(headYaw - bodyYaw);
        float headPitch = Mth.lerp(partialTick, entity.xRotO, entity.getXRot());
        float ageInTicks = entity.tickCount + partialTick;

        poseStack.mulPose(Axis.YP.rotationDegrees(180.0F - bodyYaw));
        if (entity.deathTime > 0) {
            float deathProgress = ((float) entity.deathTime + partialTick - 1.0F) / 20.0F * 1.6F;
            deathProgress = Mth.sqrt(Math.max(0.0F, deathProgress));
            if (deathProgress > 1.0F) deathProgress = 1.0F;
            poseStack.mulPose(Axis.ZP.rotationDegrees(deathProgress * 90.0F));
        }

        poseStack.scale(-1.0F, -1.0F, 1.0F);
        poseStack.translate(0.0F, -1.501F, 0.0F);

        float limbSwingAmount = 0.0F;
        float limbSwing = 0.0F;
        if (entity.isAlive()) {
            limbSwingAmount = Math.min(1.0F, entity.walkAnimation.speed(partialTick));
            limbSwing = entity.walkAnimation.position(partialTick);
        }
        float attackTime = entity.getAttackAnim(partialTick);

        model.setupAnim(entity, state, limbSwing, limbSwingAmount, ageInTicks, netHeadYaw, headPitch, attackTime);

        int overlay = LivingEntityRenderer.getOverlayCoords(entity, 0.0F);
        int baseColor = translucentForViewer ? 0x26FFFFFF : 0xFFFFFFFF;
        RenderType primaryType = translucentForViewer
                ? RenderType.entityTranslucent(baseTexture)
                : RenderType.entityCutoutNoCull(baseTexture);
        VertexConsumer primaryBuf = buffers.getBuffer(primaryType);
        model.renderToBuffer(poseStack, primaryBuf, packedLight, overlay, baseColor);

        // Optional emissive glow pass (eyes, bio-spores, medical core, boss energy reactor)
        if (!translucentForViewer) {
            ResourceLocation glowTexture = CoopModelRegistry.resolveGlowTexture(state.variantId(), state.isBossPhase2());
            if (glowTexture != null) {
                VertexConsumer glowBuf = buffers.getBuffer(RenderType.eyes(glowTexture));
                model.renderToBuffer(poseStack, glowBuf, LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY, 0xFFFFFFFF);
            }
        }

        poseStack.popPose();

        // Render vanilla-style custom name tag if applicable
        if (shouldShowName(mc, entity) && entity.getDisplayName() != null) {
            renderNameTag(mc, entity, entity.getDisplayName(), poseStack, buffers, packedLight);
        }
    }

    private static boolean shouldShowName(Minecraft mc, LivingEntity entity) {
        if (!Minecraft.renderNames() || !entity.hasCustomName()) return false;
        if (entity.isCustomNameVisible()) return true;
        return entity == mc.crosshairPickEntity;
    }

    private static void renderNameTag(
            Minecraft mc,
            LivingEntity entity,
            Component name,
            PoseStack poseStack,
            MultiBufferSource buffers,
            int packedLight) {
        double distSqr = mc.getEntityRenderDispatcher().distanceToSqr(entity);
        if (distSqr > 4096.0) return;

        float labelHeight = entity.getBbHeight() + 0.5F;
        poseStack.pushPose();
        poseStack.translate(0.0F, labelHeight, 0.0F);
        poseStack.mulPose(mc.getEntityRenderDispatcher().cameraOrientation());
        poseStack.scale(0.025F, -0.025F, 0.025F);

        Matrix4f matrix = poseStack.last().pose();
        Font font = mc.font;
        float x = (float) (-font.width(name) / 2);
        int bgColor = (int) (mc.options.getBackgroundOpacity(0.25F) * 255.0F) << 24;
        font.drawInBatch(name, x, 0.0F, 0x20FFFFFF, false, matrix, buffers, Font.DisplayMode.SEE_THROUGH, bgColor, packedLight);
        font.drawInBatch(name, x, 0.0F, 0xFFFFFFFF, false, matrix, buffers, Font.DisplayMode.NORMAL, 0, packedLight);
        poseStack.popPose();
    }
}
