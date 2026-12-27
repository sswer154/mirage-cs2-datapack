package com.sandrone.cs2pve.hunt;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Coordinate conversion and non-persistent tickets for the current stage's stationary actors only. */
final class HuntStageArea {
    private static final TicketType<ChunkPos> OBJECTIVE = TicketType.create(
            "cs2hunt_objective", Comparator.comparingLong(ChunkPos::toLong));
    private final Set<ChunkPos> held = new HashSet<>();
    private final ServerLevel level;
    private final HuntMapDef.Vec3i offset;

    HuntStageArea(HuntSession session) {
        this.level = session.level;
        this.offset = session.anchor.sub(session.map.anchorOrigin());
    }

    BlockPos world(HuntMapDef.Vec3i mapPos) {
        var p = mapPos.add(offset);
        return new BlockPos(p.x(), p.y(), p.z());
    }

    boolean contains(HuntMapDef.Box box, BlockPos p) {
        return box == null || box.contains(new HuntMapDef.Vec3i(p.getX(), p.getY(), p.getZ()).sub(offset));
    }

    BlockPos hold(HuntMapDef.Vec3i mapPos) {
        var pos = world(mapPos);
        if (!level.isInWorldBounds(pos) || !level.getWorldBorder().isWithinBounds(pos)) {
            throw new IllegalStateException("目标超出地图边界 " + pos.toShortString());
        }
        var chunk = new ChunkPos(pos);
        if (held.add(chunk)) level.getChunkSource().addRegionTicket(OBJECTIVE, chunk, 2, chunk);
        if (!level.isLoaded(pos)) level.getChunk(pos);
        return pos;
    }

    void clear() {
        for (var chunk : held) level.getChunkSource().removeRegionTicket(OBJECTIVE, chunk, 2, chunk);
        held.clear();
    }

    /** Reserve every foot position before moving anyone. Never put the fourth player inside a gate. */
    void move(List<ServerPlayer> squad, HuntMapDef.Vec3i center, HuntMapDef.Box limit, HuntMapDef.Vec3i facing) {
        if (squad.isEmpty()) return;
        var origin = world(center);
        var spots = new ArrayList<BlockPos>();
        for (int r = 0; r <= 3 && spots.size() < squad.size(); r++) {
            for (int dx = -r; dx <= r && spots.size() < squad.size(); dx++) {
                for (int dz = -r; dz <= r && spots.size() < squad.size(); dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
                    var pos = origin.offset(dx, 0, dz);
                    if (contains(limit, pos) && safe(pos, squad)) spots.add(pos);
                }
            }
        }
        if (spots.size() < squad.size()) throw new IllegalStateException("集结点净空不足 " + origin.toShortString());
        for (int i = 0; i < squad.size(); i++) {
            var p = squad.get(i);
            var pos = spots.get(i);
            float yaw = facing == null ? p.getYRot() : HuntTelegraph.yawTo(facing.x() - center.x(), facing.z() - center.z());
            p.setCamera(p);
            p.resetFallDistance();
            p.setDeltaMovement(Vec3.ZERO);
            p.teleportTo(level, pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, yaw, 0);
            if (p.level() != level || !p.blockPosition().equals(pos)) throw new IllegalStateException("队员传送被取消");
        }
    }

    private boolean safe(BlockPos pos, List<ServerPlayer> moving) {
        if (!level.isInWorldBounds(pos) || !level.getWorldBorder().isWithinBounds(pos)) return false;
        if (!level.isLoaded(pos)) level.getChunk(pos);
        if (!level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP)
                || !level.getFluidState(pos).isEmpty()) return false;
        var body = new AABB(pos).inflate(-0.15, 0, -0.15).expandTowards(0, 0.85, 0);
        return level.noCollision(body) && level.getEntitiesOfClass(LivingEntity.class, body,
                e -> e.isAlive() && !e.isSpectator() && !moving.contains(e)).isEmpty();
    }
}
