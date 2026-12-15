package com.sandrone.cs2ai;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractSoundInstance;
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

    @SubscribeEvent
    public static void play(PlaySoundEvent event) {
        var original = event.getSound();
        if (original == null) return;
        var id = original.getLocation();
        if (!id.getNamespace().equals("cs2ai") || !id.getPath().startsWith("voice.")) return;
        for (var cue : BotVoice.Cue.values()) {
            if (!cue.path.equals(id.getPath())) continue;
            var client = Minecraft.getInstance();
            var mapped = client.getSoundManager().getSoundEvent(id);
            if (mapped != null && mapped.getWeight() > 0) return;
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
