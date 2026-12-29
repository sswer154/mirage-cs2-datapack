package com.sandrone.cs2fairplay;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.MovementInputUpdateEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import org.lwjgl.glfw.GLFW;

public final class SilentWalkClient {
    private static final KeyMapping KEY = new KeyMapping("key.cs2fairplay.silent_walk", KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_LEFT_ALT, "key.categories.movement");
    private static SilentWalkWire.View view;
    private static LocalPlayer holding;

    private SilentWalkClient() {}

    static void register(IEventBus modBus) {
        modBus.addListener((RegisterKeyMappingsEvent event) -> event.register(KEY));
        NeoForge.EVENT_BUS.register(SilentWalkClient.class);
    }

    static void accept(SilentWalkWire.View update) {
        view = update;
        FairPlayClient.refreshCameraLock(false);
        if (holding != null && (!current(holding) || !view.allowed())) resetPrediction();
    }

    private static boolean current(LocalPlayer player) {
        return view != null && player != null && view.matches(player.level().dimension().location(), player.getId());
    }

    public static boolean raidInput() {
        var mc = Minecraft.getInstance();
        return mc != null && current(mc.player) && view.raid();
    }

    /** ClientFootsteps keeps jump, landing and stance transitions outside this filter. */
    public static boolean silent(LivingEntity source) {
        if (source instanceof net.minecraft.world.entity.monster.Vindicator) return SilentWalk.active(source);
        var player = Minecraft.getInstance().player;
        return current(player) && source.level() == player.level()
                && (source == player ? holding == player && SilentWalk.standing(player.getPose(), player.isShiftKeyDown())
                        : view.mutes(source.getId(), source.isShiftKeyDown()));
    }

    private static boolean focused(Minecraft mc) {
        return mc.isWindowActive() && mc.screen == null && mc.getOverlay() == null;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void movement(MovementInputUpdateEvent event) {
        var mc = Minecraft.getInstance();
        var player = mc.player;
        if (player == null || event.getEntity() != player) return;
        boolean held = current(player) && view.allowed() && focused(mc) && KEY.isDown()
                && SilentWalk.canHold(player, ProneClient.low(player) || ProneClient.blocksMovement(player));
        update(player, held);
    }

    private static void update(LocalPlayer player, boolean held) {
        if (holding != null && holding != player) resetPrediction();
        var connection = player.connection;
        if (held != (holding != null)) {
            if (!NetworkRegistry.hasChannel(connection, SilentWalkWire.Request.TYPE.id())) {
                resetPrediction();
                return;
            }
            PacketDistributor.sendToServer(new SilentWalkWire.Request(held));
            holding = held ? player : null;
        }
        // Use the same attribute id as the server, never multiply input impulses a second time.
        if (held || SilentWalk.active(player))
            SilentWalk.apply(player, held && SilentWalk.standing(player.getPose(), player.isShiftKeyDown()));
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        if (holding == null) return;
        var mc = Minecraft.getInstance();
        if (mc.player != holding || !current(holding)) resetPrediction();
        else if (!focused(mc) || !KEY.isDown()) update(holding, false);
    }

    private static void resetPrediction() {
        if (holding != null) SilentWalk.apply(holding, false);
        holding = null;
    }

    static void reset() {
        resetPrediction();
        view = null;
    }
}
