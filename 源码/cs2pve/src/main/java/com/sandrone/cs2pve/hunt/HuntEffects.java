package com.sandrone.cs2pve.hunt;

import com.sandrone.cs2pve.fx.PveEffects;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

/** Keep the original spatial falloff without broadcasting Hunt effects to bystanders. */
final class HuntEffects {
    static void sound(HuntSession session, BlockPos pos, SoundEvent sound, SoundSource source, float volume, float pitch) {
        Vec3 center = Vec3.atCenterOf(pos);
        double radius = sound.getRange(volume);
        var packet = new ClientboundSoundPacket(BuiltInRegistries.SOUND_EVENT.wrapAsHolder(sound),
                source, center.x, center.y, center.z, volume, pitch, session.level.getRandom().nextLong());
        for (var player : session.observers()) {
            if (HuntBossWire.connected(player) && player.level() == session.level
                    && player.position().distanceToSqr(center) < radius * radius) {
                player.connection.send(packet);
            }
        }
    }

    static <T extends ParticleOptions> void particles(HuntSession session, T options, double x, double y, double z,
                                                     int count, double dx, double dy, double dz, double speed) {
        frame(session).cloud(null,options,x,y,z,count,dx,dy,dz,speed);
    }

    private static PveEffects frame(HuntSession session) {
        return PveEffects.frame(session,session.level,() -> session.isEnded() ? List.of() : session.observers());
    }

    /** The existing timed mesh takes precedence. Only clients without it receive particle contours. */
    static void telegraphs(HuntSession session, ServerPlayer viewer, List<HuntTelegraph> list) {
        if (!HuntBossWire.connected(viewer)) return;
        if (viewer.connection.hasChannel(HuntWire.TelegraphBatchPayload.TYPE)) {
            HuntWire.sendTelegraphs(viewer,list);
            return;
        }
        PveEffects fx = frame(session);
        fx.clearWarnings(viewer);
        for (int i=0;i<Math.min(32,list.size());i++) {
            HuntTelegraph t = list.get(i);
            if (t.remainingTicks() <= 0 || !t.validForDraw()) continue;
            int rgb = t.colorRgb();
            var color = new DustParticleOptions(new Vector3f(((rgb>>>16)&255)/255f,((rgb>>>8)&255)/255f,
                    (rgb&255)/255f),1.45f);
            Vec3 center = new Vec3(t.x(),t.y(),t.z());
            switch (t.shape()) {
                case CIRCLE, SAFE_ZONE -> fx.ring(viewer,center,t.radius(),color,32,0,false,true);
                case BEAM -> fx.line(viewer,center,new Vec3(t.endX(),t.endY(),t.endZ()),color,.55,true);
                case CONE -> {
                    double sweep = Math.toRadians(t.angleDeg());
                    double start = Math.toRadians(t.yawDeg()+90)-sweep*.5;
                    fx.arc(viewer,center,t.radius(),color,start,sweep);
                    for (int side=0;side<2;side++) {
                        double angle = start+side*sweep;
                        fx.line(viewer,center,center.add(Math.cos(angle)*t.radius(),0,Math.sin(angle)*t.radius()),
                                color,.6,true);
                    }
                }
                case RECT -> {
                    double x = HuntTelegraph.forwardX(t.yawDeg()), z = HuntTelegraph.forwardZ(t.yawDeg());
                    Vec3 side = new Vec3(z,0,-x).scale(t.width()*.5);
                    Vec3 end = center.add(x*t.length(),0,z*t.length());
                    fx.line(viewer,center.subtract(side),end.subtract(side),color,.6,true);
                    fx.line(viewer,center.add(side),end.add(side),color,.6,true);
                    fx.line(viewer,center.subtract(side),center.add(side),color,.6,true);
                    fx.line(viewer,end.subtract(side),end.add(side),color,.6,true);
                }
            }
        }
    }

    private HuntEffects() {}
}
