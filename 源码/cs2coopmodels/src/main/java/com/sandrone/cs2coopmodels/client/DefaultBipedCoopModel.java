package com.sandrone.cs2coopmodels.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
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
public final class DefaultBipedCoopModel implements CoopEnemyModel {
    private final ModelPart head;
    private final ModelPart hat;
    private final ModelPart body;
    private final ModelPart jacket;
    private final ModelPart rightArm;
    private final ModelPart rightSleeve;
    private final ModelPart leftArm;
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
            // Keep completely rigid when Time-Frozen
            syncOverlays();
            return;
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
        if (state.isCasting()) {
            // Spore windup / Screamer cast: raise both arms with subtle tremor
            float tremor = Mth.sin(ageInTicks * 0.9F) * 0.08F;
            rightArm.xRot = -2.35F + tremor;
            leftArm.xRot = -2.35F - tremor;
            rightArm.zRot = 0.25F;
            leftArm.zRot = -0.25F;
            head.xRot -= 0.18F;
        } else if (state.isCharging()) {
            // Boss charge: aggressive forward lean and tucked arms
            body.xRot = 0.22F;
            head.z = -1.2F;
            rightArm.xRot = -1.95F;
            leftArm.xRot = -1.95F;
        }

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
