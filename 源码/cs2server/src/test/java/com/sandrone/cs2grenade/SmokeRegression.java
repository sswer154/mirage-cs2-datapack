package com.sandrone.cs2grenade;

import static com.sandrone.cs2grenade.SmokeVolumePayload.*;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;

public final class SmokeRegression {
    private static final Vec3 LEFT = new Vec3(-3, .5, .5), RIGHT = new Vec3(3, .5, .5);
    private static final SmokeVoxelVolume ONE = grid((x,y,z) -> x == 0 && y == 0 && z == 0 ? 255 : 0);
    private static int checks;

    private static SmokeVoxelVolume grid(SmokeVoxelVolume.Space space) {
        return new SmokeVoxelVolume(BlockPos.ZERO, 1, 6, 220, space);
    }

    private static void check(boolean ok, String message) {
        checks++;
        if (!ok) throw new AssertionError(message);
    }

    private static void obstacles() {
        if (net.neoforged.fml.loading.LoadingModList.get() == null)
            net.neoforged.fml.loading.LoadingModList.of(List.of(), List.of(), List.of(), new ArrayList<>(), java.util.Map.of());
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        var level = EmptyBlockGetter.INSTANCE;
        for (var b : List.of(Blocks.CHAIN, Blocks.OAK_FENCE, Blocks.GLASS_PANE, Blocks.IRON_BARS,
                Blocks.WHITE_CARPET, Blocks.SPRUCE_SLAB, Blocks.OAK_STAIRS, Blocks.COBBLESTONE_WALL,
                Blocks.OAK_TRAPDOOR)) {
            int free = SmokeVoxelVolume.openMask(b.defaultBlockState(), level, BlockPos.ZERO);
            check(free == 255, "partial cell fills completely " + b);
            var surrounded = grid((x,y,z) -> Math.abs(x) + Math.abs(y) + Math.abs(z) == 1 ? free : 255);
            check(surrounded.cells.length == grid((x,y,z) -> 255).cells.length, "six open neighbours " + b);
            check(new SmokeRay(new Vec3(.02,.02,.5), new Vec3(2.7,.02,.5))
                    .obscured(surrounded, 15, List.of(), 20), "no floor seam");
        }
        var door = Blocks.OAK_DOOR.defaultBlockState();
        check(SmokeVoxelVolume.openMask(door, level, BlockPos.ZERO) == 0
                && SmokeVoxelVolume.openMask(door.setValue(DoorBlock.OPEN, true), level, BlockPos.ZERO) == 255,
                "door boundary");
        check(SmokeVoxelVolume.openMask(Blocks.GLASS.defaultBlockState(), level, BlockPos.ZERO) == 0
                && SmokeVoxelVolume.openMask(Blocks.STONE.defaultBlockState(), level, BlockPos.ZERO) == 0, "solid walls");
        check(GrenadeManager.smokeBlastRadius(6) == 9 && GrenadeManager.smokeBlastRadius(4) == 7
                && GrenadeManager.smokeBlastRadius(0) == 0, "blast radius only");
    }

    private static void propagation() {
        var room = grid((x,y,z) -> x == 1 || y == -1 || y == 2 ? 0 : 255);
        for (int cell : room.cells) {
            int i = cell & 2047;
            check(x(i) < 1 && y(i) >= 0 && y(i) < 2, "wall/floor leak");
        }
        var door = grid((x,y,z) -> x != 1 || y == 0 && z == 1 ? 255 : 0);
        check(door.contains(new Vec3(2.5, .5, .5), 15), "doorway detour");
        check(!door.contains(new Vec3(2.5, .5, .5), 3), "distance propagation");
        var corner = grid((x,y,z) -> x == 0 && z == 0 || x == 1 && z == 1 ? 255 : 0);
        check(!corner.contains(new Vec3(1.1, .1, 1.1), 15), "diagonal leak");
        // Older encoded masks still need to respect disconnected partial cells.
        var slab = grid((x,y,z) -> y == -1 ? 0xcc : 255);
        check(slab.contains(new Vec3(.2, -.25, .2), 1) && !slab.contains(new Vec3(.2, -.75, .2), 15)
                && !slab.contains(new Vec3(.2, -1.25, .2), 15), "half slab is not a vertical passage");
        var stair = grid((x,y,z) -> y != 0 || z != 0 ? 0 : x == 1 ? 0xcc : 255);
        check(stair.contains(new Vec3(2.5, .9, .2), 15), "upper half passage");
        check(!new SmokeRay(LEFT.add(0,-.25,0), RIGHT.add(0,-.25,0)).obscured(
                grid((x,y,z) -> y == 0 && x == 0 && z == 0 ? 0xcc : 0), 15, List.of(), 0), "lower half blocked");
        var pocket = grid((x,y,z) -> y == 0 && z == 0 ? (x == 0 || x == 2 ? 255 : x == 1 ? 0x81 : 0) : 0);
        check(!pocket.contains(new Vec3(2.1,.1,.1), 15), "disconnected cavities");
        var small = new SmokeVoxelVolume(BlockPos.ZERO, 1, 2, 240, (x,y,z) -> 255);
        check(small.contains(new Vec3(2.5,.5,.5),15) && !small.contains(new Vec3(3.5,.5,.5),15), "configured radius");
        var fall = grid((x,y,z) -> 255);
        check(fall.cells.length == 220 && fall.contains(new Vec3(.5,-3.5,.5), 15), "bounded drop");
        check(fall.contains(new Vec3(.5,.5,.5), 0) && !fall.contains(new Vec3(1.5,.5,.5), 0), "seed");
        check(front(0,12,8) == 0 && front(12,12,8) == 8 && front(6,12,8) > 4, "ease out");
        check(grid((x,y,z) -> 0).cells.length == 0, "no jump out of a solid");
    }

    private static void smallShots() {
        var recent = new java.util.ArrayList<Hole>();
        var shot = new Hole(true, LEFT, RIGHT, .18f, 4, 2, 4);
        check(!SmokeZone.acceptShot(recent, shot, 0) && recent.isEmpty(), "zero disables tunnels");
        check(SmokeZone.acceptShot(recent, shot, 3), "first tracer");
        check(!new SmokeRay(LEFT, RIGHT).obscured(ONE, 0, List.of(shot), 4), "on axis");
        check(new SmokeRay(LEFT.add(0,.2,0), RIGHT.add(0,.2,0)).obscured(ONE, 0, List.of(shot), 4),
                "off axis remains occluded");
        check(shot.radiusAt(8) < .091 && shot.expired(10), "four tick refill");
        for (int i = 5; i < 16; i++) {
            check(!SmokeZone.acceptShot(recent, new Hole(true, RIGHT.add(0,.1,0), LEFT, .18f, i, 2, 4), 3),
                    "reversed automatic fire cannot sustain a tunnel");
        }
        check(SmokeZone.acceptShot(recent, new Hole(true, LEFT, RIGHT, .18f, 16, 2, 4), 3), "lane recovers");
        for (int i = 1; i <= 3; i++) {
            var h = new Hole(true, LEFT.add(0,i,0), RIGHT.add(0,i,0), .18f, 16, 2, 4);
            check(SmokeZone.acceptShot(recent, h, 3) == (i < 3), "three slot cap");
        }
        check(new SmokeVoxelVolume(BlockPos.ZERO, 1, 6, 220, (x,y,z) -> 0x80).cells.length == 0,
                "no automatic jump into a disconnected pocket");
    }

    private static void rays() {
        var entry = new SmokeRay(LEFT, RIGHT).contact(ONE, 0);
        var reverse = new SmokeRay(RIGHT, LEFT).contact(ONE, 0);
        check(entry != null && ONE.contains(entry, 0) && reverse != null && ONE.contains(reverse, 0)
                && entry.x < reverse.x, "actual smoke cells from each direction");
        check(new SmokeRay(LEFT, LEFT).contact(ONE, 0) == null
                && new SmokeRay(LEFT.add(0, 2, 0), RIGHT.add(0, 2, 0)).contact(ONE, 0) == null, "no false crossing");
        var he = new Hole(false, new Vec3(.5,.5,.5), new Vec3(.5,.5,.5), 1, 4, 20, 70);
        var shot = new Hole(true, LEFT, RIGHT, .52f, 4, 9, 11);
        check(new SmokeRay(LEFT, RIGHT).obscured(ONE, 0, List.of(), 1), "axis parallel");
        check(new SmokeRay(RIGHT, LEFT).obscured(ONE, 0, List.of(), 1), "reverse");
        check(!new SmokeRay(LEFT, RIGHT).obscured(ONE, 0, List.of(he), 24)
                && new SmokeRay(LEFT, RIGHT).obscured(ONE, 0, List.of(he), 94), "blast timing");
        check(!new SmokeRay(LEFT, RIGHT).obscured(ONE, 0, List.of(shot), 13)
                && new SmokeRay(LEFT, RIGHT).obscured(ONE, 0, List.of(shot), 24), "tunnel timing");
        check(!new SmokeRay(new Vec3(.5,-1,.5),new Vec3(.5,2,.5)).obscured(ONE, 0, List.of(shot), 10),
                "perpendicular tunnel");
        var shortShot = new Hole(true, LEFT, new Vec3(-.8,.5,.5), .52f, 4, 9, 11);
        check(new SmokeRay(LEFT, RIGHT).obscured(ONE, 0, List.of(shortShot), 10), "finite tunnel");
        check(new SmokeRay(LEFT, RIGHT).passage(ONE, 0, List.of(shot), 13) >= .5
                && new SmokeRay(LEFT, RIGHT).passage(ONE, 0, List.of(he), 24) == 0,
                "repeat shot through a bullet channel vs clear blast opening");
        check(SmokeProjectiles.track(.04, true) && !SmokeProjectiles.track(.04, false)
                && !SmokeProjectiles.track(Double.NaN, true) && !SmokeProjectiles.track(0, true),
                "slow rounds, stationary and invalid projectiles");
        var layered = new SmokeRay(LEFT, RIGHT);
        check(!layered.obscured(ONE, 0, List.of(he), 5) && layered.obscured(ONE, 0, List.of(), 5),
                "hole cannot remove another volume");
        var grazing = new SmokeRay(LEFT, new Vec3(.49,.5,.5));
        check(!grazing.obscured(ONE, 0, List.of(), 0) && !grazing.obscured(ONE, 0, List.of(), 0), "overlap not double counted");
        check(new SmokeRay(LEFT, new Vec3(.5,.5,.5)).obscured(ONE, 0, List.of(), 0), "inclusive threshold");
        check(!new SmokeRay(LEFT, LEFT).obscured(ONE, 0, List.of(), 0), "zero length");
        check(!new SmokeRay(new Vec3(0,1,.5), new Vec3(1,1,.5)).obscured(ONE,0,List.of(),1), "outside face");
        check(new SmokeRay(new Vec3(0,0,0),new Vec3(1,1,1)).obscured(ONE,0,List.of(),1), "corner tie");
        var rng = new java.util.Random(1314);
        for (int n = 0; n < 500; n++) {
            Vec3 a = new Vec3(-1, rng.nextDouble()*2-.5, rng.nextDouble()*2-.5);
            Vec3 b = new Vec3(2, rng.nextDouble()*2-.5, rng.nextDouble()*2-.5);
            var cut = new Hole(true, new Vec3(.1,.2,.3), new Vec3(.7,.8,.6), .22f, 0, 9, 11);
            int occupied = 0;
            for (int j = 0; j < 4096; j++) {
                Vec3 p = a.lerp(b, (j + .5) / 4096);
                if (ONE.contains(p,0) && !cut.clears(p.x,p.y,p.z,1)) occupied++;
            }
            double metres = a.distanceTo(b) * occupied / 4096;
            if (Math.abs(metres - .5) > .003)
                check(new SmokeRay(a,b).obscured(ONE,0,List.of(cut),1) == (metres >= .5), "DDA oracle " + n);
        }
    }

    private static void protocol() {
        var holes = new ArrayList<Hole>();
        for (int i = 0; i < 100; i++) append(holes, new Hole(true, LEFT, RIGHT, .52f, i, 9, 11),12);
        check(holes.size() == 12 && holes.getFirst().born() == 88, "shotgun cap");
        var blast = new Hole(false, LEFT, LEFT, 6, 100, 20, 70);
        append(holes, blast, 12);
        check(holes.size() == 13, "separate HE quota");
        var disabled = new ArrayList<Hole>();
        append(disabled, new Hole(true, LEFT, RIGHT, .52f, 0,9,11),0);
        check(disabled.isEmpty(), "disabled bullet channels");
        var zone = grid((x,y,z) -> 255);
        var dim = ResourceLocation.parse("minecraft:overworld");
        var malformed = Unpooled.buffer();
        try {
            malformed.writeByte(99);
            CODEC.decode(malformed);
            throw new AssertionError("invalid action");
        } catch (IllegalArgumentException expected) {
            check(!malformed.isReadable(), "reject unknown action");
        } finally { malformed.release(); }
        for (Action kind : Action.values()) {
            var p = new SmokeVolumePayload(kind, 7, dim, 100, BlockPos.ZERO, 400, 6, 12, 60, 12,
                    zone.cells, zone.masks, kind == Action.SPAWN ? List.of() : holes);
            var buf = Unpooled.buffer();
            try {
                CODEC.encode(buf, p);
                int size = buf.readableBytes();
                var decoded = CODEC.decode(buf);
                check(decoded.action() == kind && decoded.id() == 7 && !buf.isReadable(), "packet boundary");
                if (kind == Action.SPAWN) check(size <= 490 && java.util.Arrays.equals(zone.cells,decoded.cells()), "packed spawn");
                if (kind == Action.HOLE) check(decoded.holes().equals(holes), "delta");
                System.out.println("smoke_v1 " + kind + " bytes=" + size);
            } finally { buf.release(); }
        }
    }

    public static void main(String[] args) {
        obstacles();
        propagation();
        smallShots();
        rays();
        protocol();
        System.out.println("SmokeRegression passed " + checks);
    }
}
