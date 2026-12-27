package com.sandrone.scorchwing;

import com.mojang.logging.LogUtils;
import java.lang.reflect.Method;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;
import net.neoforged.bus.api.Event;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;

/** TaCZ is optional. Only the server decides headshot scaling and launcher impact. */
final class PortBallistics {
    private static final ResourceLocation AWM=ResourceLocation.parse("tacz:ai_awp");
    private static final ResourceLocation BULLET=ResourceLocation.parse("tacz:bullet");
    private static Method shot;
    private record Headshot(Method attacker,Method target,Method gun,Method head,Method multiplier){
        void pre(Event e){
            try{
                if(!AWM.equals(gun.invoke(e))||!(boolean)head.invoke(e)
                        ||!(attacker.invoke(e) instanceof ServerPlayer p)
                        ||!(target.invoke(e) instanceof Entity victim)||victim.level()!=p.level()
                        ||!victim.getTags().contains("rainport_unit")||victim.getTags().contains("rainport_elite"))return;
                var c=Rainport.current(p.serverLevel());
                if(c!=null&&c.active(p))multiplier.invoke(e,PortArsenal.awm(c.players));
            }catch(ReflectiveOperationException error){
                LogUtils.getLogger().warn("Unable to apply Rainport AWM multiplier",error);
            }
        }
    }
    static void register(IEventBus bus){
        if(!PortGuns.present())return;
        try{
            var pre=Class.forName("com.tacz.guns.api.event.common.EntityHurtByGunEvent$Pre").asSubclass(Event.class);
            var reader=new Headshot(pre.getMethod("getAttacker"),pre.getMethod("getHurtEntity"),
                    pre.getMethod("getGunId"),pre.getMethod("isHeadShot"),pre.getMethod("setHeadshotMultiplier",float.class));
            bus.addListener(pre,reader::pre);
            shot=Class.forName("com.tacz.guns.entity.EntityKineticBullet",false,PortBallistics.class.getClassLoader()).getMethod("getGunId");
            bus.addListener(PortBallistics::launch);
        }catch(ReflectiveOperationException|LinkageError|RuntimeException error){
            shot=null;
            LogUtils.getLogger().warn("Rainport TaCZ integration unavailable",error);
        }
    }
    static boolean supported(){return shot!=null;}
    private static void launch(EntityJoinLevelEvent e){
        if(e.getLevel().isClientSide()||!(e.getEntity() instanceof Projectile bullet)
                ||!BULLET.equals(BuiltInRegistries.ENTITY_TYPE.getKey(bullet.getType()))
                ||!(bullet.getOwner() instanceof ServerPlayer p))return;
        var c=Rainport.current(p.serverLevel());
        if(c==null||!c.member(p))return;
        try{
            var gun=switch(shot.invoke(bullet).toString()){
                case "tacz:rpg7" -> PortArsenal.Weapon.RPG;
                case "tacz:m320" -> PortArsenal.Weapon.M320;
                default -> null;
            };
            if(gun==null)return;
            // Do not let the native projectile explode as well, even when the shooter goes down.
            e.setCanceled(true);
            if(c.active(p))c.fragments.launch(p,gun,bullet.position(),bullet.getDeltaMovement());
        }catch(ReflectiveOperationException|RuntimeException failure){
            e.setCanceled(true);
            LogUtils.getLogger().warn("Rejected unknown campaign projectile",failure);
        }
    }
    private PortBallistics(){}
}
