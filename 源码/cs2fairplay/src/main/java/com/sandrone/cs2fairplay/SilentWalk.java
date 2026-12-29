package com.sandrone.cs2fairplay;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;

/** Both the local prediction and the authoritative attribute packet use this exact modifier. */
public final class SilentWalk {
    static final double SPEED = .54;
    static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("cs2fairplay", "silent_walk");
    static final AttributeModifier MODIFIER = new AttributeModifier(ID, SPEED - 1,
            AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);

    private SilentWalk() {}

    // Holding the key through Shift must not wait for another network round trip on release.
    static boolean canHold(Player player, boolean prone) {
        return player.isAlive() && !player.isRemoved() && !player.isSpectator() && !player.isCreative()
                && !player.isPassenger() && !player.getAbilities().flying && canHold(player.getPose(), prone);
    }

    static boolean canHold(Pose pose, boolean prone) {
        return !prone && (pose == Pose.STANDING || pose == Pose.CROUCHING);
    }

    static boolean standing(Pose pose, boolean shift) {
        return pose == Pose.STANDING && !shift;
    }

    public static boolean active(Player player) {
        return active((net.minecraft.world.entity.LivingEntity) player);
    }

    // Training bots are represented by Vindicators on the client. The server syncs the transient modifier.
    public static boolean active(net.minecraft.world.entity.LivingEntity source) {
        var speed = source.getAttribute(Attributes.MOVEMENT_SPEED);
        return speed != null && speed.hasModifier(ID);
    }

    static void apply(Player player, boolean enabled) {
        var speed = player.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed == null) return;
        if (enabled && player.isSprinting()) player.setSprinting(false);
        applySpeed(speed, enabled);
    }

    static void applySpeed(AttributeInstance speed, boolean enabled) {
        if (enabled) {
            if (!speed.hasModifier(ID)) speed.addTransientModifier(MODIFIER);
        } else if (speed.hasModifier(ID)) {
            speed.removeModifier(ID);
        }
    }
}
