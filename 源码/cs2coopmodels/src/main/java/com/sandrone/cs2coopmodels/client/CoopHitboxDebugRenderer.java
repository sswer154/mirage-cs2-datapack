package com.sandrone.cs2coopmodels.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.sandrone.cs2coopmodels.CoopHitboxResolver;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

/**
 * Live wireframe visualizer for artists & testers (toggled via /cs2coopclient hitbox).
 * Draws exact TaCZ body hitbox (green) and TaCZ headshot hitbox (red / yellow if yaw-rotated)
 * directly over every synced Co-op enemy using the same math as server TaCZHitboxMixin.
 */
public final class CoopHitboxDebugRenderer {
    private static volatile boolean enabled = false;

    private CoopHitboxDebugRenderer() {}

    public static boolean toggle() {
        enabled = !enabled;
        return enabled;
    }

    public static boolean isEnabled() {
        return enabled;
    }

    @SubscribeEvent
    public static void onRenderLevel(RenderLevelStageEvent event) {
        if (!enabled || event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || ClientEnemyState.size() == 0) return;

        Vec3 camPos = event.getCamera().getPosition();
        float partialTick = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        PoseStack poseStack = event.getPoseStack();
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        VertexConsumer lines = buffers.getBuffer(RenderType.lines());

        poseStack.pushPose();
        poseStack.translate(-camPos.x, -camPos.y, -camPos.z);

        for (ClientEnemyState.Entry state : ClientEnemyState.all()) {
            Entity entity = mc.level.getEntity(state.entityId());
            if (!(entity instanceof LivingEntity living) || !living.isAlive()
                    || living.isInvisible() || state.isInvisibleFlag() || !living.getUUID().equals(state.uuid())
                    || !state.profile().useCustomHitbox()) continue;
            var profile = state.profile();

            double x = Mth.lerp(partialTick, living.xo, living.getX());
            double y = Mth.lerp(partialTick, living.yo, living.getY());
            double z = Mth.lerp(partialTick, living.zo, living.getZ());
            Vec3 origin = new Vec3(x, y, z);
            float scale = living.getScale();
            float bodyYaw = Mth.rotLerp(partialTick, living.yBodyRotO, living.yBodyRot);

            AABB bodyBox = CoopHitboxResolver.buildBodyBox(origin, profile.bodyWidth(), profile.bodyHeight(), scale);

            AABB headLocal = CoopHitboxResolver.buildHeadBoxLocal(
                    profile.headMinX(), profile.headMinY(), profile.headMinZ(),
                    profile.headMaxX(), profile.headMaxY(), profile.headMaxZ(),
                    scale, bodyYaw, profile.rotateHeadWithBody());
            AABB headWorld = headLocal.move(origin);
            LevelRenderer.renderLineBox(poseStack, lines, CoopHitboxResolver.torso(bodyBox, headWorld),
                    0.15F, 0.95F, 0.35F, 1.0F);
            if (profile.rotateHeadWithBody()) {
                LevelRenderer.renderLineBox(poseStack, lines, headWorld, 1.0F, 0.85F, 0.15F, 1.0F);
            } else {
                LevelRenderer.renderLineBox(poseStack, lines, headWorld, 1.0F, 0.20F, 0.20F, 1.0F);
            }
        }

        poseStack.popPose();
        buffers.endBatch(RenderType.lines());
    }
}
