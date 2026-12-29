package com.sandrone.cs2ai;

import java.lang.reflect.Method;
import java.util.function.Consumer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.monster.Vindicator;
import net.minecraft.world.phys.Vec3;

/** Mirrors ClientFootsteps movement gates without depending on a client installation. */
final class BotSteps {
    // The server attribute is the authoritative state, even when FairPlay is an optional dependency.
    private static final net.minecraft.resources.ResourceLocation SILENT_WALK =
            net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("cs2fairplay", "silent_walk");

    static final double FLANK_SPEED = .54;
    private static final net.minecraft.world.entity.ai.attributes.AttributeModifier FLANK =
            new net.minecraft.world.entity.ai.attributes.AttributeModifier(SILENT_WALK, FLANK_SPEED - 1,
                    net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);

    static void flank(TrainingBot bot, boolean quiet) {
        var speed = bot.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED);
        if (speed == null) return;
        if (quiet && !speed.hasModifier(SILENT_WALK)) speed.addTransientModifier(FLANK);
        if (!quiet && speed.hasModifier(SILENT_WALK)) speed.removeModifier(SILENT_WALK);
    }

    static boolean silent(LivingEntity source) {
        if (!(source instanceof TrainingBot) && (!(source instanceof net.minecraft.server.level.ServerPlayer player)
                || player.isShiftKeyDown())) return false;
        var speed = source.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED);
        return speed != null && speed.hasModifier(SILENT_WALK);
    }

    enum Action {
        SNEAK(4), WALK(20), RUN(20), SPRINT(26), JUMP(12), LANDING(22),
        PRONE(12), PRONE_DOWN(12), PRONE_UP(12);
        final int fallback;
        Action(int fallback) { this.fallback = fallback; }

        int range() {
            if (lookup != null) {
                try {
                    return (int) lookup.invoke(null, name());
                } catch (ReflectiveOperationException failure) {
                    lookup = null;
                    fallbackNotice();
                }
            }
            return fallback;
        }

        Cs2Ai.NoiseKind kind() {
            return switch (this) {
                case JUMP, LANDING, PRONE_DOWN, PRONE_UP -> Cs2Ai.NoiseKind.STEP_ACTION;
                default -> Cs2Ai.NoiseKind.STEP;
            };
        }
    }

    private static Method lookup = serverLookup();
    private static final Method ELIGIBILITY = sourceLookup();
    private static boolean policyWarning;

    private static Method sourceLookup() {
        try {
            return Class.forName("com.sandrone.cs2fairplay.ServerFootsteps")
                    .getMethod("stepSource", net.minecraft.world.entity.Entity.class);
        } catch (ReflectiveOperationException unavailable) {
            if (lookup != null) com.mojang.logging.LogUtils.getLogger().warn("FairPlay stepSource unavailable, using match eligibility");
            return null;
        }
    }

    static boolean eligible(LivingEntity source) {
        if (!source.isAlive() || source.isRemoved() || source.isSilent() || source.isSpectator()) return false;
        if (ELIGIBILITY != null) {
            try {
                return (boolean) ELIGIBILITY.invoke(null, source);
            } catch (ReflectiveOperationException failure) {
                if (!policyWarning) {
                    policyWarning = true;
                    com.mojang.logging.LogUtils.getLogger().warn("FairPlay stepSource failed, skipping unverified source", failure);
                }
                return false;
            }
        }
        return source instanceof net.minecraft.server.level.ServerPlayer player
                ? Cs2Ai.audiblePlayer(player, player.serverLevel())
                : source instanceof TrainingBot && !source.getTags().contains("cs2_editor_bot");
    }

    private static Method serverLookup() {
        try {
            return Class.forName("com.sandrone.cs2fairplay.FootstepWire").getMethod("serverDistance", String.class);
        } catch (ReflectiveOperationException unavailable) {
            fallbackNotice();
            return null;
        }
    }

    private static void fallbackNotice() {
        com.mojang.logging.LogUtils.getLogger().warn("FairPlay serverDistance unavailable, using FootstepWire default ranges");
    }

    final LivingEntity entity;
    final net.minecraft.world.level.Level level;
    private Vec3 last;
    private boolean grounded, prone, moving;
    private int jitter;
    private double groundY, peak, fall;
    private int jump = -10, landing = -3, pose, steps;

    BotSteps(LivingEntity entity) {
        this.entity = entity;
        level = entity.level();
    }

    void sample(int now, Consumer<Action> emit) {
        Vec3 pos = entity.position();
        boolean ground = entity.onGround();
        boolean crawling = entity.getPose() == Pose.SWIMMING && !entity.isInWater();
        if (last == null || last.distanceToSqr(pos) >= 2.25) {
            grounded = ground;
            groundY = ground ? pos.y : Double.NaN;
            peak = pos.y;
            fall = steps = 0;
            moving = false;
            prone = crawling;
            pose = now;
            last = pos;
            return;
        }
        if (!ground) {
            if (grounded && pos.y - last.y > .15 && now - jump > 8) {
                jump = now;
                emit.accept(Action.JUMP);
            }
            peak = Math.max(grounded ? last.y : peak, pos.y);
            fall = Math.max(fall, entity.fallDistance);
        } else {
            if (!grounded && (Math.max(fall, peak - pos.y) > .7 || pos.y > groundY + .4)) {
                landing = now;
                emit.accept(Action.LANDING);
            }
            fall = 0;
            groundY = pos.y;
        }
        if (prone != crawling && now - pose >= 4) {
            prone = crawling;
            pose = now;
            if (ground && !entity.isInWater()) emit.accept(prone ? Action.PRONE_DOWN : Action.PRONE_UP);
        }
        double moved = pos.subtract(last).horizontalDistance();
        last = pos;
        grounded = ground;
        if (!ground || moved <= .03 || moved >= 1.5 || !crawling && silent(entity)) {
            steps = 0;
            moving = false;
            return;
        }
        Action action = crawling ? Action.PRONE : entity.isShiftKeyDown() ? Action.SNEAK
                : entity.isSprinting() ? Action.SPRINT : entity instanceof Vindicator && moved < .14 ? Action.WALK : Action.RUN;
        int interval = switch (action) {
            case PRONE -> 14;
            case SNEAK -> 18;
            case SPRINT -> 6;
            case WALK -> 11;
            default -> 8;
        };
        var feet = entity.blockPosition();
        if (!level.getFluidState(feet).isEmpty() || !level.getFluidState(feet.above()).isEmpty())
            interval = Math.round(interval * 1.6f);
        if (!moving && now - landing > 2) emit.accept(action);
        moving = true;
        if (++steps >= interval + jitter) {
            steps = 0;
            // Match the cadence distribution without advancing the entity's gameplay RNG.
            jitter = (entity instanceof TrainingBot bot ? bot.brain.stepJitter()
                    : java.util.concurrent.ThreadLocalRandom.current().nextInt(4)) == 0 ? 1 : 0;
            emit.accept(action);
        }
    }
}
