package com.sandrone.cs2coopmodels.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.sandrone.cs2coopmodels.CoopVariant;
import java.util.EnumMap;
import java.util.Map;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;

/** Accessories use a separate 64px atlas. The head/torso skeleton is always the ordinary biped. */
final class VariantCoopModel extends DefaultBipedCoopModel {
    private enum Part {
        CORE(0, 0, 8, 8, 4), PAD(24, 0, 6, 5, 6), CHEST(0, 16, 10, 10, 6),
        VISOR(32, 16, 8, 4, 2), SAC(0, 32, 4, 4, 4), STUD(16, 32, 2, 2, 2),
        PLATE(24, 32, 6, 2, 6);

        final int u, v, w, h, d;

        Part(int u, int v, int w, int h, int d) {
            this.u = u;
            this.v = v;
            this.w = w;
            this.h = h;
            this.d = d;
        }
    }

    static LayerDefinition createVariantLayer() {
        var mesh = PlayerModel.createMesh(CubeDeformation.NONE, false);
        for (Part part : Part.values()) {
            mesh.getRoot().addOrReplaceChild(part.name(), CubeListBuilder.create().texOffs(part.u, part.v)
                    .addBox(-part.w / 2f, -part.h / 2f, -part.d / 2f, part.w, part.h, part.d), PartPose.ZERO);
        }
        return LayerDefinition.create(mesh, 64, 64);
    }

    private final Map<Part, ModelPart> pieces = new EnumMap<>(Part.class);
    private final String id;
    private float pulse;
    private boolean casting;

    VariantCoopModel(ModelPart root, String id) {
        super(root);
        this.id = id;
        for (Part part : Part.values()) pieces.put(part, root.getChild(part.name()));
    }

    @Override
    public void setupAnim(LivingEntity entity, ClientEnemyState.Entry state, float swing, float amount,
                          float ticks, float yaw, float pitch, float attack) {
        super.setupAnim(entity, state, swing, amount, ticks, yaw, pitch, attack);
        casting = !state.isFrozen() && (state.isCasting() || state.isPulsing());
        pulse = state.isFrozen() ? 0 : Mth.sin(ticks * (casting ? 0.85f : 0.16f));
    }

    @Override
    public void renderParts(PoseStack pose, VertexConsumer buffer, int light, int overlay, int color) {
        Draw draw = new Draw(pose, buffer, light, overlay, color);
        switch (id) {
            case CoopVariant.HEAVY, CoopVariant.ELITE, CoopVariant.BOSS,
                    CoopVariant.HUNT_BRUTE, CoopVariant.HUNT_ELITE -> armored(draw);
            case CoopVariant.HEALER -> {
                // Medical pack with two canisters. The cross is readable from front and rear.
                draw.at(body, Part.CORE, 0, 5, 4.25f, 8, 9, 4);
                draw.at(body, Part.CORE, 0, 4, -2.65f, 5, 5, 1);
                for (int side : SIDES) {
                    draw.at(body, Part.STUD, side * 4.5f, 5, 4, 1.5f, 7, 2);
                    draw.at(body, Part.PAD, side * 5.5f, 1.4f, 0, 4, 2.5f, 5);
                }
            }
            case CoopVariant.SPORE, CoopVariant.HUNT_SPITTER -> {
                // Staggered umbrella caps and suspended shoulder sacs.
                for (int side : SIDES) {
                    float base = side < 0 ? -3.2f : -1.4f;
                    float size = 4.1f + pulse * 0.25f;
                    draw.at(body, Part.STUD, side * 5, base + 3, 2, 2, 5, 2);
                    draw.at(body, Part.PLATE, side * 5, base, 2, 6.5f, 1.8f, 6.5f);
                    draw.at(body, Part.CORE, side * 5, base - 1.25f, 2, 4.5f, 1.5f, 4.5f);
                    draw.at(body, Part.SAC, side * 3, 4, 3.7f, size, size, size);
                }
            }
            case CoopVariant.SPLITTER, CoopVariant.HUNT_BOOMER -> {
                for (int side : SIDES) {
                    float size = 4.8f + side * pulse * 0.32f;
                    draw.at(body, Part.SAC, side * 2.65f, 5 + side, -3.15f, size, size + 2, size);
                    draw.at(body, Part.SAC, side * 2.9f, 6 - side, 3, 4, 5, 4);
                }
            }
            case CoopVariant.SCREAMER -> {
                float size = casting ? 7.4f + 0.6f * pulse : 5 + pulse * 0.25f;
                draw.at(body, Part.SAC, 0, 2, -3.5f, size, size * 0.85f, size * 0.7f);
                for (int side : SIDES) draw.at(head, Part.STUD, side * 4.3f, -2.6f, -2, 2, 3, 3);
            }
            case CoopVariant.SHADE -> {
                for (int side : SIDES) {
                    draw.at(head, Part.STUD, side * 2, -3.5f, -4.52f, 1.7f, 0.55f, 0.25f);
                    draw.at(body, Part.PLATE, side * 3.3f, 5, 2.7f, 2, 12 + side * 1.5f, 1);
                }
            }
            case CoopVariant.QUICK, CoopVariant.HUNT_RUNNER -> {
                // Thin warning-striped cuffs follow the sprinting arms.
                draw.at(rightArm, Part.PAD, -1, 5, 0, 4.7f, 2.25f, 4.7f);
                draw.at(leftArm, Part.PAD, 1, 5, 0, 4.7f, 2.25f, 4.7f);
                draw.at(body, Part.PLATE, 0, 3, 2.9f, 5, 2, 1.5f);
            }
            default -> draw.at(body, Part.STUD, 2.15f, 3, -2.55f, 2, 3, 0.8f);
        }
    }

    private static final int[] SIDES = {-1, 1};

    private void armored(Draw draw) {
        boolean boss = CoopVariant.BOSS.equals(id);
        boolean elite = CoopVariant.ELITE.equals(id) || CoopVariant.HUNT_ELITE.equals(id);
        draw.at(head, Part.PLATE, 0, -8.25f, 0, 9.4f, 1.2f, 9.4f);
        draw.at(head, Part.VISOR, 0, -3.6f, -4.55f, 8.5f, boss ? 3 : 4.5f, 1.4f);
        draw.at(body, Part.CHEST, 0, 5, 0, 9.5f, 10.5f, 6.2f);
        draw.at(body, Part.CHEST, 0, 5, 3.75f, 7.5f, 8, 2);
        for (int side : SIDES) {
            draw.at(body, Part.PAD, side * 6.6f, 1, 0, 5.5f, boss ? 6 : 4.5f, 6.6f);
            draw.at(head, Part.PLATE, side * 4.3f, -3.5f, 0, 1.1f, 6.8f, 7.5f);
            if (boss || elite) {
                draw.at(body, Part.PLATE, side * 6.6f, -1.3f, 0, 6.4f, 1.2f, 7.5f);
                draw.at(body, Part.STUD, side * 6.6f, 0, -3.45f, 3.5f, 1, 0.65f);
            }
            if (boss) {
                draw.at(body, Part.CHEST, side * 7, -3.8f, 1.4f, 3.6f, 7.6f, 4.4f);
                draw.at(body, Part.STUD, side * 7, -5, -0.9f, 1.5f, 4, 1);
            }
        }
        if (boss) draw.at(body, Part.CORE, 0, 5, -3.65f, 7, 7, 2);
    }

    private final class Draw {
        final PoseStack pose;
        final VertexConsumer buffer;
        final int light, overlay, color;

        Draw(PoseStack pose, VertexConsumer buffer, int light, int overlay, int color) {
            this.pose = pose;
            this.buffer = buffer;
            this.light = light;
            this.overlay = overlay;
            this.color = color;
        }

        // All offsets are model pixels relative to a skeleton joint. No attachment changes hit geometry.
        void at(ModelPart joint, Part shape, float x, float y, float z, float w, float h, float d) {
            pose.pushPose();
            joint.translateAndRotate(pose);
            pose.translate(x / 16, y / 16, z / 16);
            pose.scale(w / shape.w, h / shape.h, d / shape.d);
            pieces.get(shape).render(pose, buffer, light, overlay, color);
            pose.popPose();
        }
    }
}
