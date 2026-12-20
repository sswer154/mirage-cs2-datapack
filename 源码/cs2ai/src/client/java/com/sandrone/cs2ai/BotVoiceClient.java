package com.sandrone.cs2ai;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractSoundInstance;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundSource;
import net.minecraft.client.resources.sounds.Sound;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.client.sounds.WeighedSoundEvents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.valueproviders.ConstantFloat;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.sound.PlaySoundEvent;

/** Optional single-file convention. A resource pack's normal sounds.json wins when provided. */
@EventBusSubscriber(modid = "cs2ai", value = Dist.CLIENT)
public final class BotVoiceClient {
    private BotVoiceClient() {}
    private record Channel(BotVoice.Cue cue, SoundInstance sound, int start) {}
    private static final java.util.Map<java.util.UUID, Channel> CHANNELS = new java.util.HashMap<>();
    private static int tick;

    static void receive(BotVoiceWire request) {
        var client = Minecraft.getInstance();
        if (client.level == null) return;
        var manager = client.getSoundManager();
        for (var cue : BotVoice.Cue.values()) {
            if (!cue.path.equals(request.path())) continue;
            var previous = CHANNELS.get(request.speaker());
            if (previous != null) {
                if (!BotVoice.supersedes(previous.cue, cue)) return;
                manager.stop(previous.sound);
                CHANNELS.remove(request.speaker());
            }
            var event = BotVoice.sound(cue).value();
            SoundInstance sound = new SimpleSoundInstance(event, SoundSource.HOSTILE, 1f, 1f,
                    SoundInstance.createUnseededRandom(), request.x(), request.y(), request.z());
            var mapped = manager.getSoundEvent(event.getLocation());
            if (mapped == null || mapped.getWeight() <= 0) {
                var file = ResourceLocation.fromNamespaceAndPath("cs2ai", cue.path.replace('.', '/'));
                if (client.getResourceManager().getResource(Sound.SOUND_LISTER.idToFile(file)).isEmpty()) return;
                sound = new VoiceSound(sound, file);
            } else {
                sound = new MappedVoice(sound, cue);
            }
            manager.play(sound);
            CHANNELS.put(request.speaker(), new Channel(cue, sound, tick));
            return;
        }
    }

    @SubscribeEvent
    public static void tick(net.neoforged.neoforge.client.event.ClientTickEvent.Post event) {
        tick++;
        var manager = Minecraft.getInstance().getSoundManager();
        CHANNELS.values().removeIf(channel -> tick - channel.start > 2 && !manager.isActive(channel.sound));
    }

    @SubscribeEvent
    public static void reset(net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent.LoggingOut event) {
        var manager = Minecraft.getInstance().getSoundManager();
        CHANNELS.values().forEach(channel -> manager.stop(channel.sound));
        CHANNELS.clear();
    }

    @SubscribeEvent
    public static void play(PlaySoundEvent event) {
        var original = event.getSound();
        if (original == null || original instanceof VoiceSound || original instanceof MappedVoice) return;
        var id = original.getLocation();
        if (!id.getNamespace().equals("cs2ai") || !id.getPath().startsWith("voice.")) return;
        for (var cue : BotVoice.Cue.values()) {
            if (!cue.path.equals(id.getPath())) continue;
            var client = Minecraft.getInstance();
            var mapped = client.getSoundManager().getSoundEvent(id);
            if (mapped != null && mapped.getWeight() > 0) {
                event.setSound(new MappedVoice(original, cue));
                return;
            }
            var file = ResourceLocation.fromNamespaceAndPath("cs2ai", cue.path.replace('.', '/'));
            if (client.getResourceManager().getResource(Sound.SOUND_LISTER.idToFile(file)).isEmpty()) {
                // Suppress the vanilla "unknown soundEvent" warning when no audio pack is installed.
                event.setSound(null);
            } else {
                event.setSound(new VoiceSound(original, file));
            }
            return;
        }
    }

    private static final class MappedVoice extends AbstractSoundInstance {
        private final BotVoice.Cue cue;

        MappedVoice(SoundInstance original, BotVoice.Cue cue) {
            super(original.getLocation(), original.getSource(), SoundInstance.createUnseededRandom());
            this.cue = cue;
            x = original.getX();
            y = original.getY();
            z = original.getZ();
        }

        @Override public WeighedSoundEvents resolve(SoundManager manager) {
            var event = super.resolve(manager);
            if (event == null) return null;
            for (int attempt = 0; attempt < 4; attempt++) {
                if (BotVoice.matchesFile(cue, sound.getLocation().getPath())) return event;
                if (attempt < 3) sound = event.getSound(random);
            }
            sound = SoundManager.INTENTIONALLY_EMPTY_SOUND;
            return SoundManager.INTENTIONALLY_EMPTY_SOUND_EVENT;
        }
    }

    private static final class VoiceSound extends AbstractSoundInstance {
        VoiceSound(SoundInstance original, ResourceLocation file) {
            super(original.getLocation(), original.getSource(), SoundInstance.createUnseededRandom());
            x = original.getX();
            y = original.getY();
            z = original.getZ();
            sound = new Sound(file, ConstantFloat.of(1), ConstantFloat.of(1), 1,
                    Sound.Type.FILE, false, false, BotVoice.RANGE);
        }

        @Override
        public WeighedSoundEvents resolve(SoundManager manager) {
            var event = new WeighedSoundEvents(location, null);
            event.addSound(sound);
            return event;
        }
    }
}
