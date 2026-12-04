package com.sandrone.cs2footsteps;

import com.sandrone.cs2footsteps.mixin.EntityBoundSoundAccessor;
import java.lang.reflect.Method;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.EntityBoundSoundInstance;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.monster.Vindicator;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.client.event.sound.PlaySoundEvent;

final class BotFootsteps {
    private static final Method TRACKED = findBotApi();

    private BotFootsteps() {}

    static boolean available() {
        return TRACKED != null;
    }

    static boolean tracked(Vindicator bot) {
        if (TRACKED == null) return false;
        try {
            return Boolean.TRUE.equals(TRACKED.invoke(null, bot.getUUID()));
        } catch (ReflectiveOperationException ignored) {
            return false;
        }
    }

    static void suppressVanillaStep(PlaySoundEvent event) {
        var player = Minecraft.getInstance().player;
        if (player == null || !ClientFootsteps.replacesFootsteps(player)) return;
        var original = event.getOriginalSound();
        if (!(original instanceof EntityBoundSoundInstance) || original.getSource() != SoundSource.HOSTILE) return;
        if (((EntityBoundSoundAccessor) original).cs2footsteps$entity() instanceof Vindicator bot && tracked(bot)) {
            event.setSound(null);
        }
    }

    private static Method findBotApi() {
        if (!ModList.get().isLoaded("cs2ai")) return null;
        try {
            return Class.forName("com.sandrone.cs2ai.Cs2AiClient").getMethod("isTrackedBot", UUID.class);
        } catch (ReflectiveOperationException | LinkageError ignored) {
            return null;
        }
    }
}
