package com.sandrone.cs2fairplay;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.Event;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.fml.LogicalSide;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.common.NeoForge;
import org.joml.Matrix4f;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

final class SpectatorGunRenderer {
    private static final String TACZ = "com.tacz.guns.";
    private static final ResourceLocation BF1_HANDGUN = ResourceLocation.fromNamespaceAndPath("bf1", "handgun");
    private static Adapter adapter;
    private static boolean adapterLoaded;
    private static Object posedDisplay;
    private static final Map<String, Clip> clips = new HashMap<>();
    private static SpectatorPlayback.Weapon posedWeapon;
    private static long idleStart = System.nanoTime();
    private static final SpectatorPlayback.ShotTracker shots = new SpectatorPlayback.ShotTracker();
    private static SpectatorPlayback.Weapon shotWeapon;
    private static final float[] activeShots = new float[SpectatorPlayback.ShotTracker.MAX_ACTIVE];
    private static MeleeSwing meleeSwing;
    private static boolean ignoreSwing;
    private static float previousAim;
    private static float currentAim;
    private static int aimTick;
    private static Clip action;
    private static long actionStart;
    private static float actionSoundTime;
    private static long lastDrawRemaining;
    private static SpectatorFov.ObservedMotion observed;
    private static long observedAt;
    private static int observedSequence = -1;
    private static final SpectatorPlayback.Stride stride = new SpectatorPlayback.Stride();
    private static final SpectatorPlayback.SightSwitch sightSwitch = new SpectatorPlayback.SightSwitch();
    private static final SpectatorPlayback.ClipCatchup clipCatchup = new SpectatorPlayback.ClipCatchup();
    private static Clip lastPoseClip;
    private static float lastPoseSeconds;
    private static PoseTransition activeTransition;
    private static Matrix4f fromSightMatrix;
    private static Matrix4f currentSightMatrix;
    private static float movementWeight = 1f;
    private static long lastRenderNanos;

    private SpectatorGunRenderer() {}

    static void register() {
        if (!ModList.get().isLoaded("tacz")) return;
        try {
            var event = Class.forName(TACZ + "api.event.common.GunShootEvent").asSubclass(Event.class);
            Method shooter = event.getMethod("getShooter");
            Method side = event.getMethod("getLogicalSide");
            Method gun = event.getMethod("getGunItemStack");
            NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, false, event, notice -> {
                try {
                    if (side.invoke(notice) != LogicalSide.CLIENT) return;
                    var game = Minecraft.getInstance();
                    var actor = shooter.invoke(notice);
                    if (game.player != null && actor == game.player) {
                        FairPlayClient.markLocalViewUrgent();
                    }
                    var target = SpectatorHands.target(game);
                    if (target != null && actor == target && loadAdapter()) {
                        var stack = (ItemStack) gun.invoke(notice);
                        recordShot(target, stack, SpectatorPlayback.ShotSource.CLIENT_EVENT);
                    }
                } catch (ReflectiveOperationException exception) {
                    com.mojang.logging.LogUtils.getLogger().warn("Could not read observed TaCZ shot", exception);
                }
            });
        } catch (ReflectiveOperationException | LinkageError exception) {
            com.mojang.logging.LogUtils.getLogger().warn("TaCZ spectator shooting event is unavailable", exception);
        }
    }

    static boolean isGun(ItemStack stack) {
        return !stack.isEmpty() && loadAdapter() && adapter.gun.isInstance(stack.getItem());
    }

    static float localAimProgress(LocalPlayer player, float partialTick) {
        if (player == null || !isGun(player.getMainHandItem()) || adapter.clientAim == null) return 0f;
        try {
            Object op = adapter.clientOperator.invoke(null, player);
            if (op == null) return 0f;
            return Mth.clamp((float) adapter.clientAim.invoke(op, partialTick), 0f, 1f);
        } catch (ReflectiveOperationException | LinkageError exception) {
            return 0f;
        }
    }

    static SpectatorFov.Motion localMotion(LocalPlayer player) {
        ItemStack stack = player.getMainHandItem();
        if (!isGun(stack) || adapter.animation == null) return SpectatorFov.Motion.IDLE;
        try {
            Object data = ((Optional<?>) adapter.display.invoke(null, stack)).orElse(null);
            if (data == null) return SpectatorFov.Motion.IDLE;
            var gun = (ResourceLocation) adapter.gunId.invoke(stack.getItem(), stack);
            return adapter.animation.motion(data, gun.hashCode());
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {
            // Packs without an accessible first-person state machine still have the synchronized gun state.
            return SpectatorFov.Motion.IDLE;
        }
    }

    static void forgetMotion() {
        observed = null;
        observedAt = 0;
        observedSequence = -1;
    }

    static void rebind() {
        forgetMotion();
        reset();
    }

    static void unequipped() {
        // A knife or empty hand breaks continuity even if the same gun returns.
        if (posedWeapon != null || shotWeapon != null || meleeSwing != null) rebind();
    }

    static void observeMotion(SpectatorFov.ObservedMotion sample) {
        observed = sample;
        observedAt = System.nanoTime();
    }

    static void onObservedAction(AbstractClientPlayer target, byte kind) {
        if (target == null || !loadAdapter()) return;
        SpectatorHands.beforeAction(target);
        ItemStack stack = target.getMainHandItem();
        if (!adapter.gun.isInstance(stack.getItem())) return;
        try {
            switch (kind) {
                case SpectatorFov.ACTION_FIRE -> recordShot(target, stack, SpectatorPlayback.ShotSource.SERVER_ACTION);
                case SpectatorFov.ACTION_MELEE -> {
                    var weapon = new SpectatorPlayback.Weapon(target, target.getInventory().selected,
                            adapter.gunId.invoke(stack.getItem(), stack));
                    meleeSwing = new MeleeSwing(weapon, System.nanoTime(), meleeName(stack));
                }
                case SpectatorFov.ACTION_RELOAD, SpectatorFov.ACTION_DRAW -> {
                    meleeSwing = null;
                    // A server notice can follow the matching first-person sample by a network tick.
                    if (observedSequence < 0) action = null;
                    lastDrawRemaining = 0;
                }
                default -> {}
            }
        } catch (ReflectiveOperationException | LinkageError ignored) {
        }
    }

    private static boolean isReloading(AbstractClientPlayer target, int gun) throws ReflectiveOperationException {
        if (observed != null && observed.target() == target.getId() && observed.motion().gun() == gun) {
            long age = System.nanoTime() - observedAt;
            if (age >= 0 && age < 500_000_000L && ChallengeGunRules.isReloadAnimation(observed.motion().clip())) {
                return true;
            }
        }
        Object reload = adapter.state.reload.invoke(target);
        Enum<?> mode = (Enum<?>) adapter.state.type.invoke(reload);
        return !"NOT_RELOADING".equals(mode.name());
    }

    private static void recordShot(AbstractClientPlayer target, ItemStack stack, SpectatorPlayback.ShotSource source)
            throws ReflectiveOperationException {
        if (!adapter.gun.isInstance(stack.getItem())) return;
        SpectatorHands.beforeAction(target);
        // Late fire/sound packets must not interrupt an already-started reload animation.
        Object id = adapter.gunId.invoke(stack.getItem(), stack);
        if (isReloading(target, id.hashCode())) return;
        if (source == SpectatorPlayback.ShotSource.SOUND_FALLBACK
                && ((long) adapter.state.draw.invoke(target) > 0
                    || (boolean) adapter.state.bolt.invoke(target)
                    || action != null)) {
            return;
        }
        bindShotWeapon(target, id);
        shots.record(source, System.nanoTime());
    }

    private static void bindShotWeapon(AbstractClientPlayer target, Object id) {
        int slot = target.getInventory().selected;
        if (shotWeapon == null || !shotWeapon.matches(target, slot, id)) {
            shots.clear();
            shotWeapon = new SpectatorPlayback.Weapon(target, slot, id);
        }
    }

    static float fallbackHandsFov(AbstractClientPlayer target) {
        if (target == null || !loadAdapter() || adapter.optics == null) return Float.NaN;
        ItemStack stack = target.getMainHandItem();
        if (!adapter.gun.isInstance(stack.getItem())) return Float.NaN;
        try {
            float aim = effectiveAim(target, 1.0f);
            if (!Float.isFinite(aim) || aim <= 0.005f) return Float.NaN;
            Object data = ((Optional<?>) adapter.display.invoke(null, stack)).orElse(null);
            float scopedFov = adapter.optics.scopedHandsFov(stack, data, adapter.zoomModelFov);
            if (!Float.isFinite(scopedFov) || scopedFov < 1f) return Float.NaN;
            return SpectatorPlayback.fallbackHandsFov(aim, scopedFov);
        } catch (ReflectiveOperationException | LinkageError exception) {
            return Float.NaN;
        }
    }

    static double fallbackWorldFov(AbstractClientPlayer target, double baseFov) {
        if (target == null || !loadAdapter() || adapter.aimingZoom == null) return Double.NaN;
        ItemStack stack = target.getMainHandItem();
        if (!adapter.gun.isInstance(stack.getItem())) return Double.NaN;
        try {
            float aim = effectiveAim(target, 1.0f);
            if (!Float.isFinite(aim) || aim <= 0.005f) return Double.NaN;
            float zoom = (float) adapter.aimingZoom.invoke(stack.getItem(), stack);
            if (!Float.isFinite(zoom) || zoom <= 1f) return Double.NaN;
            return SpectatorPlayback.fallbackWorldFov(baseFov, aim, zoom);
        } catch (ReflectiveOperationException | LinkageError exception) {
            return Double.NaN;
        }
    }

    static boolean shouldShowCrosshair(AbstractClientPlayer target) {
        if (target == null || !loadAdapter()) return false;
        ItemStack stack = target.getMainHandItem();
        if (!adapter.gun.isInstance(stack.getItem())) return false;
        try {
            Object reload = adapter.state.reload.invoke(target);
            Enum<?> mode = (Enum<?>) adapter.state.type.invoke(reload);
            if (!"NOT_RELOADING".equals(mode.name())) return false;
            if ((long) adapter.state.draw.invoke(target) > 0) return false;
            float aim = effectiveAim(target, 1.0f);
            return aim < 0.5f;
        } catch (ReflectiveOperationException | LinkageError exception) {
            return false;
        }
    }

    static ResourceLocation crosshairTexture() {
        if (!loadAdapter() || adapter.crosshair == null) return null;
        try {
            return adapter.crosshair.texture();
        } catch (ReflectiveOperationException | LinkageError exception) {
            return null;
        }
    }

    static void renderHitMarker(net.minecraft.client.gui.GuiGraphics graphics, com.mojang.blaze3d.platform.Window window) {
        if (!loadAdapter() || adapter.hitMarker == null) return;
        try {
            adapter.hitMarker.render(graphics, window);
        } catch (ReflectiveOperationException | LinkageError ignored) {
        }
    }

    private static float effectiveAim(AbstractClientPlayer target, float partialTick) throws ReflectiveOperationException {
        if (ProneClient.blocksWatchedHands(target)) return 0f;
        float synced = FairPlayClient.observedAim(target);
        if (Float.isFinite(synced)) return Mth.clamp(synced, 0f, 1f);
        return adapter.state.aim(target);
    }

    static boolean render(AbstractClientPlayer target, LocalPlayer hands, ItemStack stack, PoseStack pose, int light, float partialTick) {
        if (!loadAdapter()) return false;
        if (stack.isEmpty()) {
            reset();
            return false;
        }
        try {
            return adapter.render(target, hands, stack, pose, light, partialTick);
        } catch (ReflectiveOperationException | LinkageError exception) {
            com.mojang.logging.LogUtils.getLogger().warn("Could not render the observed TaCZ gun", exception);
            adapter = null;
            reset();
            return false;
        }
    }

    private static boolean loadAdapter() {
        if (!adapterLoaded) {
            adapter = Adapter.load();
            adapterLoaded = true;
        }
        return adapter != null;
    }

    private static void clearTransition() {
        var current = activeTransition;
        activeTransition = null;
        if (current != null && adapter != null && adapter.animation != null) {
            try {
                adapter.animation.stopTransition(current.fromRunner());
            } catch (ReflectiveOperationException | LinkageError ignored) {
            }
        }
    }

    static void reset() {
        clearTransition();
        lastPoseClip = null;
        lastPoseSeconds = 0f;
        posedDisplay = null;
        clips.clear();
        posedWeapon = null;
        observedSequence = -1;
        stride.reset();
        sightSwitch.reset();
        clipCatchup.reset();
        fromSightMatrix = null;
        currentSightMatrix = null;
        movementWeight = 1f;
        lastRenderNanos = 0L;
        if (adapter != null && adapter.hitMarker != null) adapter.hitMarker.clear();
        shots.clear();
        shotWeapon = null;
        meleeSwing = null;
        ignoreSwing = false;
        action = null;
        lastDrawRemaining = 0;
        previousAim = 0;
        currentAim = 0;
    }

    static SpectatorHands.ObservedShot shotSound(AbstractClientPlayer target, ItemStack stack, ResourceLocation played) {
        if (!loadAdapter() || !adapter.gun.isInstance(stack.getItem())) return null;
        try {
            var observed = adapter.shotSound(stack, played);
            if (observed != null && target != null) {
                recordShot(target, stack, SpectatorPlayback.ShotSource.SOUND_FALLBACK);
            }
            return observed;
        } catch (ReflectiveOperationException | LinkageError exception) {
            return null;
        }
    }

    private record MeleeSwing(SpectatorPlayback.Weapon weapon, long start, String clip) {}

    private static String meleeName(ItemStack stack) {
        try {
            return SpectatorTaCZPose.melee(stack);
        } catch (LinkageError ignored) {
            return "melee_stock";
        }
    }

    private record SoundCue(double time, ResourceLocation sound) {}
    private record Clip(Object pose, float duration, List<SoundCue> sounds) {}
    private record PoseTransition(Object fromRunner, Object toRunner, Clip toClip) {}

    private record Crosshair(Field configValue, Method getValue, Method textureLocation) {
        static Crosshair load() {
            try {
                Class<?> renderConfig = Class.forName(TACZ + "config.client.RenderConfig");
                Field field = renderConfig.getField("CROSSHAIR_TYPE");
                Object specVal = field.get(null);
                Method get = specVal.getClass().getMethod("get");
                Class<?> typeClass = Class.forName(TACZ + "client.renderer.crosshair.CrosshairType");
                Method tex = typeClass.getMethod("getTextureLocation", typeClass);
                return new Crosshair(field, get, tex);
            } catch (ReflectiveOperationException | LinkageError exception) {
                return null;
            }
        }

        ResourceLocation texture() throws ReflectiveOperationException {
            Object spec = configValue.get(null);
            Object type = getValue.invoke(spec);
            return type == null ? null : (ResourceLocation) textureLocation.invoke(null, type);
        }
    }

    private record HitMarker(Method render, Field hitTime, Field killTime, Field headTime) {
        static HitMarker load() {
            try {
                Class<?> cls = Class.forName(TACZ + "client.event.RenderCrosshairEvent");
                Method render = cls.getDeclaredMethod("renderHitMarker",
                        net.minecraft.client.gui.GuiGraphics.class, com.mojang.blaze3d.platform.Window.class);
                Field hit = cls.getDeclaredField("hitTimestamp");
                Field kill = cls.getDeclaredField("killTimestamp");
                Field head = cls.getDeclaredField("headShotTimestamp");
                if (!render.trySetAccessible() || !hit.trySetAccessible()
                        || !kill.trySetAccessible() || !head.trySetAccessible()) return null;
                return new HitMarker(render, hit, kill, head);
            } catch (ReflectiveOperationException | LinkageError exception) {
                return null;
            }
        }

        void render(net.minecraft.client.gui.GuiGraphics graphics, com.mojang.blaze3d.platform.Window window)
                throws ReflectiveOperationException {
            render.invoke(null, graphics, window);
        }

        void clear() {
            try {
                hitTime.setLong(null, 0L);
                killTime.setLong(null, 0L);
                headTime.setLong(null, 0L);
            } catch (IllegalAccessException ignored) {
            }
        }
    }

    private record SightInfo(Object scopeKey, int viewIndex, List<?> path) {}

    private record Adapter(Class<?> gun, Method gunId, Method display, Method model, Method texture,
                           Method transparent, Method idlePath, Method ironPath, Method inverse,
                           Method applyConstraint, Method matrixLerp, Method getHands, Method setHands,
                           Method draw, Method restorePose, Method getNode, Field nodeVisible,
                           Animation animation, GunState state, Optics optics,
                           Method sound, String fire3p, String fire1p, String silence3p, String silence1p,
                           Method clientOperator, Method clientAim, Method zoomModelFov, Method aimingZoom,
                           Crosshair crosshair, HitMarker hitMarker) {
        static Adapter load() {
            if (!ModList.get().isLoaded("tacz")) return null;
            try {
                Class<?> data = Class.forName(TACZ + "client.resource.GunDisplayInstance");
                Class<?> gunModel = Class.forName(TACZ + "client.model.BedrockGunModel");
                Class<?> gunItem = Class.forName(TACZ + "api.item.IGun");
                Class<?> renderer = Class.forName(TACZ + "client.event.FirstPersonRenderGunEvent");
                Method inverse = renderer.getDeclaredMethod("getPositioningNodeInverse", List.class);
                if (!inverse.trySetAccessible()) return null;
                Method applyConstraint = null;
                try {
                    applyConstraint = renderer.getMethod("applyAnimationConstraintTransform",
                            PoseStack.class, gunModel, float.class);
                } catch (NoSuchMethodException ignored) {
                }
                Method clientOperator = null;
                Method clientAim = null;
                try {
                    Class<?> clientOp = Class.forName(TACZ + "api.client.gameplay.IClientPlayerGunOperator");
                    clientOperator = clientOp.getMethod("fromLocalPlayer", LocalPlayer.class);
                    clientAim = clientOp.getMethod("getClientAimingProgress", float.class);
                } catch (ReflectiveOperationException ignored) {
                }
                Method zoomModelFov = null;
                try {
                    zoomModelFov = data.getMethod("getZoomModelFov");
                } catch (NoSuchMethodException ignored) {
                }
                Method aimingZoom = null;
                try {
                    aimingZoom = gunItem.getMethod("getAimingZoom", ItemStack.class);
                } catch (NoSuchMethodException ignored) {
                }
                Class<?> sounds = Class.forName(TACZ + "sound.SoundManager");
                return new Adapter(
                        gunItem, gunItem.getMethod("getGunId", ItemStack.class),
                        Class.forName(TACZ + "api.TimelessAPI").getMethod("getGunDisplay", ItemStack.class),
                        data.getMethod("getGunModel"), data.getMethod("getModelTexture"),
                        data.getMethod("enablesTransparency"),
                        gunModel.getMethod("getIdleSightPath"), gunModel.getMethod("getIronSightPath"),
                        inverse, applyConstraint,
                        Class.forName(TACZ + "util.math.MathUtil").getMethod("applyMatrixLerp",
                                Matrix4f.class, Matrix4f.class, Matrix4f.class, float.class),
                        gunModel.getMethod("getRenderHand"), gunModel.getMethod("setRenderHand", boolean.class),
                        gunModel.getMethod("render", PoseStack.class, ItemStack.class, ItemDisplayContext.class,
                                RenderType.class, int.class, int.class),
                        gunModel.getMethod("cleanAnimationTransform"), gunModel.getMethod("getNode", String.class),
                        Class.forName(TACZ + "client.model.bedrock.BedrockPart").getField("visible"),
                        Animation.load(data), GunState.load(),
                        Optics.load(gunItem, gunModel), data.getMethod("getSounds", String.class),
                        (String) sounds.getField("SHOOT_3P_SOUND").get(null), (String) sounds.getField("SHOOT_SOUND").get(null),
                        (String) sounds.getField("SILENCE_3P_SOUND").get(null), (String) sounds.getField("SILENCE_SOUND").get(null),
                        clientOperator, clientAim, zoomModelFov, aimingZoom, Crosshair.load(), HitMarker.load());
            } catch (ReflectiveOperationException | LinkageError exception) {
                com.mojang.logging.LogUtils.getLogger().warn("TaCZ spectator view model is unavailable", exception);
                return null;
            }
        }

        SpectatorHands.ObservedShot shotSound(ItemStack stack, ResourceLocation played) throws ReflectiveOperationException {
            Object displayData = ((Optional<?>) display.invoke(null, stack)).orElse(null);
            if (displayData == null) return null;
            boolean suppressed = played.equals(sound.invoke(displayData, silence3p));
            if (!suppressed && !played.equals(sound.invoke(displayData, fire3p))) return null;
            var resource = (ResourceLocation) sound.invoke(displayData, suppressed ? silence1p : fire1p);
            if (resource == null) return null;
            var path = resource.withPath(name -> "tacz_sounds/" + name + ".ogg");
            return Minecraft.getInstance().getResourceManager().getResource(path).isPresent()
                    ? new SpectatorHands.ObservedShot(resource, suppressed ? 0.6f : 0.8f) : null;
        }

        boolean render(AbstractClientPlayer target, LocalPlayer hands, ItemStack stack, PoseStack pose, int light, float partialTick)
                throws ReflectiveOperationException {
            if (!gun.isInstance(stack.getItem())) {
                reset();
                return false;
            }
            Object data = ((Optional<?>) display.invoke(null, stack)).orElse(null);
            if (data == null) return false;
            Object viewModel = model.invoke(data);
            if (viewModel == null) return false;
            var observedGunId = (ResourceLocation) gunId.invoke(stack.getItem(), stack);
            bindShotWeapon(target, observedGunId);
            int slot = target.getInventory().selected;
            if (meleeSwing != null && !meleeSwing.weapon.matches(target, slot, observedGunId)) {
                meleeSwing = null;
            }
            boolean aimingBlocked = ProneClient.blocksWatchedHands(target);
            float syncedAim = FairPlayClient.observedAim(target);
            boolean hasSyncedAim = !aimingBlocked && Float.isFinite(syncedAim);
            float aim = aimingBlocked ? 0f : (hasSyncedAim ? syncedAim : state.aim(target));
            boolean switchedGun = posedDisplay != data || posedWeapon == null
                    || !posedWeapon.matches(target, slot, observedGunId);
            if (switchedGun) {
                clearTransition();
                lastPoseClip = null;
                lastPoseSeconds = 0f;
                clips.clear();
                posedDisplay = data;
                posedWeapon = shotWeapon;
                idleStart = System.nanoTime();
                action = null;
                observedSequence = -1;
                // A fire action can precede this weapon's first render. bindShotWeapon already reset old tracks.
                stride.reset();
                sightSwitch.reset();
                clipCatchup.reset();
                fromSightMatrix = null;
                currentSightMatrix = null;
                movementWeight = 1f;
                lastDrawRemaining = 0;
            }
            if (switchedGun || target.tickCount > aimTick + 1) {
                previousAim = aim;
            } else if (target.tickCount != aimTick) {
                previousAim = currentAim;
            }
            aimTick = target.tickCount;
            currentAim = aim;
            Clip idle = clip(data, "static_idle");
            if (idle == null) idle = clip(data, "idle");
            var skin = (ResourceLocation) texture.invoke(data);
            var type = (boolean) transparent.invoke(data) ? RenderType.entityTranslucent(skin) : RenderType.entityCutout(skin);
            boolean handsVisible = (boolean) getHands.invoke(viewModel);
            // This gun pack's shoot clip expands a screen-filling effect mesh to 1000x.
            // The observer samples the clip outside the gun pack's own first-person state machine.
            Object screenEffect = BF1_HANDGUN.equals(observedGunId)
                    ? getNode.invoke(viewModel, "pew_illuminated") : null;
            boolean screenEffectVisible = screenEffect != null && nodeVisible.getBoolean(screenEffect);
            float interpolatedAim = aimingBlocked ? 0f : (hasSyncedAim ? syncedAim : Mth.lerp(partialTick, previousAim, currentAim));
            float smoothAim = (float) Mth.smoothstep(Mth.clamp(interpolatedAim, 0f, 1f));
            pose.pushPose();
            try {
                restorePose.invoke(viewModel);
                boolean fullAction = animateAction(target, stack, data, observedGunId.hashCode(), !switchedGun);
                // Ignore the rest of a vanilla swing already represented by another track
                // or started with the previous weapon, including later render passes.
                if (!target.swinging) ignoreSwing = false;
                else if (switchedGun || fullAction || shots.hasActive() || meleeSwing != null) ignoreSwing = true;
                if (fullAction) {
                    shots.clearActiveShotsOnly();
                } else {
                    if (idle != null) {
                        float idleTime = idle.duration > 0.01f
                                ? (float) (((System.nanoTime() - idleStart) / 1_000_000_000.0) % idle.duration) : 0f;
                        applyPose(idle, idleTime, 1f);
                    }
                    if (animation != null && shots.hasActive()) {
                        Clip shooting = firstClip(data, "shoot", "shoot_2", "shoot_3");
                        if (shooting != null) {
                            float rateScale = ChallengeGuns.rules(target).rateScale();
                            int count = shots.activeElapsedSeconds(System.nanoTime(), shooting.duration, rateScale, activeShots);
                            for (int i = 0; i < count; i++) {
                                animation.blend(shooting, activeShots[i]);
                            }
                        } else {
                            shots.clearActiveShotsOnly();
                        }
                    } else if (animation == null) {
                        shots.clearActiveShotsOnly();
                    }
                    // A pack without a melee clip still keeps its grip. Never rotate both
                    // arms to follow a vanilla swing or a stale swing from another weapon.
                    if (meleeSwing != null) {
                        float elapsed = (System.nanoTime() - meleeSwing.start) / 300_000_000f;
                        if (elapsed < 1f) pose.translate(0f, 0f, SpectatorPlayback.meleeThrust(elapsed));
                        else meleeSwing = null;
                    } else if (!ignoreSwing && target.swinging
                            && target.swingingArm == net.minecraft.world.InteractionHand.MAIN_HAND) {
                        pose.translate(0f, 0f, SpectatorPlayback.meleeThrust(target.getAttackAnim(partialTick)));
                    }
                }
                boolean hasRunClip = firstClip(data, "run", "sprint") != null;
                boolean striding = animateStride(target, hands, data, fullAction || shots.hasActive(), smoothAim, partialTick);
                long nowNanos = System.nanoTime();
                float dt = lastRenderNanos == 0L ? 0.016f : Math.clamp((nowNanos - lastRenderNanos) / 1_000_000_000f, 0f, 0.1f);
                lastRenderNanos = nowNanos;
                float targetWeight = striding || (hasRunClip && target.isSprinting() && !fullAction && smoothAim <= .12f) ? 0f : 1f;
                float blendStep = Math.clamp(dt / 0.12f, 0f, 1f);
                movementWeight = Mth.lerp(blendStep, movementWeight, targetWeight);
                if (movementWeight > 0.01f) {
                    applyMovement(pose, hands, partialTick, smoothAim, hasRunClip, movementWeight);
                }
                pose.translate(0, 1.5, 0);
                pose.mulPose(Axis.ZP.rotationDegrees(180));
                position(pose, viewModel, stack, smoothAim);
                if (applyConstraint != null) {
                    applyConstraint.invoke(null, pose, viewModel, smoothAim);
                }
                setHands.invoke(viewModel, idle != null);
                if (screenEffect != null) nodeVisible.setBoolean(screenEffect, false);
                SpectatorHands.setScopeAim(interpolatedAim);
                draw.invoke(viewModel, pose, stack, ItemDisplayContext.FIRST_PERSON_RIGHT_HAND,
                        type, light, OverlayTexture.NO_OVERLAY);
            } finally {
                SpectatorHands.setScopeAim(Float.NaN);
                pose.popPose();
                if (screenEffect != null) nodeVisible.setBoolean(screenEffect, screenEffectVisible);
                setHands.invoke(viewModel, handsVisible);
                restorePose.invoke(viewModel);
            }
            return true;
        }

        private boolean animateStride(AbstractClientPlayer target, LocalPlayer hands, Object data, boolean busy,
                                      float aim, float partialTick) throws ReflectiveOperationException {
            if (busy || aim > .12f || target.isCrouching() || ProneClient.blocksWatchedHands(target)) {
                stride.reset();
                return false;
            }
            var run = firstClip(data, "run", "sprint");
            if (run == null) return false;
            var start = firstClip(data, "run_start", "sprint_start");
            var end = firstClip(data, "run_end", "sprint_end");
            var hold = firstClip(data, "run_hold", "sprint_hold");
            float moveSpeed = Math.max(target.walkAnimation.speed(partialTick), hands.walkAnimation.speed(partialTick));
            boolean sprint = target.isSprinting() && (moveSpeed > .005f
                    || SpectatorHands.observedHorizontalSpeed(hands) > .01f || !target.onGround());
            float distance = Mth.lerp(partialTick, hands.walkDistO, hands.walkDist);
            var phase = stride.advance(sprint, target.onGround(), distance, System.nanoTime(),
                    start == null ? 0 : start.duration, end == null ? 0 : end.duration);
            var movement = switch (phase) {
                case START -> start;
                case RUN -> run;
                case HOLD -> hold == null ? run : hold;
                case END -> end;
                case IDLE -> null;
            };
            if (movement == null) return false;
            animation.blend(movement, stride.seconds(movement.duration));
            return true;
        }

        private static void applyMovement(PoseStack pose, AbstractClientPlayer target, float partialTick,
                                          float aim, boolean hasRunClip, float weight) {
            float speed = target.walkAnimation.speed(partialTick);
            if (speed <= 0) return;
            // WalkAnimationState advances by up to one unit per tick. Multiplying by PI
            // flipped the pose every tick at sprint speed, twice as often for vertical bob.
            float phase = target.walkAnimation.position(partialTick) * .65f;
            float sprintBoost = !hasRunClip && target.isSprinting() ? 1f : .45f;
            float intensity = Mth.clamp(speed, 0, 1) * (1 - aim) * sprintBoost * weight;
            if (target.isCrouching()) intensity *= .55f;
            pose.translate(Mth.sin(phase) * intensity * .028f, -Math.abs(Mth.cos(phase)) * intensity * .032f, 0);
            pose.mulPose(Axis.ZP.rotationDegrees(Mth.sin(phase) * intensity * 1.5f));
            pose.mulPose(Axis.XP.rotationDegrees(Math.abs(Mth.cos(phase)) * intensity * 2f));
        }

        private void position(PoseStack pose, Object viewModel, ItemStack stack, float aim) throws ReflectiveOperationException {
            var hip = (Matrix4f) inverse.invoke(null, idlePath.invoke(viewModel));
            if (aim > 0) {
                SightInfo info = optics.sightInfo(viewModel, stack);
                List<?> sights = info != null ? info.path() : null;
                if (sights == null || sights.isEmpty()) {
                    sights = (List<?>) ironPath.invoke(viewModel);
                    info = sights == null || sights.isEmpty() ? null : new SightInfo("iron", 0, sights);
                }
                if (info != null && sights != null && !sights.isEmpty()) {
                    var targetSight = (Matrix4f) inverse.invoke(null, sights);
                    long now = System.nanoTime();
                    boolean switched = sightSwitch.switchTo(info.scopeKey(), info.viewIndex(), now);
                    if (switched && currentSightMatrix != null) {
                        fromSightMatrix = new Matrix4f(currentSightMatrix);
                    } else if (fromSightMatrix == null) {
                        fromSightMatrix = new Matrix4f(targetSight);
                    }
                    float progress = sightSwitch.progress(now);
                    Matrix4f resolvedSight = targetSight;
                    if (progress < 1f && fromSightMatrix != null) {
                        resolvedSight = new Matrix4f(targetSight);
                        matrixLerp.invoke(null, fromSightMatrix, targetSight, resolvedSight, progress);
                    } else {
                        fromSightMatrix = new Matrix4f(targetSight);
                    }
                    currentSightMatrix = new Matrix4f(resolvedSight);
                    var blended = new Matrix4f(hip);
                    matrixLerp.invoke(null, hip, resolvedSight, blended, aim);
                    hip = blended;
                }
            }
            pose.translate(0, 1.5, 0);
            pose.mulPose(hip);
            pose.translate(0, -1.5, 0);
        }

        private Clip clip(Object data, String name) throws ReflectiveOperationException {
            if (!clips.containsKey(name)) clips.put(name, animation == null ? null : animation.load(data, name));
            return clips.get(name);
        }

        private Clip firstClip(Object data, String... names) throws ReflectiveOperationException {
            for (String name : names) {
                Clip found = clip(data, name);
                if (found != null) return found;
            }
            return null;
        }

        private void applyPose(Clip nextClip, float nextSeconds, float speed) throws ReflectiveOperationException {
            if (nextClip == null || animation == null) return;
            float clamped = Math.clamp(nextSeconds, 0f, nextClip.duration);
            float scale = Float.isFinite(speed) && speed > 0f ? speed : 1f;
            if (animation.supportsTransition() && lastPoseClip != null && lastPoseClip != nextClip) {
                long transitionNs = Math.clamp((long) (140_000_000L / scale), 70_000_000L, 140_000_000L);
                clearTransition();
                activeTransition = animation.startTransition(lastPoseClip, lastPoseSeconds, nextClip, clamped, transitionNs);
            }
            var transition = activeTransition;
            if (transition != null && transition.toClip() == nextClip) {
                if (!animation.updateTransition(transition, clamped)) {
                    clearTransition();
                }
                animation.sample(nextClip, clamped);
            } else {
                if (transition != null) clearTransition();
                animation.sample(nextClip, clamped);
            }
            lastPoseClip = nextClip;
            lastPoseSeconds = clamped;
        }

        private boolean animateAction(AbstractClientPlayer target, ItemStack stack, Object data, int gunHash, boolean continuousView)
                throws ReflectiveOperationException {
            var gunRules = ChallengeGuns.rules(target);
            float reloadScale = gunRules.reloadScale();
            long age = System.nanoTime() - observedAt;
            if (observed != null && observed.target() == target.getId() && age >= 0 && age < 500_000_000L) {
                var motion = observed.motion();
                if (motion.gun() == gunHash && !motion.clip().isEmpty()) {
                    // Resolve only existing local prototypes. Unknown packet names must never grow the clip cache.
                    var exact = clips.get(motion.clip());
                    if (exact == null && animation != null && animation.has(data, motion.clip()))
                        exact = clip(data, motion.clip());
                    if (exact != null) {
                        meleeSwing = null;
                        if (observedSequence >= 0 && observedSequence != motion.sequence()) action = null;
                        observedSequence = motion.sequence();
                        boolean isReload = ChallengeGunRules.isReloadAnimation(motion.clip());
                        float speed = isReload ? reloadScale : 1f;
                        float at = SpectatorPlayback.sampleTime(motion.millis(), age, exact.duration, speed);
                        sampleClip(target, data, exact, at, motion.clip(), speed, continuousView && isReload);
                        return true;
                    }
                } else if (observedSequence >= 0) {
                    action = null;
                    observedSequence = -1;
                    clipCatchup.reset();
                }
            }
            observedSequence = -1;
            Object reload = state.reload.invoke(target);
            Enum<?> mode = (Enum<?>) state.type.invoke(reload);
            if (!mode.name().equals("NOT_RELOADING")) {
                boolean empty = mode.name().startsWith("EMPTY_");
                String primary = empty ? "reload_empty" : "reload_tactical";
                Clip reloadClip = optics.extendedMagazine(stack)
                        ? firstClip(data, primary + "_xmag", primary, "reload")
                        : firstClip(data, primary, "reload");
                boolean finishing = mode.name().endsWith("_FINISHING");
                if (reloadClip == null) {
                    // Shell-fed guns use independent intro, feed-loop and finishing clips.
                    if (finishing) reloadClip = firstClip(data, "reload_end", "reload_end_semi");
                    else {
                        var intro = empty ? firstClip(data, "reload_intro_empty", "reload_empty_intro", "reload_intro")
                                : firstClip(data, "reload_intro", "reload_intro_semi");
                        var loop = firstClip(data, "reload_loop", "reload_loop_2", "reload_loop_semi");
                        float scaledElapsed = SpectatorPlayback.elapsedActionSeconds(System.nanoTime(), actionStart, reloadScale);
                        boolean repeat = action != null && (action == intro || action == loop)
                                && scaledElapsed >= action.duration;
                        reloadClip = loop != null && (repeat || action == loop || intro == null) ? loop : intro;
                        if (repeat) action = null;
                    }
                }
                // TaCZ FEEDING counts down to insertion, not the end of the whole reload.
                long remaining = finishing ? (long) state.remaining.invoke(reload) : -1;
                return sampleAction(target, data, reloadClip, remaining, primary, reloadScale, continuousView);
            }
            long drawing = (long) state.draw.invoke(target);
            if (drawing > 0) {
                if (drawing > lastDrawRemaining + 100) action = null;
                lastDrawRemaining = drawing;
                return sampleAction(target, data, clip(data, "draw"), drawing, "draw", 1f, false);
            }
            lastDrawRemaining = 0;
            if ((boolean) state.bolt.invoke(target)) {
                var bolt = optics.scoped(stack) ? firstClip(data, "bolt_scope", "bolt", "bolt_action")
                        : firstClip(data, "bolt", "bolt_action", "bolt_hammer");
                return sampleAction(target, data, bolt, -1, "bolt", 1f, false);
            }
            long meleeCd = state.melee != null ? (long) state.melee.invoke(target) : 0L;
            if (meleeCd > 0 || meleeSwing != null) {
                String preferred = meleeSwing == null ? meleeName(stack) : meleeSwing.clip;
                Clip meleeClip = firstClip(data, preferred, "melee_stock", "melee_push", "melee");
                if (meleeSwing != null && meleeClip != null) {
                    float elapsed = (System.nanoTime() - meleeSwing.start) / 1_000_000_000.0f;
                    if (elapsed <= meleeClip.duration) {
                        applyPose(meleeClip, elapsed, 1f);
                        return true;
                    }
                    meleeSwing = null;
                } else if (meleeCd > 0 && meleeClip != null) {
                    return sampleAction(target, data, meleeClip, meleeCd, preferred, 1f, false);
                }
            }
            action = null;
            clipCatchup.reset();
            return false;
        }

        private boolean sampleAction(AbstractClientPlayer target, Object data, Clip clip, long remaining,
                                     String soundKey, float speed, boolean allowCatchup) throws ReflectiveOperationException {
            if (clip == null) {
                action = null;
                clipCatchup.reset();
                return false;
            }
            long now = System.nanoTime();
            float scale = Float.isFinite(speed) && speed > 0f ? speed : 1f;
            float at = action == clip ? SpectatorPlayback.elapsedActionSeconds(now, actionStart, scale)
                    : remaining < 0 ? 0 : Math.max(0, clip.duration - remaining / 1000f * scale);
            sampleClip(target, data, clip, Math.min(at, clip.duration), soundKey, scale, allowCatchup);
            return true;
        }

        private void sampleClip(AbstractClientPlayer target, Object data, Clip clip, float at, String soundKey,
                                float speed, boolean allowCatchup) throws ReflectiveOperationException {
            var listener = Minecraft.getInstance().player != null ? Minecraft.getInstance().player : target;
            long now = System.nanoTime();
            float scale = Float.isFinite(speed) && speed > 0f ? speed : 1f;
            boolean looped = action == clip && !clipCatchup.isCatchingUp() && at + 0.12f < actionSoundTime;
            if (action != clip || looped) {
                action = clip;
                clipCatchup.start(at, allowCatchup, now);
                float initial = clipCatchup.advance(at, clip.duration, scale, now);
                actionSoundTime = initial < .45f ? -.001f : initial;
                if (clip.sounds.isEmpty() && initial < .45f) {
                    var resource = resolveFallbackSound(data, soundKey);
                    if (resource != null) animation.playFallback.invoke(null, listener, resource, 1f, 1f, 16);
                }
            }
            float targetAt = clipCatchup.advance(at, clip.duration, scale, now);
            // Do not seek backwards or replay sound cues when two render passes share a packet.
            float seconds = Math.clamp(Math.max(actionSoundTime, targetAt), 0f, clip.duration);
            actionStart = SpectatorPlayback.actionStartNanos(now, seconds, scale);
            applyPose(clip, seconds, scale);
            for (SoundCue cue : clip.sounds) {
                if (SpectatorPlayback.crossed(actionSoundTime, seconds, cue.time)) {
                    animation.playFallback.invoke(null, listener, cue.sound, 1f, 1f, 16);
                }
            }
            actionSoundTime = seconds;
        }

        private ResourceLocation resolveFallbackSound(Object data, String soundKey) throws ReflectiveOperationException {
            var direct = (ResourceLocation) sound.invoke(data, soundKey);
            if (direct != null) return direct;
            if (soundKey == null) return null;
            String fallback = soundKey.contains("empty") ? "reload_empty"
                    : soundKey.contains("reload") ? "reload_tactical"
                    : soundKey.contains("bolt") || soundKey.contains("pump") || soundKey.contains("lever") ? "bolt"
                    : soundKey.contains("draw") ? "draw" : null;
            return fallback == null || fallback.equals(soundKey) ? null : (ResourceLocation) sound.invoke(data, fallback);
        }
    }

    private record Optics(Object scope, Object magazine, Method attachment, Method builtIn, Method empty,
                          Method tag, Method zoom, Method mount, Method index, Method views, Method viewsFov,
                          Method scopeModel, Method scopePath) {
        static Optics load(Class<?> gun, Class<?> gunModel) throws ReflectiveOperationException {
            var attachment = Class.forName(TACZ + "api.item.attachment.AttachmentType");
            var index = Class.forName(TACZ + "client.resource.index.ClientAttachmentIndex");
            Method viewsFov = null;
            try {
                viewsFov = index.getMethod("getViewsFov");
            } catch (NoSuchMethodException ignored) {
            }
            return new Optics(attachment.getField("SCOPE").get(null), attachment.getField("EXTENDED_MAG").get(null),
                    gun.getMethod("getAttachmentId", ItemStack.class, attachment),
                    gun.getMethod("getBuiltInAttachmentId", ItemStack.class, attachment),
                    Class.forName(TACZ + "api.DefaultAssets").getMethod("isEmptyAttachmentId", ResourceLocation.class),
                    gun.getMethod("getAttachmentTag", ItemStack.class, attachment),
                    Class.forName(TACZ + "api.item.nbt.AttachmentItemDataAccessor")
                            .getMethod("getZoomNumberFromTag", CompoundTag.class),
                    gunModel.getMethod("getScopePosPath"), Class.forName(TACZ + "api.TimelessAPI")
                            .getMethod("getClientAttachmentIndex", ResourceLocation.class),
                    index.getMethod("getViews"), viewsFov, index.getMethod("getAttachmentModel"),
                    Class.forName(TACZ + "client.model.BedrockAttachmentModel").getMethod("getScopeViewPath", int.class));
        }

        private Object attachmentId(ItemStack stack, Object type) throws ReflectiveOperationException {
            Object id = attachment.invoke(stack.getItem(), stack, type);
            return (boolean) empty.invoke(null, id) ? builtIn.invoke(stack.getItem(), stack, type) : id;
        }

        boolean scoped(ItemStack stack) throws ReflectiveOperationException {
            return !(boolean) empty.invoke(null, attachmentId(stack, scope));
        }

        boolean extendedMagazine(ItemStack stack) throws ReflectiveOperationException {
            return !(boolean) empty.invoke(null, attachmentId(stack, magazine));
        }

        float scopedHandsFov(ItemStack stack, Object gunDisplayData, Method zoomModelFov)
                throws ReflectiveOperationException {
            Object id = attachmentId(stack, scope);
            if (!(boolean) empty.invoke(null, id) && viewsFov != null) {
                Object attachmentIndex = ((Optional<?>) index.invoke(null, id)).orElse(null);
                if (attachmentIndex != null) {
                    float[] fovs = (float[]) viewsFov.invoke(attachmentIndex);
                    if (fovs != null && fovs.length > 0) {
                        int zoomIndex = Math.floorMod(
                                (int) zoom.invoke(null, tag.invoke(stack.getItem(), stack, scope)), fovs.length);
                        float f = fovs[zoomIndex];
                        if (Float.isFinite(f) && f >= 1f) return f;
                    }
                }
            }
            if (gunDisplayData != null && zoomModelFov != null) {
                float f = (float) zoomModelFov.invoke(gunDisplayData);
                if (Float.isFinite(f) && f >= 1f) return f;
            }
            return Float.NaN;
        }

        SightInfo sightInfo(Object model, ItemStack stack) throws ReflectiveOperationException {
            Object id = attachmentId(stack, scope);
            if ((boolean) empty.invoke(null, id)) return null;
            List<?> mountPath = (List<?>) mount.invoke(model);
            if (mountPath == null || mountPath.isEmpty()) return null;
            Object attachmentIndex = ((Optional<?>) index.invoke(null, id)).orElse(null);
            if (attachmentIndex == null) return new SightInfo(id, 0, mountPath);
            int[] viewNumbers = (int[]) views.invoke(attachmentIndex);
            Object scopeMesh = scopeModel.invoke(attachmentIndex);
            if (scopeMesh == null) return new SightInfo(id, 0, mountPath);
            int zoomIndex = 0;
            List<?> viewPath;
            if (viewNumbers == null || viewNumbers.length == 0) {
                viewPath = (List<?>) scopePath.invoke(scopeMesh, 0);
            } else {
                zoomIndex = Math.floorMod((int) zoom.invoke(null, tag.invoke(stack.getItem(), stack, scope)), viewNumbers.length);
                viewPath = (List<?>) scopePath.invoke(scopeMesh, Math.max(0, viewNumbers[zoomIndex] - 1));
            }
            if (viewPath == null || viewPath.isEmpty()) return new SightInfo(id, zoomIndex, mountPath);
            var path = new ArrayList<Object>(mountPath);
            path.addAll(viewPath);
            return new SightInfo(id, zoomIndex, path);
        }
    }

    private record GunState(Method aiming, Method reload, Method type, Method remaining, Method draw, Method bolt, Method melee) {
        static GunState load() throws ReflectiveOperationException {
            Class<?> operator = Class.forName(TACZ + "api.entity.IGunOperator");
            Class<?> reload = Class.forName(TACZ + "api.entity.ReloadState");
            Method melee = null;
            try {
                melee = operator.getMethod("getSynMeleeCoolDown");
            } catch (NoSuchMethodException ignored) {
            }
            return new GunState(operator.getMethod("getSynAimingProgress"), operator.getMethod("getSynReloadState"),
                    reload.getMethod("getStateType"), reload.getMethod("getCountDown"),
                    operator.getMethod("getSynDrawCoolDown"), operator.getMethod("getSynIsBolting"), melee);
        }

        float aim(LivingEntity entity) throws ReflectiveOperationException {
            return Mth.clamp((float) aiming.invoke(entity), 0, 1);
        }
    }

    // Copy clips before binding model transforms. Play action sounds separately so idle and firing do not duplicate audio.
    private record Animation(Method stateMachine, Method controller, Field prototypes, Field listeners,
                             Constructor<?> copy, Method bind, Method update, Method length, Method soundChannel, Field soundContent,
                             Field soundTimes, Field soundNames, Method displaySound, Method playFallback,
                             Method tracks, Method runnerAt, Method transition, Method runningAnimation,
                             Method stopped, Method progress, Field animationName,
                             Constructor<?> runnerCreate, Method runnerRun, Method runnerSetProgress,
                             Method runnerTransition, Method runnerUpdate, Method runnerIsTransitioning,
                             Method runnerStopTransition) {
        static Animation load(Class<?> data) throws ReflectiveOperationException {
            String prefix = TACZ + "api.client.animation.";
            Class<?> type = Class.forName(prefix + "ObjectAnimation");
            Class<?> animationController = Class.forName(prefix + "AnimationController");
            Class<?> runner = Class.forName(prefix + "ObjectAnimationRunner");
            Field poses = animationController.getDeclaredField("prototypes");
            Field listenerSupplier = animationController.getDeclaredField("listenerSupplier");
            if (!poses.trySetAccessible() || !listenerSupplier.trySetAccessible()) return null;
            Class<?> soundContent = Class.forName(prefix + "AnimationSoundChannelContent");
            Constructor<?> runnerCreate = null;
            Method runnerRun = null;
            Method runnerSetProgress = null;
            Method runnerTransition = null;
            Method runnerUpdate = null;
            Method runnerIsTransitioning = null;
            Method runnerStopTransition = null;
            try {
                runnerCreate = runner.getConstructor(type);
                runnerRun = runner.getMethod("run");
                runnerSetProgress = runner.getMethod("setProgressNs", long.class);
                runnerTransition = runner.getMethod("transition", runner, long.class);
                runnerUpdate = runner.getMethod("update", boolean.class);
                runnerIsTransitioning = runner.getMethod("isTransitioning");
                runnerStopTransition = runner.getMethod("stopTransition");
            } catch (ReflectiveOperationException | LinkageError ignored) {
                runnerCreate = null;
            }
            return new Animation(data.getMethod("getAnimationStateMachine"),
                    Class.forName(prefix + "statemachine.AnimationStateMachine").getMethod("getAnimationController"),
                    poses, listenerSupplier, type.getConstructor(type),
                    type.getMethod("applyAnimationListeners", Class.forName(prefix + "AnimationListenerSupplier")),
                    type.getMethod("update", boolean.class, float.class), type.getMethod("getMaxEndTimeS"),
                    type.getMethod("getSoundChannel"), Class.forName(prefix + "ObjectAnimationSoundChannel").getField("content"),
                    soundContent.getField("keyframeTimeS"), soundContent.getField("keyframeSoundName"),
                    data.getMethod("getSounds", String.class),
                    Class.forName(TACZ + "client.sound.SoundPlayManager").getMethod("playAnimationSound",
                            net.minecraft.world.entity.Entity.class, ResourceLocation.class, float.class, float.class, int.class),
                    animationController.getMethod("getUpdatingTrackArray"), animationController.getMethod("getAnimation", int.class),
                    runner.getMethod("getTransitionTo"), runner.getMethod("getAnimation"), runner.getMethod("isStopped"),
                    runner.getMethod("getProgressNs"), type.getField("name"),
                    runnerCreate, runnerRun, runnerSetProgress, runnerTransition, runnerUpdate,
                    runnerIsTransitioning, runnerStopTransition);
        }

        boolean supportsTransition() {
            return runnerCreate != null && runnerRun != null && runnerSetProgress != null
                    && runnerTransition != null && runnerUpdate != null
                    && runnerIsTransitioning != null && runnerStopTransition != null;
        }

        PoseTransition startTransition(Clip fromClip, float fromSeconds, Clip toClip, float toSeconds, long transitionNs)
                throws ReflectiveOperationException {
            Object fromRunner = runnerCreate.newInstance(fromClip.pose);
            Object toRunner = runnerCreate.newInstance(toClip.pose);
            runnerSetProgress.invoke(fromRunner, (long) (Math.clamp(fromSeconds, 0f, fromClip.duration) * 1_000_000_000.0));
            runnerSetProgress.invoke(toRunner, (long) (Math.clamp(toSeconds, 0f, toClip.duration) * 1_000_000_000.0));
            runnerRun.invoke(fromRunner);
            runnerTransition.invoke(fromRunner, toRunner, transitionNs);
            return new PoseTransition(fromRunner, toRunner, toClip);
        }

        boolean updateTransition(PoseTransition transition, float toSeconds) throws ReflectiveOperationException {
            runnerSetProgress.invoke(transition.toRunner(), (long) (Math.clamp(toSeconds, 0f, transition.toClip().duration) * 1_000_000_000.0));
            runnerUpdate.invoke(transition.fromRunner(), false);
            return (boolean) runnerIsTransitioning.invoke(transition.fromRunner());
        }

        void stopTransition(Object fromRunner) throws ReflectiveOperationException {
            runnerStopTransition.invoke(fromRunner);
        }

        SpectatorFov.Motion motion(Object data, int gun) throws ReflectiveOperationException {
            Object machine = stateMachine.invoke(data);
            if (machine == null) return SpectatorFov.Motion.IDLE;
            Object active = controller.invoke(machine);
            Object updating = tracks.invoke(active);
            if (!(updating instanceof Iterable<?> indices)) return SpectatorFov.Motion.IDLE;
            String bestName = null;
            int bestPriority = 0;
            long bestMillis = Long.MAX_VALUE;
            int bestSeq = 0;
            for (Object index : indices) {
                Object runner = runnerAt.invoke(active, index);
                if (runner == null) continue;
                Object next = transition.invoke(runner);
                if (next != null && !(boolean) stopped.invoke(next)) {
                    String nextName = (String) animationName.get(runningAnimation.invoke(next));
                    if (SpectatorFov.Motion.supported(nextName)) runner = next;
                }
                if ((boolean) stopped.invoke(runner)) continue;
                String name = (String) animationName.get(runningAnimation.invoke(runner));
                if (!SpectatorFov.Motion.supported(name)) continue;
                int priority = SpectatorPlayback.clipPriority(name);
                long millis = Math.clamp((long) progress.invoke(runner) / 1_000_000L, 0, 60_000);
                if (priority > bestPriority || (priority == bestPriority && millis < bestMillis)) {
                    bestName = name;
                    bestPriority = priority;
                    bestMillis = millis;
                    bestSeq = System.identityHashCode(runner) & Integer.MAX_VALUE;
                }
            }
            return bestName == null ? SpectatorFov.Motion.IDLE
                    : new SpectatorFov.Motion(gun, bestName, (int) bestMillis, bestSeq);
        }

        boolean has(Object data, String name) throws ReflectiveOperationException {
            Object machine = stateMachine.invoke(data);
            return machine != null && ((Map<?, ?>) prototypes.get(controller.invoke(machine))).containsKey(name);
        }

        Clip load(Object data, String name) throws ReflectiveOperationException {
            Object state = stateMachine.invoke(data);
            if (state == null) return null;
            Object animationController = controller.invoke(state);
            var animations = (Map<?, ?>) prototypes.get(animationController);
            Object prototype = animations.get(name);
            if (prototype == null) return null;
            Object pose = copy.newInstance(prototype);
            if (SpectatorFov.Motion.supported(name)) {
                Object idle = animations.get("static_idle");
                if (idle == null) idle = animations.get("idle");
                try {
                    SpectatorTaCZPose.completeGrip(pose, idle);
                } catch (LinkageError | UnsupportedOperationException ignored) {
                    return null; // Keep rendering the grip on incompatible animation APIs.
                }
            }
            bind.invoke(pose, listeners.get(animationController));
            return new Clip(pose, (float) length.invoke(pose), sounds(data, prototype));
        }

        private List<SoundCue> sounds(Object data, Object prototype) throws ReflectiveOperationException {
            Object channel = soundChannel.invoke(prototype);
            if (channel == null) return List.of();
            Object content = soundContent.get(channel);
            if (content == null) return List.of();
            var names = (ResourceLocation[]) soundNames.get(content);
            var times = (double[]) soundTimes.get(content);
            if (names == null || times == null) return List.of();
            var manager = Minecraft.getInstance().getResourceManager();
            List<SoundCue> result = new ArrayList<>();
            for (int i = 0; i < Math.min(names.length, times.length); i++) {
                ResourceLocation id = names[i];
                if (id == null) continue;
                // Animation channels carry fully resolved resource IDs. Look up display aliases only as fallback.
                if (manager.getResource(id.withPath("tacz_sounds/" + id.getPath() + ".ogg")).isEmpty()) {
                    id = (ResourceLocation) displaySound.invoke(data, id.getPath());
                    if (id == null || manager.getResource(id.withPath("tacz_sounds/" + id.getPath() + ".ogg")).isEmpty())
                        continue;
                }
                result.add(new SoundCue(times[i], id));
            }
            return result;
        }

        void blend(Clip clip, float seconds) throws ReflectiveOperationException {
            update.invoke(clip.pose, true, seconds * 1_000_000_000.0f);
        }

        void sample(Clip clip, float seconds) throws ReflectiveOperationException {
            update.invoke(clip.pose, false, seconds * 1_000_000_000.0f);
        }
    }
}
