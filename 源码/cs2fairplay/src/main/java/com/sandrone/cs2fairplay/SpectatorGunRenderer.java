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
import java.util.Objects;
import java.util.Optional;

final class SpectatorGunRenderer {
    private static final String TACZ = "com.tacz.guns.";
    private static final ResourceLocation BF1_HANDGUN = ResourceLocation.fromNamespaceAndPath("bf1", "handgun");
    private static Adapter adapter;
    private static boolean adapterLoaded;
    private static Object posedDisplay;
    private static final Map<String, Clip> clips = new HashMap<>();
    private static AbstractClientPlayer actor;
    private static int actorSlot = -1;
    private static long idleStart = System.nanoTime();
    private static Shot shot;
    private static MeleeSwing meleeSwing;
    private static float previousAim;
    private static float currentAim;
    private static int aimTick;
    private static Clip action;
    private static long actionStart;
    private static float actionSoundTime;
    private static long lastDrawRemaining;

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
                    var target = SpectatorHands.target(Minecraft.getInstance());
                    if (target != null && shooter.invoke(notice) == target && loadAdapter()) {
                        var stack = (ItemStack) gun.invoke(notice);
                        recordShot(target, stack);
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

    static void onObservedAction(AbstractClientPlayer target, byte kind) {
        if (target == null || !loadAdapter()) return;
        ItemStack stack = target.getMainHandItem();
        if (!adapter.gun.isInstance(stack.getItem())) return;
        try {
            switch (kind) {
                case SpectatorFov.ACTION_FIRE -> recordShot(target, stack);
                case SpectatorFov.ACTION_MELEE -> meleeSwing = new MeleeSwing(target, System.nanoTime());
                case SpectatorFov.ACTION_RELOAD, SpectatorFov.ACTION_DRAW -> {
                    // Force fresh start timing when a new reload or draw begins on the server.
                    action = null;
                    lastDrawRemaining = 0;
                }
                default -> {}
            }
        } catch (ReflectiveOperationException | LinkageError ignored) {
        }
    }

    private static void recordShot(AbstractClientPlayer target, ItemStack stack) throws ReflectiveOperationException {
        if (!adapter.gun.isInstance(stack.getItem())) return;
        shot = new Shot(target, adapter.gunId.invoke(stack.getItem(), stack), System.nanoTime());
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

    static void reset() {
        posedDisplay = null;
        clips.clear();
        actor = null;
        actorSlot = -1;
        shot = null;
        meleeSwing = null;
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
                recordShot(target, stack);
            }
            return observed;
        } catch (ReflectiveOperationException | LinkageError exception) {
            return null;
        }
    }

    private record Shot(AbstractClientPlayer shooter, Object gunId, long start) {}

    private record MeleeSwing(AbstractClientPlayer actor, long start) {}

    private record SoundCue(double time, ResourceLocation sound) {}
    private record Clip(Object pose, float duration, List<SoundCue> sounds) {}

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

    private record Adapter(Class<?> gun, Method gunId, Method display, Method model, Method texture,
                           Method transparent, Method idlePath, Method ironPath, Method inverse,
                           Method applyConstraint, Method matrixLerp, Method getHands, Method setHands,
                           Method draw, Method restorePose, Method getNode, Field nodeVisible,
                           Animation animation, GunState state, Optics optics,
                           Method sound, String fire3p, String fire1p, String silence3p, String silence1p,
                           Method clientOperator, Method clientAim, Crosshair crosshair) {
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
                        clientOperator, clientAim, Crosshair.load());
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
            if (shot != null && (shot.shooter != target || !Objects.equals(shot.gunId, observedGunId))) {
                shot = null;
            }
            if (meleeSwing != null && meleeSwing.actor != target) {
                meleeSwing = null;
            }
            boolean aimingBlocked = ProneClient.blocksWatchedHands(target);
            float syncedAim = FairPlayClient.observedAim(target);
            boolean hasSyncedAim = !aimingBlocked && Float.isFinite(syncedAim);
            float aim = aimingBlocked ? 0f : (hasSyncedAim ? syncedAim : state.aim(target));
            boolean switchedGun = posedDisplay != data || actor != target || actorSlot != target.getInventory().selected;
            if (switchedGun) {
                clips.clear();
                posedDisplay = data;
                actorSlot = target.getInventory().selected;
                idleStart = System.nanoTime();
                action = null;
                lastDrawRemaining = 0;
            }
            if (actor != target || switchedGun || target.tickCount > aimTick + 1) {
                previousAim = aim;
            } else if (target.tickCount != aimTick) {
                previousAim = currentAim;
            }
            aimTick = target.tickCount;
            currentAim = aim;
            actor = target;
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
                if (idle != null) {
                    float idleTime = idle.duration > 0.01f
                            ? (float) (((System.nanoTime() - idleStart) / 1_000_000_000.0) % idle.duration) : 0f;
                    animation.sample(idle, idleTime);
                }
                boolean meleePose = animate(target, stack, data);
                if (!meleePose) {
                    float swing = target.getAttackAnim(partialTick);
                    if (meleeSwing != null) {
                        float elapsed = (System.nanoTime() - meleeSwing.start) / 300_000_000f;
                        if (elapsed < 1f) swing = Math.max(swing, elapsed);
                        else meleeSwing = null;
                    }
                    pose.mulPose(Axis.XP.rotationDegrees(-35f * Mth.sin(Mth.PI * swing)));
                }
                applyMovement(pose, hands, partialTick, smoothAim);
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

        private static void applyMovement(PoseStack pose, AbstractClientPlayer target, float partialTick, float aim) {
            float speed = target.walkAnimation.speed(partialTick);
            if (speed <= 0) return;
            // WalkAnimationState advances by up to one unit per tick. Multiplying by PI
            // flipped the pose every tick at sprint speed, twice as often for vertical bob.
            float phase = target.walkAnimation.position(partialTick) * .65f;
            float intensity = Mth.clamp(speed, 0, 1) * (1 - aim) * (target.isSprinting() ? 1f : .45f);
            if (target.isCrouching()) intensity *= .55f;
            pose.translate(Mth.sin(phase) * intensity * .028f, -Math.abs(Mth.cos(phase)) * intensity * .032f, 0);
            pose.mulPose(Axis.ZP.rotationDegrees(Mth.sin(phase) * intensity * 1.5f));
            pose.mulPose(Axis.XP.rotationDegrees(Math.abs(Mth.cos(phase)) * intensity * 2f));
        }

        private void position(PoseStack pose, Object viewModel, ItemStack stack, float aim) throws ReflectiveOperationException {
            var hip = (Matrix4f) inverse.invoke(null, idlePath.invoke(viewModel));
            if (aim > 0) {
                List<?> sights = optics.sightPath(viewModel, stack);
                if (sights == null || sights.isEmpty()) sights = (List<?>) ironPath.invoke(viewModel);
                if (sights != null && !sights.isEmpty()) {
                    var sight = (Matrix4f) inverse.invoke(null, sights);
                    var blended = new Matrix4f(hip);
                    matrixLerp.invoke(null, hip, sight, blended, aim);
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

        private boolean animate(AbstractClientPlayer target, ItemStack stack, Object data)
                throws ReflectiveOperationException {
            Object reload = state.reload.invoke(target);
            Enum<?> mode = (Enum<?>) state.type.invoke(reload);
            if (!mode.name().equals("NOT_RELOADING")) {
                boolean empty = mode.name().startsWith("EMPTY_");
                String primary = empty ? "reload_empty" : "reload_tactical";
                Clip reloadClip = optics.extendedMagazine(stack)
                        ? firstClip(data, primary + "_xmag", primary, "reload")
                        : firstClip(data, primary, "reload");
                sampleAction(target, data, reloadClip, (long) state.remaining.invoke(reload), primary);
                return true;
            }
            long drawing = (long) state.draw.invoke(target);
            if (drawing > 0) {
                if (drawing > lastDrawRemaining + 100) action = null;
                lastDrawRemaining = drawing;
                sampleAction(target, data, firstClip(data, "draw", "put_away"), drawing, "draw");
                return true;
            }
            lastDrawRemaining = 0;
            if ((boolean) state.bolt.invoke(target)) {
                sampleAction(target, data, firstClip(data, "bolt", "bolt_action"), -1, "bolt");
                return true;
            }
            long meleeCd = state.melee != null ? (long) state.melee.invoke(target) : 0L;
            if (meleeCd > 0 || meleeSwing != null) {
                Clip meleeClip = firstClip(data, "melee_bayonet_1", "melee_stock", "melee_push", "melee");
                if (meleeSwing != null && meleeClip != null) {
                    float elapsed = (System.nanoTime() - meleeSwing.start) / 1_000_000_000.0f;
                    if (elapsed <= meleeClip.duration) {
                        animation.sample(meleeClip, elapsed);
                        return true;
                    }
                    meleeSwing = null;
                } else if (meleeCd > 0 && meleeClip != null) {
                    sampleAction(target, data, meleeClip, meleeCd, "melee_stock");
                    return true;
                }
            }
            action = null;
            if (shot != null) {
                Clip shooting = firstClip(data, "shoot", "shoot_2", "shoot_3");
                float elapsed = (System.nanoTime() - shot.start) / 1_000_000_000.0f;
                if (shooting != null && elapsed <= shooting.duration) animation.sample(shooting, elapsed);
                else shot = null;
            }
            return shot != null;
        }

        private void sampleAction(AbstractClientPlayer target, Object data, Clip clip, long remaining, String soundKey) throws ReflectiveOperationException {
            if (clip == null) {
                action = null;
                return;
            }
            long now = System.nanoTime();
            if (action != clip) {
                action = clip;
                float initial = remaining < 0 ? 0 : Math.max(0, clip.duration - remaining / 1000f);
                actionStart = now - (long) (initial * 1_000_000_000L);
                actionSoundTime = initial == 0f ? -0.001f : initial;
                if (clip.sounds.isEmpty() && initial < 0.25f) {
                    var resource = (ResourceLocation) sound.invoke(data, soundKey);
                    if (resource != null) animation.playFallback.invoke(null, target, resource, 1f, 1f, 16);
                }
            }
            float seconds = Math.min(clip.duration, (now - actionStart) / 1_000_000_000f);
            animation.sample(clip, seconds);
            for (SoundCue cue : clip.sounds) {
                if (actionSoundTime < cue.time && cue.time <= seconds) {
                    animation.playFallback.invoke(null, target, cue.sound, 1f, 1f, 16);
                }
            }
            actionSoundTime = seconds;
        }
    }

    private record Optics(Object scope, Object magazine, Method attachment, Method builtIn, Method empty,
                          Method tag, Method zoom, Method mount, Method index, Method views, Method scopeModel,
                          Method scopePath) {
        static Optics load(Class<?> gun, Class<?> gunModel) throws ReflectiveOperationException {
            var attachment = Class.forName(TACZ + "api.item.attachment.AttachmentType");
            var index = Class.forName(TACZ + "client.resource.index.ClientAttachmentIndex");
            return new Optics(attachment.getField("SCOPE").get(null), attachment.getField("EXTENDED_MAG").get(null),
                    gun.getMethod("getAttachmentId", ItemStack.class, attachment),
                    gun.getMethod("getBuiltInAttachmentId", ItemStack.class, attachment),
                    Class.forName(TACZ + "api.DefaultAssets").getMethod("isEmptyAttachmentId", ResourceLocation.class),
                    gun.getMethod("getAttachmentTag", ItemStack.class, attachment),
                    Class.forName(TACZ + "api.item.nbt.AttachmentItemDataAccessor")
                            .getMethod("getZoomNumberFromTag", CompoundTag.class),
                    gunModel.getMethod("getScopePosPath"), Class.forName(TACZ + "api.TimelessAPI")
                            .getMethod("getClientAttachmentIndex", ResourceLocation.class),
                    index.getMethod("getViews"), index.getMethod("getAttachmentModel"),
                    Class.forName(TACZ + "client.model.BedrockAttachmentModel").getMethod("getScopeViewPath", int.class));
        }

        private Object attachmentId(ItemStack stack, Object type) throws ReflectiveOperationException {
            Object id = attachment.invoke(stack.getItem(), stack, type);
            return (boolean) empty.invoke(null, id) ? builtIn.invoke(stack.getItem(), stack, type) : id;
        }

        boolean extendedMagazine(ItemStack stack) throws ReflectiveOperationException {
            return !(boolean) empty.invoke(null, attachmentId(stack, magazine));
        }

        List<?> sightPath(Object model, ItemStack stack) throws ReflectiveOperationException {
            Object id = attachmentId(stack, scope);
            if ((boolean) empty.invoke(null, id)) return null;
            List<?> mountPath = (List<?>) mount.invoke(model);
            if (mountPath == null || mountPath.isEmpty()) return null;
            Object attachmentIndex = ((Optional<?>) index.invoke(null, id)).orElse(null);
            if (attachmentIndex == null) return mountPath;
            int[] viewNumbers = (int[]) views.invoke(attachmentIndex);
            Object scopeMesh = scopeModel.invoke(attachmentIndex);
            if (scopeMesh == null || viewNumbers == null || viewNumbers.length == 0) return mountPath;
            int zoomIndex = (int) zoom.invoke(null, tag.invoke(stack.getItem(), stack, scope));
            List<?> viewPath = (List<?>) scopePath.invoke(scopeMesh, viewNumbers[Math.floorMod(zoomIndex, viewNumbers.length)] - 1);
            if (viewPath == null || viewPath.isEmpty()) return mountPath;
            var path = new ArrayList<Object>(mountPath);
            path.addAll(viewPath);
            return path;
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
                             Field soundTimes, Field soundNames, Method displaySound, Method playFallback) {
        static Animation load(Class<?> data) throws ReflectiveOperationException {
            String prefix = TACZ + "api.client.animation.";
            Class<?> type = Class.forName(prefix + "ObjectAnimation");
            Class<?> animationController = Class.forName(prefix + "AnimationController");
            Field poses = animationController.getDeclaredField("prototypes");
            Field listenerSupplier = animationController.getDeclaredField("listenerSupplier");
            if (!poses.trySetAccessible() || !listenerSupplier.trySetAccessible()) return null;
            Class<?> soundContent = Class.forName(prefix + "AnimationSoundChannelContent");
            return new Animation(data.getMethod("getAnimationStateMachine"),
                    Class.forName(prefix + "statemachine.AnimationStateMachine").getMethod("getAnimationController"),
                    poses, listenerSupplier, type.getConstructor(type),
                    type.getMethod("applyAnimationListeners", Class.forName(prefix + "AnimationListenerSupplier")),
                    type.getMethod("update", boolean.class, float.class), type.getMethod("getMaxEndTimeS"),
                    type.getMethod("getSoundChannel"), Class.forName(prefix + "ObjectAnimationSoundChannel").getField("content"),
                    soundContent.getField("keyframeTimeS"), soundContent.getField("keyframeSoundName"),
                    data.getMethod("getSounds", String.class),
                    Class.forName(TACZ + "client.sound.SoundPlayManager").getMethod("playAnimationSound",
                            net.minecraft.world.entity.Entity.class, ResourceLocation.class, float.class, float.class, int.class));
        }

        Clip load(Object data, String name) throws ReflectiveOperationException {
            Object state = stateMachine.invoke(data);
            if (state == null) return null;
            Object animationController = controller.invoke(state);
            var animations = (Map<?, ?>) prototypes.get(animationController);
            Object prototype = animations.get(name);
            if (prototype == null) return null;
            Object pose = copy.newInstance(prototype);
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
                var resolved = (ResourceLocation) displaySound.invoke(data, id.getPath());
                if (resolved != null) id = resolved;
                var file = id.withPath("tacz_sounds/" + id.getPath() + ".ogg");
                if (manager.getResource(file).isPresent()) result.add(new SoundCue(times[i], id));
            }
            return result;
        }

        void sample(Clip clip, float seconds) throws ReflectiveOperationException {
            update.invoke(clip.pose, false, seconds * 1_000_000_000.0f);
        }
    }
}
