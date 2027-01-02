package com.sandrone.cs2ai;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.settings.IKeyConflictContext;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import net.neoforged.neoforge.common.NeoForge;
import org.lwjgl.glfw.GLFW;

public final class RaidVisionClient {
    private static final RaidVision STATE = new RaidVision();
    private static boolean published;
    private static final Component ON = Component.translatable("hud.cs2ai.raid.vision");
    private static final IKeyConflictContext EQUIPPED = new IKeyConflictContext() {
        public boolean isActive() {
            var mc = Minecraft.getInstance();
            return STATE.available() && ownView(mc) && mc.screen == null && mc.getOverlay() == null
                    && mc.isWindowActive() && !mc.isPaused();
        }
        public boolean conflicts(IKeyConflictContext other) {
            return other == this || other == KeyConflictContext.IN_GAME || other == KeyConflictContext.UNIVERSAL;
        }
    };
    private static final KeyMapping KEY = new KeyMapping("key.cs2ai.raid.vision", EQUIPPED,
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_J, "key.categories.cs2ai.raid");

    private RaidVisionClient() {}

    static void register(IEventBus bus) {
        bus.addListener((RegisterKeyMappingsEvent event) -> event.register(KEY));
        NeoForge.EVENT_BUS.addListener((InputEvent.Key event) -> {
            if (event.getAction() == GLFW.GLFW_PRESS) press(InputConstants.getKey(event.getKey(), event.getScanCode()));
        });
        NeoForge.EVENT_BUS.addListener((InputEvent.MouseButton.Pre event) -> {
            if (event.getAction() == GLFW.GLFW_PRESS && press(InputConstants.Type.MOUSE.getOrCreate(event.getButton())))
                event.setCanceled(true);
        });
        NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post event) -> {
            if (STATE.available()) {
                STATE.perspective(ownView(Minecraft.getInstance()));
                publish();
            }
        });
        NeoForge.EVENT_BUS.addListener(RaidVisionClient::render);
    }

    static void playing(boolean active) {
        STATE.playing(active);
        published = false;
    }

    static void permission(boolean allowed) {
        STATE.permit(allowed);
        if (!allowed) published = false;
    }

    static void observe(RaidVisionWire.View target) {
        var viewer = Minecraft.getInstance().player;
        if (viewer != null) STATE.observe(target, viewer.tickCount);
    }

    public static boolean blockDebug() { return STATE.playing(); }

    private static boolean ownView(Minecraft mc) {
        return mc.level != null && mc.level.dimension() == Level.OVERWORLD && mc.player != null
                && mc.getCameraEntity() == mc.player && mc.player.isAlive() && !mc.player.isSpectator();
    }

    public static boolean enabled() {
        var mc = Minecraft.getInstance();
        if (STATE.enabled(ownView(mc))) return true;
        return mc.player != null && mc.level != null && mc.level.dimension() == Level.OVERWORLD
                && mc.getCameraEntity() instanceof net.minecraft.world.entity.player.Player target
                && target != mc.player && target.isAlive() && !target.isSpectator()
                && STATE.observed(mc.player.isSpectator() && mc.options.getCameraType().isFirstPerson(),
                        target.getId(), target.getUUID(), mc.player.tickCount);
    }

    private static void publish() {
        var mc = Minecraft.getInstance();
        boolean on = STATE.enabled(ownView(mc));
        if (published == on || mc.getConnection() == null) return;
        if (net.neoforged.neoforge.network.registration.NetworkRegistry.hasChannel(
                mc.getConnection(), RaidVisionWire.Switch.TYPE.id())) {
            net.neoforged.neoforge.network.PacketDistributor.sendToServer(new RaidVisionWire.Switch(on));
            published = on;
        }
    }

    private static boolean press(InputConstants.Key input) {
        if (!EQUIPPED.isActive() || KEY.isUnbound() || !KEY.isActiveAndMatches(input)) return false;
        KEY.consumeClick();
        STATE.toggle(true);
        publish();
        return true;
    }

    private static void render(RenderGuiEvent.Post event) {
        if (!enabled()) return;
        var mc = Minecraft.getInstance();
        if (mc.options.hideGui || mc.screen != null) return;
        var g = event.getGuiGraphics();
        g.drawString(mc.font, ON, g.guiWidth() - mc.font.width(ON) - 6, g.guiHeight() - 52, 0xff9dffaf);
    }
}
