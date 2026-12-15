package com.sandrone.cs2fairplay;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.List;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.settings.IKeyConflictContext;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import net.neoforged.neoforge.common.NeoForge;
import org.lwjgl.glfw.GLFW;

/** Client only. The same commands as the skill panel enforce charges and shared cooldowns. */
final class ChallengeKeys {
    private static final IKeyConflictContext PLAYING = new IKeyConflictContext() {
        @Override public boolean isActive() {
            var mc = Minecraft.getInstance();
            var player = mc.player;
            return player != null && mc.level != null && mc.screen == null && mc.getOverlay() == null
                    && mc.isWindowActive() && !mc.isPaused() && !FairPlayClient.locked()
                    && player.isAlive() && !player.isSpectator()
                    && ChallengeHudClient.canCast(player.getScoreboardName());
        }

        @Override public boolean conflicts(IKeyConflictContext other) {
            return other == this || other == KeyConflictContext.IN_GAME || other == KeyConflictContext.UNIVERSAL;
        }
    };

    private record Binding(String action, KeyMapping key) {
        Binding(String action, int code) {
            this(action, new KeyMapping("key.cs2fairplay.skill." + action, PLAYING,
                    InputConstants.Type.KEYSYM, code, "key.categories.cs2fairplay.challenge"));
        }
    }

    private static final List<Binding> SKILLS = List.of(new Binding("heal", GLFW.GLFW_KEY_Z),
            new Binding("barrier", GLFW.GLFW_KEY_X), new Binding("freeze", GLFW.GLFW_KEY_V));

    private ChallengeKeys() {}

    static void register(IEventBus modBus) {
        modBus.addListener((RegisterKeyMappingsEvent event) -> SKILLS.forEach(s -> event.register(s.key())));
        NeoForge.EVENT_BUS.addListener((InputEvent.Key event) -> {
            if (event.getAction() == GLFW.GLFW_PRESS)
                press(InputConstants.getKey(event.getKey(), event.getScanCode()));
        });
        NeoForge.EVENT_BUS.addListener((InputEvent.MouseButton.Pre event) -> {
            if (event.getAction() == GLFW.GLFW_PRESS
                    && press(InputConstants.Type.MOUSE.getOrCreate(event.getButton()))) event.setCanceled(true);
        });
    }

    private static boolean press(InputConstants.Key input) {
        if (!PLAYING.isActive()) return false;
        // Prefer an exact modifier over a plain key. Never fire two actions on a duplicate binding.
        Binding match = null;
        for (var skill : SKILLS) {
            var key = skill.key();
            if (key.isUnbound() || !key.isActiveAndMatches(input)) continue;
            key.consumeClick();
            if (match == null) match = skill;
            if (key.getKeyModifier() != net.neoforged.neoforge.client.settings.KeyModifier.NONE) {
                match = skill;
                break;
            }
        }
        if (match == null) return false;
        Minecraft.getInstance().player.connection.sendCommand("cs2challenge " + match.action());
        return true;
    }
}
