package com.sandrone.scorchwing;

import java.util.*;
import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.phys.Vec3;

/** Per-run scenery. Displays are sent to individual clients and never enter the world or its save. */
final class PortScenery {
    private enum Kind {
        MAIN("◆ 主线",ChatFormatting.GOLD), SIDE("◇ 支援",ChatFormatting.LIGHT_PURPLE),
        SHOP("▣ 整备",ChatFormatting.AQUA), AMMO("＋ 补给",ChatFormatting.GREEN);
        final String badge;
        final ChatFormatting color;
        Kind(String badge,ChatFormatting color){this.badge=badge;this.color=color;}
    }
    private record Sign(Vec3 at,ClientboundAddEntityPacket spawn,ClientboundSetEntityDataPacket data){}
    private final Map<ServerPlayer,Set<Integer>> shown=new IdentityHashMap<>();
    private List<Sign> signs;

    private static Sign sign(Campaign c,Vec3 floor,Kind kind,String label){
        Vec3 at=floor.add(0,kind==Kind.SHOP?2.98:2.22,0);
        var caption=Component.literal(kind.badge+" · "+label+(kind==Kind.SHOP?" [右键海晶灯]":""))
                .withStyle(kind.color,ChatFormatting.BOLD);
        // Use the vanilla display codec and allocator, so no entity metadata indices
        // are hardcoded and these IDs cannot collide with server-tracked entities.
        var display=new Display.TextDisplay(EntityType.TEXT_DISPLAY,c.level);
        var tag=new CompoundTag();
        tag.putString("text",Component.Serializer.toJson(caption,c.level.registryAccess()));
        tag.putString("billboard","center");
        tag.putString("alignment","center");
        tag.putBoolean("shadow",true);
        tag.putBoolean("see_through",false);
        tag.putFloat("view_range",.28f);
        tag.putInt("background",-955374320);
        display.load(tag);
        int id=display.getId();
        return new Sign(at,new ClientboundAddEntityPacket(id,display.getUUID(),at.x,at.y,at.z,
                0,0,display.getType(),0,Vec3.ZERO,0),
                new ClientboundSetEntityDataPacket(id,display.getEntityData().getNonDefaultValues()));
    }

    // campaign_world.py reads this list when laying out the corresponding floor lights.
    private static List<Sign> markers(Campaign c){
        var m=c.map;
        return List.of(
            sign(c,m.SHOP1,Kind.SHOP,"泊位终端"),sign(c,m.SHOP2,Kind.SHOP,"吊装终端"),
            sign(c,m.SHOP3,Kind.SHOP,"二号仓终端"),sign(c,m.SHOP4,Kind.SHOP,"天台终端"),
            sign(c,m.AMMO1,Kind.AMMO,"弹药"),sign(c,m.AMMO2,Kind.AMMO,"弹药"),
            sign(c,m.AMMO3,Kind.AMMO,"弹药"),sign(c,m.VALVE,Kind.MAIN,"液压阀"),
            sign(c,m.CRANE,Kind.MAIN,"吊机控制"),sign(c,m.AUX,Kind.SIDE,"保全吊机设备"),
            sign(c,m.RELAY_A,Kind.MAIN,"北侧诱导器"),sign(c,m.RELAY_B,Kind.MAIN,"南侧诱导器"),
            sign(c,m.BEACON,Kind.MAIN,"破障信标"),sign(c,m.SUPPLY,Kind.SIDE,"摧毁导弹补给"),
            sign(c,m.AA,Kind.SIDE,"启动防空炮"),sign(c,m.AMMO,Kind.AMMO,"广场弹药补给"),
            sign(c,m.LIFT,Kind.MAIN,"登顶电梯"),sign(c,m.ROOF_AMMO,Kind.AMMO,"天台弹药补给"));
    }

    static void tick(Campaign c){
        if(c.now()%10!=0||Rainport.current(c.level)!=c)return;
        var scene=c.scenery;
        var online=c.online();
        for(var p:List.copyOf(scene.shown.keySet()))if(!online.contains(p))hide(c,p);
        if(online.isEmpty())return;
        if(scene.signs==null)scene.signs=markers(c);
        for(var p:online){
            if(p.connection==null||p.hasDisconnected())continue;
            var ids=scene.shown.computeIfAbsent(p,key->new HashSet<>());
            for(var s:scene.signs){
                int id=s.spawn.getId();
                double distance=p.distanceToSqr(s.at);
                if(distance<=36*36&&ids.add(id)){
                    p.connection.send(s.spawn);
                    p.connection.send(s.data);
                }else if(distance>40*40&&ids.remove(id)){
                    p.connection.send(new ClientboundRemoveEntitiesPacket(id));
                }
            }
            var m=c.map;
            steam(p,m.at(64.5,69.10,235.5),false);
            steam(p,m.at(187.5,71.10,235.5),false);
            steam(p,m.at(246.5,67.10,237.5),true);
            steam(p,m.at(261.5,74.35,131.5),false);
            steam(p,m.at(299.5,81.15,188.5),true);
            var v=m.at(249.45,73.45,187.5);
            c.level.sendParticles(p,ParticleTypes.CLOUD,false,v.x,v.y,v.z,3,.14,.08,.12,.037);
        }
    }

    private static void steam(ServerPlayer p,Vec3 v,boolean fire){
        if(p.distanceToSqr(v)>64*64)return;
        p.serverLevel().sendParticles(p,ParticleTypes.CAMPFIRE_COSY_SMOKE,false,v.x,v.y,v.z,1,.14,.1,.14,.01);
        if(fire)p.serverLevel().sendParticles(p,ParticleTypes.SMALL_FLAME,false,v.x,v.y,v.z,2,.26,.08,.26,.008);
    }

    static void hide(Campaign c,ServerPlayer p){
        var ids=c.scenery.shown.remove(p);
        if(ids!=null&&!ids.isEmpty()&&p.connection!=null&&!p.hasDisconnected())
            p.connection.send(new ClientboundRemoveEntitiesPacket(ids.stream().mapToInt(Integer::intValue).toArray()));
    }
    static void clear(Campaign c){
        for(var p:List.copyOf(c.scenery.shown.keySet()))hide(c,p);
    }
}
