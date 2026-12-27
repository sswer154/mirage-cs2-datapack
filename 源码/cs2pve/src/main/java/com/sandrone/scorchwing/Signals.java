package com.sandrone.scorchwing;

import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

final class Signals {
    static final DustParticleOptions RED = dust(1,.12,.035,1.55);
    static final DustParticleOptions FIRE = dust(1,.47,.045,1.45);
    static final DustParticleOptions CYAN = dust(.06,.91,1,1.2);
    static final DustParticleOptions WHITE = dust(1,.97,.85,1.2);
    static final DustParticleOptions VIOLET = dust(.63,.19,1,1.4);
    private static DustParticleOptions dust(double r,double g,double b,double s) {
        return new DustParticleOptions(new Vector3f((float)r,(float)g,(float)b),(float)s);
    }
    private final ServerLevel level;
    Signals(ServerLevel level){this.level=level;}
    void announce(String message){
        for(ServerPlayer p: Arena.players(level))p.displayClientMessage(Component.literal("§6灼翼  §f"+message),true);
    }
    void sound(Vec3 p,SoundEvent sound,float pitch){
        level.playSound(null,p.x,p.y,p.z,sound,SoundSource.HOSTILE,2.4F,pitch);
    }
    void point(Vec3 p,DustParticleOptions color) {
        var campaign=Rainport.current(level);
        for (ServerPlayer viewer:level.players()){
            if(viewer.distanceToSqr(p)<64*64 && (campaign==null || campaign.member(viewer)))
                level.sendParticles(viewer,color,true,p.x,p.y,p.z,1,0,0,0,0);
        }
    }
    void line(Vec3 a,Vec3 b,DustParticleOptions color,double spacing){
        int n=Math.max(1,(int)Math.ceil(a.distanceTo(b)/spacing));
        for(int i=0;i<=n;i++)point(a.lerp(b,(double)i/n),color);
    }
    void ring(Vec3 center,double r,DustParticleOptions color,int n,double rotate,boolean dashed) {
        for(int i=0;i<n;i++){
            if(dashed && i%6>=3)continue;
            double a=rotate+i*Math.PI*2/n;
            point(center.add(Math.cos(a)*r,0,Math.sin(a)*r),color);
        }
    }
    void burst(Vec3 center){
        level.sendParticles(ParticleTypes.EXPLOSION,center.x,center.y+.6,center.z,3,1,.3,1,0);
        level.sendParticles(ParticleTypes.FLAME,center.x,center.y+.3,center.z,24,.8,.4,.8,.13);
        sound(center,SoundEvents.GENERIC_EXPLODE.value(),.9F);
    }
    void bounds(AABB box,DustParticleOptions color) {
        Vec3[] ends = new Vec3[8];
        for(int i=0;i<8;i++)ends[i]=new Vec3((i&1)==0?box.minX:box.maxX,(i&2)==0?box.minY:box.maxY,(i&4)==0?box.minZ:box.maxZ);
        for(int i=0;i<8;i++){
            point(ends[i],color);
            for(int bit=1;bit<=4;bit*=2) if((i&bit)==0)point(ends[i].lerp(ends[i|bit],.5),color);
        }
    }
    void overlay(ScorchwingEntity boss){
        if(boss.tickCount%10==0){
            for(var p:boss.getParts()){
                DustParticleOptions c=switch(p.partName()){
                    case "head" -> RED; case "core" -> FIRE;
                    case "engine_l","engine_r" -> CYAN;
                    default -> VIOLET;
                };
                bounds(p.getBoundingBox(),c);
            }
        }
        if(boss.tickCount%20==0){
            var arena=boss.encounter.arena;
            for(var pillar:arena.PILLARS)ring(pillar.feet().add(0,.12,0),pillar.radius()+.25,CYAN,20,0,false);
            ring(arena.CENTER.add(0,10,0),8,WHITE,36,0,true);
            ring(arena.CENTER.add(0,.1,0),Arena.RADIUS,WHITE,80,0,true);
        }
    }
}
