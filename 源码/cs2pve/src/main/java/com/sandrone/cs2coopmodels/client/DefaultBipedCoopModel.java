package com.sandrone.cs2coopmodels.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.sandrone.cs2coopmodels.CoopVariant;
import net.minecraft.client.model.AnimationUtils;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Zombie;

/**
 * Default 64x64 humanoid model with full second overlay layer (hat, jacket, sleeves, pants).
 * Lets artists drop standard 64x64 or 128x128 skins + optional _glow.png masks into
 * assets/cs2coopmodels/textures/entity/ and see them immediately without writing custom Java models.
 */
public class DefaultBipedCoopModel implements CoopEnemyModel {
    protected final ModelPart head;
    private final ModelPart hat;
    protected final ModelPart body;
    private final ModelPart jacket;
    protected final ModelPart rightArm;
    private final ModelPart rightSleeve;
    protected final ModelPart leftArm;
    private final ModelPart leftSleeve;
    private final ModelPart rightLeg;
    private final ModelPart rightPants;
    private final ModelPart leftLeg;
    private final ModelPart leftPants;

    public DefaultBipedCoopModel(ModelPart root) {
        this.head = root.getChild("head");
        this.hat = root.getChild("hat");
        this.body = root.getChild("body");
        this.jacket = root.getChild("jacket");
        this.rightArm = root.getChild("right_arm");
        this.rightSleeve = root.getChild("right_sleeve");
        this.leftArm = root.getChild("left_arm");
        this.leftSleeve = root.getChild("left_sleeve");
        this.rightLeg = root.getChild("right_leg");
        this.rightPants = root.getChild("right_pants");
        this.leftLeg = root.getChild("left_leg");
        this.leftPants = root.getChild("left_pants");
    }

    public static LayerDefinition createBodyLayer() {
        return LayerDefinition.create(PlayerModel.createMesh(CubeDeformation.NONE, false), 64, 64);
    }

    @Override
    public void setupAnim(
            LivingEntity entity,
            ClientEnemyState.Entry state,
            float limbSwing,
            float limbSwingAmount,
            float ageInTicks,
            float netHeadYaw,
            float headPitch,
            float attackTime) {
        // Reset base transforms
        head.setPos(0.0F, 0.0F, 0.0F);
        body.setPos(0.0F, 0.0F, 0.0F);
        body.setRotation(0.0F, 0.0F, 0.0F);
        rightArm.setPos(-5.0F, 2.0F, 0.0F);
        leftArm.setPos(5.0F, 2.0F, 0.0F);
        rightLeg.setPos(-1.9F, 12.0F, 0.0F);
        leftLeg.setPos(1.9F, 12.0F, 0.0F);

        if (state.isFrozen()) {
            // Baked models are shared: never reuse rotations from the previously rendered actor.
            limbSwingAmount = limbSwing = ageInTicks = attackTime = headPitch = netHeadYaw = 0;
        }

        head.yRot = netHeadYaw * Mth.DEG_TO_RAD;
        head.xRot = headPitch * Mth.DEG_TO_RAD;
        head.zRot = 0.0F;

        float walkAmt = Math.min(1.0F, limbSwingAmount);
        rightLeg.xRot = Mth.cos(limbSwing * 0.6662F) * 1.4F * walkAmt;
        leftLeg.xRot = Mth.cos(limbSwing * 0.6662F + Mth.PI) * 1.4F * walkAmt;
        rightLeg.yRot = 0.0F;
        leftLeg.yRot = 0.0F;
        rightLeg.zRot = 0.0F;
        leftLeg.zRot = 0.0F;

        boolean aggressive = entity instanceof Zombie zombie && zombie.isAggressive();
        AnimationUtils.animateZombieArms(leftArm, rightArm, aggressive, attackTime, ageInTicks);

        // State-driven accent animations driven by server optional sync flags
        if (!state.isFrozen() && (state.isCasting() || state.isPulsing())) {
            // Spore windup / Screamer cast: raise both arms with subtle tremor
            float tremor = Mth.sin(ageInTicks * 0.9F) * 0.08F;
            rightArm.xRot = -2.35F + tremor;
            leftArm.xRot = -2.35F - tremor;
            rightArm.zRot = 0.25F;
            leftArm.zRot = -0.25F;
            head.xRot -= CoopVariant.SCREAMER.equals(state.variantId()) ? 0.57F : 0.18F;
        } else if (!state.isFrozen() && state.isCharging()) {
            // Boss charge: aggressive forward lean and tucked arms
            body.xRot = 0.22F;
            rightArm.xRot = -1.95F;
            leftArm.xRot = -1.95F;
        }

        if ((CoopVariant.QUICK.equals(state.variantId()) || CoopVariant.HUNT_RUNNER.equals(state.variantId())) && !state.isFrozen()) {
            body.xRot = 0.16F + walkAmt * 0.13F;
            body.z = -0.75F;
            float stride = Mth.cos(limbSwing * 0.6662F) * walkAmt;
            rightArm.xRot += 0.75F * stride;
            leftArm.xRot -= 0.75F * stride;
        }

        // Pitch normally swings the head center away from the AABB. Rotate around the
        // center instead of the neck and use the same unscaled coordinates as the resolver.
        var p = state.profile();
        float x = (p.headMinX() + p.headMaxX()) * 8;
        float y = 24 - (p.headMinY() + p.headMaxY()) * 8;
        float z = -(p.headMinZ() + p.headMaxZ()) * 8;
        if (!p.rotateHeadWithBody() && (x != 0 || z != 0)) {
            float yaw = entity.yBodyRot * Mth.DEG_TO_RAD;
            float localX = x * Mth.cos(yaw) - z * Mth.sin(yaw);
            z = x * Mth.sin(yaw) + z * Mth.cos(yaw);
            x = localX;
        }
        head.xScale = Math.max(0.01F, 2 * (p.headMaxX() - p.headMinX()));
        head.yScale = Math.max(0.01F, 2 * (p.headMaxY() - p.headMinY()));
        head.zScale = Math.max(0.01F, 2 * (p.headMaxZ() - p.headMinZ()));
        float neck = 4 * head.yScale;
        head.setPos(x + neck * Mth.sin(head.yRot) * Mth.sin(head.xRot),
                y + neck * Mth.cos(head.xRot), z + neck * Mth.cos(head.yRot) * Mth.sin(head.xRot));
        syncOverlays();
    }

    private void syncOverlays() {
        hat.copyFrom(head);
        jacket.copyFrom(body);
        rightSleeve.copyFrom(rightArm);
        leftSleeve.copyFrom(leftArm);
        rightPants.copyFrom(rightLeg);
        leftPants.copyFrom(leftLeg);
    }

    @Override
    public void renderToBuffer(PoseStack poseStack, VertexConsumer buffer, int packedLight, int packedOverlay, int color) {
        head.render(poseStack, buffer, packedLight, packedOverlay, color);
        hat.render(poseStack, buffer, packedLight, packedOverlay, color);
        body.render(poseStack, buffer, packedLight, packedOverlay, color);
        jacket.render(poseStack, buffer, packedLight, packedOverlay, color);
        rightArm.render(poseStack, buffer, packedLight, packedOverlay, color);
        rightSleeve.render(poseStack, buffer, packedLight, packedOverlay, color);
        leftArm.render(poseStack, buffer, packedLight, packedOverlay, color);
        leftSleeve.render(poseStack, buffer, packedLight, packedOverlay, color);
        rightLeg.render(poseStack, buffer, packedLight, packedOverlay, color);
        rightPants.render(poseStack, buffer, packedLight, packedOverlay, color);
        leftLeg.render(poseStack, buffer, packedLight, packedOverlay, color);
        leftPants.render(poseStack, buffer, packedLight, packedOverlay, color);
    }
}
