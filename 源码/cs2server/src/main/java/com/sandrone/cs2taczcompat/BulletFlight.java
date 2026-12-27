package com.sandrone.cs2taczcompat;

import com.tacz.guns.api.TimelessAPI;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/** A modified collision context for a gun ray only. Sight, players and grenade clips stay solid. */
public final class BulletFlight {
    public interface Carrier { BulletFlight cs2cover$flight(); }

    private static final Set<net.minecraft.world.level.block.Block> LOGS = Set.of(
            Blocks.STRIPPED_OAK_LOG, Blocks.STRIPPED_SPRUCE_LOG, Blocks.STRIPPED_BIRCH_LOG,
            Blocks.STRIPPED_JUNGLE_LOG, Blocks.STRIPPED_ACACIA_LOG, Blocks.STRIPPED_DARK_OAK_LOG,
            Blocks.STRIPPED_MANGROVE_LOG, Blocks.STRIPPED_CHERRY_LOG);
    private final ServerLevel level;
    private final Projectile bullet;
    private final ResourceLocation gun;
    private final Arena arena;
    private WoodPassage passage;
    private BlockState log;
    private Set<Integer> struck;
    private boolean barrier;
    private boolean continuing;

    public BulletFlight(ServerLevel level, Projectile bullet, ResourceLocation gun) {
        this.level = level;
        this.bullet = bullet;
        this.gun = gun;
        this.arena = Arena.capture(level, bullet.getOwner());
    }

    public static ClipContext barriersOnly(Projectile bullet, ClipContext original) {
        return new GunClip(bullet, original, null);
    }

    public ClipContext trace(ClipContext original) {
        continuing = passage != null && !passage.exited();
        return new GunClip(bullet, original, this);
    }

    private static final class GunClip extends ClipContext {
        private final BulletFlight flight;
        private BlockPos transmitted;

        GunClip(Projectile bullet, ClipContext original, BulletFlight flight) {
            super(original.getFrom(), original.getTo(), Block.COLLIDER, Fluid.NONE, bullet);
            this.flight = flight;
        }

        @Override public VoxelShape getBlockShape(BlockState state, BlockGetter world, BlockPos pos) {
            if (state.is(Blocks.BARRIER)) {
                if (flight != null) flight.barrier = true;
                return Shapes.empty();
            }
            // TaCZ's DDA can revisit the initial cell with a zero step on a grid plane.
            // A repeat query in this clip must neither stop the bullet nor consume depth twice.
            if (transmitted != null && transmitted.equals(pos)) return Shapes.empty();
            var shape = super.getBlockShape(state, world, pos);
            if (flight != null && flight.arena != null && LOGS.contains(state.getBlock())
                    && net.minecraft.world.level.block.Block.isShapeFullBlock(shape)
                    && flight.transmit(state, pos, getFrom(), getTo())) {
                transmitted = pos.immutable();
                return Shapes.empty();
            }
            return shape;
        }
    }

    private boolean transmit(BlockState state, BlockPos pos, Vec3 from, Vec3 to) {
        if (!CoverRules.current().logsFor(arena.map()) || gun == null || !arena.contains(level, pos)
                || !arena.equals(Arena.capture(level, bullet.getOwner()))) return false;
        if (passage == null) {
            var type = TimelessAPI.getCommonGunIndex(gun).map(index -> index.getType()).orElse("");
            var path = new WoodPassage(WoodProfile.forGun(gun, type));
            if (!path.traverse(pos, from, to)) return false;
            passage = path;
            log = state;
        } else if (!continuing || !log.equals(state) || !passage.traverse(pos, from, to)) {
            return false;
        }
        continuing = false;
        return true;
    }

    /** Keep ordinary compensation in front of the first face. Use only current boxes beyond it. */
    public Optional<Vec3> hit(Entity target, Optional<Vec3> historical, Vec3 from, Vec3 to) {
        if (passage == null && !barrier) return historical;
        if (arena == null) {
            // Barriers also pass bullets in co-op. Do not let an outside shooter enter
            // an ongoing match through a barrier, even when wood is disabled on this map.
            return Arena.combatant(level, target) || Arena.combatant(level, bullet.getOwner())
                    ? Optional.empty() : historical;
        }
        if (!arena.member(level, target) || !arena.equals(Arena.capture(level, bullet.getOwner())))
            return Optional.empty();
        if (passage == null) return historical;
        if (struck != null && struck.contains(target.getId())) return Optional.empty();
        var body = target.getBoundingBox();
        if (historical.isPresent() && passage.before(from.distanceTo(historical.get()))
                && !beyondEntry(body, from, to)) return historical;
        if (continuing) return Optional.empty();
        return passage.currentHit(body, from, to);
    }

    // If the entire current box has passed behind the entry plane, a rewound
    // point in the open must not score a full-strength hit through the wall.
    private boolean beyondEntry(AABB box, Vec3 from, Vec3 to) {
        var dir = to.subtract(from);
        var nearest = new Vec3(dir.x < 0 ? box.maxX : box.minX,
                               dir.y < 0 ? box.maxY : box.minY, dir.z < 0 ? box.maxZ : box.minZ);
        return nearest.subtract(passage.entry()).dot(dir) >= 0;
    }

    /** Called in actual impact order, never for a speculative wall beyond a stopped bullet. */
    public boolean reach(Vec3 from, Vec3 hit) {
        if (passage == null || continuing) return false;
        double distance = from.distanceTo(hit);
        if (passage.reachEntry(distance)) chips(passage.entry());
        if (passage.reachExit(distance)) chips(passage.exit());
        return passage.exited();
    }

    public float retained() { return passage.retained(); }
    public CoverAudit.Hit audit(Entity target) {
        // A slow piercing bullet can spend several ticks inside the same current box.
        if (struck == null) struck = new HashSet<>();
        struck.add(target.getId());
        return new CoverAudit.Hit(bullet.getOwner(), target, bullet.getId(),
                BuiltInRegistries.BLOCK.getKey(log.getBlock()).toString(), passage.entry(), passage.exit(), retained());
    }

    private void chips(Vec3 point) {
        level.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, log), point.x, point.y, point.z,
                4, .045, .045, .045, .025);
    }
}
