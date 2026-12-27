package com.sandrone.scorchwing;

import java.util.Comparator;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** Set the offset before PortMap initializes the marker and pad fields. */
abstract class PortOffset {
    final int dx,dy,dz;
    PortOffset(int x,int y,int z){dx=x-34;dy=y-65;dz=z-283;}
    final Vec3 at(double x,double y,double z){return new Vec3(x+dx,y+dy,z+dz);}
    final Vec3 local(Vec3 p){return p.subtract(dx,dy,dz);}
    final BlockPos block(int x,int y,int z){return new BlockPos(x+dx,y+dy,z+dz);}
}

/** One immutable placement per campaign. Marker coordinates denote standing positions. */
final class PortMap extends PortOffset {
    final Arena arena;
    PortMap(int x,int y,int z){
        super(x,y,z);
        arena=new Arena(this);
    }
    private Vec3 p(int x,int y,int z){return at(x+.5,y,z+.5);}
    static String xz(Vec3 at){
        var pos=BlockPos.containing(at);
        return "X"+pos.getX()+" Z"+pos.getZ();
    }

    final Vec3 SPAWN=p(34,65,283), PIER=p(34,65,245), YARD=p(67,65,245),
            VALVE=p(94,65,247), DOCK=p(120,65,245);
    final Vec3 OUTPOST=p(146,65,245), GANTRY=p(194,65,245), CRANE=p(215,65,248),
            AUX=p(213,65,259), LOADING=p(246,65,245), BEND=p(326,67,195);
    final Vec3 DEPOT=p(308,67,195), TANKS=p(242,67,199), RELAY_A=p(232,67,194),
            RELAY_B=p(232,67,204), BEACON=p(208,67,199), SUPPLY=p(232,67,213),
            SORTING=p(182,67,199), TRAILER=p(172,67,160);
    final Vec3 RAMP=p(238,71,159), PLAZA=p(238,71,139), AA=p(208,71,152),
            AMMO=p(267,71,139), LIFT=p(231,71,100), PLATFORM=p(234,107,100),
            ENTRY=p(238,107,78), ROOF=p(238,107,52), ROOF_AMMO=p(219,107,67);
    // Recessed sea lanterns are clicked at BlockPos.containing(SHOPn).below().
    // Leave the lane clear and the rally trigger outside the shopping area.
    final Vec3 SHOP1=p(58,65,243), SHOP2=p(235,65,246), SHOP3=p(194,67,197), SHOP4=p(236,107,98);
    final Vec3 AMMO1=p(60,65,243), AMMO2=p(232,65,246), AMMO3=p(191,67,197);

    Vec3 checkpoint(int act) {
        return switch(act) {
            case 1 -> SPAWN;
            case 2 -> DOCK;
            case 3 -> BEND;
            case 4 -> RAMP;
            case 5 -> PLATFORM;
            default -> throw new IllegalArgumentException("act "+act);
        };
    }

    Vec3 wave(int n) {
        return switch(n) {
            case 1 -> PIER;
            case 2,3 -> YARD;
            case 4 -> VALVE;
            case 5 -> OUTPOST;
            case 6,7 -> GANTRY;
            case 8 -> LOADING;
            case 9 -> DEPOT;
            case 10 -> TANKS;
            case 11,12 -> SORTING;
            case 13 -> TRAILER;
            case 14,15 -> PLAZA;
            case 16 -> ROOF;
            default -> throw new IllegalArgumentException("wave "+n);
        };
    }

    /** Turns on the actual walkable route. Include the destination so a straight approach also works. */
    List<Vec3> approach(int n) {
        return switch(n) {
            case 5 -> List.of(p(94,65,245),DOCK,OUTPOST);
            case 6 -> List.of(p(146,65,237),p(158,65,237),p(158,65,245),GANTRY);
            case 8 -> List.of(p(215,65,245),LOADING);
            case 9 -> List.of(p(326,67,245),BEND,DEPOT);
            case 10 -> List.of(p(297,67,195),p(297,67,212),p(271,67,212),p(271,67,199),TANKS);
            case 13 -> List.of(p(172,67,199),TRAILER);
            case 14 -> List.of(p(184,67,160),p(184,67,171),p(238,71,171),RAMP,PLAZA);
            case 16 -> List.of(PLATFORM,p(238,107,100),ENTRY,ROOF);
            default -> List.of(wave(n));
        };
    }

    // Each row is a list of (x,z) pairs. campaign_world.py checks 3x3 clear pads,
    // walking connectivity and separation from the default rally point.
    private List<Vec3> pads(int y,int... xz) {
        var out=new java.util.ArrayList<Vec3>();
        for(int i=0;i<xz.length;i+=2)out.add(p(xz[i],y,xz[i+1]));
        return List.copyOf(out);
    }
    private final List<List<Vec3>> PADS=List.of(
        pads(65,51,253,21,240,46,238,25,253,43,248,34,254,29,238,51,245,21,247,39,238,26,248,44,243),
        pads(65,96,233,86,258,78,231,58,258,57,234,84,244,72,258,57,247,76,249,65,254,77,239,88,237),
        pads(65,168,231,168,258,161,244,140,258,145,231,156,256,154,236,168,249,168,240,161,233,156,249,141,252),
        pads(65,222,227,222,263,177,227,177,258,214,245,179,242,204,239,222,252,221,237,204,249,188,238,186,249),
        pads(65,232,233,232,257,258,231,258,258,260,244,245,232,233,245,243,256,253,238,253,250,239,238,250,258),
        pads(67,282,183,287,206,300,183,291,193,300,208,282,197,299,198,291,183,307,206,300,191,282,190,294,206),
        pads(67,214,180,214,218,269,183,269,215,221,199,235,180,249,218,260,199,252,181,231,212,231,192,251,206),
        pads(67,160,193,169,211,174,184,195,193,188,211,170,199,160,204,187,186,191,202,176,206,176,192,169,190),
        pads(67,143,175,146,143,187,143,186,176,162,176,165,143,153,160,187,159,174,173,176,144,155,149,143,164),
        pads(71,204,113,272,113,204,159,272,158,231,113,213,136,262,135,249,160,226,158,251,118,217,121,260,150),
        pads(107,203,45,231,17,273,45,219,82,257,82,257,23,218,60,258,60,213,27,256,41,241,31,219,43)
    );
    List<Vec3> spawns(int n) {
        return PADS.get(switch(n) {
            case 1 -> 0;
            case 2,3,4 -> 1;
            case 5 -> 2;
            case 6,7 -> 3;
            case 8 -> 4;
            case 9 -> 5;
            case 10 -> 6;
            case 11,12 -> 7;
            case 13 -> 8;
            case 14,15 -> 9;
            case 16 -> 10;
            default -> throw new IllegalArgumentException("wave "+n);
        });
    }

    // Eight recesses. Only the 3x2 marked floor behind each armour plate is protected.
    private final List<Vec3> SAFE=List.of(
        p(183,65,236),p(193,65,236),p(207,65,236),p(215,65,236),
        p(183,65,252),p(193,65,252),p(207,65,252),p(215,65,252));
    boolean shelter(Vec3 p) {
        if(p.y<64.5+dy||p.y>66.3+dy)return false;
        for(Vec3 seat:SAFE) {
            double centreZ=seat.z+(seat.z<245+dz?-.5:.5);
            if(Math.abs(p.x-seat.x)<=1.5 && Math.abs(p.z-centreZ)<=1)return true;
        }
        return false;
    }
    Vec3 refuge(Vec3 p) {
        return SAFE.stream().min(Comparator.comparingDouble(p::distanceToSqr)).orElseThrow();
    }

    // Exact V0.4 playable footprint, including both lifts and the six closed tank tops.
    private static boolean box(int x,int z,int loX,int loZ,int hiX,int hiZ) {
        return x>=loX&&x<=hiX&&z>=loZ&&z<=hiZ;
    }
    private static int templateZone(Vec3 p) {
        int x=(int)Math.floor(p.x),z=(int)Math.floor(p.z);
        double y=p.y;
        if(y>=106.3&&y<=143){
            if(box(x,z,232,87,243,90)||z>=12&&z<=91&&Math.hypot(x-237.5,z-51.5)<=40)return 15;
            if(box(x,z,234,91,241,94)||y>=106.49&&box(x,z,229,95,246,104))return 14;
        }
        if(y>=70.3&&y<=106.49&&box(x,z,229,93,246,104))return 13;
        if(y>=70.3&&y<=80.9&&(box(x,z,234,80,244,93)
                || z>=25&&z<=79&&Math.abs(x-238)<=Math.min(27,39-Math.abs(z-52))))return 12;
        if(y>=70.3&&y<=85.9&&(box(x,z,193,110,291,164)||y<=80.9&&(
                box(x,z,199,94,228,109)||box(x,z,247,94,276,109)||box(x,z,229,105,246,109))))return 11;
        if(y>=66.3&&y<=90){
            if(box(x,z,191,167,241,175)||y>=70.3&&box(x,z,234,165,241,166))return 10;
            if(box(x,z,141,141,190,177))return 9;
            if(box(x,z,156,178,198,220))return 8;
            if(box(x,z,199,178,277,220)){
                boolean onTank=(z>=181&&z<=193||z>=205&&z<=217)
                        &&(x>=216&&x<=228||x>=234&&x<=246||x>=252&&x<=264);
                if(!onTank||y<=79.99)return 7;
            }
            if(box(x,z,278,180,318,216))return 6;
            if(box(x,z,322,191,330,240)||box(x,z,319,191,321,199))return 5;
        }
        if(y>=64.4&&y<=90&&box(x,z,278,241,330,249))return 5;
        if(y>=64.4&&y<=96&&(box(x,z,138,229,261,260)||box(x,z,171,225,231,265)
                || y<=90&&box(x,z,262,242,277,247)))return 4;
        if(y>=64.4&&y<=90){
            if(box(x,z,99,239,137,249))return 3;
            if(box(x,z,18,229,98,255)||box(x,z,56,256,98,260))return 2;
            if(box(x,z,27,278,40,287)||box(x,z,31,256,36,277))return 1;
        }
        return 0;
    }
    boolean inside(Vec3 p){return templateZone(local(p))!=0;}
    int deck(Vec3 world) {
        Vec3 p=local(world);
        return dy+switch(templateZone(p)){
            case 1,2,3,4 -> 65;
            case 5 -> p.z>=241 && p.x<290 ? (p.x<284 ? 65 : 66) : 67;
            case 6,7,8,9 -> 67;
            case 10 -> p.x<198?67:p.x<208?68:p.x<218?69:p.x<228?70:71;
            case 11,12,13 -> 71;
            case 14,15 -> 107;
            default -> p.y>96?107:p.y>=70?71:p.y>=66.5?67:65;
        };
    }
    private static int neededCleared(Vec3 p) {
        int zone=templateZone(p);
        if(zone==0)return -1;
        return switch(zone){
            case 1 -> 0;
            case 2 -> p.x<55?0:p.x<98?1:4;
            case 3 -> 4;
            case 4 -> p.x<170?4:p.x<230?5:p.x<263?7:8;
            case 5 -> 8;
            case 6 -> p.x>=279?8:9;
            case 7 -> 9;
            case 8 -> p.x>=198?10:p.z<179&&p.x<=191?12:10;
            case 9 -> 12;
            case 10 -> 13;
            case 11 -> p.z>=110?13:15;
            case 12 -> 15;
            case 13 -> p.y>72.5?16:15;
            default -> 16;
        };
    }
    boolean allowed(Vec3 world,int cleared) {
        int needed=neededCleared(local(world));
        if(needed<0)return false;
        return cleared<0 || cleared>=needed;
    }
    int sector(Vec3 world) {
        return switch(neededCleared(local(world))){
            case 0 -> 0;
            case 1 -> 1;
            case 4 -> 2;
            case 5 -> 3;
            case 7 -> 4;
            case 8 -> 5;
            case 9 -> 6;
            case 10 -> 7;
            case 12 -> 8;
            case 13 -> 9;
            case 15 -> 10;
            case 16 -> 11;
            default -> -1;
        };
    }
    Vec3 sectorAnchor(int sector) {
        return switch(Math.clamp(sector,0,11)){
            case 0 -> SPAWN;
            case 1 -> YARD;
            case 2 -> OUTPOST;
            case 3 -> GANTRY;
            case 4 -> LOADING;
            case 5 -> DEPOT;
            case 6 -> TANKS;
            case 7 -> SORTING;
            case 8 -> TRAILER;
            case 9 -> PLAZA;
            case 10 -> LIFT;
            default -> PLATFORM;
        };
    }
    /** Return the current sector index when a Hell player approaches an opened one-way gate from the supply side. */
    int approachingOneWay(Vec3 world,int currentSector,int cleared) {
        if(currentSector<0||currentSector>=GATES.size())return -1;
        Gate gate=GATES.get(currentSector);
        if(cleared<gate.opens||sector(world)!=currentSector)return -1;
        Vec3 p=local(world);
        double distance;
        if(gate.axis>0){
            double clampedZ=Math.clamp(p.z,gate.first,gate.last);
            distance=Math.hypot(p.x-gate.axis,p.z-clampedZ);
        }else{
            double clampedX=Math.clamp(p.x,gate.first,gate.last);
            distance=Math.hypot(p.x-clampedX,p.z-(-gate.axis));
        }
        return distance<=6.5?currentSector:-1;
    }

    /** Verify both ends and an intermediate marker before changing any gate blocks. */
    boolean ready(ServerLevel level) {
        return level.dimension()==Level.OVERWORLD && PortLocation.valid(level)
            && level.getBlockState(block(34,63,283)).is(Blocks.LODESTONE)
            && level.getBlockState(block(35,63,283)).is(Blocks.CHISELED_TUFF)
            && level.getBlockState(block(208,65,199)).is(Blocks.LODESTONE)
            && arena.ready(level);
    }

    // Positive axis is fixed X, negative axis is fixed Z. The only writable cells
    // are verified air in the supplied map; closed glass never replaces terrain.
    private record Gate(int opens,int axis,int y,int first,int last) {
        void update(ServerLevel level,PortMap map,int cleared) {
            boolean closed=cleared>=0 && cleared<opens;
            for(int i=first;i<=last;i++){
                int x=axis>0?axis:i,z=axis>0?i:-axis;
                for(int dy=0;dy<3;dy++){
                    var pos=map.block(x,y+dy,z);
                    var current=level.getBlockState(pos);
                    if(closed && current.isAir()) {
                        Block panel=dy!=1?Blocks.RED_STAINED_GLASS:
                                ((i&2)==0?Blocks.ORANGE_STAINED_GLASS:Blocks.TINTED_GLASS);
                        level.setBlock(pos,panel.defaultBlockState(),Block.UPDATE_CLIENTS|Block.UPDATE_KNOWN_SHAPE);
                    } else if(!closed && (current.is(Blocks.RED_STAINED_GLASS)
                            ||current.is(Blocks.ORANGE_STAINED_GLASS)||current.is(Blocks.TINTED_GLASS))){
                        level.setBlock(pos,Blocks.AIR.defaultBlockState(),Block.UPDATE_CLIENTS|Block.UPDATE_KNOWN_SHAPE);
                    }
                }
            }
        }
    }
    private static final List<Gate> GATES=List.of(
        new Gate(1,55,65,229,255), new Gate(4,98,65,239,249),
        new Gate(5,170,65,229,260), new Gate(7,230,65,225,265), new Gate(8,263,65,242,247),
        new Gate(9,278,67,180,216), new Gate(10,198,67,178,220), new Gate(12,-178,67,156,190),
        new Gate(13,191,67,167,175), new Gate(15,-109,71,199,276));
    void gates(ServerLevel level,int cleared) {
        if(ready(level))for(Gate gate:GATES)gate.update(level,this,cleared);
    }
}
