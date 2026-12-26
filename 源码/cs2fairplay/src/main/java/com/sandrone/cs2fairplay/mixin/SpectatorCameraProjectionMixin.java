package com.sandrone.cs2fairplay.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.sandrone.cs2fairplay.FairPlayClient;
import com.sandrone.cs2fairplay.SpectatorCamera;
import com.sandrone.cs2fairplay.SpectatorHands;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.ModifyArgs;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.invoke.arg.Args;

@Mixin(GameRenderer.class)
abstract class SpectatorCameraProjectionMixin {
    @Unique private boolean cs2fairplay$worldProjection;
    @Unique private boolean cs2fairplay$obstructed;
    @Unique private boolean cs2fairplay$nearWall;

    @Inject(method = "render", at = @At("HEAD"))
    private void cs2fairplay$beginFrame(DeltaTracker delta, boolean renderLevel, CallbackInfo callback) {
        cs2fairplay$obstructed = false;
        cs2fairplay$nearWall = false;
        FairPlayClient.beginRenderFrame();
    }

    @WrapOperation(method = "renderLevel", at = @At(value = "INVOKE", ordinal = 0,
            target = "Lnet/minecraft/client/renderer/GameRenderer;getProjectionMatrix(D)Lorg/joml/Matrix4f;"))
    private Matrix4f cs2fairplay$buildWorldProjection(GameRenderer renderer, double fov, Operation<Matrix4f> original) {
        cs2fairplay$worldProjection = true;
        try {
            return original.call(renderer, fov);
        } finally {
            cs2fairplay$worldProjection = false;
        }
    }

    @ModifyArgs(method = "getProjectionMatrix", at = @At(value = "INVOKE",
            target = "Lorg/joml/Matrix4f;perspective(FFFF)Lorg/joml/Matrix4f;", remap = false))
    private void cs2fairplay$fitNearPlaneToWall(Args args) {
        if (!cs2fairplay$worldProjection) return;
        var camera = ((GameRenderer) (Object) this).getMainCamera();
        var target = SpectatorCamera.projectionTarget(camera);
        if (target == null) return;
        float originalNear = args.get(2);
        float near = SpectatorCamera.nearDistance(camera, target, args.get(0), args.get(1), originalNear);
        cs2fairplay$nearWall = near < originalNear;
        cs2fairplay$obstructed = near == 0f;
        if (!cs2fairplay$obstructed) args.set(2, near);
    }

    @WrapOperation(method = "renderLevel", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/GameRenderer;bobView(Lcom/mojang/blaze3d/vertex/PoseStack;F)V"))
    private void cs2fairplay$keepBobbingOutsideWalls(GameRenderer renderer, PoseStack pose, float partialTick,
                                                    Operation<Void> original) {
        if (!cs2fairplay$nearWall && !SpectatorHands.isHoldingGun(Minecraft.getInstance())) {
            original.call(renderer, pose, partialTick);
        }
    }

    @ModifyArg(method = "render", at = @At(value = "INVOKE", ordinal = 0,
            target = "Lcom/mojang/blaze3d/systems/RenderSystem;clear(IZ)V"), index = 0)
    private int cs2fairplay$hideInvalidView(int mask) {
        if (!cs2fairplay$obstructed) return mask;
        // The world and shader passes are finished; clear their output before drawing the HUD.
        RenderSystem.clearColor(0f, 0f, 0f, 1f);
        return mask | GL11.GL_COLOR_BUFFER_BIT;
    }
}
