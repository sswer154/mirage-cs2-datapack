package com.sandrone.cs2fairplay;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;

final class SilentWalkRegression {
    private static void check(boolean condition, String what) {
        if (!condition) throw new AssertionError("silent walk: " + what);
    }

    private static <T> void roundTrip(StreamCodec<ByteBuf, T> codec, T value) {
        var buffer = Unpooled.buffer();
        try {
            codec.encode(buffer, value);
            check(value.equals(codec.decode(buffer)) && !buffer.isReadable(), "payload round trip");
        } finally {
            buffer.release();
        }
    }

    // Runs after the registry bootstrap in ChallengeInventoryRegression.
    static void verify() {
        var speed = new AttributeInstance(Attributes.MOVEMENT_SPEED, ignored -> {});
        speed.setBaseValue(.1);
        check(SilentWalk.standing(Pose.STANDING, false), "standing");
        check(!SilentWalk.standing(Pose.STANDING, true), "shift before pose changes");
        check(SilentWalk.canHold(Pose.CROUCHING, false) && !SilentWalk.standing(Pose.CROUCHING, false),
                "keep intent but suppress speed until Shift release and standing pose");
        for (var pose : Pose.values()) {
            check(!SilentWalk.canHold(pose, true), "prone transition " + pose);
            check(SilentWalk.canHold(pose, false) == (pose == Pose.STANDING || pose == Pose.CROUCHING),
                    "holding " + pose);
            if (pose != Pose.STANDING) check(!SilentWalk.standing(pose, false), "reject speed " + pose);
        }
        SilentWalk.applySpeed(speed, true);
        SilentWalk.applySpeed(speed, true);
        check(Math.abs(speed.getValue() - .054) < 1e-9 && speed.getModifiers().size() == 1, "single prediction");
        check(!speed.save().contains("modifiers"), "transient only");
        speed.addTransientModifier(new AttributeModifier(ResourceLocation.parse("test:other"), .1,
                AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
        check(Math.abs(speed.getValue() - .0594) < 1e-9, "external speed preserved");
        SilentWalk.applySpeed(speed, false);
        SilentWalk.applySpeed(speed, false);
        check(Math.abs(speed.getValue() - .11) < 1e-9 && !speed.hasModifier(SilentWalk.ID), "clean removal");

        for (var kind : FootstepWire.Kind.values()) {
            boolean quiet = switch (kind) {
                case WALK, RUN, SPRINT -> true;
                case SNEAK, JUMP, LANDING, PRONE, PRONE_DOWN, PRONE_UP -> false;
            };
            check(kind.mutedBySilentWalk() == quiet, "audio " + kind);
        }
        check(FootstepWire.Kind.SNEAK.defaultDistance == 4 && FootstepWire.Kind.JUMP.defaultDistance == 12
                && FootstepWire.Kind.LANDING.defaultDistance == 22 && FootstepWire.Kind.PRONE_DOWN.defaultDistance == 12
                && FootstepWire.Kind.PRONE_UP.defaultDistance == 12, "audible actions");
        var dim = ResourceLocation.parse("minecraft:overworld");
        for (boolean held : List.of(true, false)) {
            roundTrip(SilentWalkWire.Request.CODEC, new SilentWalkWire.Request(held));
            for (boolean raid : List.of(true, false)) {
                var ids = new ArrayList<>(List.of(7, 158, 10813));
                var view = new SilentWalkWire.View(dim, 7, held, raid, ids);
                ids.clear();
                check(view.mutes(158, false) && !view.mutes(158, true) && view.mutes(158, false)
                        && !view.mutes(37, false), "crouch and stand within the same observer snapshot");
                check(view.holding().size() == 3 && view.matches(dim, 7) && !view.matches(dim, 8)
                        && !view.matches(ResourceLocation.parse("minecraft:the_end"), 7), "scoped immutable view");
                roundTrip(SilentWalkWire.View.CODEC, view);
            }
        }
        roundTrip(SilentWalkWire.View.CODEC, new SilentWalkWire.View(dim, 7, false, false, List.of()));
        System.out.println("Silent walk regression passed");
    }
}
