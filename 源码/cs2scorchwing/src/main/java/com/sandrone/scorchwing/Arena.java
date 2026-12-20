package com.sandrone.scorchwing;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import java.util.List;

/** Only the Rainport roof in the overworld. No world generation or block changes. */
final class Arena {
    static final int X = 238, Y = 107, Z = 52;
    static final int RADIUS = 38;
    static final Vec3 CENTER = new Vec3(X, Y, Z);
    static final AABB SEARCH = new AABB(X-44,Y-10,Z-44,X+44,Y+40,Z+44);
    record Pillar(double x, double z, double radius, int height) {
        Vec3 feet() {return new Vec3(x,Y,z);}
        boolean intersects(Vec3 p, double margin) {
            return Math.hypot(p.x-x,p.z-z) <= radius+margin && p.y < Y + height;
        }
    }
    static final List<Pillar> PILLARS = List.of(
        new Pillar(221,39,3,10), new Pillar(254,38,2.8,9), new Pillar(211,56,2.5,8),
        new Pillar(264,57,3,10), new Pillar(251,72,2.6,8));
    static boolean ready(ServerLevel level) {
        if (level.dimension()!=Level.OVERWORLD ||
                !level.getBlockState(new BlockPos(X,Y-1,Z)).is(Blocks.WHITE_CONCRETE)) return false;
        for (Pillar pillar:PILLARS) {
            if (!level.getBlockState(BlockPos.containing(pillar.x,Y+pillar.height-1,pillar.z))
                    .is(Blocks.RED_STAINED_GLASS)) return false;
        }
        return true;
    }
    static double distance(Vec3 p) {return Math.hypot(p.x-X,p.z-Z);}
    static boolean inside(Vec3 p) {
        return p.y >= Y-0.65 && p.y <= Y+17 && distance(p) <= RADIUS;
    }
    static boolean participant(ServerPlayer p) {
        return p.isAlive() && !p.isSpectator() && inside(p.position()) && !p.isRemoved()
            && Rainport.eligible(p);
    }
    static List<ServerPlayer> players(ServerLevel l) {return l.players().stream().filter(Arena::participant).toList();}
    static Vec3 planar(Vec3 v) {
        return v.horizontalDistanceSqr()<1e-8 ? new Vec3(0,0,1) : new Vec3(v.x,0,v.z).normalize();
    }
    static Vec3 limit(Vec3 p,double r) {
        Vec3 d = p.subtract(CENTER);
        return distance(p)<=r ? p : CENTER.add(planar(d).scale(r)).with(net.minecraft.core.Direction.Axis.Y,p.y);
    }
    private Arena(){}
}
