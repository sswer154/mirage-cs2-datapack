package com.sandrone.cs2fairplay;

import com.sandrone.cs2fairplay.ProneTransition.Phase;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.MovementInputUpdateEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

public final class ProneClient {
    private static ClientPacketListener connection;
    private static LocalPlayer local;
    private static View own;
    private static View watched;
    private static long pendingUntil;
    private static Pose forced;
    private static boolean jumpDown;
    private static boolean holdJump;
    private static boolean proneMoving;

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
        return controlled(player) && own.phase.blocksMovement();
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
        if (own.phase.transitioning() || Util.getMillis() < pendingUntil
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
        updateMoving();
    }

    private static void refreshConnection() {
        var mc = Minecraft.getInstance();
        if (connection == mc.getConnection() && local == mc.player) return;
        connection = mc.getConnection();
        local = mc.player;
        own = null;
        watched = null;
        pendingUntil = 0;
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
        if (own.phase.blocksMovement()) {
            input.leftImpulse = 0;
            input.forwardImpulse = 0;
            input.up = false;
            input.down = false;
            input.left = false;
            input.right = false;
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

    @SubscribeEvent
    public static void drawTransition(RenderGuiEvent.Post event) {
        var mc = Minecraft.getInstance();
        var camera = mc.getCameraEntity();
        var view = camera == local ? own : watched;
        if (camera == null || view == null || view.subject != camera.getId() || !view.phase.transitioning()) return;
        int duration = view.phase == Phase.RECOVERY ? ProneTransition.RECOVERY_TICKS : ProneTransition.RISING_TICKS;
        float remaining = Math.max(0, view.remaining - (Util.getMillis() - view.received) / 50f);
        var graphics = event.getGuiGraphics();
        int center = graphics.guiWidth() / 2;
        int y = graphics.guiHeight() - 62;
        graphics.drawCenteredString(mc.font, view.phase == Phase.RECOVERY ? "趴下后摇" : "正在起身", center, y, 0xFFFFFF);
        graphics.fill(center - 28, y + 11, center + 28, y + 13, 0xA0000000);
        graphics.fill(center - 28, y + 11, center - 28 + Math.round(56 * (1 - remaining / duration)),
                y + 13, 0xFFF7D478);
    }

    private record View(int subject, Phase phase, int remaining, long received, boolean moving) {}
}
