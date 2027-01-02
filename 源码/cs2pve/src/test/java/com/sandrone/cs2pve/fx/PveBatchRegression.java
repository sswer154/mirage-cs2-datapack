package com.sandrone.cs2pve.fx;

import com.sandrone.cs2pve.fx.PveBatch.Cue;
import com.sandrone.cs2pve.fx.PveBatch.Shape;
import com.sandrone.cs2pve.fx.PveBudget.Priority;
import com.sandrone.scorchwing.BossRules;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.world.phys.Vec3;

/** Deterministic codec/sampling checks. Traffic numbers are simulated payload bytes, not a socket capture. */
public final class PveBatchRegression {
    private static final int RED = 0x60FF2200;
    private static final Vec3 CENTER = new Vec3(29_999_000.5,80,-29_999_000.5);
    private static final Cue RING = new Cue(Shape.RING,CENTER,RED,28,3.5f,0,0,0);
    private static final Cue SMOKE = cloud(Palette.SMOKE,4);

    public static void run() {
        geometry();
        malformed();
        quotas();
        traffic();
        System.out.println("PveBatchRegression PASS");
    }

    private static Cue cloud(int ink,int count) {
        return new Cue(Shape.CLOUD,CENTER,ink,count,.12f,.10f,.12f,.03f);
    }

    private static void check(boolean ok,String what) {
        if (!ok) throw new AssertionError(what);
    }

    private static List<Vec3> points(Cue cue,int room) {
        List<Vec3> result = new ArrayList<>();
        cue.emit(room,(ink,force,p,n,x,y,z,speed) -> result.add(p));
        return result;
    }

    private static void geometry() {
        Cue line = new Cue(Shape.LINE,CENTER,RED,48,12,4,-2,0);
        Cue dash = new Cue(Shape.DASH,CENTER,RED,42,3,.2f,0,0);
        Cue arc = new Cue(Shape.ARC,CENTER,RED,16,4,0,(float)Math.PI,0);
        Cue mask = new Cue(Shape.MASK,CENTER,RED,20,4,0,(1<<0)|(1<<5)|(1<<10),0);
        Cue salvo = new Cue(Shape.SALVO,CENTER,0,30,10,0,2,15);
        Cue barrage = new Cue(Shape.BARRAGE,CENTER,0,28,10,0,2,14);
        check(points(line,4).getFirst().equals(CENTER) && points(line,4).getLast().equals(CENTER.add(12,4,-2)),
                "line endpoints");
        check(points(dash,48).size()==21,"three on, three off");
        check(points(arc,6).getLast().distanceTo(CENTER.add(-4,0,0)) < 1e-5,"fan end");
        check(points(mask,48).size()==3 && points(mask,48).get(1).distanceTo(CENTER.add(0,0,4))<1e-5,
                "never fill a blocked fire lane");
        var circle = points(RING,8);
        check(circle.get(0).distanceTo(circle.get(4))>6.99 && circle.get(2).distanceTo(circle.get(6))>6.99,
                "sparse fallback covers the full perimeter");
        check(salvo.missile().equals(CENTER.add(5,11,1)) && barrage.missile().equals(CENTER.add(5,5,1)),
                "actual salvo and barrage midpoints");
        check(line.nearby(CENTER.add(69,4,-2)) && !line.nearby(CENTER.add(80,0,0)),"nearest line distance");
        check(RING.nearby(CENTER.add(65,0,0)) && !SMOKE.nearby(CENTER.add(32,0,0)),"observer cutoff");
        var other = new Cue(Shape.CLOUD,CENTER.add(.111,.231,-.877),RED,4,.04f,.04f,.08f,.02f);
        var batch = new PveBatch(List.of(line,RING,dash,arc,mask,salvo,barrage,SMOKE,other));
        ByteBuf buf=Unpooled.buffer();
        try {
            PveBatch.CODEC.encode(buf,batch);
            var copy=PveBatch.CODEC.decode(buf);
            check(buf.readableBytes()==0 && batch.cues().subList(0,7).equals(copy.cues().subList(0,7)),"wire geometry");
            var end=copy.cues().getLast();
            check(end.ink()==RED && end.at().distanceTo(other.at())<.028 && Math.abs(end.d()-.02f)<.0001,
                    "world-edge precision and dust");
        } finally { buf.release(); }
    }

    private static void reject(Runnable action) {
        try { action.run(); }
        catch (IllegalArgumentException | IndexOutOfBoundsException expected) { return; }
        throw new AssertionError("malformed effect accepted");
    }

    private static void malformed() {
        reject(() -> new Cue(Shape.RING,CENTER,RED,49,1,0,0,0));
        reject(() -> new Cue(Shape.LINE,CENTER,RED,8,300,0,0,0));
        reject(() -> new Cue(Shape.MASK,CENTER,RED,20,1,0,1<<20,0));
        reject(() -> new Cue(Shape.ARC,CENTER,RED,10,1,0,Float.MAX_VALUE,0));
        reject(() -> new Cue(Shape.BARRAGE,CENTER,0,28,10,0,0,29));
        reject(() -> cloud(45,1));
        reject(() -> cloud(Palette.FLASH,2));
        ByteBuf buf=Unpooled.buffer();
        try {
            buf.writeByte(65);
            reject(() -> PveBatch.CODEC.decode(buf));
            PveBatch.CODEC.encode(buf.clear(),new PveBatch(List.of(RING)));
            buf.setByte(25,255);
            reject(() -> PveBatch.CODEC.decode(buf));
            PveBatch.CODEC.encode(buf.clear(),new PveBatch(List.of(RING)));
            buf.setFloat(37,Float.NaN);
            reject(() -> PveBatch.CODEC.decode(buf));
            PveBatch.CODEC.encode(buf.clear(),new PveBatch(List.of(RING)));
            buf.writerIndex(buf.writerIndex()-1);
            reject(() -> PveBatch.CODEC.decode(buf));
        } finally { buf.release(); }
    }

    private static void quotas() {
        PveBudget queue = new PveBudget();
        Object owner = new Object(), other = new Object();
        for (int i=0;i<1000;i++) queue.add(SMOKE,Priority.AMBIENT,null);
        queue.add(RING,Priority.WARNING,owner);
        var visible=queue.select(CENTER,owner);
        check(visible.size()==64 && visible.getFirst()==RING,"late warning ahead of saturated smoke");
        check(!queue.select(CENTER,other).contains(RING) && queue.select(CENTER.add(99,0,0),owner).isEmpty(),
                "private visibility and distance");
        queue.clearWarnings(owner);
        check(!queue.select(CENTER,owner).contains(RING),"latest snapshot cancels earlier warning");
        check(PveBudget.draw(List.of(RING),1,true,new Counter())==0,"avoid a misleading single dot");
        for (int i=0;i<128;i++) queue.add(RING,Priority.WARNING,null);
        visible=queue.select(CENTER,owner);
        for (boolean legacy : new boolean[]{false,true}) {
            int cap = legacy ? PveBudget.LEGACY_PACKETS : PveBudget.CLIENT_SAMPLES;
            Counter out = new Counter();
            int used = PveBudget.draw(visible,cap,legacy,out);
            check(used<=cap && used==(legacy ? out.packets : out.samples),"bounded work");
            check(out.samples<=(legacy ? PveBudget.LEGACY_SAMPLES : PveBudget.CLIENT_SAMPLES),"particle quota");
        }
        for (int modern=0; modern<=12; modern++) {
            for (int old=1; old<=32; old++) {
                int share=PveBudget.legacyShare(old+modern,old);
                check(share>0 && share<=96 && old*share+modern<=512,"whole session quota");
            }
        }
        check(PveBudget.singleCloud(List.of(SMOKE)) && !PveBudget.singleCloud(List.of(RING)),"one cloud stays vanilla");
    }

    private static final class Counter implements PveBatch.Emitter {
        int samples, packets, bytes;
        public void add(int ink,boolean force,Vec3 at,int count,float x,float y,float z,float speed) {
            samples+=count;
            packets++;
            // Vanilla 1.21.1 payload: force, xyz, spread, speed, count, one-byte type and optional dust.
            bytes+=46+(ink>>>24==0?0:16);
        }
    }

    private static final class Traffic {
        final Counter before=new Counter(), after=new Counter(), legacy=new Counter();

        void frame(List<Cue> cues) {
            if (cues.isEmpty()) return;
            for (Cue cue:cues) cue.emit(cue.samples(),before);
            PveBudget queue = new PveBudget();
            for (Cue cue:cues) {
                Priority rank = cue.geometry() ? Priority.WARNING :
                        (cue.trail() || cue.ink() >>> 24 != 0) ? Priority.TRAJECTORY : Priority.AMBIENT;
                queue.add(cue,rank,null);
            }
            cues=queue.select(CENTER,this);
            PveBudget.draw(cues,PveBudget.LEGACY_PACKETS,true,legacy);
            if (PveBudget.singleCloud(cues)) {
                PveBudget.draw(cues,1,true,after);
                return;
            }
            ByteBuf buf=Unpooled.buffer();
            try {
                PveBatch.CODEC.encode(buf,new PveBatch(cues));
                after.packets++;
                after.bytes+=buf.readableBytes()+1+PveBatch.TYPE.id().toString().length();
                PveBatch decoded=PveBatch.CODEC.decode(buf);
                Counter client=new Counter();
                int used=PveBudget.draw(decoded.cues(),PveBudget.CLIENT_SAMPLES,false,client);
                check(used==client.samples && used<=PveBudget.CLIENT_SAMPLES,"actual client quota");
                after.samples+=client.samples;
            } finally { buf.release(); }
        }

        void report(String scenario,int ticks) {
            double factor=4*20d/ticks;
            for (Counter row:List.of(before,after,legacy)) {
                String tag=row==before?"vanilla":row==after?"batch":"fallback";
                System.out.printf(Locale.ROOT,"%s %-8s 4 viewers %.1f pkt/s %.2f KB/s %.1f particles/s/viewer%n",
                        scenario,tag,row.packets*factor,row.bytes*factor/1000,row.samples*factor/4);
            }
            check(after.packets*2<before.packets && after.bytes*2<before.bytes,"traffic reduction "+scenario);
        }
    }

    private static void traffic() {
        int waves=BossRules.BARRAGE_WAVES_HELL, ticks=BossRules.barrageDuration(waves);
        Traffic port=new Traffic();
        for (int age=1;age<=ticks;age++) {
            List<Cue> cues=new ArrayList<>();
            for (int k=0;k<waves;k++) {
                int t=age-BossRules.BARRAGE_ASCENT-k*BossRules.BARRAGE_INTERVAL;
                if (t<0 || t>BossRules.BARRAGE_LOCK) continue;
                for (int i=0;i<8;i++) {
                    Vec3 pos=CENTER.add(i*2,0,k*2);
                    if (t==BossRules.BARRAGE_LOCK) {
                        cues.add(cloud(9,3));
                        cues.add(cloud(Palette.FLAME,16));
                        port.before.samples+=24-16;
                    } else {
                        if (t%3==0) cues.add(new Cue(BossRules.BARRAGE_LOCK-t<=10?Shape.RING:Shape.DASH,
                                pos,RED,28,(float)BossRules.BARRAGE_RADIUS,.3f,0,0));
                        if (age%2==0) cues.add(new Cue(Shape.BARRAGE,CENTER,0,BossRules.BARRAGE_LOCK,
                                i*2,0,k*2,t));
                    }
                }
            }
            port.frame(cues);
        }
        port.report("Rainport",ticks);

        Traffic hunt=new Traffic();
        for (int tick=0;tick<20;tick++) {
            List<Cue> cues=new ArrayList<>();
            // Concurrent impacts on four actors plus four visible acid trails. No extra Hunt mesh traffic.
            for (int i=0;i<4;i++) cues.add(cloud(5,4));
            for (int i=0;i<4;i++) cues.add(cloud(0x569EFF14,4));
            if (tick==19) {
                cues.add(cloud(2,16));
                hunt.before.samples+=25-16;
            }
            hunt.frame(cues);
        }
        hunt.report("Hunt",20);
    }
}
