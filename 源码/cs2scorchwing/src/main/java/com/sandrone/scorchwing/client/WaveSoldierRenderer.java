package com.sandrone.scorchwing.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.sandrone.scorchwing.ScorchwingMod;
import com.sandrone.scorchwing.WaveSoldier.Uniform;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.model.HumanoidModel.ArmPose;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.HumanoidMobRenderer;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.EquipmentSlotGroup;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Husk;
import net.minecraft.world.item.Items;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RenderLivingEvent;

/** Only replace husks in a marked Rainport uniform. Keep vanilla item layers and attack animations. */
@EventBusSubscriber(modid = ScorchwingMod.MOD_ID, value = Dist.CLIENT)
public final class WaveSoldierRenderer extends HumanoidMobRenderer<Husk, PlayerModel<Husk>> {
    private static final Map<ResourceLocation, WaveSoldierRenderer> RENDERERS = new HashMap<>();
    private final Uniform uniform;
    private final ResourceLocation skin;

    @SubscribeEvent
    public static void onLayers(EntityRenderersEvent.AddLayers event) {
        RENDERERS.clear();
        for (Uniform uniform : Uniform.values())
            RENDERERS.put(uniform.marker, new WaveSoldierRenderer(event.getContext(), uniform));
    }

    @SubscribeEvent
    public static void onRender(RenderLivingEvent.Pre<?, ?> event) {
        if (!(event.getEntity() instanceof Husk husk) || husk.getType() != EntityType.HUSK) return;
        var jacket = husk.getItemBySlot(EquipmentSlot.CHEST);
        if (!jacket.is(Items.LEATHER_CHESTPLATE)) return;
        var attributes = jacket.get(DataComponents.ATTRIBUTE_MODIFIERS);
        if (attributes == null || attributes.modifiers().size() != 1) return;
        var entry = attributes.modifiers().getFirst();
        if (entry.slot() != EquipmentSlotGroup.CHEST || !entry.attribute().equals(Attributes.ARMOR)
                || entry.modifier().amount() != 0) return;
        var renderer = RENDERERS.get(entry.modifier().id());
        // Calling the replacement renderer below also fires RenderLivingEvent.Pre.
        if (renderer == null || event.getRenderer() == renderer) return;
        event.setCanceled(true);
        renderer.render(husk, husk.getYRot(), event.getPartialTick(), event.getPoseStack(),
                event.getMultiBufferSource(), event.getPackedLight());
    }

    private WaveSoldierRenderer(EntityRendererProvider.Context context, Uniform uniform) {
        super(context, new PlayerModel<>(context.bakeLayer(ModelLayers.PLAYER), false), .5f);
        this.uniform = uniform;
        this.skin = texture("");
        addLayer(new Gear(this));
    }

    private ResourceLocation texture(String suffix) {
        return ResourceLocation.fromNamespaceAndPath(ScorchwingMod.MOD_ID,
                "textures/entity/wave/" + uniform.id + suffix + ".png");
    }

    @Override public ResourceLocation getTextureLocation(Husk husk) { return skin; }

    @Override
    public void render(Husk husk, float yaw, float partial, PoseStack pose, MultiBufferSource buffers, int light) {
        ArmPose main = husk.getMainHandItem().isEmpty() ? ArmPose.EMPTY : ArmPose.ITEM;
        if (husk.isAggressive() && uniform == Uniform.SHOOTER) main = ArmPose.BOW_AND_ARROW;
        if (husk.isAggressive() && uniform == Uniform.GUNNER) main = ArmPose.CROSSBOW_HOLD;
        ArmPose off = husk.getOffhandItem().isEmpty() ? ArmPose.EMPTY : ArmPose.ITEM;
        boolean right = husk.getMainArm() == HumanoidArm.RIGHT;
        getModel().rightArmPose = right ? main : off;
        getModel().leftArmPose = right ? off : main;
        super.render(husk, yaw, partial, pose, buffers, light);
    }

    // Original classic skins and 64px parts atlases from this project's cs2coopmodels:
    // normal, quick, shade, heavy, elite, spore and boss, packaged here for independent use.
    private enum Part {
        PACK(0, 0, 8, 8, 4), PAD(24, 0, 6, 5, 6), VEST(0, 16, 10, 10, 6),
        VISOR(32, 16, 8, 4, 2), LIGHT(16, 32, 2, 2, 2), PLATE(24, 32, 6, 2, 6);

        final ModelPart box;

        Part(int u, int v, int w, int h, int d) {
            var mesh = new MeshDefinition();
            mesh.getRoot().addOrReplaceChild("box", CubeListBuilder.create().texOffs(u, v)
                    .addBox(-w / 2f, -h / 2f, -d / 2f, w, h, d), PartPose.ZERO);
            box = LayerDefinition.create(mesh, 64, 64).bakeRoot().getChild("box");
            box.xScale = 1f / w;
            box.yScale = 1f / h;
            box.zScale = 1f / d;
        }
    }

    private record Piece(ModelPart joint, Part part, float x, float y, float z, float w, float h, float d) {
        void draw(PoseStack pose, VertexConsumer buffer, int light, int overlay) {
            pose.pushPose();
            joint.translateAndRotate(pose);
            pose.translate(x / 16, y / 16, z / 16);
            pose.scale(w, h, d);
            part.box.render(pose, buffer, light, overlay);
            pose.popPose();
        }
    }

    private static final class Gear extends RenderLayer<Husk, PlayerModel<Husk>> {
        private final RenderType glow, parts, partsGlow;
        private final List<Piece> pieces = new ArrayList<>();

        Gear(WaveSoldierRenderer renderer) {
            super(renderer);
            glow = RenderType.entityTranslucentEmissive(renderer.texture("_glow"));
            parts = RenderType.entityCutoutNoCull(renderer.texture("_parts"));
            partsGlow = RenderType.entityTranslucentEmissive(renderer.texture("_parts_glow"));
            var m = getParentModel();
            switch (renderer.uniform) {
                case WALKER -> {
                    // Dock worker's chest lamp and belt battery.
                    pieces.add(new Piece(m.body, Part.LIGHT, 2, 3, -2.8f, 2, 3, 1));
                    pieces.add(new Piece(m.body, Part.PACK, -1, 8, 3, 5, 4, 2));
                }
                case RUNNER -> {
                    pieces.add(new Piece(m.rightArm, Part.PAD, -1, 5, 0, 5, 2, 5));
                    pieces.add(new Piece(m.leftArm, Part.PAD, 1, 5, 0, 5, 2, 5));
                    pieces.add(new Piece(m.body, Part.PLATE, 0, 2, 3, 6, 2, 2));
                }
                case SHOOTER -> {
                    // Single sight lens and a narrow high quiver.
                    pieces.add(new Piece(m.head, Part.LIGHT, -2, -3.5f, -5, 2.5f, 2.5f, 2));
                    pieces.add(new Piece(m.body, Part.PACK, 2, 3, 4, 3, 12, 3));
                    pieces.add(new Piece(m.body, Part.PLATE, 2, -2, 4, 4, 1, 4));
                }
                case HEAVY -> {
                    pieces.add(new Piece(m.head, Part.VISOR, 0, -3.5f, -4.7f, 9, 5, 1.6f));
                    pieces.add(new Piece(m.body, Part.VEST, 0, 5, 0, 9.5f, 10, 6.5f));
                    pieces.add(new Piece(m.leftArm, Part.PAD, 1, .5f, 0, 6, 6, 7));
                    pieces.add(new Piece(m.rightArm, Part.PAD, -1, .5f, 0, 6, 6, 7));
                }
                case ELITE -> {
                    pieces.add(new Piece(m.head, Part.PLATE, 0, -8, -1, 9, 1.5f, 10));
                    pieces.add(new Piece(m.head, Part.VISOR, 0, -3.5f, -4.7f, 8.5f, 2, 1.5f));
                    pieces.add(new Piece(m.rightArm, Part.PAD, -1, 0, 0, 6, 5, 6));
                    pieces.add(new Piece(m.leftArm, Part.VEST, 1, 5, 0, 5, 6, 5));
                }
                case GUNNER -> {
                    pieces.add(new Piece(m.head, Part.VISOR, 0, -3.5f, -4.7f, 9, 3, 1.5f));
                    pieces.add(new Piece(m.body, Part.PACK, 0, 5, 4, 7, 9, 4));
                    pieces.add(new Piece(m.body, Part.PLATE, -3, -1, 4, .6f, 8, .6f));
                    pieces.add(new Piece(m.body, Part.LIGHT, -3, -5, 4, 1, 1.5f, 1));
                }
                case LEADER -> {
                    pieces.add(new Piece(m.head, Part.PLATE, 0, -8, -1, 10, 2, 10));
                    pieces.add(new Piece(m.head, Part.LIGHT, 0, -8, -6, 2, 2, 1));
                    pieces.add(new Piece(m.body, Part.VEST, 0, 5, 0, 9, 10, 6));
                    pieces.add(new Piece(m.leftArm, Part.PLATE, 1, -1.5f, 0, 6, 2, 7));
                    pieces.add(new Piece(m.rightArm, Part.PLATE, -1, -1.5f, 0, 6, 2, 7));
                }
            }
        }

        @Override
        public void render(PoseStack pose, MultiBufferSource buffers, int light, Husk husk,
                           float swing, float amount, float partial, float age, float yaw, float pitch) {
            if (husk.isInvisible()) return;
            getParentModel().renderToBuffer(pose, buffers.getBuffer(glow), LightTexture.FULL_BRIGHT,
                    OverlayTexture.NO_OVERLAY);
            var opaque = buffers.getBuffer(parts);
            int overlay = getOverlayCoords(husk, 0);
            for (Piece piece : pieces) piece.draw(pose, opaque, light, overlay);
            var lamps = buffers.getBuffer(partsGlow);
            for (Piece piece : pieces) piece.draw(pose, lamps, LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY);
        }
    }
}
