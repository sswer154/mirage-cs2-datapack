package com.sandrone.scorchwing.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import com.sandrone.scorchwing.ScorchwingEntity;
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
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import org.joml.Vector3f;

@EventBusSubscriber(modid = ScorchwingMod.MOD_ID, value = Dist.CLIENT)
public final class ScorchwingRenderer extends EntityRenderer<ScorchwingEntity> {
    private static final ResourceLocation MODEL = asset("models/entity/scorchwing.bin.gz");
    private static final ResourceLocation SKIN = asset("textures/entity/scorchwing.png");
    private static final ResourceLocation GLOW = asset("textures/entity/scorchwing_emissive.png");
    private final ScorchwingRig rig;
    private final Vector3f point = new Vector3f();
    private final Vector3f normal = new Vector3f();

    private static ResourceLocation asset(String path) {
        return ResourceLocation.fromNamespaceAndPath(ScorchwingMod.MOD_ID, path);
    }

    @SubscribeEvent
    public static void register(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(ScorchwingMod.TYPE.get(), ScorchwingRenderer::new);
    }

    private ScorchwingRenderer(EntityRendererProvider.Context context) {
        super(context);
        try (var input = context.getResourceManager().open(MODEL)) {
            rig = new ScorchwingRig(input);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot load " + MODEL, e);
        }
    }

    @Override
    public ResourceLocation getTextureLocation(ScorchwingEntity entity) {
        return SKIN;
    }

    @Override
    public void render(ScorchwingEntity entity, float yaw, float partialTick, PoseStack stack,
                       MultiBufferSource buffers, int light) {
        stack.pushPose();
        // GLB uses metres, Y up and forward -Z. Minecraft yaw 0 faces +Z.
        // The dispatcher's linear yaw can turn through zero when crossing +/-180.
        float facing = Mth.rotLerp(partialTick, entity.yRotO, entity.getYRot());
        stack.mulPose(Axis.YP.rotationDegrees(180f - facing));
        rig.pose(entity.clip(), entity.clipSeconds(partialTick), stack.last().pose());
        stack.popPose();
        draw(buffers.getBuffer(RenderType.entityCutout(SKIN)), light, false);
        draw(buffers.getBuffer(RenderType.eyes(GLOW)), LightTexture.FULL_BRIGHT, true);
        super.render(entity, yaw, partialTick, stack, buffers, light);
    }

    private void draw(VertexConsumer buffer, int light, boolean glow) {
        for (var joint : rig.joints) {
            float[] data = joint.faces;
            int end = glow ? joint.glowFloats : data.length;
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
