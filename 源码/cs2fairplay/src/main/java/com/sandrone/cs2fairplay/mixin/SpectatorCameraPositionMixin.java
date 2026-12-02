package com.sandrone.cs2fairplay.mixin;

import com.sandrone.cs2fairplay.FairPlayClient;
import com.sandrone.cs2fairplay.SpectatorCamera;
import net.minecraft.client.Camera;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Camera.class)
abstract class SpectatorCameraPositionMixin {
    @Shadow private boolean detached;
    @Shadow protected abstract void setPosition(Vec3 position);
    @Shadow protected abstract void setRotation(float yaw, float pitch);

    @Inject(method = "setup", at = @At("RETURN"))
    private void cs2fairplay$keepEyeOutsideWalls(BlockGetter level, Entity entity, boolean detached,
                                                boolean mirror, float partialTick, CallbackInfo callback) {
        var camera = (Camera) (Object) this;
        if (FairPlayClient.bombCamera(entity)) {
            this.detached = true;
            float yaw = FairPlayClient.bombYaw();
            float pitch = FairPlayClient.bombPitch();
            setPosition(SpectatorCamera.bombOrbitPosition(level, entity, yaw, pitch));
            setRotation(yaw, pitch);
            return;
        }
        var target = SpectatorCamera.target(camera);
        if (target != null) {
            setPosition(SpectatorCamera.eyePosition(target, camera.getPosition()));
            float yaw = FairPlayClient.observedYaw(target);
            float pitch = FairPlayClient.observedPitch(target);
            if (Float.isFinite(yaw) && Float.isFinite(pitch)) {
                setRotation(yaw, pitch);
            }
        }
    }
}
