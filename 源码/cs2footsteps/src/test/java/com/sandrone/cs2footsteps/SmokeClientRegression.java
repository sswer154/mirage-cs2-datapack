package com.sandrone.cs2footsteps;

import static com.sandrone.cs2footsteps.SmokeVolumePayload.*;
import io.netty.buffer.Unpooled;
import java.util.Arrays;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

public final class SmokeClientRegression {
    private static final SmokeCloud.Scene ROOM = new SmokeCloud.Scene() {
        public int tint(BlockPos p) { return 0x324054; }
        public boolean solid(BlockPos p) { return p.getY() < 49; }
    };

    private static void check(boolean value, String reason) {
        if (!value) throw new AssertionError(reason);
    }

    static SmokeVolumePayload transfer(SmokeVolumePayload p) {
        var buf = Unpooled.buffer();
        try {
            CODEC.encode(buf, p);
            var received = CODEC.decode(buf);
            check(!buf.isReadable(), "boundary");
            return received;
        } finally { buf.release(); }
    }

    public static void main(String[] args) {
        var a = new BlockPos(-1250,50,2597);
        var eye = Vec3.atCenterOf(a);
        var dim = ResourceLocation.parse("minecraft:overworld");
        var cells = new short[27];
        var masks = new byte[27];
        Arrays.fill(masks, (byte)-1);
        int n = 0;
        for (int x = -1; x <= 1; x++) for (int y = -1; y <= 1; y++) for (int z = -1; z <= 1; z++)
            cells[n++] = (short)(index(x,y,z) | (Math.abs(x) + Math.abs(y) + Math.abs(z)) << 11);
        var full = transfer(new SmokeVolumePayload(Action.SPAWN, 44, dim, 30, a, 400, 6,12,60,12,cells,masks,List.of()));
        var cloud = new SmokeCloud(full, 2000);
        cloud.update(30, ROOM);
        check(cloud.shell.size() == 26, "cull core");
        check(cloud.shell.stream().filter(p -> (p.clip & 4) != 0).count() == 9, "floor clip");
        check(cloud.age(2001) == 31 && cloud.immersion(eye,30) > .99, "late join");
        check(cloud.immersion(eye.add(0,0,2),30) == 0, "outside");
        var tunnel = new Hole(true, eye.add(-3,0,0), eye.add(3,0,0), .52f, 31,9,11);
        var change = transfer(new SmokeVolumePayload(Action.HOLE,44,dim,31,a,0,0,0,0,0,null,null,List.of(tunnel)));
        cloud.apply(change,2001);
        cloud.update(31,ROOM);
        check(cloud.immersion(eye,31) == 0 && cloud.immersion(eye.add(0,.8,0),31) > 0, "tunnel");
        check(cloud.shell.stream().noneMatch(p -> Math.sqrt(tunnel.distanceSqr(p.x,p.y,p.z)) - p.size < .5199), "open rim");
        cloud.update(51,ROOM);
        check(cloud.immersion(eye,51) > .99 && cloud.shell.size() == 26, "recovery");
        check(cloud.fade(370) == .5 && !cloud.expired(2369) && cloud.expired(2370), "fade");
        cells[0] = (short)index(0,0,0);
        masks[0] = (byte)0xcc;
        var half = new SmokeCloud(transfer(new SmokeVolumePayload(Action.SPAWN,1,dim,0,a,400,6,12,60,0,
                new short[]{cells[0]},new byte[]{masks[0]},List.of())), 0);
        half.update(0, ROOM);
        check(half.shell.size() == 4 && half.immersion(eye.add(0,-.2,0),0) == 0
                && half.immersion(eye.add(0,.2,0),0) > 0, "slab");
        int dark = SmokeEffects.color(0,0,false), light = SmokeEffects.color(0,15,false);
        check((dark >> 16) < (dark & 255) && (light >> 16) > (light & 255) && light > dark, "night and day");
        check(SmokeEffects.color(5,0,true) > SmokeEffects.color(5,0,false), "red light");
        check(SmokeEffects.overlayAlpha(1, true) == 102 && SmokeEffects.overlayAlpha(1, false) == 253
                && SmokeEffects.overlayAlpha(0, false) == 0, "spectator overlay");
        check(SmokeEffects.fogDistance(48,0) == 48 && SmokeEffects.fogDistance(48,1) < .56f
                && SmokeEffects.fogDistance(.3f,1) == .3f && SmokeEffects.fogDistance(48,.005f) > 47,
                "blizzard and existing fog");
        check(transfer(remove(44,dim)).action() == Action.REMOVE, "remove");
        System.out.println("SmokeClientRegression passed");
    }
}
