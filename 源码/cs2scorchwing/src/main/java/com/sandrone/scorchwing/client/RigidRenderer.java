package com.sandrone.scorchwing.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import com.sandrone.scorchwing.ScorchwingMod;
import java.io.IOException;
import java.io.UncheckedIOException;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import org.joml.Vector3f;

/** Rigid GLBs are already in Minecraft world units. Each renderer owns its reusable pose. */
abstract class RigidRenderer<T extends Entity> extends EntityRenderer<T> {
    private final ResourceLocation skin;
    private final ResourceLocation glow;
    private final ScorchwingRig rig;
    private final Vector3f point = new Vector3f();
    private final Vector3f normal = new Vector3f();

    private static ResourceLocation asset(String path) {
        return ResourceLocation.fromNamespaceAndPath(ScorchwingMod.MOD_ID, path);
    }

    RigidRenderer(EntityRendererProvider.Context context, String id) {
        super(context);
        skin = asset("textures/entity/" + id + ".png");
        glow = asset("textures/entity/" + id + "_emissive.png");
        ResourceLocation model = asset("models/entity/" + id + ".bin.gz");
        try (var input = context.getResourceManager().open(model)) {
            rig = new ScorchwingRig(input);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot load " + model, e);
        }
    }

    abstract String clip(T entity);
    abstract float seconds(T entity, float partialTick);
    boolean hideShield(T entity) { return false; }

    @Override
    public ResourceLocation getTextureLocation(T entity) {
        return skin;
    }

    @Override
    public void render(T entity, float yaw, float partialTick, PoseStack stack,
                       MultiBufferSource buffers, int light) {
        stack.pushPose();
        // GLB uses metres, Y up and forward -Z. Minecraft yaw 0 faces +Z.
        // The dispatcher's linear yaw can turn through zero when crossing +/-180.
        float facing = Mth.rotLerp(partialTick, entity.yRotO, entity.getYRot());
        stack.mulPose(Axis.YP.rotationDegrees(180f - facing));
        rig.pose(clip(entity), seconds(entity, partialTick), stack.last().pose());
        stack.popPose();
        boolean broken = hideShield(entity);
        draw(buffers.getBuffer(RenderType.entityCutout(skin)), light, false, broken);
        draw(buffers.getBuffer(RenderType.eyes(glow)), LightTexture.FULL_BRIGHT, true, broken);
        super.render(entity, yaw, partialTick, stack, buffers, light);
    }

    private void draw(VertexConsumer buffer, int light, boolean emissive, boolean broken) {
        for (var joint : rig.joints) {
            if (broken && joint.shield) continue;
            float[] data = joint.faces;
            int end = emissive ? joint.glowFloats : data.length;
            for (int i = 0; i < end; i += ScorchwingRig.QUAD) {
                joint.normals.transform(data[i], data[i + 1], data[i + 2], normal).normalize();
                for (int k = i + 3; k < i + ScorchwingRig.QUAD; k += 5) {
                    joint.world.transformPosition(data[k], data[k + 1], data[k + 2], point);
                    buffer.addVertex(point.x, point.y, point.z, 0xFFFFFFFF, data[k + 3], data[k + 4],
                            OverlayTexture.NO_OVERLAY, light, normal.x, normal.y, normal.z);
                }
            }
        }
    }
}
