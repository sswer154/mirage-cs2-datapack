package com.sandrone.cs2footsteps;

import com.sandrone.cs2fairplay.FootstepSound;
import com.sandrone.cs2fairplay.FootstepWire;
import com.sandrone.cs2fairplay.FootstepWire.Kind;
import com.sandrone.cs2fairplay.SilentWalkClient;
import com.sandrone.cs2footsteps.audio.Acoustics;
import com.sandrone.cs2footsteps.audio.AudioPriority;
import com.sandrone.cs2footsteps.audio.Pipeline;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.monster.Vindicator;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.ArrayList;
import java.util.Comparator;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import java.util.Map;

/** Detects and plays footsteps using the movement already visible to this client. */
public final class ClientFootsteps {
    private ClientFootsteps() {
    }

    static final class State {
        Vec3 last = null;
        double speed;
        int poseChangedAt = -100;
        boolean wasOnGround = true;
        double airFall = 0.0;
        double lastGroundY = Double.NaN;
        double peakY;
        int lastPlayedTick = -100;
        int lastJumpTick = -100;
        int lastGroundTick = -100;
        final Map<String, Integer> lastVariant = new HashMap<>();
        int jitterTicks;
        boolean wasProne;
        int stepTicks;
        boolean moving;
        int lastLandingTick = -100;
        int lastObservedTick = -100;

        boolean takeoff(int now, double y, boolean remotePlayer) {
            // A remote player's first 0.42-block rise may arrive as three 0.14-block frames.
            int elapsed = now - lastGroundTick;
            if (elapsed <= 0 || elapsed > (remotePlayer ? 3 : 1) || now - lastJumpTick <= 8
                    || !(y - lastGroundY > .15)) return false;
            lastJumpTick = now;
            return true;
        }
    }

    private static final Map<LivingEntity, State> STATES = new HashMap<>();
    private static ClientLevel lastLevel;
    private static LocalPlayer lastLocalPlayer;

    private static final Map<String, Integer> VARIANTS = Map.ofEntries(
            Map.entry("dirt.jump", 2),
            Map.entry("dirt.landing", 2),
            Map.entry("dirt.prone", 4),
            Map.entry("dirt.run", 4),
            Map.entry("dirt.sneak", 4),
            Map.entry("dirt.sprint", 4),
            Map.entry("dirt.walk", 4),
            Map.entry("dry_leaves.jump", 2),
            Map.entry("dry_leaves.landing", 2),
            Map.entry("dry_leaves.prone", 4),
            Map.entry("dry_leaves.run", 4),
            Map.entry("dry_leaves.sneak", 4),
            Map.entry("dry_leaves.sprint", 4),
            Map.entry("dry_leaves.walk", 4),
            Map.entry("fabric.jump", 2),
            Map.entry("fabric.landing", 2),
            Map.entry("fabric.prone", 4),
            Map.entry("fabric.run", 4),
            Map.entry("fabric.sneak", 4),
            Map.entry("fabric.sprint", 4),
            Map.entry("fabric.walk", 4),
            Map.entry("glass.jump", 2),
            Map.entry("glass.landing", 2),
            Map.entry("glass.prone", 4),
            Map.entry("glass.run", 4),
            Map.entry("glass.sneak", 4),
            Map.entry("glass.sprint", 4),
            Map.entry("glass.walk", 4),
            Map.entry("grass.jump", 2),
            Map.entry("grass.landing", 2),
            Map.entry("grass.prone", 4),
            Map.entry("grass.run", 4),
            Map.entry("grass.sneak", 4),
            Map.entry("grass.sprint", 4),
            Map.entry("grass.walk", 4),
            Map.entry("grasslow.jump", 2),
            Map.entry("grasslow.landing", 2),
            Map.entry("grasslow.prone", 4),
            Map.entry("grasslow.run", 4),
            Map.entry("grasslow.sneak", 4),
            Map.entry("grasslow.sprint", 4),
            Map.entry("grasslow.walk", 4),
            Map.entry("gravel.jump", 2),
            Map.entry("gravel.landing", 2),
            Map.entry("gravel.prone", 4),
            Map.entry("gravel.run", 4),
            Map.entry("gravel.sneak", 4),
            Map.entry("gravel.sprint", 4),
            Map.entry("gravel.walk", 4),
            Map.entry("metal.jump", 1),
            Map.entry("metal.landing", 1),
            Map.entry("metal.prone", 4),
            Map.entry("metal.run", 4),
            Map.entry("metal.sneak", 4),
            Map.entry("metal.sprint", 4),
            Map.entry("metal.walk", 4),
            Map.entry("metal2.jump", 1),
            Map.entry("metal2.landing", 1),
            Map.entry("metal2.prone", 1),
            Map.entry("metal2.run", 1),
            Map.entry("metal2.sneak", 1),
            Map.entry("metal2.sprint", 1),
            Map.entry("metal2.walk", 1),
            Map.entry("metal3.jump", 1),
            Map.entry("metal3.landing", 1),
            Map.entry("metal3.prone", 1),
            Map.entry("metal3.run", 1),
            Map.entry("metal3.sneak", 1),
            Map.entry("metal3.sprint", 1),
            Map.entry("metal3.walk", 1),
            Map.entry("metal_thin.jump", 2),
            Map.entry("metal_thin.landing", 2),
            Map.entry("metal_thin.prone", 4),
            Map.entry("metal_thin.run", 4),
            Map.entry("metal_thin.sneak", 4),
            Map.entry("metal_thin.sprint", 4),
            Map.entry("metal_thin.walk", 4),
            Map.entry("mud.jump", 2),
            Map.entry("mud.landing", 2),
            Map.entry("mud.prone", 4),
            Map.entry("mud.run", 4),
            Map.entry("mud.sneak", 4),
            Map.entry("mud.sprint", 4),
            Map.entry("mud.walk", 4),
            Map.entry("sand.jump", 2),
            Map.entry("sand.landing", 2),
            Map.entry("sand.prone", 4),
            Map.entry("sand.run", 4),
            Map.entry("sand.sneak", 4),
            Map.entry("sand.sprint", 4),
            Map.entry("sand.walk", 4),
            Map.entry("snow.jump", 2),
            Map.entry("snow.landing", 2),
            Map.entry("snow.prone", 4),
            Map.entry("snow.run", 4),
            Map.entry("snow.sneak", 4),
            Map.entry("snow.sprint", 4),
            Map.entry("snow.walk", 4),
            Map.entry("stone.jump", 2),
            Map.entry("stone.landing", 2),
            Map.entry("stone.prone", 4),
            Map.entry("stone.run", 4),
            Map.entry("stone.sneak", 4),
            Map.entry("stone.sprint", 4),
            Map.entry("stone.walk", 4),
            Map.entry("water.jump", 2),
            Map.entry("water.landing", 2),
            Map.entry("water.prone", 4),
            Map.entry("water.run", 4),
            Map.entry("water.sneak", 4),
            Map.entry("water.sprint", 4),
            Map.entry("water.walk", 4),
            Map.entry("whole_glass.jump", 2),
            Map.entry("whole_glass.landing", 2),
            Map.entry("whole_glass.prone", 4),
            Map.entry("whole_glass.run", 4),
            Map.entry("whole_glass.sneak", 4),
            Map.entry("whole_glass.sprint", 4),
            Map.entry("whole_glass.walk", 4),
            Map.entry("wood.jump", 2),
            Map.entry("wood.landing", 2),
            Map.entry("wood.prone", 4),
            Map.entry("wood.run", 4),
            Map.entry("wood.sneak", 4),
            Map.entry("wood.sprint", 4),
            Map.entry("wood.walk", 4),
            Map.entry("wood_thin.jump", 2),
            Map.entry("wood_thin.landing", 2),
            Map.entry("wood_thin.prone", 4),
            Map.entry("wood_thin.run", 4),
            Map.entry("wood_thin.sneak", 4),
            Map.entry("wood_thin.sprint", 4),
            Map.entry("wood_thin.walk", 4)
    );


    private static final ArrayList<Voice> playing = new ArrayList<>();
    private static final ArrayList<Voice> pending = new ArrayList<>();

    private record Voice(FootstepSound sound, LivingEntity player, double priority, int start, Kind kind,
                         ResourceLocation clip, Vec3 origin, float gain, float pitch, Pipeline.Ticket ticket)
            implements AudioPriority.Step {
        boolean muted() {
            return kind.mutedBySilentWalk() && SilentWalkClient.silent(player);
        }

        void stop() {
            if (ticket != null) ticket.stop();
            else Minecraft.getInstance().getSoundManager().stop(sound);
        }

        Voice vanilla(int now) {
            Minecraft.getInstance().getSoundManager().play(sound);
            return new Voice(sound, player, priority, now, kind, clip, origin, gain, pitch, null);
        }

        Voice start(ClientLevel level, int now) {
            var camera = Minecraft.getInstance().gameRenderer.getMainCamera();
            var pipeline = Pipeline.get();
            if (camera.isInitialized() && pipeline.available() && pipeline.playStep(sound.getLocation(), clip, origin,
                    priority >= AudioPriority.LOCAL, gain, pitch, Acoustics.mix(level, camera, origin), priority, ticket)) {
                return this;
            }
            return vanilla(now);
        }
    }

    // sounds.json defines attenuation independently of the playback gain.
    private static final float GAIN_JUMP = 0.75f;

    public static boolean replacesFootsteps(Player player) {
        return replacesFootsteps((LivingEntity) player);
    }

    public static boolean replacesFootsteps(LivingEntity entity) {
        return entity != null && entity.level().isClientSide() && !entity.isRemoved()
                && entity.isAlive() && !entity.isSilent() && !entity.isSpectator()
                && (!(entity instanceof Zombie enemy) || !enemy.isNoAi() && !enemy.isInvisible())
                && FootstepWire.permits(entity.level().dimension().location(), entity.getId());
    }

    static void tick() {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        LocalPlayer localPlayer = mc.player;
        if (lastLevel != level || lastLocalPlayer != localPlayer) {
            STATES.clear();
            playing.forEach(Voice::stop);
            playing.clear();
            pending.clear();
            lastLevel = level;
            lastLocalPlayer = localPlayer;
        }
        if (level == null || localPlayer == null || mc.isPaused()) {
            return;
        }
        var players = level.players();
        STATES.keySet().removeIf(entity -> entity.isRemoved() || entity.level() != level
                || entity instanceof Player player && !players.contains(player)
                || !(entity instanceof Player) && !replacesFootsteps(entity));
        int now = localPlayer.tickCount;
        var manager = mc.getSoundManager();
        for (int i = playing.size() - 1; i >= 0; --i) {
            var voice = playing.get(i);
            if (!replacesFootsteps(voice.player()) || voice.muted()) {
                voice.stop();
                playing.remove(i);
            } else if (voice.ticket != null) {
                if (voice.ticket.finished()) playing.remove(i);
                else if (voice.ticket.failed()) playing.set(i, voice.vanilla(now));
            } else if (now - voice.start() > 2 && !manager.isActive(voice.sound())) {
                playing.remove(i);
            }
        }
        for (Player p : players) {
            if (!replacesFootsteps(p)) {
                STATES.remove(p);
                continue;
            }
            step(p, level, now);
        }
        var camera = mc.getCameraEntity();
        if (camera != null) {
            int range = java.util.Arrays.stream(Kind.values()).mapToInt(FootstepWire::localDistance).max().orElse(0);
            for (var bot : level.getEntitiesOfClass(Vindicator.class, camera.getBoundingBox().inflate(range + 2),
                    ClientFootsteps::replacesFootsteps)) {
                step(bot, level, now);
            }
            for (var enemy : level.getEntitiesOfClass(Zombie.class, camera.getBoundingBox().inflate(range + 2),
                    ClientFootsteps::replacesFootsteps)) {
                step(enemy, level, now);
            }
        }
        pending.sort(Comparator.comparingDouble(Voice::priority).reversed());
        for (var voice : pending) {
            if (voice.player().level() != level || !replacesFootsteps(voice.player()) || voice.muted()) continue;
            int slot = AudioPriority.remoteSlot(playing, voice);
            if (slot == AudioPriority.REJECT) continue;
            if (slot >= 0) playing.remove(slot).stop();
            // Reserve a single slot across decode, playback and pre-start fallback.
            playing.add(voice.start(level, now));
        }
        pending.clear();
    }

    private static void step(LivingEntity p, ClientLevel level, int now) {
        State st = STATES.computeIfAbsent(p, k -> new State());
        Vec3 pos = p.position();
        boolean onGround = p.onGround();
        boolean prone = p.getPose() == Pose.SWIMMING && !p.isInWater();

        boolean skipped = now - st.lastObservedTick > 1;
        st.lastObservedTick = now;
        if (st.last == null || skipped || st.last.distanceToSqr(pos) >= 2.25) {
            st.last = pos;
            st.speed = 0;
            st.wasProne = prone;
            st.stepTicks = 0;
            st.moving = false;
            st.poseChangedAt = now;
            st.airFall = 0;
            st.wasOnGround = onGround;
            st.lastGroundTick = onGround ? now : now - 4;
            st.lastGroundY = pos.y;
            st.peakY = pos.y;
            return;
        }

        if (!onGround && st.takeoff(now, pos.y, p instanceof Player && !(p instanceof LocalPlayer))) {
            play(p, level, st, "jump", GAIN_JUMP, 0.02, false);
        }
        if (!onGround) {
            st.peakY = st.wasOnGround ? Math.max(st.lastGroundY, pos.y) : Math.max(st.peakY, pos.y);
            st.airFall = Math.max(st.airFall, p.fallDistance);
            st.speed *= .8;
        } else if (!st.wasOnGround) {
            boolean steppedUp = !Double.isNaN(st.lastGroundY) && pos.y > st.lastGroundY + 0.4;
            if (Math.max(st.airFall, st.peakY - pos.y) > 0.7 || steppedUp) {
                st.lastLandingTick = now;
                play(p, level, st, "landing", 1.0f, 0.0, false);
            }
            st.airFall = 0.0;
        }
        if (onGround) {
            st.lastGroundTick = now;
            st.lastGroundY = pos.y;
        }

        double dx = pos.x - st.last.x;
        double dz = pos.z - st.last.z;
        double moved = Math.sqrt(dx * dx + dz * dz);
        String state;
        int interval;
        st.speed = Mth.lerp(.35, st.speed, moved);
        if (prone != st.wasProne && now - st.poseChangedAt >= 4) {
            st.wasProne = prone;
            st.poseChangedAt = now;
            if (onGround && !p.isInWater()) play(p, level, st, prone ? "prone_down" : "prone_up", .8f, 0, false);
        }
        if (prone) {
            state = "prone";
            interval = 14;
        } else if (p.isShiftKeyDown()) {
            state = "sneak";
            interval = 18;
        } else if (p.isSprinting()) {
            state = "sprint";
            interval = 6;
        } else if ((p instanceof Vindicator || p instanceof Zombie) && moved < .14) {
            state = "walk";
            interval = 11;
        } else {
            state = "run";
            interval = 8;
        }
        // 步频按 tick 计时，不受速度效果影响；水中放慢
        if (isWaterAt(level, p)) interval = Math.round(interval * 1.6f);
        // Keep sampling the ground and pose transitions above, including the first tick of a jump.
        boolean moving = onGround && moved > 0.03 && moved < 1.5
                && (prone || p.isShiftKeyDown() || !SilentWalkClient.silent(p));
        if (!moving) {
            st.stepTicks = 0;
            st.moving = false;
        } else {
            // Network interpolation of slower mobs can insert a still frame between updates.
            boolean restart = !(p instanceof Zombie) || now - st.lastPlayedTick >= interval;
            if (!st.moving && restart && now - st.lastLandingTick > 2) {
                st.moving = true;
                st.stepTicks = 0;
                st.lastPlayedTick = now;
                play(p, level, st, state, movingGain(state, Math.max(st.speed, moved * .75)), .03, true);
            } else if (!st.moving) {
                st.moving = true;
                st.stepTicks = 0;
            }
            st.stepTicks++;
            if (st.stepTicks >= interval + st.jitterTicks && now - st.lastPlayedTick >= 1) {
                st.stepTicks = 0;
                st.lastPlayedTick = now;
                st.jitterTicks = level.getRandom().nextInt(4) == 0 ? 1 : 0;
                play(p, level, st, state, movingGain(state, st.speed), .03, false);
            }
        }
        st.last = pos;
        st.wasOnGround = onGround;
    }

    // sounds.json reuses walk clips for sneaking. Only the event, gain and distance differ.
    private static String sampleState(String state) {
        return state.equals("sneak") ? "walk" : state;
    }

    static int variantCount(String material, String state) {
        return Math.max(1, VARIANTS.getOrDefault(material + "." + sampleState(state), 4));
    }

    static String clipPath(String material, String state, int variant) {
        String stem = state.startsWith("prone_") ? "body_" + state : material + "_" + sampleState(state);
        return "sounds/step/" + stem + "_" + variant + ".ogg";
    }

    private static void play(LivingEntity p, ClientLevel level, State st, String state,
                             float gain, double pitchJitter, boolean firstStep) {
        Kind kind = switch (state) {
            case "sneak" -> Kind.SNEAK;
            case "run" -> Kind.RUN;
            case "sprint" -> Kind.SPRINT;
            case "jump" -> Kind.JUMP;
            case "landing" -> Kind.LANDING;
            case "prone" -> Kind.PRONE;
            case "prone_down" -> Kind.PRONE_DOWN;
            case "prone_up" -> Kind.PRONE_UP;
            default -> Kind.WALK;
        };
        MatInfo mat = kind == Kind.PRONE_DOWN || kind == Kind.PRONE_UP
                ? new MatInfo("body", 1f, 1f) : materialOf(level, p.getOnPos());
        if ("prone".equals(state) && !VARIANTS.containsKey(mat.id + ".prone")) {
            state = "walk";
            gain *= 0.45f;
        } else if ("prone".equals(state)) {
            gain *= 0.9f;
        }
        String variantKey = mat.id + "." + state;
        int variants = variantCount(mat.id, state);
        // Cadence identifies the step. Clip numbering carries no left/right information.
        int previous = st.lastVariant.getOrDefault(variantKey, 0);
        int variant = 1 + level.getRandom().nextInt(previous > 0 && variants > 1 ? variants - 1 : variants);
        if (previous > 0 && variants > 1 && variant >= previous) variant++;
        st.lastVariant.put(variantKey, variant);
        String id = "step." + mat.id + "." + state + "." + variant;
        SoundEvent sound = SoundEvent.createVariableRangeEvent(
                ResourceLocation.fromNamespaceAndPath(Cs2Footsteps.MODID, id));
        float pitch = (float) (1.0 + (level.getRandom().nextDouble() - 0.5) * pitchJitter)
                * mat.pitchMul * (firstStep ? 1.03f : 1.0f);
        float finalGain = gain * mat.gainMul * com.sandrone.cs2footsteps.audio.SpeedVolume.materialGain(mat.id)
                * (firstStep ? 1.05f : 1.0f)
                * (float) (0.985 + level.getRandom().nextDouble() * 0.03);
        var mc = Minecraft.getInstance();
        var camera = mc.gameRenderer.getMainCamera();
        boolean ownStep = mc.getCameraEntity() == p;
        Vec3 origin = p.position().add(0, .12, 0);
        double distance = camera.isInitialized() ? camera.getPosition().distanceTo(origin) : 0;
        int range = FootstepWire.localDistance(kind);
        if (!ownStep && distance >= range) return;
        double priority = AudioPriority.footstep(ownStep, p instanceof Player,
                ownStep ? 0 : finalGain * (1 - distance / range));
        float vanillaGain = finalGain;
        if (!ownStep && camera.isInitialized()) {
            vanillaGain *= occlusion(level, p, camera.getPosition(), origin);
            vanillaGain *= (float)com.sandrone.cs2footsteps.audio.OcclusionModel.heightVolume(p.getY() - camera.getPosition().y);
        }
        double ratio = ownStep ? 0 : Math.clamp(distance / range, 0, 1);
        float heard = ownStep ? finalGain : (float)(finalGain * (1 - ratio * ratio)
                * com.sandrone.cs2footsteps.audio.OcclusionModel.heightVolume(p.getY() - camera.getPosition().y));
        var clip = ResourceLocation.fromNamespaceAndPath(Cs2Footsteps.MODID, clipPath(mat.id, state, variant));
        pending.add(new Voice(new FootstepSound(sound, Mth.clamp(vanillaGain, .06f, 1f), pitch,
                p, level.getRandom().nextLong(), kind), p, priority, mc.player.tickCount, kind,
                clip, origin, Mth.clamp(heard, 0, 1), pitch, new Pipeline.Ticket()));
    }

    private static float movingGain(String state, double speed) {
        double reference = switch (state) {
            case "sneak" -> .075;
            case "prone" -> .065;
            case "sprint" -> .28;
            default -> .21;
        };
        float scale = switch (state) {
            case "sneak" -> .62f;
            case "prone" -> .67f;
            case "sprint" -> .97f;
            default -> .88f;
        };
        return scale * (float) Mth.lerp(Mth.clamp(speed / reference, 0, 1), .4, 1);
    }

    private static float occlusion(ClientLevel level, LivingEntity source, Vec3 ear, Vec3 step) {
        if (!level.hasChunkAt(BlockPos.containing(ear)) || !level.hasChunkAt(source.blockPosition())) return 1f;
        int walls = solidWall(level, source, ear, step) ? 1 : 0;
        if (solidWall(level, source, ear, step.add(0, .85, 0))) walls++;
        return walls == 2 ? .48f : walls == 1 ? .8f : 1f;
    }

    private static boolean solidWall(ClientLevel level, LivingEntity source, Vec3 ear, Vec3 step) {
        var hit = level.clip(new ClipContext(ear, step, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, source));
        return hit.getType() == HitResult.Type.BLOCK && hit.getLocation().distanceToSqr(step) > .05
                && level.getBlockState(hit.getBlockPos()).isSolidRender(level, hit.getBlockPos());
    }

    private record MatInfo(String id, float pitchMul, float gainMul) {
    }

    private static boolean isWaterAt(ClientLevel level, LivingEntity p) {
        BlockPos feet = p.blockPosition();
        return !level.getBlockState(feet).getFluidState().isEmpty()
                || !level.getBlockState(feet.above()).getFluidState().isEmpty();
    }

    private static MatInfo materialOf(ClientLevel level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        Block block = state.getBlock();
        SoundType sound = state.getSoundType();
        String path = block.builtInRegistryHolder().key().location().getPath();
        if (state.hasProperty(BlockStateProperties.WATERLOGGED)
                && state.getValue(BlockStateProperties.WATERLOGGED)) {
            return new MatInfo("water", 1.0f, 0.9f);
        }
        if (!state.getFluidState().isEmpty()
                || !level.getBlockState(pos.above()).getFluidState().isEmpty()) {
            return new MatInfo("water", 0.96f, 1.0f);
        }
        if (sound == SoundType.CHAIN || sound == SoundType.COPPER_GRATE
                || (sound == SoundType.METAL && (path.contains("bars") || path.contains("chain")
                        || path.contains("grate") || path.contains("rail")))) {
            return new MatInfo("metal_thin", 1.0f, 1.0f);
        }
        if (state.is(BlockTags.CAULDRONS) || sound == SoundType.METAL || sound == SoundType.ANVIL
                || sound == SoundType.LANTERN
                || sound == SoundType.NETHERITE_BLOCK || sound == SoundType.HEAVY_CORE
                || sound == SoundType.VAULT || sound == SoundType.TRIAL_SPAWNER
                || sound == SoundType.COPPER || sound == SoundType.COPPER_BULB) {
            return new MatInfo("metal", 1.0f, 1.0f);
        }
        if (sound == SoundType.LADDER || sound == SoundType.SCAFFOLDING) {
            return new MatInfo("wood_thin", 1.0f, 1.0f);
        }
        if (sound == SoundType.WOOD || sound == SoundType.BAMBOO || sound == SoundType.BAMBOO_WOOD
                || sound == SoundType.CHERRY_WOOD || sound == SoundType.NETHER_WOOD) {
            return (path.contains("trapdoor") || path.contains("ladder") || path.contains("door"))
                    ? new MatInfo("wood_thin", 1.0f, 1.0f)
                    : new MatInfo("wood", 1.0f, 1.0f);
        }
        if (sound == SoundType.GRASS || sound == SoundType.WET_GRASS) {
            if (path.contains("leaves")) {
                return new MatInfo("dry_leaves", 1.0f, 1.0f);
            }
            if (path.contains("short_grass") || path.contains("fern") || path.contains("azalea")
                    || path.contains("bush") || path.contains("tall_grass")) {
                return new MatInfo("grasslow", 1.0f, 1.0f);
            }
            return new MatInfo("grass", 1.0f, 1.0f);
        }
        if (sound == SoundType.AZALEA || sound == SoundType.FLOWERING_AZALEA
                || sound == SoundType.MOSS || sound == SoundType.MOSS_CARPET
                || sound == SoundType.PINK_PETALS || sound == SoundType.BIG_DRIPLEAF
                || sound == SoundType.SMALL_DRIPLEAF || sound == SoundType.ROOTS
                || sound == SoundType.HANGING_ROOTS || sound == SoundType.VINE
                || sound == SoundType.CAVE_VINES || sound == SoundType.CROP
                || sound == SoundType.HARD_CROP || sound == SoundType.NETHER_WART
                || sound == SoundType.SWEET_BERRY_BUSH || sound == SoundType.BAMBOO_SAPLING) {
            return new MatInfo("grasslow", 1.0f, 1.0f);
        }
        if (sound == SoundType.AZALEA_LEAVES || sound == SoundType.CHERRY_LEAVES) {
            return new MatInfo("grass", 1.0f, 1.0f);
        }
        if (sound == SoundType.GRAVEL) {
            if (path.contains("mud")) {
                return new MatInfo("mud", 1.0f, 1.0f);
            }
            if (path.contains("dirt") || path.contains("farmland") || path.contains("podzol")
                    || path.contains("mycelium") || path.contains("clay") || path.contains("rooted")) {
                return new MatInfo("dirt", 1.0f, 1.0f);
            }
            return new MatInfo("gravel", 1.0f, 1.0f);
        }
        if (sound == SoundType.SAND || sound == SoundType.SOUL_SAND
                || sound == SoundType.SUSPICIOUS_SAND) {
            return new MatInfo("sand", 1.04f, 0.9f);
        }
        if (sound == SoundType.SUSPICIOUS_GRAVEL) {
            return new MatInfo("gravel", 1.0f, 1.0f);
        }
        if (sound == SoundType.GLASS || sound == SoundType.AMETHYST
                || sound == SoundType.AMETHYST_CLUSTER || sound == SoundType.SMALL_AMETHYST_BUD
                || sound == SoundType.MEDIUM_AMETHYST_BUD || sound == SoundType.LARGE_AMETHYST_BUD) {
            return new MatInfo("whole_glass", 1.0f, 1.0f);
        }
        if (sound == SoundType.WOOL || sound == SoundType.SLIME_BLOCK
                || sound == SoundType.HONEY_BLOCK || sound == SoundType.SPONGE
                || sound == SoundType.WET_SPONGE || sound == SoundType.COBWEB
                || sound == SoundType.CANDLE || sound == SoundType.SHROOMLIGHT
                || sound == SoundType.FROGLIGHT) {
            return new MatInfo("fabric", 1.0f, 1.0f);
        }
        if (sound == SoundType.SNOW) {
            if (block instanceof SnowLayerBlock) {
                int layers = state.getValue(SnowLayerBlock.LAYERS);
                if (layers <= 2) {
                    return new MatInfo("snow", 1.10f, 0.8f);
                }
            }
            return new MatInfo("snow", 1.0f, 1.0f);
        }
        if (sound == SoundType.POWDER_SNOW) {
            return new MatInfo("snow", 1.15f, 0.7f);
        }
        if (sound == SoundType.LILY_PAD) {
            return new MatInfo("water", 0.96f, 1.0f);
        }
        if (sound == SoundType.MUD || sound == SoundType.PACKED_MUD
                || sound == SoundType.MUD_BRICKS || sound == SoundType.MUDDY_MANGROVE_ROOTS
                || sound == SoundType.ROOTED_DIRT || sound == SoundType.SOUL_SOIL) {
            return new MatInfo("dirt", 1.0f, 1.0f);
        }
        // 模组自定义 SoundType：按其 step 音效 id 兜底
        String step = sound.getStepSound().getLocation().getPath();
        if (step.contains("wood") || step.contains("bamboo") || step.contains("cherry")) {
            return new MatInfo("wood", 1.0f, 1.0f);
        }
        if (step.contains("gravel")) return new MatInfo("gravel", 1.0f, 1.0f);
        if (step.contains("sand")) return new MatInfo("sand", 1.04f, 0.9f);
        if (step.contains("grass")) return new MatInfo("grass", 1.0f, 1.0f);
        if (step.contains("glass")) return new MatInfo("whole_glass", 1.0f, 1.0f);
        if (step.contains("wool") || step.contains("cloth")) return new MatInfo("fabric", 1.0f, 1.0f);
        if (step.contains("snow")) return new MatInfo("snow", 1.0f, 1.0f);
        if (metalStep(step)) return new MatInfo("metal", 1.0f, 1.0f);
        return new MatInfo("stone", 1.0f, 1.0f);
    }

    static boolean metalStep(String step) {
        return step.contains("metal") || "block.chain.step".equals(step);
    }
}
