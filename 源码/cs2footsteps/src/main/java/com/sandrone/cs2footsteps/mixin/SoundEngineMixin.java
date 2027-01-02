package com.sandrone.cs2footsteps.mixin;

import com.sandrone.cs2footsteps.audio.Acoustics;
import com.sandrone.cs2footsteps.audio.AudioPriority;
import com.sandrone.cs2footsteps.audio.BlastHistory;
import com.sandrone.cs2footsteps.audio.ExplosionLayers;
import com.sandrone.cs2footsteps.audio.ConfiguredGrenadeSound;
import com.sandrone.cs2footsteps.audio.Pipeline;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.client.sounds.SoundEngineExecutor;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(net.minecraft.client.sounds.SoundEngine.class)
abstract class SoundEngineMixin {
    @Unique private boolean cs2footsteps$fallback;
    @Unique private final BlastHistory cs2footsteps$recent = new BlastHistory();
    @Unique private int cs2footsteps$generation;
    @Unique private final java.util.Map<ResourceLocation, Integer> cs2footsteps$stopped = new java.util.HashMap<>();

    @Inject(method = "play", at = @At("HEAD"), cancellable = true)
    private void cs2footsteps$pipeline(SoundInstance sound, CallbackInfo ci) {
        var pipeline = Pipeline.get();
        if (cs2footsteps$fallback) return;
        var id = sound.getLocation();
        if (!id.getNamespace().equals("cs2")) return;
        String name = id.getPath();
        if (!name.startsWith("grenade.") && !name.startsWith("flash.") && !name.startsWith("smoke.")
                && !name.startsWith("c4.")) return;
        var client = Minecraft.getInstance();
        var camera = client.gameRenderer.getMainCamera();
        if (client.level == null || !camera.isInitialized() || !sound.canPlaySound() || sound.isLooping()) return;
        var manager = client.getSoundManager();
        var config = sound instanceof ConfiguredGrenadeSound configured ? configured : null;
        var pos = new Vec3(sound.getX(), sound.getY(), sound.getZ());
        String blast = BlastHistory.kind(name);
        boolean available = pipeline.available();
        if (!available && config == null) return;
        boolean resolved = available && sound.resolve(manager) != null && sound.getSound() != SoundManager.EMPTY_SOUND
                && sound.getSound() != SoundManager.INTENTIONALLY_EMPTY_SOUND;
        // An absent legacy alias cannot consume the gate for a later playable packet.
        if (!resolved && config == null) return;
        if (blast != null && cs2footsteps$recent.duplicate(name, pos, config == null ? null : config.seed,
                net.minecraft.Util.getMillis())) {
            ci.cancel();
            return;
        }
        if (!available) return;
        double distance = sound.isRelative() ? 0 : camera.getPosition().distanceTo(pos);
        ResourceLocation fallbackClip = resolved ? sound.getSound().getPath() : null;
        String profile = ExplosionLayers.profile(name, config != null && config.stone);
        if (config == null && profile != null && profile.startsWith("grenade.dry_he") && !ExplosionLayers.controls(name)
                && Acoustics.nearHardSurface(client.level, pos)) profile = ExplosionLayers.profile(name, true);
        var resources = client.getResourceManager();
        var plan = profile == null ? null : config == null
                ? ExplosionLayers.choose(profile, distance, ExplosionLayers.seed(fallbackClip, pos), path -> resources.getResource(path).isPresent())
                : ExplosionLayers.choose(profile, distance, config.seed, path -> resources.getResource(path).isPresent(),
                        config.range, config.near, config.far, config.nearTransition, config.farTransition);
        if (plan == null && (!resolved || (config == null && profile != null) || ExplosionLayers.controls(name))) return;
        var mix = sound.isRelative() ? new Acoustics.Mix(1, 20000, 0) : Acoustics.mix(client.level, camera, pos);
        var clip = plan == null ? fallbackClip : plan.base();
        boolean configuredExplosion = config != null
                && (name.startsWith("grenade.explosion") || name.startsWith("grenade.impact_explosion"));
        boolean configuredContinuous = config != null && name.startsWith("smoke.hiss_slot_");
        double attenuation = 1;
        double filter = 20000;
        boolean dryExplosion = plan != null && profile.startsWith("grenade.dry_");
        if (dryExplosion) {
            double range = config != null ? config.range : ExplosionLayers.usesLegacyGain(name) ? 80 : sound.getSound().getAttenuationDistance();
            double ratio = Math.clamp(distance / range, 0, 1);
            if (config == null && !ExplosionLayers.usesLegacyGain(name)) attenuation = 1 - ratio * ratio;
            // Shift the spectrum continuously across near, middle and far; use the same transient.
            double middle = smooth(distance / (range * .5));
            double far = smooth((distance - range * .33) / (range * .67));
            filter = 20000 - 11500 * middle - 5000 * far;
        }
        if (config == null && name.startsWith("smoke.hiss_slot_")) {
            double t = Math.clamp(distance / 12.8, 0, 1);
            attenuation = 1 - t * t;
        }
        float gain = (float)(sound.getVolume() * attenuation);
        var scope = client.level;
        int generation = cs2footsteps$generation;
        int stopCount = cs2footsteps$stopped.getOrDefault(id, 0);
        Runnable fallback = () -> {
            if (client.level != scope || generation != cs2footsteps$generation
                    || stopCount != cs2footsteps$stopped.getOrDefault(id, 0)) return;
            cs2footsteps$fallback = true;
            try {
                manager.play(sound);
            } finally {
                cs2footsteps$fallback = false;
            }
        };
        double priority = blast != null || name.equals("c4.explosion") ? AudioPriority.BLAST : AudioPriority.EFFECT;
        if (pipeline.playLayers(id, sound.getSource(), clip, plan == null ? 1 : plan.baseGain(),
                plan == null ? java.util.List.of() : plan.additions(),
                pos, sound.isRelative(), gain, sound.getPitch(),
                Math.min(filter, configuredExplosion ? 20000 : mix.cutoff()), configuredExplosion ? 1 : (config != null || plan != null && ExplosionLayers.usesLegacyGain(name) ? 1 : mix.direct()),
                ExplosionLayers.reflections(name, clip, mix.reflections()), mix.roomSize(), priority, fallback,
                configuredExplosion || configuredContinuous ? config.range
                        : name.equals("c4.explosion") ? 16f * sound.getVolume() : 0)) ci.cancel();
    }

    @Unique
    private static double smooth(double value) {
        double t = Math.clamp(value, 0, 1);
        return t * t * (3 - 2 * t);
    }

    @Inject(method = "stop(Lnet/minecraft/resources/ResourceLocation;Lnet/minecraft/sounds/SoundSource;)V", at = @At("HEAD"))
    private void cs2footsteps$stop(ResourceLocation id, SoundSource category, CallbackInfo ci) {
        if (id == null) cs2footsteps$generation++;
        else if (id.getNamespace().equals("cs2")) {
            if (cs2footsteps$stopped.size() >= 128) {
                cs2footsteps$generation++;
                cs2footsteps$stopped.clear();
            }
            cs2footsteps$stopped.merge(id, 1, Integer::sum);
        }
        Pipeline.get().stop(id, category);
    }

    @Inject(method = "stopAll", at = @At("HEAD"))
    private void cs2footsteps$stopAll(CallbackInfo ci) {
        cs2footsteps$generation++;
        cs2footsteps$stopped.clear();
        cs2footsteps$recent.clear();
        Pipeline.get().stopAll();
    }

    @Shadow private boolean loaded;
    @Shadow @Final private SoundEngineExecutor executor;

    @Inject(method = "loadLibrary", at = @At("RETURN"))
    private void cs2footsteps$attach(CallbackInfo ci) {
        if (loaded) Pipeline.get().attach(executor);
    }

    @Inject(method = {"destroy", "emergencyShutdown"}, at = @At("HEAD"))
    private void cs2footsteps$detach(CallbackInfo ci) {
        Pipeline.get().shutdown();
    }

    @Inject(method = "updateCategoryVolume", at = @At("RETURN"))
    private void cs2footsteps$volume(SoundSource category, float volume, CallbackInfo ci) {
        Pipeline.get().updateVolumes();
    }

    @Inject(method = "pause", at = @At("HEAD"))
    private void cs2footsteps$pause(CallbackInfo ci) {
        Pipeline.get().pause(true);
    }

    @Inject(method = "resume", at = @At("HEAD"))
    private void cs2footsteps$resume(CallbackInfo ci) {
        Pipeline.get().pause(false);
    }
}