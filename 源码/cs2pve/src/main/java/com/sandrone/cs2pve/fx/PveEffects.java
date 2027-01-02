package com.sandrone.cs2pve.fx;

import com.sandrone.cs2pve.fx.PveBatch.Cue;
import com.sandrone.cs2pve.fx.PveBatch.Shape;
import com.sandrone.cs2pve.fx.PveBudget.Priority;
import java.util.Collection;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.function.Supplier;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** Server thread only except for the bounded client receiver. No client classes on a dedicated server. */
public final class PveEffects {
    private static final Map<Object,PveEffects> PENDING = new IdentityHashMap<>();
    private final ServerLevel level;
    private final Supplier<? extends Collection<ServerPlayer>> audience;
    private final PveBudget budget = new PveBudget();
    private static int clientSamples;
    private static boolean flashed;

    private PveEffects(ServerLevel level, Supplier<? extends Collection<ServerPlayer>> audience) {
        this.level = level;
        this.audience = audience;
    }

    public static PveEffects frame(Object session, ServerLevel level, Supplier<? extends Collection<ServerPlayer>> audience) {
        return PENDING.computeIfAbsent(session, key -> new PveEffects(level,audience));
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").optional().playToClient(PveBatch.TYPE,PveBatch.CODEC,(batch,ctx) -> {
            Level level = ctx.player().level();
            if (!level.isClientSide() || clientSamples >= PveBudget.CLIENT_SAMPLES) return;
            Vec3 eye = ctx.player().position();
            var random = level.getRandom();
            clientSamples += PveBudget.draw(batch.cues(),PveBudget.CLIENT_SAMPLES-clientSamples,false,
                    new Painter(eye) {
                        @Override void show(ParticleOptions type,boolean force,Vec3 at,int n,float x,float y,float z,float speed) {
                            if (type == net.minecraft.core.particles.ParticleTypes.FLASH) {
                                if (flashed) return;
                                flashed = true;
                            }
                            for (int i=0;i<n;i++) {
                                if (force) level.addParticle(type,true,at.x,at.y,at.z,0,0,0);
                                else level.addParticle(type,at.x+random.nextGaussian()*x,at.y+random.nextGaussian()*y,
                                        at.z+random.nextGaussian()*z,random.nextGaussian()*speed,
                                        random.nextGaussian()*speed,random.nextGaussian()*speed);
                            }
                        }
                    });
        });
    }

    public static void resetClientBudget() {
        clientSamples = 0;
        flashed = false;
    }

    public static void flush(MinecraftServer server, boolean stopping) {
        var it = PENDING.values().iterator();
        while (it.hasNext()) {
            PveEffects frame = it.next();
            if (frame.level.getServer() != server) continue;
            it.remove();
            if (!stopping) frame.send();
        }
    }

    private void send() {
        var viewers = new LinkedHashSet<>(audience.get());
        viewers.removeIf(p -> p == null || p instanceof net.neoforged.neoforge.common.util.FakePlayer
                || p.level() != level || p.connection == null || p.connection.getConnection() == null
                || !p.connection.getConnection().isConnected() || p.hasDisconnected() || p.isRemoved());
        if (viewers.isEmpty()) return;
        var legacy = new HashSet<ServerPlayer>();
        for (var player : viewers) if (!player.connection.hasChannel(PveBatch.TYPE)) legacy.add(player);
        int left = PveBudget.MAX_PACKETS;
        int perViewer = PveBudget.legacyShare(viewers.size(),legacy.size());
        for (var player : viewers) {
            if (left <= 0) break;
            Vec3 eye = player.getCamera().position();
            var cues = budget.select(eye,player);
            if (cues.isEmpty()) continue;
            // A single cloud is smaller as one vanilla packet, even for an upgraded peer.
            if (!legacy.contains(player) && !PveBudget.singleCloud(cues)) {
                PacketDistributor.sendToPlayer(player,new PveBatch(cues));
                left--;
            } else {
                left -= PveBudget.draw(cues,legacy.contains(player) ? Math.min(left,perViewer) : 1,true,new Painter(eye) {
                    @Override void show(ParticleOptions type,boolean force,Vec3 at,int n,float x,float y,float z,float speed) {
                        level.sendParticles(player,type,force,at.x,at.y,at.z,n,x,y,z,speed);
                    }
                });
            }
        }
    }

    private abstract static class Painter implements PveBatch.Emitter {
        private final Vec3 eye;
        private int last;
        private ParticleOptions particle;

        Painter(Vec3 eye) { this.eye = eye; }

        @Override public void add(int ink,boolean force,Vec3 at,int n,float dx,float dy,float dz,float speed) {
            if (eye.distanceToSqr(at) >= (force ? 64*64 : 32*32)) return;
            if (particle == null || last != ink) {
                last = ink;
                particle = Palette.particle(ink);
            }
            show(particle,force,at,n,dx,dy,dz,speed);
        }

        abstract void show(ParticleOptions type,boolean force,Vec3 at,int n,float x,float y,float z,float speed);
    }

    public void cloud(ServerPlayer viewer,ParticleOptions type,double x,double y,double z,int n,
                      double dx,double dy,double dz,double speed) {
        Vec3 at = new Vec3(x,y,z);
        if (n <= 0 || !valid(at) || !(dx>=0 && dy>=0 && dz>=0 && speed>=0)) return;
        int ink = Palette.ink(type);
        boolean trajectory = ink >>> 24 != 0 || ink == Palette.FLASH || ink == Palette.SONIC;
        budget.add(new Cue(Shape.CLOUD,at,ink,Math.min(n,ink == Palette.FLASH ? 1 : 16),
                        (float)Math.min(128,dx),(float)Math.min(128,dy),(float)Math.min(128,dz),(float)Math.min(2,speed)),
                trajectory ? Priority.TRAJECTORY : Priority.AMBIENT,viewer);
    }

    public void clearWarnings(ServerPlayer viewer) { budget.clearWarnings(viewer); }

    public void point(Vec3 at,DustParticleOptions ink) {
        if (valid(at)) budget.add(new Cue(Shape.CLOUD,at,Palette.ink(ink),1,0,0,0,0),Priority.AMBIENT,null);
    }

    public void line(ServerPlayer viewer,Vec3 from,Vec3 to,DustParticleOptions ink,double spacing,boolean warning) {
        if (!valid(from) || !valid(to) || !(spacing>0) || from.distanceToSqr(to)>255*255) return;
        int count = Math.clamp((long)Math.ceil(from.distanceTo(to)/spacing),1,PveBatch.MAX_POINTS-1)+1;
        budget.add(new Cue(Shape.LINE,from,Palette.ink(ink),count,(float)(to.x-from.x),(float)(to.y-from.y),
                (float)(to.z-from.z),0),warning ? Priority.WARNING : Priority.TRAJECTORY,viewer);
    }

    public void ring(ServerPlayer viewer,Vec3 center,double radius,DustParticleOptions ink,int n,double phase,
                     boolean dashed,boolean warning) {
        if (!valid(center) || !(radius>=0 && radius<=160) || !Double.isFinite(phase)) return;
        budget.add(new Cue(dashed ? Shape.DASH : Shape.RING,center,Palette.ink(ink),Math.clamp(n,3,PveBatch.MAX_POINTS),
                (float)radius,(float)(phase%Math.TAU),0,0),warning ? Priority.WARNING : Priority.TRAJECTORY,viewer);
    }

    /** Only the 20 segments actually exposed to fire on the server may be shown. */
    public void fireEdge(Vec3 center,double radius,DustParticleOptions ink,double phase,int mask) {
        if (!valid(center) || !(radius>=0 && radius<=160) || !Double.isFinite(phase) || mask<1 || mask >= (1<<20)) return;
        budget.add(new Cue(Shape.MASK,center,Palette.ink(ink),20,(float)radius,(float)(phase%Math.TAU),mask,0),
                Priority.TRAJECTORY,null);
    }

    public void arc(ServerPlayer viewer,Vec3 center,double radius,DustParticleOptions ink,double phase,double sweep) {
        if (!valid(center) || !(radius>=0 && radius<=160) || !Double.isFinite(phase) || !(sweep>0 && sweep<=Math.TAU)) return;
        budget.add(new Cue(Shape.ARC,center,Palette.ink(ink),16,(float)radius,(float)(phase%Math.TAU),
                (float)sweep,0),Priority.WARNING,viewer);
    }

    public void missile(Vec3 from,Vec3 to,int elapsed,int duration,boolean salvo) {
        if (!valid(from) || !valid(to) || from.distanceToSqr(to)>255*255 || duration<=0 || duration>PveBatch.MAX_POINTS) return;
        budget.add(new Cue(salvo ? Shape.SALVO : Shape.BARRAGE,from,0,duration,
                (float)(to.x-from.x),(float)(to.y-from.y),(float)(to.z-from.z),Math.clamp(elapsed,0,duration)),
                Priority.TRAJECTORY,null);
    }

    private static boolean valid(Vec3 point) {
        return Math.abs(point.x)<=30_000_000 && Math.abs(point.z)<=30_000_000 && Math.abs(point.y)<=8192;
    }
}
