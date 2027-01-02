package com.sandrone.cs2pve.hunt.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.sandrone.cs2pve.fx.PveEffects;
import com.sandrone.cs2pve.hunt.HuntWire;
import net.minecraft.client.KeyMapping;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.lwjgl.glfw.GLFW;

/** Client-only bootstrap for Hunt keybinds, HUD, and ground telegraph renderer. */
public final class HuntClientInit {
    private static final KeyMapping FRENZY_KEY = new KeyMapping(
            "key.cs2hunt.frenzy", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_V, "key.categories.gameplay");

    static String frenzyKey() {
        return FRENZY_KEY.isUnbound() ? "/cs2hunt frenzy" : FRENZY_KEY.getTranslatedKeyMessage().getString();
    }

    public static void register(IEventBus modBus) {
        HuntBossRenderer.register();
        HuntWire.setClientHudHandler(HuntClientState::updateHud);
        HuntWire.setClientHitHandler(HuntHudClient::hit);
        HuntWire.setClientTelegraphHandler(p -> HuntClientState.updateTelegraphs(p.telegraphs()));
        modBus.addListener((RegisterKeyMappingsEvent e) -> e.register(FRENZY_KEY));
        NeoForge.EVENT_BUS.addListener(HuntHudClient::render);
        NeoForge.EVENT_BUS.addListener(HuntTelegraphRenderer::render);
        NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post e) -> {
            PveEffects.resetClientBudget();
            while (FRENZY_KEY.consumeClick()) {
                if (HuntClientState.hud().active()) {
                    HuntWire.sendActivateFrenzy();
                }
            }
        });
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut e) -> HuntClientState.clear());
    }

    private HuntClientInit() {}
}
