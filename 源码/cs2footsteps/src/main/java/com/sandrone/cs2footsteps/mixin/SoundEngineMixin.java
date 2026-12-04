package com.sandrone.cs2footsteps.mixin;

import com.sandrone.cs2footsteps.audio.Pipeline;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 把 CS2 投掷物与闪光的原版播放重定向到自建管线，失败时走原版。 */
@Mixin(net.minecraft.client.sounds.SoundEngine.class)
abstract class SoundEngineMixin {
    @Inject(method = "play", at = @At("HEAD"), cancellable = true)
    private void cs2footsteps$pipeline(SoundInstance sound, CallbackInfo ci) {
        if (!Pipeline.enabled() || !Pipeline.get().available()) return;
        var id = sound.getLocation();
        if (!id.getNamespace().equals("cs2")) return;
        String path = id.getPath();
        String clip;
        if (path.startsWith("grenade.")) clip = "sounds/grenade/" + path.substring(8).replace('.', '_') + ".ogg";
        else if (path.startsWith("c4.")) clip = "sounds/c4/" + path.substring(3).replace('.', '_') + ".ogg";
        else if (path.startsWith("flash.")) clip = "sounds/flash/" + path.substring(6).replace('.', '_') + ".ogg";
        else if (path.startsWith("smoke.")) clip = "sounds/smoke/" + path.substring(6).replace('.', '_') + ".ogg";
        else return;
        var client = Minecraft.getInstance();
        var camera = client.gameRenderer.getMainCamera();
        var player = client.player;
        if (player == null || !camera.isInitialized()) return;
        Vec3 pos = new Vec3(sound.getX(), sound.getY(), sound.getZ());
        Vec3 ear = player.getEyePosition();
        var level = player.level();
        boolean wall = level.clip(new ClipContext(ear, pos, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, player)).getType() != HitResult.Type.MISS;
        boolean indoor = !level.canSeeSky(net.minecraft.core.BlockPos.containing(pos));
        double distance = ear.distanceTo(pos);
        float attenuation = (float) Math.clamp(1.0 - distance / 80.0, 0.05, 1.0);
        float gain = (float) Math.min(1.0, sound.getVolume()) * attenuation;
        Pipeline.get().updateListener(camera);
        Pipeline.get().play("cs2", clip, pos, sound.isRelative(), gain, sound.getPitch(),
                wall ? 0.65 : 0.05, indoor, wall, indoor);
        ci.cancel();
    }
}
