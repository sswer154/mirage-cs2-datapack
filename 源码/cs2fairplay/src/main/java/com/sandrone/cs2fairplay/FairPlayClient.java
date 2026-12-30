package com.sandrone.cs2fairplay;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.systems.RenderSystem;
import java.util.List;
import net.minecraft.client.CameraType;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.MovementInputUpdateEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.RenderGuiLayerEvent;
import net.neoforged.neoforge.client.event.RenderPlayerEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;
import net.neoforged.neoforge.client.settings.IKeyConflictContext;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import org.lwjgl.glfw.GLFW;

public final class FairPlayClient {
    private static boolean locked;
    private static boolean policyLock;
    private static boolean matchActive;
    private static boolean watchingTeam;
    private static boolean watchingCast;
    private static boolean watchingBomb;
    private static boolean pveView;
    private static boolean dmCaster;
    private static java.util.Set<Integer> dmOutlines = java.util.Set.of();
    private static SpectatorFov.Motion lastMotion = SpectatorFov.Motion.IDLE;
    private static int lastMotionTick;
    private static boolean castHighlight;
    private static float bombYaw;
    private static float bombPitch = 50f;
    private static boolean preparing;
    private static boolean sampleView;
    private static CameraType previous;
    private static float worldFov;
    private static float handsFov;
    private static final SpectatorViewTimeline.Sender VIEW_SENDER = new SpectatorViewTimeline.Sender();
    private static final SpectatorViewTimeline.Receiver VIEW_TIMELINE = new SpectatorViewTimeline.Receiver();
    private static boolean localViewUrgent;
    private static int lastSampledSlot = -1;
    private static final ResourceLocation VANILLA_CROSSHAIR = ResourceLocation.withDefaultNamespace("hud/crosshair");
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
    private static final IKeyConflictContext CASTER_CONTEXT = new IKeyConflictContext() {
        @Override
        public boolean isActive() {
            return casterHighlightContextActive(Minecraft.getInstance());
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
    private static final KeyMapping CAST_HIGHLIGHT = new KeyMapping("key.cs2fairplay.cast_highlight",
            CASTER_CONTEXT, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_H, WATCH_KEYS);
    private static final KeyMapping CAST_BOARD = new KeyMapping("key.cs2fairplay.cast_board",
            CASTER_CONTEXT, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_K, WATCH_KEYS);
    private static final List<KeyMapping> WATCH_BINDINGS = List.of(WATCH_PREVIOUS, WATCH_NEXT, WATCH_EXIT, CAST_HIGHLIGHT, CAST_BOARD);

    private FairPlayClient() {}

    static void register(IEventBus modBus) {
        modBus.addListener(FairPlayClient::registerHud);
        modBus.addListener((RegisterKeyMappingsEvent event) -> WATCH_BINDINGS.forEach(event::register));
        ChallengeKeys.register(modBus);
        NeoForge.EVENT_BUS.register(FairPlayClient.class);
    }

    private static void registerHud(RegisterGuiLayersEvent event) {
        event.registerAbove(VanillaGuiLayers.CROSSHAIR,
                ResourceLocation.fromNamespaceAndPath(Cs2FairPlay.MOD_ID, "challenge_team"), ChallengeHudClient::render);
        event.registerAbove(VanillaGuiLayers.CROSSHAIR,
                ResourceLocation.fromNamespaceAndPath(Cs2FairPlay.MOD_ID, "taser_status"), TaserClient::render);
        event.registerAbove(VanillaGuiLayers.CROSSHAIR,
                ResourceLocation.fromNamespaceAndPath(Cs2FairPlay.MOD_ID, "spectator_crosshair"),
                FairPlayClient::renderCrosshair);
        event.registerAbove(VanillaGuiLayers.CHAT,
                ResourceLocation.fromNamespaceAndPath(Cs2FairPlay.MOD_ID, "spectator"), FairPlayClient::render);
        event.registerBelowAll(ResourceLocation.fromNamespaceAndPath(Cs2FairPlay.MOD_ID, "observed_flash"),
                SpectatorFlashClient::render);
    }

    @SubscribeEvent
    public static void hideSpectatorGunHud(RenderGuiLayerEvent.Pre event) {
        if (!TACZ_GUN_HUD.equals(event.getName()) && !TACZ_HEAT_BAR.equals(event.getName())) return;
        var viewer = Minecraft.getInstance().player;
        if (viewer != null && viewer.isSpectator()) event.setCanceled(true);
    }

    static void applyPolicy(boolean lock, boolean watchTeam, boolean watchCast, boolean preparation, boolean publishView,
                            boolean watchBomb, boolean activeMatch, boolean isPve) {
        boolean endingView = (followingPlayer() || watchingBomb) && !watchTeam && !watchCast && !watchBomb;
        boolean bombViewChanged = watchingBomb != watchBomb;
        watchingTeam = watchTeam;
        watchingCast = watchCast;
        watchingBomb = watchBomb;
        pveView = isPve;
        matchActive = activeMatch;
        if (!activeMatch || isPve || watchingTeam) {
            castHighlight = false;
            dmCaster = false;
            dmOutlines = java.util.Set.of();
            HIGHLIGHTS.clear();
            highlightCamera = null;
        }
        if (bombViewChanged) {
            bombYaw = 0;
            bombPitch = 50f;
        }
        preparing = preparation;
        if (publishView != sampleView) {
            sampleView = publishView;
            resetViewSender();
        }
        if (bombViewChanged || !followingPlayer()) {
            SpectatorHands.reset();
            SpectatorFlashClient.clear();
            VIEW_TIMELINE.clearAll();
            SpectatorCamera.TRACK.clear();
            SpectatorGunRenderer.forgetMotion();
        }
        if (endingView && !activeMatch) {
            var mc = Minecraft.getInstance();
            if (mc.player != null && mc.getCameraEntity() != mc.player) mc.setCameraEntity(mc.player);
        }
        policyLock = lock;
        refreshCameraLock(bombViewChanged);
    }

    // A raid deployment can arrive on the optional walk channel even without competitive admission.
    static void refreshCameraLock(boolean bombViewChanged) {
        boolean lock = policyLock || SilentWalkClient.raidInput();
        var mc = Minecraft.getInstance();
        var options = mc.options;
        if (lock == locked) {
            if (locked && bombViewChanged) options.setCameraType(lockedCameraType());
            return;
        }
        locked = lock;
        resetViewSender();
        KeyMapping.releaseAll();
        if (!lock && mc.screen == null && mc.isWindowActive()) KeyMapping.setAll();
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

    public static boolean shouldFlushLowLatency(net.minecraft.client.player.LocalPlayer player) {
        if (!matchActive || pveView || watchingTeam || watchingCast || watchingBomb
                || player == null || !player.isAlive() || player.isSpectator()) {
            return false;
        }
        return locked || isCompetitiveTeam(player);
    }

    public static void afterShotSent(net.minecraft.client.player.LocalPlayer player) {
        var mc = net.minecraft.client.Minecraft.getInstance();
        mc.execute(() -> {
            if (mc.player == player) afterSendPosition(player);
        });
    }

    public static void afterSendPosition(net.minecraft.client.player.LocalPlayer player) {
        if (shouldFlushLowLatency(player) && player.connection != null) {
            NebFlushBridge.flush(player.connection.getConnection());
        }
    }

    private static boolean isCompetitiveTeam(Player player) {
        var team = player.getTeam();
        if (team == null) return false;
        String name = team.getName();
        return "cs2_t".equals(name) || "cs2_ct".equals(name)
                || name.startsWith("cs2dm_t_") || name.startsWith("cs2dm_ct_") || name.startsWith("cs2dm_s_");
    }

    static void outlines(SpectatorFov.Outlines message) {
        dmCaster = message.active();
        dmOutlines = dmCaster ? java.util.Set.copyOf(message.entities()) : java.util.Set.of();
        if (!dmCaster) castHighlight = false;
        refreshHighlights(Minecraft.getInstance());
    }

    // Tritium may ask on a worker thread. Only publish a completed, identity-based set from the client thread.
    private static final SpectatorHighlights<Entity> HIGHLIGHTS = new SpectatorHighlights<>();
    private static Entity highlightCamera;

    public static boolean shouldHighlightMatchPlayer(Entity entity) {
        return HIGHLIGHTS.contains(entity);
    }

    private static void refreshHighlights(Minecraft mc) {
        if (!castHighlight || !matchActive || watchingTeam || !isCasterClient(mc.player) || mc.level == null) {
            highlightCamera = null;
            HIGHLIGHTS.clear();
            return;
        }
        highlightCamera = mc.getCameraEntity();
        var visible = new java.util.ArrayList<Entity>();
        if (dmCaster) {
            for (int id : dmOutlines) {
                var entity = mc.level.getEntity(id);
                if (entity != null && entity.isAlive() && !entity.isSpectator()
                        && (entity instanceof Player || entity instanceof net.minecraft.world.entity.monster.Vindicator)) {
                    visible.add(entity);
                }
            }
        } else {
            for (var player : mc.level.players()) {
                if (!player.isAlive() || player.isSpectator() || player.getTeam() == null) continue;
                String team = player.getTeam().getName();
                if ("cs2_t".equals(team) || "cs2_ct".equals(team)) visible.add(player);
            }
        }
        HIGHLIGHTS.publish(visible, mc.player, highlightCamera);
    }

    private static boolean isCasterClient(Player player) {
        if (player == null || !player.isSpectator() || pveView) return false;
        if (dmCaster) return true;
        var team = player.getTeam();
        return team != null && "cs2_cast".equals(team.getName());
    }

    private static boolean casterHighlightContextActive(Minecraft mc) {
        return matchActive && mc.screen == null && mc.getOverlay() == null && mc.mouseHandler.isMouseGrabbed()
                && !watchingTeam && mc.player != null && isCasterClient(mc.player);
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
        return locked && (!watchingCast || SilentWalkClient.raidInput());
    }

    public static boolean inPreparation() {
        return preparing;
    }

    public static boolean locked() {
        return locked;
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        ChallengeHudClient.tick();
        recoverTaCZClock();
        if (redrawLeft > 0) {
            var player = Minecraft.getInstance().player;
            long now = net.minecraft.Util.getMillis();
            if (player != null && player == recoveryPlayer && now >= redrawAt) {
                var held = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(player.getMainHandItem().getItem());
                if (held.toString().equals("tacz:modern_kinetic_gun")) {
                    if (clientDraw(player)) redrawLeft = 0;
                    else redrawLeft--;
                    redrawAt = now + 1000;
                } else if (now - redrawStarted > 10000) {
                    redrawLeft = 0;
                } else {
                    redrawAt = now + 250;
                }
            }
        }
        var mc = Minecraft.getInstance();
        if (castHighlight && (watchingTeam || mc.player == null || !isCasterClient(mc.player))) {
            castHighlight = false;
        }
        refreshHighlights(mc);
        refreshCameraLock(false);
        if (locked && mc.options.getCameraType() != lockedCameraType()) {
            mc.options.setCameraType(lockedCameraType());
        }
        var connection = mc.getConnection();
        if (sampleView && mc.player != null && !mc.player.isSpectator() && connection != null
                && NetworkRegistry.hasChannel(connection, SpectatorFov.Sample.TYPE.id())) {
            if (NetworkRegistry.hasChannel(connection, SpectatorFov.Motion.TYPE.id())) {
                var motion = SpectatorGunRenderer.localMotion(mc.player);
                if (motion.shouldPublish(lastMotion, mc.player.tickCount - lastMotionTick)) {
                    lastMotionTick = mc.player.tickCount;
                    PacketDistributor.sendToServer(motion);
                    lastMotion = motion;
                }
            }
            float effectiveWorld = worldFov >= 1f ? worldFov : mc.options.fov().get().floatValue();
            float effectiveHands = handsFov >= 1f ? handsFov : 70f;
            float aim = SpectatorGunRenderer.localAimProgress(mc.player, 1.0f);
            int slot = mc.player.getInventory().selected;
            boolean forceFlush = localViewUrgent || (lastSampledSlot >= 0 && lastSampledSlot != slot);
            localViewUrgent = false;
            lastSampledSlot = slot;
            var frame = VIEW_SENDER.sample(mc.player.tickCount, effectiveWorld, effectiveHands, aspect(mc),
                    mc.player.getYRot(), mc.player.getXRot(), aim, forceFlush);
            if (frame != null) {
                PacketDistributor.sendToServer(new SpectatorFov.Sample(frame));
                NebFlushBridge.flush(connection.getConnection());
            }
        } else {
            VIEW_SENDER.reset();
            localViewUrgent = false;
            lastSampledSlot = -1;
            lastMotion = SpectatorFov.Motion.IDLE;
        }
    }

    public static void beginRenderFrame() {
        VIEW_TIMELINE.beginFrame(System.nanoTime());
        var mc = Minecraft.getInstance();
        if (castHighlight && (mc.getCameraEntity() != highlightCamera || !isCasterClient(mc.player))) {
            refreshHighlights(mc);
        }
    }

    static long cameraFrame() { return VIEW_TIMELINE.currentFrameNanos(System.nanoTime()); }

    static void cameraJump(int targetId) { VIEW_TIMELINE.cameraJump(targetId); }

    static void markLocalViewUrgent() {
        localViewUrgent = true;
    }

    private static void resetViewSender() {
        VIEW_SENDER.reset();
        localViewUrgent = false;
        lastSampledSlot = -1;
        worldFov = handsFov = 0f;
    }

    static void acceptMotion(SpectatorFov.ObservedMotion sample) {
        if (sample.motion().valid() && acceptMetadata(sample.target(), sample.revision())) {
            SpectatorGunRenderer.observeMotion(sample);
        }
    }

    static void acceptFov(SpectatorFov.Observed observed) {
        if (observed == null || !observed.valid()) return;
        boolean rebound = !VIEW_TIMELINE.current(observed.target(), observed.revision());
        if (VIEW_TIMELINE.accept(observed.target(), observed.revision(), observed.sample().frame(), System.nanoTime())
                && rebound) resetObservedPose();
    }

    private static boolean acceptMetadata(int targetId, int revision) {
        boolean rebound = !VIEW_TIMELINE.current(targetId, revision);
        if (!VIEW_TIMELINE.acceptMetadata(targetId, revision)) return false;
        if (rebound) resetObservedPose();
        return true;
    }

    private static void resetObservedPose() {
        SpectatorCamera.TRACK.clear();
        SpectatorGunRenderer.rebind();
    }

    static void acceptAction(SpectatorFov.Action action) {
        var mc = Minecraft.getInstance();
        var target = watchedPlayer(mc);
        if (target instanceof AbstractClientPlayer clientTarget && target.getId() == action.target()
                && action.kind() >= SpectatorFov.ACTION_FIRE && action.kind() <= SpectatorFov.ACTION_SWING_OFF
                && acceptMetadata(action.target(), action.revision())) {
            switch (action.kind()) {
                case SpectatorFov.ACTION_SWING_MAIN -> clientTarget.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
                case SpectatorFov.ACTION_SWING_OFF -> clientTarget.swing(net.minecraft.world.InteractionHand.OFF_HAND);
                default -> SpectatorGunRenderer.onObservedAction(clientTarget, action.kind());
            }
        }
    }

    private static SpectatorViewTimeline.Snapshot currentSnapshot(Player target) {
        return target == null ? null : VIEW_TIMELINE.sampleForFrame(target.getId(), System.nanoTime());
    }

    public static float observedYaw(Player target) {
        var snapshot = currentSnapshot(target);
        return snapshot != null ? snapshot.yaw() : Float.NaN;
    }

    public static float observedPitch(Player target) {
        var snapshot = currentSnapshot(target);
        return snapshot != null ? snapshot.pitch() : Float.NaN;
    }

    static float observedAim(Player target) {
        var snapshot = currentSnapshot(target);
        return snapshot != null ? snapshot.aim() : Float.NaN;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void fov(ViewportEvent.ComputeFov event) {
        var mc = Minecraft.getInstance();
        if (bombCamera(event.getCamera().getEntity())) {
            event.setFOV(mc.options.fov().get());
            return;
        }
        if (sampleView && mc.player != null && !mc.player.isSpectator() && event.getCamera().getEntity() == mc.player) {
            double raw = event.getFOV();
            if (Double.isFinite(raw)) {
                float value = (float) raw;
                if (event.usedConfiguredFov()) worldFov = value;
                else handsFov = value;
            }
            return;
        }
        var target = watchedPlayer(mc);
        if (target == null || event.getCamera().getEntity() != target) return;
        var snapshot = currentSnapshot(target);
        long frameNow = VIEW_TIMELINE.currentFrameNanos(System.nanoTime());
        if (snapshot != null) {
            if (event.usedConfiguredFov()) {
                float viewerAspect = aspect(mc);
                boolean clamp = watchingTeam && !watchingCast;
                double targetFov = SpectatorViewTimeline.worldForAspect(
                        snapshot.worldFov(), snapshot.aspect(), viewerAspect, clamp);
                double resolved = VIEW_TIMELINE.blendWorldFov(targetFov, frameNow);
                VIEW_TIMELINE.recordRenderedWorldFov(resolved);
                event.setFOV(resolved);
            } else {
                double resolved = VIEW_TIMELINE.blendHandsFov(snapshot.handsFov(), frameNow);
                VIEW_TIMELINE.recordRenderedHandsFov(resolved);
                event.setFOV(resolved);
            }
        } else {
            // Avoid collapsing FOV to 20° while awaiting the first sample after a target switch.
            if (event.usedConfiguredFov()) {
                double aimWorld = target instanceof AbstractClientPlayer clientTarget
                        ? SpectatorGunRenderer.fallbackWorldFov(clientTarget, mc.options.fov().get())
                        : Double.NaN;
                // Never retain another player's magnification if this target lacks a view channel.
                double fallback = Double.isFinite(aimWorld) ? aimWorld : mc.options.fov().get();
                if (watchingTeam && !watchingCast) {
                    fallback = Math.min(fallback, SpectatorViewTimeline.worldForAspect(70f, 16f / 9f, aspect(mc), true));
                }
                event.setFOV(fallback);
            } else {
                float aimHands = target instanceof AbstractClientPlayer clientTarget
                        ? SpectatorGunRenderer.fallbackHandsFov(clientTarget)
                        : Float.NaN;
                if (Float.isFinite(aimHands)) {
                    event.setFOV(aimHands);
                } else {
                    event.setFOV(70.0);
                }
            }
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
    public static void scrollMapTool(InputEvent.MouseScrollingEvent event) {
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.screen != null || !mc.player.isShiftKeyDown() || event.getScrollDeltaY() == 0) return;
        var data = mc.player.getMainHandItem().get(net.minecraft.core.component.DataComponents.CUSTOM_DATA);
        if (data == null) return;
        var tag = data.copyTag();
        if (!tag.contains("cs2_map_boundary") && !tag.contains("cs2_point_polygon")) return;
        mc.player.connection.sendCommand("cs2maptool " + (event.getScrollDeltaY() > 0 ? "next" : "previous"));
        event.setCanceled(true);
    }

    @SubscribeEvent
    public static void mouse(InputEvent.MouseButton.Pre event) {
        var mc = Minecraft.getInstance();
        int button = event.getButton();
        if (event.getAction() != GLFW.GLFW_PRESS) return;
        var key = InputConstants.Type.MOUSE.getOrCreate(button);
        if (CAST_BOARD.isActiveAndMatches(key)) {
            CastBoardClient.toggle();
            event.setCanceled(true);
            return;
        }
        if (toggleCasterHighlight(mc, key)) {
            event.setCanceled(true);
            return;
        }
        if (!watchControlsActive(mc)) return;
        if (sendWatchInput(mc, key)) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void key(InputEvent.Key event) {
        var mc = Minecraft.getInstance();
        var key = InputConstants.getKey(event.getKey(), event.getScanCode());
        if (CAST_BOARD.isActiveAndMatches(key)) {
            CAST_BOARD.consumeClick();
            if (event.getAction() == GLFW.GLFW_PRESS) CastBoardClient.toggle();
            return;
        }
        if (casterHighlightContextActive(mc) && CAST_HIGHLIGHT.isActiveAndMatches(key)) {
            CAST_HIGHLIGHT.consumeClick();
            if (event.getAction() == GLFW.GLFW_PRESS) {
                toggleCasterHighlight(mc, key);
                return;
            }
        }
        if (!watchControlsActive(mc)) return;
        for (var binding : WATCH_BINDINGS) {
            if (binding != CAST_HIGHLIGHT && binding.isActiveAndMatches(key)) binding.consumeClick();
        }
        if (event.getAction() == GLFW.GLFW_PRESS) sendWatchInput(mc, key);
    }

    private static boolean toggleCasterHighlight(Minecraft mc, InputConstants.Key key) {
        if (!casterHighlightContextActive(mc) || !CAST_HIGHLIGHT.isActiveAndMatches(key)) return false;
        castHighlight = !castHighlight;
        refreshHighlights(mc);
        if (mc.player != null) {
            mc.player.displayClientMessage(Component.translatable(
                    castHighlight ? "hud.cs2fairplay.cast_highlight_enabled" : "hud.cs2fairplay.cast_highlight_disabled"), true);
        }
        return true;
    }

    @SubscribeEvent
    public static void suppressVanillaFollowInteraction(InputEvent.InteractionKeyMappingTriggered event) {
        var mc = Minecraft.getInstance();
        if (mc.player != null && mc.player.isSpectator()
                && (watchControlsActive(mc) || bombCamera(mc.getCameraEntity()))
                && (event.isAttack() || event.isUseItem())) {
            event.setSwingHand(false);
            event.setCanceled(true);
        }
    }

    private static boolean watchControlsActive(Minecraft mc) {
        return mc.player != null && mc.player.isSpectator() && mc.screen == null
                && mc.getOverlay() == null && mc.mouseHandler.isMouseGrabbed()
                && (watchedPlayer(mc) != null || watchingCast) && mc.getConnection() != null;
    }

    private static boolean sendWatchInput(Minecraft mc, InputConstants.Key key) {
        if (watchingCast && matchesWatchExit(key)) return sendWatchExit(mc);
        boolean previous = WATCH_PREVIOUS.isActiveAndMatches(key);
        if (!previous && !WATCH_NEXT.isActiveAndMatches(key)) return false;
        if (!NetworkRegistry.hasChannel(mc.getConnection(), Cs2FairPlay.CycleTarget.TYPE.id())) return false;
        PacketDistributor.sendToServer(new Cs2FairPlay.CycleTarget(previous));
        return true;
    }

    public static boolean handleCastExitKey(long window, int key, int scanCode, int action) {
        var mc = Minecraft.getInstance();
        if (window != mc.getWindow().getWindow() || action != GLFW.GLFW_PRESS || !watchingCast
                || mc.player == null || !mc.player.isSpectator()
                || mc.screen != null || mc.getOverlay() != null
                || !matchesWatchExit(InputConstants.getKey(key, scanCode))) return false;
        return sendWatchExit(mc);
    }

    private static boolean matchesWatchExit(InputConstants.Key key) {
        var modifier = WATCH_EXIT.getKeyModifier();
        return WATCH_EXIT.getKey().equals(key)
                && (modifier == net.neoforged.neoforge.client.settings.KeyModifier.NONE || modifier.isActive(WATCH_CONTEXT));
    }

    private static boolean sendWatchExit(Minecraft mc) {
        var connection = mc.getConnection();
        if (connection == null || !NetworkRegistry.hasChannel(connection, Cs2FairPlay.ExitFollow.TYPE.id())) return false;
        PacketDistributor.sendToServer(new Cs2FairPlay.ExitFollow());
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

    private static void renderCrosshair(GuiGraphics graphics, DeltaTracker tick) {
        var mc = Minecraft.getInstance();
        if (mc.options.hideGui || mc.screen != null || !mc.options.getCameraType().isFirstPerson()) return;
        var target = SpectatorHands.target(mc);
        if (target == null || !SpectatorGunRenderer.isGun(target.getMainHandItem())) return;
        try {
            SpectatorGunRenderer.renderHitMarker(graphics, mc.getWindow());
        } finally {
            RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
            RenderSystem.defaultBlendFunc();
        }
        if (!SpectatorGunRenderer.shouldShowCrosshair(target)) return;
        int cx = graphics.guiWidth() / 2;
        int cy = graphics.guiHeight() / 2;
        ResourceLocation taczCrosshair = SpectatorGunRenderer.crosshairTexture();
        RenderSystem.enableBlend();
        try {
            if (taczCrosshair != null) {
                graphics.blit(taczCrosshair, cx - 8, cy - 8, 0, 0, 16, 16, 16, 16);
            } else {
                graphics.blitSprite(VANILLA_CROSSHAIR, cx - 7, cy - 7, 15, 15);
            }
        } finally {
            RenderSystem.disableBlend();
        }
    }

    private static void render(GuiGraphics graphics, DeltaTracker tick) {
        var mc = Minecraft.getInstance();
        if (mc.player == null || !mc.player.isSpectator() || mc.options.hideGui
                || mc.screen instanceof ChatScreen) return;
        if (!pveView && isCasterClient(mc.player) && !watchingTeam) CastBoardClient.render(graphics);
        if (!followingPlayer()) {
            if (!pveView && castHighlight && isCasterClient(mc.player)) {
                var badge = Component.translatable("hud.cs2fairplay.cast_highlight_badge",
                        CAST_HIGHLIGHT.getTranslatedKeyMessage());
                int width = mc.font.width(badge);
                int x = graphics.guiWidth() / 2;
                int top = 8;
                int half = (width + 16) / 2;
                graphics.fill(x - half, top, x + half, top + 16, 0xB8181A20);
                graphics.drawCenteredString(mc.font, badge, x, top + 4, 0xFF64E8FF);
            }
            return;
        }
        var target = watchedPlayer(mc);
        var title = pveView ? Component.literal(watchingCast ? "PvE 观战" : "阵亡观战 · 队友")
                : watchingCast ? Component.literal("解说跟随") : Component.translatable("hud.cs2fairplay.dead_spectator");
        if (pveView) {
            String waves = ChallengeHudClient.waveSummary();
            if (!waves.isEmpty()) title = title.copy().append(" · " + waves);
        }
        var detail = bombCamera(mc.getCameraEntity()) ? Component.translatable("hud.cs2fairplay.bomb_camera")
                : target == null ? Component.translatable("hud.cs2fairplay.waiting") : target.getDisplayName();
        if (watchingCast && !pveView && target != null) {
            detail = detail.copy().append(" · " + sideOf(target));
        }
        var watchKeys = Component.translatable("hud.cs2fairplay.watch_keys", WATCH_PREVIOUS.getTranslatedKeyMessage(),
                WATCH_NEXT.getTranslatedKeyMessage());
        var controls = watchingCast ? watchKeys.append("   ·   ").append(Component.translatable(
                "hud.cs2fairplay.watch_exit", WATCH_EXIT.getTranslatedKeyMessage())) : watchKeys;
        if (watchingCast && !pveView) {
            controls = controls.copy().append("   ·   ").append(Component.translatable(
                    castHighlight ? "hud.cs2fairplay.cast_highlight_on" : "hud.cs2fairplay.cast_highlight_off",
                    CAST_HIGHLIGHT.getTranslatedKeyMessage()));
        }
        boolean showControls = target != null || watchingCast;
        int width = Math.max(mc.font.width(title), mc.font.width(detail));
        if (showControls) width = Math.max(width, mc.font.width(controls));
        int x = graphics.guiWidth() / 2;
        // The data pack's score uses the vanilla action bar, including NeoForge's extra HUD height.
        int actionBarOffset = Math.max(68, Math.max(mc.gui.leftHeight, mc.gui.rightHeight) + 9);
        int top = graphics.guiHeight() - actionBarOffset + 8;
        int half = (width + 20) / 2;
        graphics.fill(x - half, top, x + half, top + (showControls ? 37 : 26), 0xC0181A20);
        graphics.drawCenteredString(mc.font, title, x, top + 4, 0xFFFFBE64);
        graphics.drawCenteredString(mc.font, detail, x, top + 15, 0xFFFFFFFF);
        if (showControls) graphics.drawCenteredString(mc.font, controls, x, top + 26, 0xFFCACCD2);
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
                && player.isAlive() && !player.isSpectator() && (watchingCast || pveView || player.isAlliedTo(mc.player))
                ? player : null;
    }

    private static long redrawAt;
    private static int redrawLeft;
    private static long redrawStarted;
    private static long respawnGraceUntil;
    private static long recoveryLogUntil;
    private static net.minecraft.client.player.LocalPlayer recoveryPlayer;
    private static long nextClockCheck;
    private static int clockRequestsLeft;
    private static boolean refreshClockOnReady;
    private static boolean refreshGunState;
    private static int meleeRequestsLeft;
    private static long previousMeleeBlock;

    public static boolean logsTaCZRecovery() {
        return net.minecraft.Util.getMillis() < recoveryLogUntil;
    }

    public static boolean recentRespawn() {
        return net.minecraft.Util.getMillis() < respawnGraceUntil;
    }

    @SubscribeEvent
    public static void respawn(ClientPlayerNetworkEvent.Clone event) {
        resetViewSender();
        ChallengeGuns.replaceLocalPlayer(event.getOldPlayer(), event.getNewPlayer());
        scheduleClientRedraw(event.getNewPlayer());
    }

    @SubscribeEvent
    public static void login(ClientPlayerNetworkEvent.LoggingIn event) {
        resetViewSender();
        scheduleClientRedraw(event.getPlayer());
    }

    private static void scheduleClientRedraw(net.minecraft.client.player.LocalPlayer player) {
        if (!net.neoforged.fml.ModList.get().isLoaded("tacz")) return;
        long now = net.minecraft.Util.getMillis();
        respawnGraceUntil = now + 5000;
        recoveryLogUntil = now + 30000;
        redrawAt = now;
        redrawStarted = now;
        redrawLeft = 2;
        recoveryPlayer = player;
        nextClockCheck = now + 250;
        clockRequestsLeft = 3;
        refreshClockOnReady = true;
        refreshGunState = false;
        meleeRequestsLeft = 2;
        previousMeleeBlock = Long.MIN_VALUE;
    }

    public static void resyncAfterMeleeBlock(net.minecraft.client.player.LocalPlayer player) {
        if (player != recoveryPlayer || meleeRequestsLeft == 0 || !logsTaCZRecovery()) return;
        try {
            long cooldown = (long) TaCZClockFields.MELEE_COOLDOWN.invoke(player);
            if (cooldown == previousMeleeBlock || cooldown == 0L) return;
            previousMeleeBlock = cooldown;
            meleeRequestsLeft--;
            refreshGunState = true;
            clockRequestsLeft = Math.max(1, clockRequestsLeft);
            Cs2FairPlay.LOGGER.debug("[shoot-recovery] Client melee cooldown={}", cooldown);
        } catch (ReflectiveOperationException | LinkageError error) {
            Cs2FairPlay.LOGGER.debug("TaCZ melee cooldown unavailable", error);
        }
    }

    private static void recoverTaCZClock() {
        if (recoveryPlayer == null || clockRequestsLeft == 0) return;
        long now = net.minecraft.Util.getMillis();
        if (now >= recoveryLogUntil) {
            recoveryPlayer = null;
            return;
        }

        var game = Minecraft.getInstance();
        if (game.player != recoveryPlayer || !recoveryPlayer.isAlive() || game.screen != null
                || game.isPaused() || now < nextClockCheck) return;
        nextClockCheck = now + 1250;
        var connection = game.getConnection();
        if (connection == null || !NetworkRegistry.hasChannel(connection, TaCZShotClock.Request.TYPE.id())) return;
        try {
            var holder = TaCZClockFields.HOLDER.invoke(recoveryPlayer);
            // The initial exchange can occur during client loading, before buffered replies are sent.
            boolean refreshClock = refreshClockOnReady || TaCZClockFields.BASE.getLong(holder) <= 0L;
            if (!refreshClock && !refreshGunState
                    && (long) TaCZClockFields.MELEE_COOLDOWN.invoke(recoveryPlayer) >= 0L) return;
            refreshClockOnReady = false;
            refreshGunState = false;
            clockRequestsLeft--;
            PacketDistributor.sendToServer(new TaCZShotClock.Request(refreshClock));
            Cs2FairPlay.LOGGER.debug("[shoot-recovery] Requested TaCZ gun state, refreshClock={}", refreshClock);
        } catch (ReflectiveOperationException | LinkageError error) {
            recoveryPlayer = null;
            Cs2FairPlay.LOGGER.debug("TaCZ client shot clock unavailable", error);
        }
    }

    private static final class TaCZClockFields {
        private static final java.lang.reflect.Method HOLDER;
        private static final java.lang.reflect.Field BASE;
        private static final java.lang.reflect.Method MELEE_COOLDOWN;

        static {
            try {
                var operator = Class.forName("com.tacz.guns.api.client.gameplay.IClientPlayerGunOperator");
                HOLDER = operator.getMethod("getDataHolder");
                BASE = HOLDER.getReturnType().getField("clientBaseTimestamp");
                MELEE_COOLDOWN = Class.forName("com.tacz.guns.api.entity.IGunOperator")
                        .getMethod("getSynMeleeCoolDown");
            } catch (ReflectiveOperationException error) {
                throw new ExceptionInInitializerError(error);
            }
        }
    }

    private static boolean clientDraw(net.minecraft.client.player.LocalPlayer player) {
        try {
            var type = Class.forName("com.tacz.guns.api.client.gameplay.IClientPlayerGunOperator");
            var operator = type.getMethod("fromLocalPlayer", net.minecraft.client.player.LocalPlayer.class)
                    .invoke(null, player);
            var data = type.getMethod("getDataHolder").invoke(operator);
            // TaCZ r6 initializes the shot clock through its own login/respawn handshake.
            // reset() clears draw and firing state while preserving that clock.
            data.getClass().getMethod("reset").invoke(data);
            // 复活后旧的状态锁不会被 tickStateLock 解开，手动清掉。
            data.getClass().getField("clientStateLock").setBoolean(data, false);
            data.getClass().getField("lockTimestamp").setLong(data, 0L);
            data.getClass().getField("lockedCondition").set(data, null);
            type.getMethod("resetDraw").invoke(operator);
            type.getMethod("draw", net.minecraft.world.item.ItemStack.class)
                    .invoke(operator, player.getMainHandItem());
            try {
                var drawField = player.getClass().getDeclaredField("tac$draw");
                drawField.setAccessible(true);
                Object draw = drawField.get(player);
                draw.getClass().getField("readyToDraw").setBoolean(draw, true);
            } catch (Throwable ignored) {
            }
            data.getClass().getField("clientStateLock").setBoolean(data, false);
            data.getClass().getField("lockTimestamp").setLong(data, 0L);
            data.getClass().getField("lockedCondition").set(data, null);
            Cs2FairPlay.LOGGER.debug("[shoot-recovery] TaCZ redraw completed, synchronized={}",
                    data.getClass().getField("clientBaseTimestamp").getLong(data) > 0L);
            return true;
        } catch (Throwable error) {
            Cs2FairPlay.LOGGER.warn("Could not redraw TaCZ gun on client respawn", error);
            return false;
        }
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        CastBoardClient.accept(CastBoard.CLEAR);
        ChallengeHudClient.clear();
        ChallengeGuns.clearObservedClient();
        ChallengeGuns.forget(event.getPlayer());
        TaserClient.clear();
        castHighlight = false;
        redrawLeft = 0;
        respawnGraceUntil = 0;
        recoveryLogUntil = 0;
        recoveryPlayer = null;
        lastMotion = SpectatorFov.Motion.IDLE;
        resetViewSender();
        VIEW_TIMELINE.clearAll();
        SpectatorCamera.TRACK.clear();
        SilentWalkClient.reset();
        applyPolicy(false, false, false, false, false, false, false, false);
        FootstepWire.resetLocal();
    }
}
