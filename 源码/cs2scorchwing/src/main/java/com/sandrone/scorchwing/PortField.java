package com.sandrone.scorchwing;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/** A loaded campaign owns the active deck. Standalone labs remain roof-only. */
final class PortField {
    static boolean inside(ServerLevel level, Vec3 p) {
        Campaign c=Rainport.current(level);
        if(c==null || c.onRoof())return Arena.inside(p);
        return PortMap.inside(p) && PortMap.allowed(p,c.cleared);
    }
    static boolean player(ServerPlayer p){
        Campaign c=Rainport.current(p.serverLevel());
        return c==null ? Arena.participant(p) : c.active(p) && inside(p.serverLevel(),p.position());
    }
    static boolean ready(ServerLevel level){
        return Rainport.current(level)!=null || Arena.ready(level);
    }
    static Vec3 floor(Vec3 p) {
        return new Vec3(p.x,PortMap.deck(p),p.z);
    }
    private PortField(){}
}
