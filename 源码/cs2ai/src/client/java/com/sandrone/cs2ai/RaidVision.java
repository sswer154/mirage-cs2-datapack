package com.sandrone.cs2ai;

import org.joml.Vector3f;
import org.lwjgl.glfw.GLFW;

/** Round membership and equipment permission have different lifetimes. */
public final class RaidVision {
    private boolean playing, permitted, enabled;
    private RaidVisionWire.View observed = RaidVisionWire.View.OFF;
    private int observedAt;

    void playing(boolean active) {
        playing = active;
        permitted = enabled = false;
        observed = RaidVisionWire.View.OFF;
    }

    boolean playing() { return playing; }

    // Consume vanilla 1.21.1 debug chords before they can fire a normal binding
    // such as N (vote), Q (drop), T (chat) or the first three hotbar slots.
    public static boolean debugChord(int key) {
        return switch (key) {
            case GLFW.GLFW_KEY_1, GLFW.GLFW_KEY_2, GLFW.GLFW_KEY_3,
                 GLFW.GLFW_KEY_A, GLFW.GLFW_KEY_B, GLFW.GLFW_KEY_C, GLFW.GLFW_KEY_D,
                 GLFW.GLFW_KEY_G, GLFW.GLFW_KEY_H, GLFW.GLFW_KEY_I, GLFW.GLFW_KEY_L,
                 GLFW.GLFW_KEY_N, GLFW.GLFW_KEY_P, GLFW.GLFW_KEY_Q, GLFW.GLFW_KEY_S,
                 GLFW.GLFW_KEY_T, GLFW.GLFW_KEY_F4, GLFW.GLFW_KEY_ESCAPE -> true;
            default -> false;
        };
    }

    void permit(boolean allow) {
        permitted = playing && allow;
        if (!permitted) enabled = false;
    }

    boolean available() { return playing && permitted; }

    void perspective(boolean ownView) {
        if (!ownView) enabled = false;
    }

    boolean enabled(boolean ownView) { return available() && ownView && enabled; }

    void observe(RaidVisionWire.View target, int tick) {
        observed = target;
        observedAt = tick;
    }

    boolean observed(boolean firstPersonSpectator, int entity, java.util.UUID player, int tick) {
        int age = tick - observedAt;
        return firstPersonSpectator && observed.entity() != -1 && observed.entity() == entity
                && observed.player().equals(player) && age >= 0 && age < 100;
    }

    void toggle(boolean ownView) {
        if (available() && ownView) enabled = !enabled;
    }

    // Smoothly raise dark values with a slight green cast. Bright light, including flashes,
    // is not dimmed. Light levels, entity glow and the user's gamma option are never changed.
    public static Vector3f lift(Vector3f rgb) {
        float dark = Math.clamp(1f - Math.max(rgb.x, Math.max(rgb.y, rgb.z)) / .65f, 0, 1);
        float amount = dark * dark;
        return rgb.add(.135f * amount, .205f * amount, .145f * amount);
    }

    static float shade(float shade, boolean enabled) {
        return enabled && shade > 0 ? shade * .68f : shade;
    }
}
