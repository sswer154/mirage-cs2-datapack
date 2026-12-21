package com.sandrone.cs2fairplay;

import com.sandrone.cs2fairplay.ProneTransition.Phase;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.CustomizeGuiOverlayEvent;
import net.neoforged.neoforge.client.event.MovementInputUpdateEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

public final class ProneClient {
    private static final int HUD_TOP = 24;
    private static final int PROGRESS_WIDTH = 56;
    private static ClientPacketListener connection;
    private static LocalPlayer local;
    private static View own;
    private static View watched;
    private static long pendingUntil;
    private static long fireLockUntil;
    private static Pose forced;
    private static boolean jumpDown;
    private static boolean holdJump;
    private static boolean proneMoving;
    private static int transitionHudTop = HUD_TOP;
    /** 起身音效在起身结束前 0.35 秒播放，0 表示没有待播。 */
    private static long riseSoundAt;

    private ProneClient() {}

    static void accept(ProneWire.View packet) {
        refreshConnection();
        var phases = Phase.values();
        if (packet.phase() < 0 || packet.phase() >= phases.length) return;
        var phase = phases[packet.phase()];
        View view = phase == Phase.OFF ? null
                : new View(packet.subject(), phase, packet.remaining(), Util.getMillis(), packet.moving());
        if (packet.own()) {
            if (local == null || view != null && view.subject != local.getId()) return;
            var previous = own;
            own = view;
            if (previous == null || previous.phase != phase || !phase.transitioning()) pendingUntil = 0;
            if (phase.transitioning() && (previous == null || previous.phase != phase)) {
                ProneTaCZ.clientAimOff(local);
                if (phase == Phase.RISING) {
                    // remaining 是 tick 数：还剩 6 tick（0.3 秒）时播放
                riseSoundAt = Util.getMillis() + Math.max(0, packet.remaining() - 6) * 50L;
                } else {
                    playProneSound(false);
                }
                if (phase.blocksMovement()) local.setDeltaMovement(Vec3.ZERO);
            }
            if (phase.low()) {
                setPose(Pose.SWIMMING);
            } else if (forced != null) {
                if (local.getForcedPose() == forced) local.setForcedPose(null);
                forced = null;
                if (!local.isInWater() && previous != null && previous.phase.low()) local.setPose(Pose.STANDING);
            }
        } else {
            watched = view;
        }
    }

    private static void playProneSound(boolean up) {
        if (local == null || local.level() == null) return;
        String name = up ? "prone_up" : "prone_down";
        int variant = 1 + local.getRandom().nextInt(4);
        SoundEvent event = SoundEvent.createVariableRangeEvent(
                ResourceLocation.fromNamespaceAndPath("cs2footsteps", "step.body." + name + "." + variant));
        var kind = up ? FootstepWire.Kind.PRONE_UP : FootstepWire.Kind.PRONE_DOWN;
        Minecraft.getInstance().getSoundManager().play(
                new FootstepSound(event, 0.9f, 1f, local, local.getRandom().nextLong(), kind));
    }

    private static void setPose(Pose pose) {
        forced = pose;
        local.setForcedPose(pose);
        local.setPose(pose);
    }

    public static boolean controlled(LivingEntity player) {
        return local != null && player == local && own != null && local.getId() == own.subject
                && local.isAlive() && !local.isSpectator();
    }

    public static boolean synchronizedPose(LivingEntity player) {
        return controlled(player) || watched != null && watched.subject == player.getId()
                && Minecraft.getInstance().getCameraEntity() == player;
    }

    public static boolean low(LocalPlayer player) {
        return controlled(player) && own.phase.low();
    }

    public static boolean blocksHands(LivingEntity player) {
        return controlled(player) && (Util.getMillis() < pendingUntil
                || own.phase.blocksHands(own.phase == Phase.PRONE && moving()));
    }

    public static boolean blocksMovement(LivingEntity player) {
        return controlled(player) && (own.phase.blocksMovement() || fireLocked());
    }

    public static void fired(LivingEntity player) {
        if (controlled(player) && own.phase == Phase.PRONE) {
            fireLockUntil = Util.getMillis() + ProneTransition.FIRE_LOCK_TICKS * 50L;
        }
    }

    private static boolean fireLocked() {
        return own != null && own.phase == Phase.PRONE && Util.getMillis() < fireLockUntil;
    }

    static boolean blocksWatchedHands(LivingEntity player) {
        return watched != null && watched.subject == player.getId() && watched.phase.blocksHands(watched.moving);
    }

    private static boolean moving() {
        return own.moving || !local.onGround() || local.input.leftImpulse != 0 || local.input.forwardImpulse != 0
                || local.getDeltaMovement().horizontalDistanceSqr() > ProneMotion.EPSILON_SQUARED;
    }

    private static void updateMoving() {
        boolean moving = controlled(local) && own.phase == Phase.PRONE && moving();
        if (moving && !proneMoving) ProneTaCZ.clientAimOff(local);
        proneMoving = moving;
    }

    public static boolean blocksLocalJump(LivingEntity player) {
        return controlled(player) && (own.phase.low() || Util.getMillis() < pendingUntil || holdJump);
    }

    public static boolean requestFromKey(Player player, boolean down) {
        return local != null && local == player && request(local, down);
    }

    public static boolean request(LocalPlayer player, boolean down) {
        if (!controlled(player)) return false;
        if (own.phase.transitioning() || fireLocked() || Util.getMillis() < pendingUntil
                || down && (own.phase.low() || !player.onGround() || player.isInWater() || player.isPassenger())
                || !down && own.phase != Phase.PRONE) return true;
        if (connection != null && NetworkRegistry.hasChannel(connection, ProneWire.Request.TYPE.id())) {
            pendingUntil = Util.getMillis() + 350;
            ProneTaCZ.clientAimOff(player);
            PacketDistributor.sendToServer(new ProneWire.Request(down));
        }
        return true;
    }

    @SubscribeEvent
    public static void clientTick(ClientTickEvent.Post event) {
        refreshConnection();
        if (controlled(local) && own.phase == Phase.DOWNED
                && (local.getForcedPose() != Pose.SWIMMING || local.getPose() != Pose.SWIMMING)) {
            setPose(Pose.SWIMMING);
        }
        updateMoving();
        if (riseSoundAt > 0) {
            if (own == null || own.phase != Phase.RISING) {
                riseSoundAt = 0;
            } else if (Util.getMillis() >= riseSoundAt) {
                riseSoundAt = 0;
                playProneSound(true);
            }
        }
    }

    private static void refreshConnection() {
        var mc = Minecraft.getInstance();
        if (connection == mc.getConnection() && local == mc.player) return;
        connection = mc.getConnection();
        local = mc.player;
        own = null;
        watched = null;
        pendingUntil = 0;
        fireLockUntil = 0;
        riseSoundAt = 0;
        forced = null;
        jumpDown = false;
        holdJump = false;
        proneMoving = false;
    }

    @SubscribeEvent
    public static void movement(MovementInputUpdateEvent event) {
        if (!controlled(event.getEntity())) return;
        updateMoving();
        var input = event.getInput();
        if (blocksMovement(local)) {
            input.leftImpulse = 0;
            input.forwardImpulse = 0;
            input.up = false;
            input.down = false;
            input.left = false;
            input.right = false;
            if (fireLocked()) input.shiftKeyDown = false;
        }
        boolean held = input.jumping;
        if (!held) holdJump = false;
        if (held && own.phase == Phase.PRONE && !jumpDown && !holdJump) request(local, false);
        jumpDown = held;
        if (held && blocksLocalJump(local)) {
            holdJump = true;
            input.jumping = false;
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void resetHudPosition(RenderGuiEvent.Pre event) {
        transitionHudTop = HUD_TOP;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void reserveBossBarSpace(CustomizeGuiOverlayEvent.BossEventProgress event) {
        // The vanilla boss bar is 5 pixels high. Leave another 5 pixels below it.
        transitionHudTop = Math.max(transitionHudTop, event.getY() + 10);
    }

    @SubscribeEvent
    public static void drawTransitionHud(RenderGuiEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (!(mc.screen instanceof ChatScreen)) drawTransition(mc, event.getGuiGraphics());
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void drawTransitionOverChat(ScreenEvent.Render.Post event) {
        if (!(event.getScreen() instanceof ChatScreen)) return;
        var graphics = event.getGuiGraphics();
        var pose = graphics.pose();
        pose.pushPose();
        try {
            // Chat suggestions render at z=200. The GUI pass runs before ChatScreen.
            pose.translate(0, 0, 400);
            drawTransition(Minecraft.getInstance(), graphics);
        } finally {
            pose.popPose();
        }
    }

    private static void drawTransition(Minecraft mc, GuiGraphics graphics) {
        if (mc.options.hideGui) return;
        var camera = mc.getCameraEntity();
        var view = camera == local ? own : watched;
        if (camera == null || view == null || view.subject != camera.getId() || !view.phase.transitioning()) return;

        int duration = view.phase == Phase.RECOVERY ? ProneTransition.RECOVERY_TICKS : ProneTransition.RISING_TICKS;
        float remaining = view.remaining - (Util.getMillis() - view.received) / 50f;
        float progress = Mth.clamp(1 - remaining / duration, 0, 1);
        String label = view.phase == Phase.RECOVERY ? "趴下后摇" : "正在起身";
        int center = graphics.guiWidth() / 2;
        int top = transitionHudTop;
        int halfWidth = Math.max(PROGRESS_WIDTH, mc.font.width(label)) / 2 + 5;
        int left = center - PROGRESS_WIDTH / 2;
        graphics.fill(center - halfWidth, top, center + halfWidth, top + 19, 0xED181A20);
        graphics.drawCenteredString(mc.font, label, center, top + 3, 0xFFFFFF);
        graphics.fill(left, top + 14, left + PROGRESS_WIDTH, top + 16, 0xFF343640);
        graphics.fill(left, top + 14, left + Math.round(PROGRESS_WIDTH * progress), top + 16, 0xFFF7D478);
    }

    private record View(int subject, Phase phase, int remaining, long received, boolean moving) {}
}
