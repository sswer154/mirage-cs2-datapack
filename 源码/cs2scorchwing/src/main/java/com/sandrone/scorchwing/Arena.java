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
    static final int RADIUS = 38;
    final int X, Y, Z;
    final Vec3 CENTER;
    final AABB SEARCH;
    final List<Pillar> PILLARS;

    record Pillar(Vec3 feet, double radius, int height) {
        boolean intersects(Vec3 p, double margin) {
            return Math.hypot(p.x-feet.x,p.z-feet.z) <= radius+margin && p.y < feet.y + height;
        }
    }

    Arena(PortMap map) {
        var anchor=BlockPos.containing(map.ROOF);
        X=anchor.getX(); Y=anchor.getY(); Z=anchor.getZ();
        CENTER=Vec3.atLowerCornerOf(anchor);
        SEARCH=new AABB(X-44,Y-10,Z-44,X+44,Y+40,Z+44);
        PILLARS=List.of(new Pillar(map.at(221,107,39),3,10), new Pillar(map.at(254,107,38),2.8,9),
            new Pillar(map.at(211,107,56),2.5,8), new Pillar(map.at(264,107,57),3,10),
            new Pillar(map.at(251,107,72),2.6,8));
    }

    // The client only renders the synchronised entity position and poses.
    private static final class Template {
        static final Arena ROOF = new PortMap(34,65,283).arena;
    }
    static Arena of(Level level) {
        return level instanceof ServerLevel l ? PortLocation.get(l).arena : Template.ROOF;
    }
    boolean ready(ServerLevel level) {
        if (level.dimension()!=Level.OVERWORLD || !PortLocation.valid(level) ||
                !level.getBlockState(new BlockPos(X,Y-1,Z)).is(Blocks.WHITE_CONCRETE)) return false;
        for (Pillar pillar:PILLARS) {
            if (!level.getBlockState(BlockPos.containing(pillar.feet).above(pillar.height-1))
                    .is(Blocks.RED_STAINED_GLASS)) return false;
        }
        return true;
    }
    double distance(Vec3 p) {return Math.hypot(p.x-X,p.z-Z);}
    boolean inside(Vec3 p) {
        return p.y >= Y-0.65 && p.y <= Y+17 && distance(p) <= RADIUS;
    }
    // A standalone roof demo is an operator tool. A live campaign always takes precedence.
    static boolean participant(ServerPlayer p) {
        return p.isAlive() && !p.isSpectator() && !p.isRemoved() && p.level().dimension()==Level.OVERWORLD
            && ShopWire.supported(p) && Rainport.eligible(p) && of(p.serverLevel()).inside(p.position())
            && (Rainport.current(p.serverLevel())!=null || p.hasPermissions(2));
    }
    static List<ServerPlayer> players(ServerLevel l) {return l.players().stream().filter(Arena::participant).toList();}
    static Vec3 planar(Vec3 v) {
        return v.horizontalDistanceSqr()<1e-8 ? new Vec3(0,0,1) : new Vec3(v.x,0,v.z).normalize();
    }
    // Horizontal distance to the far intersection. The head can be off-centre or over the rim.
    double sprayRange(Vec3 from,Vec3 direction,boolean toRim){
        if(!toRim)return 24;
        Vec3 d=planar(direction);
        double x=from.x-X,z=from.z-Z;
        double along=x*d.x+z*d.z;
        double discriminant=along*along+RADIUS*RADIUS-x*x-z*z;
        return discriminant<0?0:Math.max(0,Math.sqrt(discriminant)-along);
    }
    boolean inSpray(Vec3 from,Vec3 axis,Vec3 feet,boolean toRim){
        Vec3 offset=feet.subtract(from);
        if(toRim?distance(feet)>RADIUS:offset.horizontalDistanceSqr()>24*24)return false;
        return offset.horizontalDistanceSqr()<.01||planar(offset).dot(axis)>=Math.cos(Math.toRadians(27.5));
    }
    Vec3 limit(Vec3 p,double r) {
        Vec3 d = p.subtract(CENTER);
        return distance(p)<=r ? p : CENTER.add(planar(d).scale(r)).with(net.minecraft.core.Direction.Axis.Y,p.y);
    }
}
