package com.sandrone.cs2fairplay;

import com.mojang.authlib.GameProfile;
import com.mojang.blaze3d.vertex.PoseStack;
import com.sandrone.cs2fairplay.mixin.WalkAnimationStateAccessor;
import com.sandrone.cs2fairplay.mixin.SpectatorItemHandMixin;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.client.resources.PlayerSkin;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.player.PlayerModelPart;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.attachment.AttachmentType;

public final class SpectatorHands {
    private static RenderPlayer proxy;
    private static final SpectatorPlayback.ViewBinding VIEW = new SpectatorPlayback.ViewBinding(() -> {
        proxy = null;
        SpectatorGunRenderer.rebind();
    });
    private static RenderPlayer rendering;
    private static MultiBufferSource.BufferSource renderingBuffers;
    private static float scopeAim = Float.NaN;

    private SpectatorHands() {}

    public static AbstractClientPlayer target(Minecraft game) {
        var target = viewTarget(game);
        return target != null && !game.options.hideGui && !target.isSleeping() ? target : null;
    }

    public static boolean isHoldingGun(Minecraft game) {
        var target = target(game);
        return target != null && SpectatorGunRenderer.isGun(target.getMainHandItem());
    }

    private static AbstractClientPlayer viewTarget(Minecraft game) {
        return game.options.getCameraType().isFirstPerson()
                && FairPlayClient.watchedPlayer(game) instanceof AbstractClientPlayer target ? target : null;
    }

    public static ObservedShot shotSound(Entity shooter, ResourceLocation playedSound) {
        return viewTarget(Minecraft.getInstance()) == shooter && shooter instanceof AbstractClientPlayer target
                ? SpectatorGunRenderer.shotSound(target, target.getMainHandItem(), playedSound) : null;
    }

    public record ObservedShot(ResourceLocation sound, float volume) {}

    public static void render(Minecraft game, AbstractClientPlayer target, PoseStack pose,
                              MultiBufferSource.BufferSource buffers, float partialTick, boolean drawMain, boolean drawOff) {
        VIEW.bind(target, game.getConnection());
        if (proxy == null) proxy = new RenderPlayer(game, target);
        ItemStack main = target.getMainHandItem();
        boolean holdingGun = SpectatorGunRenderer.isGun(main);
        if (!holdingGun) SpectatorGunRenderer.unequipped();
        proxy.copyRenderState(partialTick, holdingGun);
        int light = game.getEntityRenderDispatcher().getPackedLightCoords(target, partialTick);
        rendering = proxy;
        renderingBuffers = buffers;
        try {
            var hands = (SpectatorItemHandMixin) game.gameRenderer.itemInHandRenderer;
            if (holdingGun) {
                if (drawMain) {
                    buffers.endBatch();
                    var mainBuffers = game.renderBuffers().bufferSource();
                    if (mainBuffers != buffers) mainBuffers.endBatch();
                    SpectatorGunRenderer.render(target, proxy, main, pose, light, partialTick);
                }
            } else {
                if (drawMain) {
                    if (main.isEmpty()) {
                        if (!target.isInvisible()) {
                            float swing = target.swingingArm == InteractionHand.MAIN_HAND ? target.getAttackAnim(partialTick) : 0;
                            pose.pushPose();
                            try {
                                hands.cs2fairplay$renderPlayerArm(pose, buffers, light, 0, swing, target.getMainArm());
                            } finally {
                                pose.popPose();
                            }
                        }
                    } else {
                        drawItem(hands, proxy, target, InteractionHand.MAIN_HAND, main, partialTick, pose, buffers, light);
                    }
                }
                ItemStack off = target.getOffhandItem();
                if (drawOff && !off.isEmpty()) {
                    drawItem(hands, proxy, target, InteractionHand.OFF_HAND, off, partialTick, pose, buffers, light);
                }
            }
            buffers.endBatch();
        } finally {
            rendering = null;
            renderingBuffers = null;
        }
    }

    private static void drawItem(SpectatorItemHandMixin renderer, RenderPlayer proxy, AbstractClientPlayer target,
                                 InteractionHand hand,
                                 ItemStack stack, float partialTick, PoseStack pose,
                                 MultiBufferSource buffers, int light) {
        float swing = target.swingingArm == hand ? target.getAttackAnim(partialTick) : 0;
        float pitch = FairPlayClient.observedPitch(target);
        if (!Float.isFinite(pitch)) pitch = target.getViewXRot(partialTick);
        renderer.cs2fairplay$renderArmWithItem(proxy, partialTick, pitch, hand,
                swing, stack, 0, pose, buffers, light);
    }

    public static LocalPlayer armPlayer(LocalPlayer original) {
        return rendering == null ? original : rendering;
    }

    static boolean isRenderProxy(Player player) {
        return player != null && player == proxy;
    }

    public static boolean isRendering() {
        return rendering != null;
    }

    public static boolean isWatchedAttacker(Object attacker) {
        if (attacker == null) return false;
        var watched = FairPlayClient.watchedPlayer(Minecraft.getInstance());
        return watched != null && attacker == watched;
    }

    static float observedHorizontalSpeed(LocalPlayer hands) {
        return hands instanceof RenderPlayer render ? render.lastHorizontalSpeed : 0f;
    }

    public static boolean renderGunArm(HumanoidArm arm, PoseStack pose, int light) {
        if (rendering == null) return false;
        var game = Minecraft.getInstance();
        var renderer = (PlayerRenderer) game.getEntityRenderDispatcher().getRenderer(rendering);
        var buffers = renderingBuffers;
        if (arm == HumanoidArm.RIGHT) {
            renderer.renderRightHand(pose, buffers, light, rendering);
        } else {
            renderer.renderLeftHand(pose, buffers, light, rendering);
        }
        return true;
    }

    static void setScopeAim(float aim) { scopeAim = aim; }

    public static float scopeAim(float localAim) {
        return rendering != null && Float.isFinite(scopeAim) ? scopeAim : localAim;
    }

    static void beforeAction(AbstractClientPlayer target) {
        VIEW.bind(target, Minecraft.getInstance().getConnection());
    }

    static void rebind() {
        VIEW.clear();
    }

    static void reset() {
        rebind();
        ChallengeGuns.clearObservedClient();
    }

    // This player is used only for render calls. It is never ticked, added to the level,
    // used as the camera or assigned to Minecraft.player.
    private static final class RenderPlayer extends LocalPlayer {
        private final AbstractClientPlayer target;
        private int lastMotionTick = -1;
        private float observedWalkDistO;
        private float observedWalkDist;
        private double lastTrackX;
        private double lastTrackZ;
        private float lastHorizontalSpeed;

        RenderPlayer(Minecraft game, AbstractClientPlayer target) {
            super(game, target.clientLevel, game.player.connection, game.player.getStats(),
                    game.player.getRecipeBook(), false, false);
            this.target = target;
            setUUID(target.getUUID());
        }

        void copyRenderState(float partialTick, boolean holdingGun) {
            this.tickCount = target.tickCount;
            this.xo = target.xo;
            this.yo = target.yo;
            this.zo = target.zo;
            this.xOld = target.xOld;
            this.yOld = target.yOld;
            this.zOld = target.zOld;
            setPos(target.position());
            float syncedYaw = FairPlayClient.observedYaw(target);
            float syncedPitch = FairPlayClient.observedPitch(target);
            float yaw = Float.isFinite(syncedYaw) ? syncedYaw : target.getViewYRot(partialTick);
            float pitch = Float.isFinite(syncedPitch) ? syncedPitch : target.getViewXRot(partialTick);
            setYRot(yaw);
            setXRot(pitch);
            // These angles are already interpolated. Do not blend them with a different network tick.
            this.yRotO = this.yHeadRotO = this.yHeadRot = yaw;
            this.xRotO = pitch;
            this.yBobO = this.yBob = yaw;
            this.xBobO = this.xBob = pitch;
            this.walkDistO = target.walkDistO;
            this.walkDist = target.walkDist;
            this.oBob = target.oBob;
            this.bob = target.bob;
            this.yBodyRot = target.yBodyRot;
            this.yBodyRotO = target.yBodyRotO;
            // Gun arms follow the weapon bones. A second vanilla swing moves them out of the grip.
            this.swinging = !holdingGun && target.swinging;
            this.swingTime = holdingGun ? 0 : target.swingTime;
            this.swingingArm = holdingGun ? InteractionHand.MAIN_HAND : target.swingingArm;
            this.attackAnim = holdingGun ? 0f : target.attackAnim;
            this.oAttackAnim = holdingGun ? 0f : target.oAttackAnim;
            setPose(target.getPose());
            setShiftKeyDown(target.isShiftKeyDown());
            setSprinting(target.isSprinting());
            // One continuous stride per observed tick, even with multiple shader/hand passes.
            if (lastMotionTick != tickCount) {
                double dx = target.getX() - lastTrackX;
                double dz = target.getZ() - lastTrackZ;
                double moved = Math.hypot(dx, dz);
                if (lastMotionTick < 0 || tickCount != lastMotionTick + 1 || !Double.isFinite(moved) || moved > 4.0) {
                    walkAnimation.setSpeed(0);
                    ((WalkAnimationStateAccessor) (Object) walkAnimation).cs2fairplay$position(0);
                    observedWalkDistO = 0f;
                    observedWalkDist = 0f;
                    lastHorizontalSpeed = 0f;
                } else {
                    observedWalkDistO = observedWalkDist;
                    observedWalkDist += (float) Math.min(0.5, moved * 0.6);
                    lastHorizontalSpeed = (float) Math.min(1.0, moved);
                }
                lastTrackX = target.getX();
                lastTrackZ = target.getZ();
                float speed = target.onGround() ? Math.max(target.walkAnimation.speed(), lastHorizontalSpeed * 2.5f) : 0f;
                walkAnimation.update(Float.isFinite(speed) ? Math.clamp(speed, 0f, 1f) : 0f, .5f);
                lastMotionTick = tickCount;
            }
            this.walkDistO = observedWalkDistO;
            this.walkDist = observedWalkDist;
            setOnGround(target.onGround());
            setDeltaMovement(target.getDeltaMovement());
            getInventory().selected = target.getInventory().selected;
            getInventory().setItem(getInventory().selected, target.getMainHandItem());
            getInventory().setItem(Inventory.SLOT_OFFHAND, holdingGun ? ItemStack.EMPTY : target.getOffhandItem());
            AttachmentType<Object> attachment = SpectatorYsmArms.attachment();
            if (attachment != null) {
                Object state = target.getExistingDataOrNull(attachment);
                if (state != null) {
                    if (getExistingDataOrNull(attachment) != state) setData(attachment, state);
                } else if (hasData(attachment)) {
                    removeData(attachment);
                }
            }
        }

        @Override public boolean isUsingItem() { return target != null && target.isUsingItem(); }
        @Override public ItemStack getUseItem() { return target == null ? ItemStack.EMPTY : target.getUseItem(); }
        @Override public int getUseItemRemainingTicks() { return target == null ? 0 : target.getUseItemRemainingTicks(); }
        @Override public InteractionHand getUsedItemHand() {
            return target == null ? InteractionHand.MAIN_HAND : target.getUsedItemHand();
        }

        @Override public PlayerSkin getSkin() { return target.getSkin(); }
        @Override public GameProfile getGameProfile() { return target == null ? super.getGameProfile() : target.getGameProfile(); }
        @Override public HumanoidArm getMainArm() { return target == null ? super.getMainArm() : target.getMainArm(); }
        @Override public boolean isModelPartShown(PlayerModelPart part) { return target.isModelPartShown(part); }
    }
}
