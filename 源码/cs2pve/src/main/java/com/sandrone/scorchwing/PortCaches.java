package com.sandrone.scorchwing;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Detached displays only. No world entity can merge, persist, trigger a hopper or leak to visitors. */
final class PortCaches {
    private final Campaign c;
    // Contents never mutate. Give out copies, so a checkpoint can keep the original drops by reference.
    private record Drop(Vec3 at,ItemStack item,ItemStack spare,UUID thrower,long delay,
                        ClientboundAddEntityPacket spawn,ClientboundSetEntityDataPacket data){}
    private final List<Drop> ground=new ArrayList<>();
    private final Map<ServerPlayer,Set<Integer>> visible=new HashMap<>();
    private final Set<UUID> armed=new HashSet<>();
    private List<Drop> saved=List.of();
    private Set<UUID> savedArmed=Set.of();

    PortCaches(Campaign c){this.c=c;}

    void roll(ServerPlayer player){
        if(!PortGuns.present())return;
        for(var pick:PortArsenal.roll(c.players,new Random())){
            var gun=pick.gun();
            if(gun.launcher()&&!PortBallistics.supported())continue;
            try{
                var kit=PortGuns.hidden(player,gun);
                var spare=gun.spare==0?ItemStack.EMPTY:PortGuns.loose(kit,gun.spare);
                var weapon=drop(site(pick.site()),kit.gun(),spare,null);
                if(pick.reserve()>0)
                    ground.add(drop(site(pick.reserveSite()),PortGuns.loose(kit,pick.reserve()),ItemStack.EMPTY,null));
                ground.add(weapon);
            }catch(IllegalStateException error){
                LogUtils.getLogger().warn("Skipping unsupported Rainport cache {}",gun.key,error);
            }
        }
    }
    private Vec3 site(int index){
        var s=PortArsenal.SITES.get(index);
        return c.map.at(s.x()+.5,s.y()+.32,s.z()+.5);
    }
    private Drop drop(Vec3 at,ItemStack item,ItemStack spare,UUID thrower){
        var display=new Display.ItemDisplay(EntityType.ITEM_DISPLAY,c.level);
        var tag=new CompoundTag();
        tag.putString("item_display","ground");
        tag.putString("billboard","vertical");
        display.load(tag);
        display.getSlot(0).set(item.copy());
        int id=display.getId();
        return new Drop(at,item,spare,thrower,c.now()+30,
                new ClientboundAddEntityPacket(id,display.getUUID(),at.x,at.y,at.z,
                        0,0,display.getType(),0,Vec3.ZERO,0),
                new ClientboundSetEntityDataPacket(id,display.getEntityData().getNonDefaultValues()));
    }
    boolean toss(ServerPlayer p,ItemStack stack){
        if(!c.active(p)||!PortKit.role(stack).equals("loose")||stack.isEmpty())return false;
        // ItemTossEvent has already debited exactly one round or the selected stack.
        var from=p.getEyePosition();
        var to=p.position().add(0,.32,0).add(p.getLookAngle().multiply(1.1,0,1.1));
        if(!clear(p,from,to))to=p.position().add(0,.32,0);
        ground.add(drop(to,stack.copy(),ItemStack.EMPTY,p.getUUID()));
        c.exchange.seal(p);
        return true;
    }
    private boolean clear(ServerPlayer p,Vec3 from,Vec3 to){
        return c.level.clip(new ClipContext(from,to,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p))
                .getType()==HitResult.Type.MISS;
    }
    private boolean take(ServerPlayer p,Drop d){
        if(p.getUUID().equals(d.thrower)&&c.now()<d.delay)return false;
        if(!PortKit.clearHands(p)||c.exchange.browsing(p))return false;
        boolean weapon=PortKit.role(d.item).equals("hidden");
        if(weapon&&armed.contains(p.getUUID()))return false;
        var inv=p.getInventory();
        // Reserve all needed slots before changing anything. Loose rounds can also merge.
        int free=0;
        for(var stack:inv.items)if(stack.isEmpty())free++;
        if(weapon){
            if(free<(d.spare.isEmpty()?1:2))return false;
            inv.setItem(inv.getFreeSlot(),d.item.copy());
            if(!d.spare.isEmpty())inv.setItem(inv.getFreeSlot(),d.spare.copy());
            armed.add(p.getUUID());
        }else{
            int room=free*d.item.getMaxStackSize();
            for(var stack:inv.items)if(ItemStack.isSameItemSameComponents(stack,d.item))
                room+=stack.getMaxStackSize()-stack.getCount();
            if(room<d.item.getCount())return false;
            inv.add(d.item.copy());
        }
        c.exchange.seal(p);
        PortKit.sync(p);
        return true;
    }
    void tick(List<ServerPlayer> team){
        if(c.now()%3!=0)return;
        for(var p:List.copyOf(visible.keySet()))if(!team.contains(p))hide(p);
        for(var it=ground.iterator();it.hasNext();){
            var d=it.next();
            int id=d.spawn.getId();
            for(var p:team){
                double dist=p.getEyePosition().distanceToSqr(d.at);
                var seen=visible.computeIfAbsent(p,k->new HashSet<>());
                if(dist>64||!c.map.allowed(d.at,c.cleared)||!clear(p,p.getEyePosition(),d.at)){
                    remove(p,id);continue;
                }
                if(dist<=4 && take(p,d)){
                    it.remove();
                    for(var viewer:visible.keySet())remove(viewer,id);
                    break;
                }
                if(seen.add(id)){p.connection.send(d.spawn);p.connection.send(d.data);}
                if((c.now()/3+id)%30==0)
                    Signals.frame(c.level).cloud(p,ParticleTypes.END_ROD,d.at.x,d.at.y+.1,d.at.z,1,.03,.02,.03,.002);
            }
        }
    }
    private void remove(ServerPlayer p,int id){
        if(visible.get(p).remove(id)&&!p.hasDisconnected())
            p.connection.send(new ClientboundRemoveEntitiesPacket(id));
    }
    void hide(ServerPlayer p){
        var ids=visible.remove(p);
        if(ids!=null&&!ids.isEmpty()&&!p.hasDisconnected())
            p.connection.send(new ClientboundRemoveEntitiesPacket(ids.stream().mapToInt(Integer::intValue).toArray()));
    }
    void save(){saved=List.copyOf(ground);savedArmed=Set.copyOf(armed);}
    void restore(){ground.addAll(saved);armed.addAll(savedArmed);}
    void clear(){
        for(var p:List.copyOf(visible.keySet()))hide(p);
        ground.clear();armed.clear();
    }
}
