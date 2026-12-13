package com.sandrone.cs2footsteps;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import net.neoforged.neoforge.common.NeoForge;

/** Presentation only. Time in client ticks, anchored to the single server event. */
final class C4Effects {
    private static final int TRAVEL = 12;
    private static C4WavePayload wave;
    private static ClientLevel world;
    private static long start;
    private static double arrival;
    private static boolean heard;

    static void register() {
        var bus = NeoForge.EVENT_BUS;
        bus.addListener(C4Effects::tick);
        bus.addListener(C4Effects::angles);
        bus.addListener(C4Effects::shell);
        bus.addListener(C4Effects::screen);
        bus.addListener((ClientPlayerNetworkEvent.LoggingOut event) -> clear());
    }

    static void begin(C4WavePayload packet) {
        var mc = Minecraft.getInstance();
        if (mc.level == null || packet.range() < 1 || packet.range() > 160
                || !(packet.origin().distanceToSqr(mc.gameRenderer.getMainCamera().getPosition()) < 256 * 256)) return;
        for (float f : new float[]{packet.strength(),packet.shake(),packet.distortion(),packet.ring()})
            if (!(f >= 0 && f <= 1)) return;
        wave = packet;
        world = mc.level;
        start = world.getGameTime();
        arrival = Math.min(TRAVEL, packet.origin().distanceTo(mc.gameRenderer.getMainCamera().getPosition())
                * TRAVEL / packet.range());
        heard = false;
        Vec3 pos = packet.origin();
        world.addParticle(ParticleTypes.EXPLOSION_EMITTER, pos.x, pos.y + .4, pos.z, 0, 0, 0);
    }

    private static void clear() {
        world = null;
        wave = null;
        WaveRenderer.release();
    }

    private static boolean active() {
        return wave != null && world == Minecraft.getInstance().level;
    }

    private static double age(double partial) { return world.getGameTime() - start + partial; }

    private static void tick(ClientTickEvent.Post event) {
        if (wave == null) return;
        if (!active() || age(0) < 0 || age(0) >= TRAVEL + 10) {
            clear();
            return;
        }
        var mc = Minecraft.getInstance();
        if (!heard && age(0) >= arrival) {
            heard = true;
            if (wave.ring() * wave.strength() > .06 && mc.player != null) {
                var sound = SoundEvent.createVariableRangeEvent(ResourceLocation.fromNamespaceAndPath("cs2","flash.ring_fade_1"));
                var p = mc.player.position();
                mc.getSoundManager().play(new SimpleSoundInstance(sound, SoundSource.PLAYERS,
                        .32f * wave.strength() * wave.ring(), 1, RandomSource.create(), p.x, p.y, p.z));
            }
        }
        if (age(0) >= TRAVEL) return;
        Vec3 center = wave.origin();
        double radius = wave.range() * age(0) / TRAVEL;
        for (int i = 0; i < 24; i++) {
            double angle = (i + world.random.nextDouble()) * Math.PI / 12;
            double x = Math.cos(angle), z = Math.sin(angle);
            Vec3 pos = center.add(x * radius, 0, z * radius);
            var block = BlockPos.containing(pos.add(0, -.1, 0));
            if (!world.hasChunkAt(block) || !world.isEmptyBlock(block.above())) continue;
            var state = world.getBlockState(block);
            if (state.isAir() || !state.getFluidState().isEmpty()) continue;
            world.addParticle(new BlockParticleOption(ParticleTypes.BLOCK, state),
                    pos.x, block.getY() + 1.05, pos.z, x * .16, .17, z * .16);
        }
    }

    private static void angles(ViewportEvent.ComputeCameraAngles e) {
        if (!active() || wave.shake() <= 0) return;
        double t = age(e.getPartialTick()) - arrival;
        if (t < 0 || t >= 8) return;
        double amplitude = wave.strength() * wave.shake() * (1 - t / 8) * (1 - t / 8);
        e.setPitch(e.getPitch() + (float)(Math.sin(t * 3.4) * amplitude * 1.8));
        e.setRoll(e.getRoll() + (float)(Math.sin(t * 2.6) * amplitude));
    }

    private static void shell(RenderLevelStageEvent e) {
        if (!active() || e.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES) return;
        double t = age(e.getPartialTick().getGameTimeDeltaPartialTick(false)) / TRAVEL;
        if (t <= 0 || t >= 1) return;
        Vec3 offset = wave.origin().add(0, .45, 0).subtract(e.getCamera().getPosition());
        WaveRenderer.shell(e.getPoseStack().last().pose(), offset, wave.range() * t,
                (float)((1 - t * t) * Math.sqrt(wave.strength())));
    }

    private static void screen(RenderGuiEvent.Pre e) {
        if (!active() || wave.distortion() <= 0) return;
        double t = (age(e.getPartialTick().getGameTimeDeltaPartialTick(false)) - arrival + 1) / 6;
        if (t <= 0 || t >= 1) return;
        WaveRenderer.ripple(e.getGuiGraphics(), t, wave.strength() * wave.distortion());
    }
}
