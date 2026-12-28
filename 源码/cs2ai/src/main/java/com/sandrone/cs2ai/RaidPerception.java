package com.sandrone.cs2ai;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Personal vision only. Reports, footsteps and predictions never pay the acquisition cost. */
final class RaidPerception {
    // Torso, head, chest, then left/right pairs of arms, legs, hands and feet.
    private static final double[] WEIGHTS = {1, 1, 1, .65, .65, .55, .55, .35, .35, .35, .35};
    private static final int CORE = 3;
    private static final int EXTRA = WEIGHTS.length - 2;
    private static final int ROTATING = 2;
    private final Map<UUID, Track> tracks = new HashMap<>();

    record Frame(boolean confirmed, int mask, Vec3 exposed, boolean blocked) {
        static final Frame NONE = new Frame(false, 0, null, false);
        static final Frame BLOCKED = new Frame(false, 0, null, true);

        static Vec3 warning(Vec3 planned, Vec3 opposite, Vec3 above, Predicate<Vec3> clear) {
            if (clear.test(planned)) return planned;
            if (clear.test(opposite)) return opposite;
            return clear.test(above) ? above : null;
        }

        Vec3 choose(AimEscalation.Stage stage, Vec3 intended, Predicate<Vec3> clear) {
            // Retain the deliberate first miss. Later stages prefer their regular point
            // but can shoot whichever part was actually visible this tick.
            if (stage == AimEscalation.Stage.AIR || intended.equals(exposed) || clear.test(intended)) return intended;
            return exposed;
        }
    }

    private static final class Track {
        final BotVision parts = new BotVision(WEIGHTS);
        int last = Integer.MIN_VALUE;
        int rotation, occluded;
        int preferred = -1;
        double gain;
        int moving;
        Vec3 previous;
        Frame frame = Frame.NONE;
    }

    Frame current(UUID id, int now) {
        var t = tracks.get(id);
        return t != null && t.last == now && t.frame.confirmed ? t.frame : null;
    }

    void prune(int now) { tracks.values().removeIf(t -> now - t.last > 40); }
    void forget(UUID id) { tracks.remove(id); }
    void clear() { tracks.clear(); }

    /** Recheck cover duty without advancing gain or changing the scan order. */
    boolean sees(TrainingBot bot, ServerPlayer player, int now, Predicate<Vec3> clear) {
        var t = tracks.get(player.getUUID());
        if (t == null || !t.frame.confirmed || now - t.last > 1) return false;
        return probe(player.getBoundingBox(), player.getEyeY(), bot.getEyePosition(),
                t.preferred, t.rotation, clear).mask != 0;
    }

    Frame observe(TrainingBot bot, ServerPlayer player, BotRole role, int now,
                  boolean inCone, boolean tracked, boolean currentTarget, Predicate<Vec3> clear) {
        UUID id = player.getUUID();
        double distance = bot.distanceToSqr(player);
        var work = bot.brain.work();
        var t = tracks.get(id);
        if (!currentTarget && distance > 256 && inCone && t != null && t.occluded >= 5
                && !work.raidProbe(bot.getId(), id, now, t.last)) return Frame.NONE;
        return observe(id, bot.getId(), now, role, distance, inCone, tracked,
                player.getBoundingBox(), player.getEyeY(), bot.getEyePosition(), clear,
                () -> bot.raidMatch.environment(player, now, work));
    }

    // Isolate world reads behind a lazy supplier. No ray or block reads for targets out of cone,
    // and no light, weather or vegetation lookups when out of sight or already recognized.
    Frame observe(UUID id, int observer, int now, BotRole role, double distanceSq, boolean inCone, boolean tracked,
                  AABB box, double eyeY, Vec3 origin, Predicate<Vec3> clear,
                  java.util.function.Supplier<Environment> context) {
        Track t = tracks.computeIfAbsent(id, ignored -> new Track());
        if (t.last == now) return t.frame;
        if (t.last == Integer.MIN_VALUE) t.rotation = Math.floorMod(observer + id.hashCode(), EXTRA);
        else if (now - t.last > 1) {
            t.gain = Math.max(0, t.gain - (now - t.last - 1) * .12);
            t.moving = 0;
            t.previous = null;
        }
        t.last = now;
        boolean peripheral = !tracked && !inCone;
        boolean looking = !peripheral || distanceSq <= 64;
        // Keep the original close-range head/torso reaction. A sliver of a hand or
        // foot must be inside the cone and accumulate actual exposure, even up close.
        Sample sample = looking ? probe(box, eyeY, origin, t.preferred, t.rotation, clear, peripheral) : Sample.NONE;
        boolean instant = tracked || distanceSq <= 64 && (sample.mask & CORE) != 0;
        if (!peripheral && (sample.mask & CORE) == 0) t.rotation = (t.rotation + ROTATING) % EXTRA;
        t.occluded = !peripheral && sample.mask == 0 ? Math.min(5, t.occluded + 1) : 0;
        double confidence = t.parts.sample(sample.mask, sample.tested, now);
        if (sample.mask == 0) {
            t.gain = Math.max(0, t.gain - (looking ? .12 : .25));
            t.previous = null;
            t.moving = 0;
            t.preferred = -1;
            return t.frame = peripheral ? Frame.NONE : Frame.BLOCKED;
        }
        t.preferred = sample.best;
        Vec3 center = box.getCenter();
        t.moving = t.previous != null && center.subtract(t.previous).horizontalDistanceSqr() >= .0025
                ? Math.min(4, t.moving + 1) : 0;
        t.previous = center;
        if (instant) t.gain = 1;
        else if (t.gain < 1) {
            Environment e = context.get();
            double base = RaidCombat.sightStep(role, distanceSq, (sample.mask & CORE) == CORE,
                    true, false, e.light);
            double step = base * WEIGHTS[sample.best] * (1 + .10 * confidence) * e.visibility(role, t.moving);
            // Even a stationary hand in deep cover is detectable through a sustained clear ray.
            t.gain = Math.min(1, t.gain + Math.max(.018, step));
        }
        return t.frame = new Frame(t.gain >= 1, sample.mask, sample.exposed, false);
    }

    record Sample(int mask, int tested, int best, Vec3 exposed) {
        static final Sample NONE = new Sample(0, 0, -1, null);
    }

    static Sample probe(AABB box, double eyeY, Vec3 origin, int preferred, int rotation, Predicate<Vec3> clear) {
        return probe(box, eyeY, origin, preferred, rotation, clear, false);
    }

    private static Sample probe(AABB box, double eyeY, Vec3 origin, int preferred, int rotation,
                                Predicate<Vec3> clear, boolean coreOnly) {
        Vec3 center = box.getCenter();
        Vec3 eye = new Vec3(center.x, eyeY, center.z);
        int mask = (clear.test(center) ? 1 : 0) | (clear.test(eye) ? 2 : 0);
        if (mask != 0) {
            boolean torso = (mask & 1) != 0;
            return new Sample(mask, CORE, torso ? 0 : 1, torso ? center : eye);
        }
        if (coreOnly) return new Sample(0, CORE, -1, null);
        int tested = CORE, best = -1;
        Vec3 exposed = null;
        // Re-test last tick's exposed limb before rotating. Occlusion can never be
        // overridden by a cached point, and a constant sliver gets sampled every tick.
        for (int n = -1; n < ROTATING; n++) {
            int part = n < 0 ? preferred : 2 + (rotation + n) % EXTRA;
            if (part < 2 || (tested & (1 << part)) != 0) continue;
            tested |= 1 << part;
            var point = extra(box, origin, part);
            if (!clear.test(point)) continue;
            mask |= 1 << part;
            if (best == -1 || WEIGHTS[part] > WEIGHTS[best]) {
                best = part;
                exposed = point;
            }
        }
        return new Sample(mask, tested, best, exposed);
    }

    static Vec3 extra(AABB box, Vec3 origin, int part) {
        var center = box.getCenter();
        if (part == 2) return new Vec3(center.x, box.minY + box.getYsize() * .65, center.z);
        double dx = center.x - origin.x, dz = center.z - origin.z;
        // Project onto the horizontal silhouette and stay inside the actual hit box,
        // including diagonals, crouch, crawl and custom entity sizes.
        double span = Math.max(Math.abs(dz) / box.getXsize(), Math.abs(dx) / box.getZsize());
        double side = (part % 2 == 0 ? 1 : -1) * (part <= 4 ? .45 : part <= 6 ? .34 : .47);
        double x = span > 1e-7 ? -dz * side / span : side * box.getXsize();
        double z = span > 1e-7 ? dx * side / span : 0;
        double height = switch (part) {
            case 3, 4 -> .75;
            case 5, 6 -> .25;
            case 7, 8 -> .46;
            default -> .06;
        };
        return new Vec3(center.x + x, box.minY + box.getYsize() * height, center.z + z);
    }

    enum Posture { STANDING, CROUCHING, CRAWLING, SPRINTING }
    enum Weather { CLEAR, RAIN, THUNDER, SNOW }

    record Environment(int light, Posture posture, boolean vegetation, Weather weather, float gust, boolean flash) {
        double visibility(BotRole role, int moving) {
            boolean elite = role.fastAim();
            double pose = switch (posture) {
                case STANDING -> 1;
                case SPRINTING -> elite ? 1.50 : 1.40;
                case CROUCHING -> elite ? .90 : .75;
                case CRAWLING -> elite ? .75 : .55;
            };
            double cover = vegetation ? (elite ? .80 : .60) : 1;
            double precipitation = switch (weather) {
                case CLEAR -> 1;
                case RAIN -> elite ? .95 : .85;
                case THUNDER -> elite ? .90 : .70;
                case SNOW -> elite ? 1 - .10 * Math.clamp(gust, 0, 1) : .90 - .20 * Math.clamp(gust, 0, 1);
            };
            double result = pose * cover * precipitation * (moving >= 3 ? 1.2 : 1);
            return flash ? Math.max(1.50, result) : result;
        }
    }

    static Environment environment(ServerLevel level, ServerPlayer player, boolean storm,
                                           float gust, boolean flash) {
        var feet = player.blockPosition();
        var eye = BlockPos.containing(player.getEyePosition());
        int light = level.getBrightness(LightLayer.BLOCK, feet);
        var posture = player.isVisuallyCrawling() ? Posture.CRAWLING
                : player.isShiftKeyDown() || player.isCrouching() ? Posture.CROUCHING
                : player.isSprinting() ? Posture.SPRINTING : Posture.STANDING;
        boolean override = RaidLoop.ownsAtmosphere(player);
        boolean snow = storm || override && RaidLoop.snowingForRun();
        var weather = weather(override, snow && level.canSeeSky(eye),
                !override && level.isRainingAt(eye), !override && level.isThundering());
        boolean vegetation = foliage(level.getBlockState(feet)) || foliage(level.getBlockState(eye))
                || touchesLeaves(player.getBoundingBox(), feet.getY(), eye.getY(),
                        pos -> level.getBlockState(pos).is(BlockTags.LEAVES));
        return new Environment(light, posture, vegetation, weather, gust, flash);
    }

    static Weather weather(boolean override, boolean snow, boolean rain, boolean thunder) {
        if (snow) return Weather.SNOW;
        if (override || !rain) return Weather.CLEAR;
        return thunder ? Weather.THUNDER : Weather.RAIN;
    }

    // Leaves are solid. A player can hug their edge without occupying the same block.
    // Check adjacent blocks only during acquisition. A float-width player centered
    // on a block can straddle three columns after expansion; keep the middle one.
    static boolean touchesLeaves(AABB box, int feet, int eye, Predicate<BlockPos> leaves) {
        var pos = new BlockPos.MutableBlockPos();
        int cx = Mth.floor(box.getCenter().x), cz = Mth.floor(box.getCenter().z);
        int x0 = Math.max(cx - 1, Mth.floor(box.minX - .2)), x1 = Math.min(cx + 1, Mth.floor(box.maxX + .2));
        int z0 = Math.max(cz - 1, Mth.floor(box.minZ - .2)), z1 = Math.min(cz + 1, Mth.floor(box.maxZ + .2));
        for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++) {
            if (x == cx && z == cz) continue; // Already sampled by foliage().
            if (leaves.test(pos.set(x, feet, z)) || eye != feet && leaves.test(pos.set(x, eye, z))) return true;
        }
        return false;
    }

    private static boolean foliage(BlockState state) {
        return state.is(BlockTags.LEAVES) || state.is(Blocks.SHORT_GRASS) || state.is(Blocks.TALL_GRASS)
                || state.is(Blocks.FERN) || state.is(Blocks.LARGE_FERN);
    }
}
