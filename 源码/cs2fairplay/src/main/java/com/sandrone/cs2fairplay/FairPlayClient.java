package com.sandrone.cs2fairplay;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.List;
import net.minecraft.client.CameraType;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.MovementInputUpdateEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.RenderGuiLayerEvent;
import net.neoforged.neoforge.client.event.RenderPlayerEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;
import net.neoforged.neoforge.client.settings.IKeyConflictContext;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import org.lwjgl.glfw.GLFW;

public final class FairPlayClient {
    private static boolean locked;
    private static boolean watchingTeam;
    private static boolean watchingCast;
    private static boolean watchingBomb;
    private static float bombYaw;
    private static float bombPitch = 50f;
    private static boolean preparing;
    private static boolean sampleView;
    private static CameraType previous;
    private static float worldFov;
    private static float handsFov;
    private static SpectatorFov.Sample sentFov;
    private static int sentFovTick;
    private static SpectatorFov.Observed observedFov;
    private static SpectatorFov.Sample previousFov;
    private static long fovReceived;
    private static final long FOV_TRANSITION_NANOS = SpectatorFov.UPDATE_INTERVAL * 50_000_000L;
    private static final ResourceLocation TACZ_GUN_HUD = ResourceLocation.fromNamespaceAndPath("tacz", "tac_gun_hud_overlay");
    private static final ResourceLocation TACZ_HEAT_BAR = ResourceLocation.fromNamespaceAndPath("tacz", "tac_heat_bar");
    private static final String WATCH_KEYS = "key.categories.cs2fairplay.watch";
    private static final IKeyConflictContext WATCH_CONTEXT = new IKeyConflictContext() {
        @Override
        public boolean isActive() {
            return watchControlsActive(Minecraft.getInstance());
        }

        @Override
        public boolean conflicts(IKeyConflictContext other) {
            return other == this;
        }
    };
    private static final KeyMapping WATCH_PREVIOUS = new KeyMapping("key.cs2fairplay.watch_previous",
            WATCH_CONTEXT, InputConstants.Type.MOUSE, GLFW.GLFW_MOUSE_BUTTON_LEFT, WATCH_KEYS);
    private static final KeyMapping WATCH_NEXT = new KeyMapping("key.cs2fairplay.watch_next",
            WATCH_CONTEXT, InputConstants.Type.MOUSE, GLFW.GLFW_MOUSE_BUTTON_RIGHT, WATCH_KEYS);
    private static final KeyMapping WATCH_EXIT = new KeyMapping("key.cs2fairplay.watch_exit",
            WATCH_CONTEXT, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_LEFT_SHIFT, WATCH_KEYS);
    private static final List<KeyMapping> WATCH_BINDINGS = List.of(WATCH_PREVIOUS, WATCH_NEXT, WATCH_EXIT);

    private FairPlayClient() {}

    static void register(IEventBus modBus) {
        modBus.addListener(FairPlayClient::registerHud);
        modBus.addListener((RegisterKeyMappingsEvent event) -> WATCH_BINDINGS.forEach(event::register));
        NeoForge.EVENT_BUS.register(FairPlayClient.class);
    }

    private static void registerHud(RegisterGuiLayersEvent event) {
        event.registerAbove(VanillaGuiLayers.CHAT,
                ResourceLocation.fromNamespaceAndPath(Cs2FairPlay.MOD_ID, "spectator"), FairPlayClient::render);
        event.registerAboveAll(ResourceLocation.fromNamespaceAndPath(Cs2FairPlay.MOD_ID, "observed_flash"),
                SpectatorFlashClient::render);
    }

    @SubscribeEvent
    public static void hideSpectatorGunHud(RenderGuiLayerEvent.Pre event) {
        if (!TACZ_GUN_HUD.equals(event.getName()) && !TACZ_HEAT_BAR.equals(event.getName())) return;
        var viewer = Minecraft.getInstance().player;
        if (viewer != null && viewer.isSpectator()) event.setCanceled(true);
    }

    static void applyPolicy(boolean lock, boolean watchTeam, boolean watchCast, boolean preparation, boolean publishView,
                            boolean watchBomb) {
        var options = Minecraft.getInstance().options;
        boolean bombViewChanged = watchingBomb != watchBomb;
        watchingTeam = watchTeam;
        watchingCast = watchCast;
        watchingBomb = watchBomb;
        if (bombViewChanged) {
            bombYaw = 0;
            bombPitch = 50f;
        }
        preparing = preparation;
        if (publishView != sampleView) {
            sampleView = publishView;
            sentFov = null;
            worldFov = handsFov = 0;
        }
        if (bombViewChanged || !followingPlayer()) {
            SpectatorHands.reset();
            SpectatorFlashClient.clear();
            observedFov = null;
            previousFov = null;
        }
        if (lock == locked) {
            if (locked && bombViewChanged) options.setCameraType(lockedCameraType());
            return;
        }
        locked = lock;
        sentFov = null;
        worldFov = handsFov = 0;
        KeyMapping.releaseAll();
        if (lock) {
            previous = options.getCameraType();
            options.setCameraType(lockedCameraType());
        } else if (previous != null) {
            options.setCameraType(previous);
            previous = null;
        }
    }

    public static boolean watchingTeam() {
        return watchingTeam;
    }

    public static boolean followingPlayer() {
        return watchingTeam || watchingCast;
    }

    public static boolean bombCamera(Entity target) {
        return watchingBomb && target instanceof ArmorStand;
    }

    public static CameraType lockedCameraType() {
        return bombCamera(Minecraft.getInstance().getCameraEntity())
                ? CameraType.THIRD_PERSON_BACK : CameraType.FIRST_PERSON;
    }

    public static boolean turnBombCamera(double horizontal, double vertical) {
        if (!bombCamera(Minecraft.getInstance().getCameraEntity())) return false;
        // MouseHandler has already applied sensitivity and inverted-mouse settings.
        bombYaw = Mth.wrapDegrees(bombYaw + (float) (horizontal * 0.15));
        bombPitch = Mth.clamp(bombPitch + (float) (vertical * 0.15), 10f, 80f);
        return true;
    }

    public static float bombYaw() {
        return bombYaw;
    }

    public static float bombPitch() {
        return bombPitch;
    }

    public static boolean locksMatchInput() {
        return locked && !watchingCast;
    }

    public static boolean inPreparation() {
        return preparing;
    }

    public static boolean locked() {
        return locked;
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (locked && mc.options.getCameraType() != lockedCameraType()) {
            mc.options.setCameraType(lockedCameraType());
        }
        var connection = mc.getConnection();
        if (sampleView && mc.player != null && !mc.player.isSpectator() && connection != null
                && NetworkRegistry.hasChannel(connection, SpectatorFov.Sample.TYPE.id())) {
            var sample = new SpectatorFov.Sample(worldFov, handsFov, aspect(mc));
            int now = mc.player.tickCount;
            if (sample.valid() && sample.shouldSend(sentFov, now - sentFovTick)) {
                PacketDistributor.sendToServer(sample);
                sentFov = sample;
                sentFovTick = now;
            }
        } else {
            sentFov = null;
        }
    }

    static void acceptFov(SpectatorFov.Observed sample) {
        long now = System.nanoTime();
        var current = observedFov;
        if (current != null && current.target() == sample.target()) {
            var end = current.fov();
            if (previousFov == null || previousFov.aspect() != end.aspect() || end.aspect() != sample.fov().aspect()) {
                previousFov = end.aspect() == sample.fov().aspect() ? end : sample.fov();
            } else {
                float progress = fovProgress(now);
                previousFov = new SpectatorFov.Sample(Mth.lerp(progress, previousFov.world(), end.world()),
                        Mth.lerp(progress, previousFov.hands(), end.hands()), end.aspect());
            }
        } else {
            previousFov = sample.fov();
        }
        fovReceived = now;
        observedFov = sample;
    }

    private static float fovProgress(long now) {
        return Mth.clamp((now - fovReceived) / (float) FOV_TRANSITION_NANOS, 0f, 1f);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void fov(ViewportEvent.ComputeFov event) {
        var mc = Minecraft.getInstance();
        if (bombCamera(event.getCamera().getEntity())) {
            event.setFOV(mc.options.fov().get());
            return;
        }
        if (sampleView && mc.player != null && !mc.player.isSpectator() && event.getCamera().getEntity() == mc.player) {
            float value = Math.round((float) event.getFOV() * 20) / 20f;
            if (event.usedConfiguredFov()) worldFov = value;
            else handsFov = value;
            return;
        }
        var target = watchedPlayer(mc);
        if (target == null || event.getCamera().getEntity() != target) return;
        if (observedFov != null && observedFov.target() == target.getId()) {
            var view = observedFov.fov();
            var start = previousFov;
            float progress = fovProgress(System.nanoTime());
            if (event.usedConfiguredFov()) {
                float viewerAspect = aspect(mc);
                event.setFOV(Mth.lerp(progress, start.worldForAspect(viewerAspect), view.worldForAspect(viewerAspect)));
            } else {
                event.setFOV(Mth.lerp(progress, start.hands(), view.hands()));
            }
        } else {
            event.setFOV(20);
        }
    }

    private static float aspect(Minecraft mc) {
        return (float) mc.getWindow().getWidth() / Math.max(1, mc.getWindow().getHeight());
    }

    @SubscribeEvent
    public static void movement(MovementInputUpdateEvent event) {
        if (!followingPlayer() || !event.getEntity().isSpectator()) return;
        var input = event.getInput();
        if (watchingTeam) {
            input.leftImpulse = 0;
            input.forwardImpulse = 0;
            input.jumping = false;
        }
        // Prevent vanilla sneak from detaching the camera when the exit binding has been changed.
        input.shiftKeyDown = false;
    }

    @SubscribeEvent
    public static void mouse(InputEvent.MouseButton.Pre event) {
        var mc = Minecraft.getInstance();
        int button = event.getButton();
        if (event.getAction() != GLFW.GLFW_PRESS || !watchControlsActive(mc)) return;
        // A deliberate click on the ground exits cast follow. A miss still cycles to the previous player.
        boolean clickedGround = watchingCast && button == GLFW.GLFW_MOUSE_BUTTON_LEFT
                && mc.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK
                && hit.getDirection() == Direction.UP;
        if (sendWatchInput(mc, InputConstants.Type.MOUSE.getOrCreate(button), clickedGround)) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void key(InputEvent.Key event) {
        var mc = Minecraft.getInstance();
        if (!watchControlsActive(mc)) return;
        var key = InputConstants.getKey(event.getKey(), event.getScanCode());
        for (var binding : WATCH_BINDINGS) {
            if (binding.isActiveAndMatches(key)) binding.consumeClick();
        }
        if (event.getAction() == GLFW.GLFW_PRESS) sendWatchInput(mc, key, false);
    }

    @SubscribeEvent
    public static void suppressVanillaFollowInteraction(InputEvent.InteractionKeyMappingTriggered event) {
        var mc = Minecraft.getInstance();
        if ((watchControlsActive(mc) || bombCamera(mc.getCameraEntity())) && (event.isAttack() || event.isUseItem())) {
            event.setSwingHand(false);
            event.setCanceled(true);
        }
    }

    private static boolean watchControlsActive(Minecraft mc) {
        return mc.screen == null && mc.getOverlay() == null && mc.mouseHandler.isMouseGrabbed()
                && watchedPlayer(mc) != null && mc.getConnection() != null;
    }

    private static boolean sendWatchInput(Minecraft mc, InputConstants.Key key, boolean clickedGround) {
        if (watchingCast && (clickedGround || WATCH_EXIT.isActiveAndMatches(key))) {
            if (!NetworkRegistry.hasChannel(mc.getConnection(), Cs2FairPlay.ExitFollow.TYPE.id())) return false;
            PacketDistributor.sendToServer(new Cs2FairPlay.ExitFollow());
            return true;
        }
        boolean previous = WATCH_PREVIOUS.isActiveAndMatches(key);
        if (!previous && !WATCH_NEXT.isActiveAndMatches(key)) return false;
        if (!NetworkRegistry.hasChannel(mc.getConnection(), Cs2FairPlay.CycleTarget.TYPE.id())) return false;
        PacketDistributor.sendToServer(new Cs2FairPlay.CycleTarget(previous));
        return true;
    }

    @SubscribeEvent
    public static void hideModelsIntersectingCamera(RenderPlayerEvent.Pre event) {
        var mc = Minecraft.getInstance();
        if (!followingPlayer() || mc.player == null || !mc.player.isSpectator()) return;
        var camera = mc.gameRenderer.getMainCamera();
        if (!camera.isInitialized() || camera.isDetached()) return;

        var player = event.getEntity();
        var interpolation = player.getPosition(event.getPartialTick()).subtract(player.position());
        // Other players can share the camera's position during a switch or in the lobby.
        if (player == camera.getEntity() || player.getBoundingBox().move(interpolation).inflate(0.1)
                .contains(camera.getPosition())) {
            event.setCanceled(true);
        }
    }

    private static void render(GuiGraphics graphics, DeltaTracker tick) {
        var mc = Minecraft.getInstance();
        if (!followingPlayer() || mc.player == null || !mc.player.isSpectator() || mc.options.hideGui
                || mc.screen instanceof ChatScreen) return;
        var target = watchedPlayer(mc);
        var title = watchingCast ? Component.literal("解说跟随") : Component.translatable("hud.cs2fairplay.dead_spectator");
        var detail = bombCamera(mc.getCameraEntity()) ? Component.translatable("hud.cs2fairplay.bomb_camera")
                : target == null ? Component.translatable("hud.cs2fairplay.waiting") : target.getDisplayName();
        if (watchingCast && target != null) {
            detail = detail.copy().append(" · " + sideOf(target));
        }
        var watchKeys = Component.translatable("hud.cs2fairplay.watch_keys", WATCH_PREVIOUS.getTranslatedKeyMessage(),
                WATCH_NEXT.getTranslatedKeyMessage());
        var controls = watchingCast ? watchKeys.append("   ·   ").append(Component.translatable(
                "hud.cs2fairplay.watch_exit", WATCH_EXIT.getTranslatedKeyMessage())) : watchKeys;
        int width = Math.max(mc.font.width(title), mc.font.width(detail));
        if (target != null) width = Math.max(width, mc.font.width(controls));
        int x = graphics.guiWidth() / 2;
        // The data pack's score uses the vanilla action bar, including NeoForge's extra HUD height.
        int actionBarOffset = Math.max(68, Math.max(mc.gui.leftHeight, mc.gui.rightHeight) + 9);
        int top = graphics.guiHeight() - actionBarOffset + 8;
        int half = (width + 20) / 2;
        graphics.fill(x - half, top, x + half, top + (target == null ? 26 : 37), 0xC0181A20);
        graphics.drawCenteredString(mc.font, title, x, top + 4, 0xFFFFBE64);
        graphics.drawCenteredString(mc.font, detail, x, top + 15, 0xFFFFFFFF);
        if (target != null) graphics.drawCenteredString(mc.font, controls, x, top + 26, 0xFFCACCD2);
    }

    private static String sideOf(Player player) {
        var team = player.getTeam();
        if (team == null) return "?";
        return switch (team.getName()) {
            case "cs2_t" -> "T";
            case "cs2_ct" -> "CT";
            case "cs2_cast" -> "解说";
            default -> team.getName();
        };
    }

    static Player watchedPlayer(Minecraft mc) {
        return followingPlayer() && mc.player != null && mc.player.isSpectator()
                && mc.getCameraEntity() instanceof Player player && player != mc.player
                && player.isAlive() && !player.isSpectator() && (watchingCast || player.isAlliedTo(mc.player))
                ? player : null;
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        applyPolicy(false, false, false, false, false, false);
        FootstepWire.resetLocal();
    }
}
