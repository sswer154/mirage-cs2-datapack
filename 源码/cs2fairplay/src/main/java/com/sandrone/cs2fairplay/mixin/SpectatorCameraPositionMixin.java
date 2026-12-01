package com.sandrone.cs2fairplay.mixin;

import com.sandrone.cs2fairplay.SpectatorCamera;
import com.sandrone.cs2fairplay.FairPlayClient;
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
    @Shadow protected abstract void setPosition(Vec3 position);
    @Shadow protected abstract void setRotation(float yaw, float pitch);

    @Inject(method = "setup", at = @At("RETURN"))
    private void cs2fairplay$keepEyeOutsideWalls(BlockGetter level, Entity entity, boolean detached,
                                                boolean mirror, float partialTick, CallbackInfo callback) {
        var camera = (Camera) (Object) this;
        if (FairPlayClient.bombCamera(entity)) {
            setPosition(SpectatorCamera.bombEye(level, entity));
            setRotation(0, 90);
            return;
        }
        var target = SpectatorCamera.target(camera);
        if (target != null) setPosition(SpectatorCamera.eyePosition(target, camera.getPosition()));
    }
}
