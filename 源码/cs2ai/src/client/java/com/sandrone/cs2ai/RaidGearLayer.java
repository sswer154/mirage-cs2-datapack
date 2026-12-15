package com.sandrone.cs2ai;

import com.mojang.blaze3d.vertex.PoseStack;
import java.util.EnumMap;
import java.util.Map;
import java.util.function.Function;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.geom.builders.PartDefinition;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.monster.Vindicator;

/**
 * Native 3D tactical attachment layer (helmets, visors, gas-mask filters, GPNVG-18 quad NVGs,
 * shoulder pauldrons, chest rigs, radios, and backpacks) bound directly to head/body bones.
 */
final class RaidGearLayer extends RenderLayer<Vindicator, PlayerModel<Vindicator>> {
    private static final ResourceLocation ATLAS = ResourceLocation.fromNamespaceAndPath(
            "cs2ai", "textures/entity/raid/gear_atlas.png");

    private record GearRig(ModelPart headGear, ModelPart bodyGear) {}

    private final Function<Vindicator, BotRole> roleLookup;
    private final Map<BotRole, GearRig> rigs = new EnumMap<>(BotRole.class);

    RaidGearLayer(RenderLayerParent<Vindicator, PlayerModel<Vindicator>> parent,
                  Function<Vindicator, BotRole> roleLookup) {
        super(parent);
        this.roleLookup = roleLookup;
        rigs.put(BotRole.ROGUE, buildRogue());
        rigs.put(BotRole.KNIGHT, buildKnight());
        rigs.put(BotRole.BLACK_DIV, buildBlackDiv());
        rigs.put(BotRole.BLACK_DIV_ELITE, buildElite());
        rigs.put(BotRole.WEDGE, buildWedgeFallback());
    }

    @Override
    public void render(PoseStack pose, MultiBufferSource buffers, int packedLight, Vindicator bot,
                       float limbSwing, float limbSwingAmount, float partialTick,
                       float ageInTicks, float netHeadYaw, float headPitch) {
        BotRole role = roleLookup.apply(bot);
        if (role == null || bot.isInvisible()) return;
        GearRig rig = rigs.get(role);
        if (rig == null) return;

        var model = getParentModel();
        var vc = buffers.getBuffer(RenderType.entityCutoutNoCull(ATLAS));
        int overlay = LivingEntityRenderer.getOverlayCoords(bot, 0.0f);

        rig.headGear.copyFrom(model.head);
        rig.headGear.render(pose, vc, packedLight, overlay);

        rig.bodyGear.copyFrom(model.body);
        rig.bodyGear.render(pose, vc, packedLight, overlay);
    }

    private static GearRig bake(MeshDefinition headMesh, MeshDefinition bodyMesh) {
        ModelPart head = LayerDefinition.create(headMesh, 64, 64).bakeRoot();
        ModelPart body = LayerDefinition.create(bodyMesh, 64, 64).bakeRoot();
        return new GearRig(head, body);
    }

    private static void addBox(PartDefinition root, String name, int u, int v,
                               float x, float y, float z, float w, float h, float d) {
        root.addOrReplaceChild(name,
                CubeListBuilder.create().texOffs(u, v).addBox(x, y, z, w, h, d),
                PartPose.ZERO);
    }

    /** Rogue: tactical baseball cap visor + light chest mag pouches + olive assault pack. */
    private static GearRig buildRogue() {
        var hm = new MeshDefinition();
        var hr = hm.getRoot();
        addBox(hr, "cap_crown", 24, 8, -4.4f, -8.5f, -4.4f, 8.8f, 3.0f, 8.8f);
        addBox(hr, "cap_brim", 24, 8, -4.2f, -6.1f, -7.2f, 8.4f, 0.9f, 3.2f);

        var bm = new MeshDefinition();
        var br = bm.getRoot();
        addBox(br, "chest_rig", 16, 0, -3.6f, 2.5f, -2.9f, 7.2f, 4.6f, 1.0f);
        addBox(br, "pouch_l", 24, 0, -3.3f, 5.2f, -3.4f, 1.8f, 3.0f, 0.9f);
        addBox(br, "pouch_m", 24, 0, -0.9f, 5.2f, -3.4f, 1.8f, 3.0f, 0.9f);
        addBox(br, "pouch_r", 24, 0, 1.5f, 5.2f, -3.4f, 1.8f, 3.0f, 0.9f);
        addBox(br, "pack", 16, 0, -3.3f, 1.6f, 2.1f, 6.6f, 7.4f, 2.6f);
        return bake(hm, bm);
    }

    /** Knight: protruding ballistic skull mask + heavy armored shoulders + chest rig + radio antenna. */
    private static GearRig buildKnight() {
        var hm = new MeshDefinition();
        var hr = hm.getRoot();
        addBox(hr, "helmet_shell", 0, 0, -4.5f, -8.7f, -4.5f, 9.0f, 4.2f, 9.0f);
        addBox(hr, "helmet_stripe", 16, 8, -1.0f, -8.9f, -4.6f, 2.0f, 1.0f, 9.2f);
        addBox(hr, "skull_brow", 32, 0, -3.8f, -5.8f, -4.9f, 7.6f, 1.8f, 1.0f);
        addBox(hr, "skull_cheek_l", 32, 0, -3.8f, -4.0f, -4.9f, 2.2f, 2.4f, 1.0f);
        addBox(hr, "skull_cheek_r", 32, 0, 1.6f, -4.0f, -4.9f, 2.2f, 2.4f, 1.0f);
        addBox(hr, "skull_jaw", 32, 0, -3.1f, -2.0f, -5.0f, 6.2f, 2.0f, 1.1f);
        addBox(hr, "eye_l", 48, 0, -2.9f, -4.3f, -4.5f, 1.8f, 1.0f, 0.5f);
        addBox(hr, "eye_r", 48, 0, 1.1f, -4.3f, -4.5f, 1.8f, 1.0f, 0.5f);

        var bm = new MeshDefinition();
        var br = bm.getRoot();
        addBox(br, "collar", 0, 0, -4.4f, -0.5f, -2.7f, 8.8f, 1.8f, 5.4f);
        addBox(br, "plate_front", 0, 0, -4.0f, 1.5f, -3.2f, 8.0f, 6.8f, 1.4f);
        addBox(br, "mag_1", 8, 0, -3.5f, 5.6f, -3.8f, 1.8f, 3.2f, 1.0f);
        addBox(br, "mag_2", 8, 0, -0.9f, 5.6f, -3.8f, 1.8f, 3.2f, 1.0f);
        addBox(br, "mag_3", 8, 0, 1.7f, 5.6f, -3.8f, 1.8f, 3.2f, 1.0f);
        addBox(br, "pauldron_l", 0, 0, -6.2f, -0.3f, -2.5f, 2.4f, 3.6f, 5.0f);
        addBox(br, "pauldron_r", 0, 0, 3.8f, -0.3f, -2.5f, 2.4f, 3.6f, 5.0f);
        addBox(br, "trim_l", 16, 8, -6.3f, 2.6f, -2.6f, 2.6f, 0.8f, 5.2f);
        addBox(br, "trim_r", 16, 8, 3.7f, 2.6f, -2.6f, 2.6f, 0.8f, 5.2f);
        addBox(br, "back_pack", 0, 0, -3.6f, 1.4f, 2.2f, 7.2f, 7.6f, 2.8f);
        addBox(br, "antenna", 40, 0, 2.8f, -5.2f, 3.4f, 0.6f, 7.2f, 0.6f);
        return bake(hm, bm);
    }

    /** Black Division: FAST helmet + side headsets + dual-canister gas mask + tactical plate & pack. */
    private static GearRig buildBlackDiv() {
        var hm = new MeshDefinition();
        var hr = hm.getRoot();
        addBox(hr, "fast_helmet", 8, 0, -4.5f, -8.6f, -4.5f, 9.0f, 3.9f, 9.0f);
        addBox(hr, "nvg_shroud", 40, 0, -1.2f, -7.8f, -5.1f, 2.4f, 2.2f, 0.9f);
        addBox(hr, "ear_l", 0, 0, -5.1f, -5.2f, -1.5f, 1.0f, 2.8f, 3.0f);
        addBox(hr, "ear_r", 0, 0, 4.1f, -5.2f, -1.5f, 1.0f, 2.8f, 3.0f);
        addBox(hr, "goggle_l", 0, 8, -3.2f, -4.7f, -4.6f, 2.3f, 1.7f, 0.7f);
        addBox(hr, "goggle_r", 0, 8, 0.9f, -4.7f, -4.6f, 2.3f, 1.7f, 0.7f);
        addBox(hr, "mask_snout", 0, 0, -1.5f, -2.7f, -5.5f, 3.0f, 2.2f, 1.6f);
        addBox(hr, "filter_l", 40, 0, -3.6f, -2.4f, -5.2f, 2.0f, 1.8f, 1.7f);
        addBox(hr, "filter_r", 40, 0, 1.6f, -2.4f, -5.2f, 2.0f, 1.8f, 1.7f);

        var bm = new MeshDefinition();
        var br = bm.getRoot();
        addBox(br, "carrier_f", 8, 0, -3.8f, 1.8f, -3.0f, 7.6f, 6.4f, 1.2f);
        addBox(br, "pouch_l", 0, 0, -3.3f, 5.4f, -3.6f, 1.8f, 3.0f, 0.9f);
        addBox(br, "pouch_m", 0, 0, -0.9f, 5.4f, -3.6f, 1.8f, 3.0f, 0.9f);
        addBox(br, "pouch_r", 0, 0, 1.5f, 5.4f, -3.6f, 1.8f, 3.0f, 0.9f);
        addBox(br, "radio_box", 40, 0, -3.9f, 1.5f, 2.2f, 2.0f, 3.6f, 1.8f);
        addBox(br, "pack", 8, 0, -3.2f, 1.8f, 2.1f, 6.4f, 7.0f, 2.4f);
        return bake(hm, bm);
    }

    /** Black Division Elite: GPNVG-18 quad-tube glowing NVGs + heavy respirator + elite pauldrons + comms. */
    private static GearRig buildElite() {
        var hm = new MeshDefinition();
        var hr = hm.getRoot();
        addBox(hr, "helmet", 0, 0, -4.6f, -8.7f, -4.6f, 9.2f, 4.1f, 9.2f);
        addBox(hr, "gold_band", 8, 8, -4.7f, -5.4f, -4.7f, 9.4f, 0.7f, 9.4f);
        // GPNVG-18 Quad Night Vision Goggles (mount + 4 tubes + glowing green objective lenses)
        addBox(hr, "nvg_bridge", 40, 0, -3.8f, -6.7f, -5.8f, 7.6f, 1.3f, 1.5f);
        float[] xs = {-3.7f, -1.7f, 0.3f, 2.3f};
        for (int i = 0; i < 4; i++) {
            addBox(hr, "nvg_tube_" + i, 0, 0, xs[i], -6.5f, -7.2f, 1.4f, 1.4f, 2.0f);
            addBox(hr, "nvg_lens_" + i, 56, 0, xs[i] + 0.2f, -6.3f, -7.45f, 1.0f, 1.0f, 0.4f);
        }
        addBox(hr, "ear_l", 40, 0, -5.2f, -5.1f, -1.5f, 1.0f, 2.8f, 3.0f);
        addBox(hr, "ear_r", 40, 0, 4.2f, -5.1f, -1.5f, 1.0f, 2.8f, 3.0f);
        addBox(hr, "respirator", 0, 0, -2.0f, -2.6f, -5.3f, 4.0f, 2.3f, 1.4f);

        var bm = new MeshDefinition();
        var br = bm.getRoot();
        addBox(br, "collar", 0, 0, -4.3f, -0.4f, -2.6f, 8.6f, 1.6f, 5.2f);
        addBox(br, "heavy_plate", 0, 0, -4.0f, 1.6f, -3.2f, 8.0f, 6.8f, 1.4f);
        addBox(br, "elite_patch", 16, 8, -2.0f, 2.2f, -3.45f, 4.0f, 1.2f, 0.4f);
        addBox(br, "pauldron_l", 0, 0, -6.0f, -0.2f, -2.4f, 2.2f, 3.2f, 4.8f);
        addBox(br, "pauldron_r", 0, 0, 3.8f, -0.2f, -2.4f, 2.2f, 3.2f, 4.8f);
        addBox(br, "pauldron_gold_l", 8, 8, -6.1f, 2.2f, -2.5f, 2.4f, 0.7f, 5.0f);
        addBox(br, "pauldron_gold_r", 8, 8, 3.7f, 2.2f, -2.5f, 2.4f, 0.7f, 5.0f);
        addBox(br, "pack", 0, 0, -3.6f, 1.5f, 2.2f, 7.2f, 7.4f, 2.7f);
        addBox(br, "whip_antenna", 40, 0, -3.1f, -6.5f, 3.5f, 0.6f, 8.5f, 0.6f);
        return bake(hm, bm);
    }

    /** Wedge fallback rig (used only when YSM 2.6.5 or 黑色酒狐.ysm is unavailable on client). */
    private static GearRig buildWedgeFallback() {
        var hm = new MeshDefinition();
        var hr = hm.getRoot();
        addBox(hr, "boss_helm", 0, 0, -4.7f, -8.9f, -4.7f, 9.4f, 4.4f, 9.4f);
        addBox(hr, "crest", 16, 8, -1.1f, -9.3f, -4.8f, 2.2f, 1.1f, 9.6f);
        addBox(hr, "crimson_visor", 48, 0, -3.8f, -4.9f, -4.9f, 7.6f, 1.9f, 0.9f);
        addBox(hr, "jaw_guard", 0, 0, -3.6f, -2.8f, -5.0f, 7.2f, 2.6f, 1.3f);

        var bm = new MeshDefinition();
        var br = bm.getRoot();
        addBox(br, "collar", 0, 0, -4.6f, -0.6f, -2.8f, 9.2f, 2.0f, 5.6f);
        addBox(br, "chest_armor", 0, 0, -4.2f, 1.4f, -3.4f, 8.4f, 7.2f, 1.6f);
        addBox(br, "gold_trim", 8, 8, -4.3f, 1.6f, -3.6f, 8.6f, 0.9f, 0.4f);
        addBox(br, "pauldron_l", 0, 0, -6.5f, -0.4f, -2.6f, 2.7f, 4.0f, 5.2f);
        addBox(br, "pauldron_r", 0, 0, 3.8f, -0.4f, -2.6f, 2.7f, 4.0f, 5.2f);
        addBox(br, "pauldron_trim_l", 48, 0, -6.6f, 2.8f, -2.7f, 2.9f, 0.9f, 5.4f);
        addBox(br, "pauldron_trim_r", 48, 0, 3.7f, 2.8f, -2.7f, 2.9f, 0.9f, 5.4f);
        addBox(br, "cmd_pack", 0, 0, -3.8f, 1.2f, 2.2f, 7.6f, 8.0f, 3.0f);
        addBox(br, "antenna_l", 40, 0, -3.2f, -7.2f, 3.6f, 0.6f, 9.0f, 0.6f);
        addBox(br, "antenna_r", 40, 0, 2.6f, -5.4f, 3.6f, 0.6f, 7.2f, 0.6f);
        return bake(hm, bm);
    }
}
