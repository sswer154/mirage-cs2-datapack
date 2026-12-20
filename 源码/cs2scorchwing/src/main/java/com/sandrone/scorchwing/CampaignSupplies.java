package com.sandrone.scorchwing;

import java.lang.reflect.Method;
import java.util.Optional;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.SwordItem;
import net.minecraft.world.item.enchantment.Enchantments;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.common.ModConfigSpec;

/** Local campaign fallback gear and consumables. Never replace player gear or create ammo boxes. */
final class CampaignSupplies {
    private static final Item[] ARMOR={Items.IRON_HELMET,Items.IRON_CHESTPLATE,Items.IRON_LEGGINGS,Items.IRON_BOOTS};

    static void refill(ServerPlayer p,boolean full){
        var inv=p.getInventory();
        boolean shortOnSpace=false;
        if(full){
            var ench=p.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
            if(!inv.contains(s->s.getItem() instanceof BowItem || s.getItem() instanceof CrossbowItem || Ammo.gun(s))){
                var bow=new ItemStack(Items.BOW);
                bow.enchant(ench.getOrThrow(Enchantments.POWER),5);
                bow.enchant(ench.getOrThrow(Enchantments.INFINITY),1);
                bow.enchant(ench.getOrThrow(Enchantments.UNBREAKING),3);
                shortOnSpace=!inv.add(bow);
            }
            if(!inv.contains(s->s.getItem() instanceof SwordItem)){
                var blade=new ItemStack(Items.IRON_SWORD);
                blade.enchant(ench.getOrThrow(Enchantments.SHARPNESS),3);
                blade.enchant(ench.getOrThrow(Enchantments.UNBREAKING),3);
                if(!inv.add(blade))shortOnSpace=true;
            }
            for(Item item:ARMOR){
                var armor=new ItemStack(item);
                EquipmentSlot slot=p.getEquipmentSlotForItem(armor);
                if(!p.getItemBySlot(slot).isEmpty() || inv.contains(s->!s.isEmpty()&&p.getEquipmentSlotForItem(s)==slot))continue;
                armor.enchant(ench.getOrThrow(Enchantments.PROTECTION),1);
                p.setItemSlot(slot,armor);
            }
        }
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

    // Optional TaCZ 1.1.8 interface. Resolve lazily so the core mod runs on a vanilla NeoForge server.
    private static final class Ammo {
        private static final boolean PRESENT=ModList.get().isLoaded("tacz");
        private static final Api API=load();
        private record Api(Class<?> gun,Class<?> box,Method creative,Method infinite,Method level,Method id,
                Method count,Method write,Method common,Method stackSize,ModConfigSpec.IntValue groups,int diamond,
                ResourceLocation empty){}
        private static Api load(){
            if(!PRESENT)return null;
            try{
                var gun=Class.forName("com.tacz.guns.api.item.IGun");
                var box=Class.forName("com.tacz.guns.api.item.IAmmoBox");
                var index=Class.forName("com.tacz.guns.resource.index.CommonAmmoIndex");
                var api=Class.forName("com.tacz.guns.api.TimelessAPI");
                var groups=Class.forName("com.tacz.guns.config.sync.SyncConfig").getField("AMMO_BOX_STACK_SIZE");
                int diamond=Class.forName("com.tacz.guns.item.AmmoBoxItem").getField("DIAMOND_LEVEL").getInt(null);
                var empty=(ResourceLocation)Class.forName("com.tacz.guns.api.DefaultAssets").getField("EMPTY_AMMO_ID").get(null);
                return new Api(gun,box,box.getMethod("isCreative",ItemStack.class),
                    box.getMethod("isAllTypeCreative",ItemStack.class),box.getMethod("getAmmoLevel",ItemStack.class),
                    box.getMethod("getAmmoId",ItemStack.class),box.getMethod("getAmmoCount",ItemStack.class),
                    box.getMethod("setAmmoCount",ItemStack.class,int.class),api.getMethod("getCommonAmmoIndex",ResourceLocation.class),
                    index.getMethod("getStackSize"),(ModConfigSpec.IntValue)groups.get(null),diamond,empty);
            }catch(ReflectiveOperationException|LinkageError|ClassCastException ignored){return null;}
        }
        static boolean gun(ItemStack stack){return API!=null && API.gun.isInstance(stack.getItem());}
        static boolean refill(ServerPlayer p){
            if(API==null)return !PRESENT;
            var inv=p.getInventory();
            boolean ok=true;
            for(int i=0;i<inv.getContainerSize();i++){
                ItemStack source=inv.getItem(i);
                Item item=source.getItem();
                if(source.isEmpty() || source.getCount()!=1 || !API.box.isInstance(item))continue;
                try{
                    if((boolean)API.creative.invoke(item,source)||(boolean)API.infinite.invoke(item,source))continue;
                    int tier=(int)API.level.invoke(item,source);
                    int current=(int)API.count.invoke(item,source);
                    var ammo=(ResourceLocation)API.id.invoke(item,source);
                    if(ammo==null || ammo.equals(API.empty) || tier<0 || tier>API.diamond || current<0)continue;
                    var entry=(Optional<?>)API.common.invoke(null,ammo);
                    if(entry.isEmpty())continue;
                    int stack=(int)API.stackSize.invoke(entry.get());
                    int cap=Math.multiplyExact(Math.multiplyExact(tier+1,API.groups.get()),stack);
                    if(cap<=current||stack<=0)continue;
                    ItemStack filled=source.copy();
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
