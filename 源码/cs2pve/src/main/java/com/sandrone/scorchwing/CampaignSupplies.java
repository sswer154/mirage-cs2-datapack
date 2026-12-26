package com.sandrone.scorchwing;

import java.lang.reflect.Method;
import java.util.Optional;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.common.ModConfigSpec;

/** Field ammunition only. A supply crate cannot grant armour, weapons or new boxes. */
final class CampaignSupplies {
    static void refill(ServerPlayer p){
        var inv=p.getInventory();
        boolean shortOnSpace=false;
        if(inv.contains(s->s.getItem() instanceof BowItem || s.getItem() instanceof CrossbowItem)){
            int missing=64-inv.countItem(Items.ARROW);
            if(missing>0){
                var arrows=new ItemStack(Items.ARROW,missing);
                inv.add(arrows);
                if(!arrows.isEmpty())shortOnSpace=true;
            }
        }
        if(shortOnSpace)p.sendSystemMessage(Component.literal("§e背包空位不足，部分物资未领取。腾出空间后再补给。"));
        if(!Ammo.refill(p))p.sendSystemMessage(Component.literal("§e部分弹药盒未能核对容量，已保留原弹量。"));
        inv.setChanged();
        p.containerMenu.broadcastChanges();
    }

    /** Count empty reserve boxes, separately from the rounds left in a gun. */
    static int emptyBoxes(ServerPlayer p){
        var api=Ammo.API;
        if(api==null)return -1;
        int empty=0,found=0;
        try{
            for(int i=0;i<p.getInventory().getContainerSize();i++){
                var stack=p.getInventory().getItem(i);
                if(stack.isEmpty()||!api.box.isInstance(stack.getItem())||PortGuns.boundAmmo(stack)==null)continue;
                if((int)api.count.invoke(stack.getItem(),stack)==0)empty++;
                found++;
            }
        }catch(ReflectiveOperationException|LinkageError|RuntimeException ignored){return -1;}
        return found==0?-1:empty;
    }

    // Optional TaCZ 1.1.8 interface. Resolve lazily so the core mod runs on a vanilla NeoForge server.
    private static final class Ammo {
        private static final boolean PRESENT=ModList.get().isLoaded("tacz");
        private static final Api API=load();
        private record Api(Class<?> box,Method creative,Method infinite,Method level,Method id,Method bind,
                Method count,Method write,Method common,Method stackSize,ModConfigSpec.IntValue groups,int diamond,
                ResourceLocation empty){}
        private static Api load(){
            if(!PRESENT)return null;
            try{
                var box=Class.forName("com.tacz.guns.api.item.IAmmoBox");
                var index=Class.forName("com.tacz.guns.resource.index.CommonAmmoIndex");
                var api=Class.forName("com.tacz.guns.api.TimelessAPI");
                var groups=Class.forName("com.tacz.guns.config.sync.SyncConfig").getField("AMMO_BOX_STACK_SIZE");
                int diamond=Class.forName("com.tacz.guns.item.AmmoBoxItem").getField("DIAMOND_LEVEL").getInt(null);
                var empty=(ResourceLocation)Class.forName("com.tacz.guns.api.DefaultAssets").getField("EMPTY_AMMO_ID").get(null);
                return new Api(box,box.getMethod("isCreative",ItemStack.class),
                    box.getMethod("isAllTypeCreative",ItemStack.class),box.getMethod("getAmmoLevel",ItemStack.class),
                    box.getMethod("getAmmoId",ItemStack.class),box.getMethod("setAmmoId",ItemStack.class,ResourceLocation.class),
                    box.getMethod("getAmmoCount",ItemStack.class),
                    box.getMethod("setAmmoCount",ItemStack.class,int.class),api.getMethod("getCommonAmmoIndex",ResourceLocation.class),
                    index.getMethod("getStackSize"),(ModConfigSpec.IntValue)groups.get(null),diamond,empty);
            }catch(ReflectiveOperationException|LinkageError|ClassCastException ignored){return null;}
        }

        static boolean refill(ServerPlayer p){
            if(API==null)return !PRESENT;
            var inv=p.getInventory();
            boolean ok=true;
            for(int i=0;i<inv.getContainerSize();i++){
                ItemStack source=inv.getItem(i);
                Item item=source.getItem();
                if(PortGuns.boundAmmo(source)==null || source.isEmpty() || source.getCount()!=1 || !API.box.isInstance(item))continue;
                try{
                    if((boolean)API.creative.invoke(item,source)||(boolean)API.infinite.invoke(item,source))continue;
                    int tier=(int)API.level.invoke(item,source);
                    int current=(int)API.count.invoke(item,source);
                    var ammo=(ResourceLocation)API.id.invoke(item,source);
                    if(ammo==null || tier<0 || tier>API.diamond || current<0)continue;
                    boolean unbound=ammo.equals(API.empty);
                    if(unbound){
                        if(current!=0)continue;
                        ammo=PortGuns.boundAmmo(source);
                        if(ammo==null || ammo.equals(API.empty))continue;
                    }
                    var entry=(Optional<?>)API.common.invoke(null,ammo);
                    if(entry.isEmpty()){ok=false;continue;}
                    int stack=(int)API.stackSize.invoke(entry.get());
                    int cap=Math.multiplyExact(Math.multiplyExact(tier+1,API.groups.get()),stack);
                    if(cap<=current||stack<=0)continue;
                    ItemStack filled=source.copy();
                    if(unbound)API.bind.invoke(item,filled,ammo);
                    API.write.invoke(item,filled,cap);
                    if((int)API.count.invoke(item,filled)!=cap || (int)API.level.invoke(item,filled)!=tier
                            || !ammo.equals(API.id.invoke(item,filled)) || (boolean)API.creative.invoke(item,filled)
                            || (boolean)API.infinite.invoke(item,filled)){ok=false;continue;}
                    inv.setItem(i,filled);
                }catch(ReflectiveOperationException|LinkageError|RuntimeException failure){ok=false;}
            }
            return ok;
        }
    }
    private CampaignSupplies(){}
}
