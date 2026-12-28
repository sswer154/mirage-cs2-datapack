package com.sandrone.cs2fairplay;

import com.mojang.blaze3d.platform.InputConstants;
import local.cs2radar.TeamRadar;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import net.neoforged.neoforge.common.ModConfigSpec;
import net.neoforged.neoforge.common.NeoForge;
import org.lwjgl.glfw.GLFW;

public final class RadarToggle {
    private static final KeyMapping TOGGLE = new KeyMapping("key.cs2fairplay.radar", KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_M, "key.categories.gameplay");

    private static final ModConfigSpec SPEC;
    private static final ModConfigSpec.BooleanValue VISIBLE;

    static {
        var builder = new ModConfigSpec.Builder();
        VISIBLE = builder.define("showRadar", true);
        SPEC = builder.build();
    }

    public static boolean visible() {
        return !SPEC.isLoaded() || VISIBLE.get();
    }

    static void register(IEventBus bus, ModContainer container) {
        container.registerConfig(ModConfig.Type.CLIENT, SPEC, Cs2ConfigLayout.relativePath("cs2fairplay-client.toml"));
        bus.addListener((RegisterKeyMappingsEvent event) -> event.register(TOGGLE));
        // Only the physical press counts. Keyboard repeats and clicks queued by menus never toggle it.
        NeoForge.EVENT_BUS.addListener((InputEvent.Key e) -> {
            if (e.getAction() == GLFW.GLFW_PRESS) press(InputConstants.getKey(e.getKey(), e.getScanCode()));
        });
        NeoForge.EVENT_BUS.addListener((InputEvent.MouseButton.Pre e) -> {
            if (e.getAction() == GLFW.GLFW_PRESS) press(InputConstants.Type.MOUSE.getOrCreate(e.getButton()));
        });
    }

    private static void press(InputConstants.Key input) {
        var mc = Minecraft.getInstance();
        if (SPEC.isLoaded() && mc.player != null && mc.level != null && mc.screen == null && mc.getOverlay() == null
                && mc.isWindowActive() && !mc.isPaused() && !TOGGLE.isUnbound() && TOGGLE.isActiveAndMatches(input)
                && mc.getCameraEntity() != null && mc.getCameraEntity().level() == mc.level
                && TeamRadar.active(mc.level.dimension().location().toString())) {
            VISIBLE.set(!VISIBLE.get());
            SPEC.save();
        }
    }
}
