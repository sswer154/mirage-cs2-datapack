package com.sandrone.scorchwing;

import static com.sandrone.scorchwing.PortReturn.ENTRY;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.AABB;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetCarriedItemPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.CustomModelData;
import net.minecraft.world.item.enchantment.Enchantments;

/** The entry inventory outlives the replaceable in-campaign bags used by shops and checkpoints. */
public final class PortKit {
    private static final String KIND="cs2scorchwing:slot";
    private static final Item[][] ARMOR={
        {Items.LEATHER_BOOTS,Items.LEATHER_LEGGINGS,Items.LEATHER_CHESTPLATE,Items.LEATHER_HELMET},
        {Items.CHAINMAIL_BOOTS,Items.CHAINMAIL_LEGGINGS,Items.CHAINMAIL_CHESTPLATE,Items.CHAINMAIL_HELMET},
        {Items.IRON_BOOTS,Items.IRON_LEGGINGS,Items.IRON_CHESTPLATE,Items.IRON_HELMET},
        {Items.DIAMOND_BOOTS,Items.DIAMOND_LEGGINGS,Items.DIAMOND_CHESTPLATE,Items.DIAMOND_HELMET},
        {Items.NETHERITE_BOOTS,Items.NETHERITE_LEGGINGS,Items.NETHERITE_CHESTPLATE,Items.NETHERITE_HELMET}
    };
    record Bag(ListTag items,int selected,List<ItemStack> pending){
        Bag(ListTag items,int selected){this(items,selected,List.of());}
        static Bag read(ServerPlayer p){
            var loose=new java.util.ArrayList<ItemStack>();
            var held=p.containerMenu.getCarried();
            if(!held.isEmpty())loose.add(held.copy());
            var grid=p.inventoryMenu.getCraftSlots();
            for(int i=0;i<grid.getContainerSize();i++)
                if(!grid.getItem(i).isEmpty())loose.add(grid.getItem(i).copy());
            return new Bag(p.getInventory().save(new ListTag()),p.getInventory().selected,List.copyOf(loose));
        }
        Inventory decode(ServerPlayer p){
            if(!Inventory.isHotbarSlot(selected))
                throw new IllegalStateException("物品数据无法完整还原，已保留备份。");
            var registries=p.registryAccess();
            var seen=new java.util.HashSet<Integer>();
            var expected=new java.util.HashMap<Integer,ItemStack>(items.size());
            for(var raw:items){
                if(!(raw instanceof CompoundTag tag)||!tag.contains("Slot",Tag.TAG_BYTE))
                    throw new IllegalStateException("物品槽位无效，已保留备份。");
                int slot=Byte.toUnsignedInt(tag.getByte("Slot"));
                int index=slot<36?slot:slot>=100&&slot<=103?slot-100+36:slot==150?40:-1;
                if(index<0||!seen.add(index))
                    throw new IllegalStateException("物品槽位无效，已保留备份。");
                String rawId=tag.getString("id");
                var expectedId=net.minecraft.resources.ResourceLocation.tryParse(rawId);
                int count=tag.contains("count",Tag.TAG_ANY_NUMERIC)?tag.getInt("count"):1;
                if(expectedId==null||count<=0)
                    throw new IllegalStateException("物品数据无法完整还原，已保留备份。");
                var stack=ItemStack.parse(registries,tag)
                        .orElseThrow(()->new IllegalStateException("物品无法解码: "+expectedId));
                var actualId=net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem());
                if(stack.isEmpty()||!actualId.equals(expectedId)||stack.getCount()!=count)
                    throw new IllegalStateException("物品数据不匹配: "+expectedId);
                expected.put(index,stack);
            }
            var copy=new Inventory(p);
            for(var entry:expected.entrySet())copy.setItem(entry.getKey(),entry.getValue());
            int nonEmpty=0;
            for(int i=0;i<copy.getContainerSize();i++){
                var actual=copy.getItem(i);
                var want=expected.getOrDefault(i,ItemStack.EMPTY);
                if(!actual.isEmpty())nonEmpty++;
                if(want.isEmpty()!=actual.isEmpty()
                        ||!want.isEmpty()&&(want.getItem()!=actual.getItem()||want.getCount()!=actual.getCount()))
                    throw new IllegalStateException("物品槽位 "+i+" 还原核对失败。");
            }
            if(nonEmpty!=expected.size())
                throw new IllegalStateException("物品数量核对失败。");
            if(!items.equals(copy.save(new ListTag()))){
                com.mojang.logging.LogUtils.getLogger().warn(
                        "Rainport 玩家 {} 背包备份存在无害 NBT 规范化差异，已按单次解析与结构校验继续恢复（条目数={}）",
                        p.getScoreboardName(),items.size());
            }
            copy.selected=selected;
            return copy;
        }
        void apply(ServerPlayer p){
            var copy=decode(p);
            var overflow=new java.util.ArrayList<ItemStack>();
            // An in-flight cursor or a crafting input isn't included by Inventory.save.
            // Merge into the staged copy before replacing any live slot.
            for(var stack:pending){
                int slot=copy.getFreeSlot();
                if(slot>=0)copy.setItem(slot,stack.copy());else overflow.add(stack.copy());
            }
            p.stopUsingItem();
            p.inventoryMenu.setCarried(ItemStack.EMPTY);
            p.containerMenu.setCarried(ItemStack.EMPTY);
            p.inventoryMenu.clearCraftingContent();
            if(p.containerMenu!=p.inventoryMenu)p.closeContainer();
            p.getInventory().replaceWith(copy);
            if(!overflow.isEmpty()){
                p.inventoryMenu.setCarried(overflow.getFirst());
                for(int i=1;i<overflow.size();i++)p.inventoryMenu.getCraftSlots().setItem(i-1,overflow.get(i));
            }
            sync(p);
            p.connection.send(new ClientboundSetCarriedItemPacket(selected));
        }
    }
    static void sync(ServerPlayer p){p.getInventory().setChanged();p.inventoryMenu.broadcastChanges();}
    static boolean clearHands(ServerPlayer p){
        return p.containerMenu==p.inventoryMenu && p.inventoryMenu.getCarried().isEmpty()
                && p.inventoryMenu.getCraftSlots().isEmpty() && !p.isUsingItem();
    }
    static boolean isolated(ServerPlayer p){return p.getPersistentData().contains(ENTRY);}
    record Admission(CompoundTag data, ChallengeSlots slots){}

    static Admission prepare(ServerPlayer p){
        if(isolated(p)||!clearHands(p))throw new IllegalStateException("请先关闭容器，清空合成栏和鼠标物品并停止使用物品。");
        try{
            var snapshot=new CompoundTag();
            InventorySnapshot.captureItems(p,snapshot);
            var contents=InventorySnapshot.prepare(p,snapshot,false);
            var data=PortReturn.encode(snapshot);
            data.putDouble("x",p.getX());data.putDouble("y",p.getY());data.putDouble("z",p.getZ());
            return new Admission(data,contents.slots());
        }catch(ReflectiveOperationException|LinkageError failure){
            throw new IllegalStateException("无法核对入场背包",failure);
        }
    }
    static void enter(ServerPlayer p,Admission admission){
        if(isolated(p))throw new IllegalStateException("上次入场背包尚未返还");
        p.getPersistentData().put(ENTRY,admission.data());
        try{
            // Remove hidden originals before any mode change can move them into a campaign bag.
            InventorySnapshot.clear(p,admission.slots());
            if(!ensureLoadoutSlots(p))throw new IllegalStateException("战役背包格数不足");
            p.getInventory().selected=0;
            p.getInventory().setChanged();
            InventorySnapshot.sync(p);
        }catch(ReflectiveOperationException|LinkageError failure){
            throw new IllegalStateException("无法隔离入场背包",failure);
        }
    }
    static boolean ensureLoadoutSlots(ServerPlayer p){
        if(!PortReturn.managesSlots(p.getPersistentData()))return true;
        try{
            // initial() and swap() place the two reserve boxes at indices 9 and 10.
            ChallengeSlots.ensureAvailable(p,GameType.ADVENTURE,11);
            return true;
        }catch(ReflectiveOperationException|RuntimeException|LinkageError failure){
            com.mojang.logging.LogUtils.getLogger().error("Rainport inventory capacity failed for {}",p.getUUID(),failure);
            return false;
        }
    }
    static Vec3 entryPoint(ServerPlayer p){
        var data=p.getPersistentData().getCompound(ENTRY);
        if(!data.contains("x",Tag.TAG_DOUBLE)||!data.contains("y",Tag.TAG_DOUBLE)||!data.contains("z",Tag.TAG_DOUBLE))
            return null;
        var point=new Vec3(data.getDouble("x"),data.getDouble("y"),data.getDouble("z"));
        if(!Double.isFinite(point.x)||!Double.isFinite(point.y)||!Double.isFinite(point.z))return null;
        var pos=BlockPos.containing(point);
        var level=p.serverLevel();
        if(level.dimension()!=Level.OVERWORLD || !level.isInWorldBounds(pos) ||
                !level.getWorldBorder().isWithinBounds(pos))return null;
        // The entry chunk may have unloaded or been edited during the run.
        var floor=level.getBlockState(pos.below());
        if(!floor.isFaceSturdy(level,pos.below(),Direction.UP) || !level.getFluidState(pos).isEmpty()
                || !level.getFluidState(pos.above()).isEmpty())return null;
        var body=new AABB(point.x-.3,point.y,point.z-.3,point.x+.3,point.y+1.8,point.z+.3);
        return level.noCollision(p,body)?point:null;
    }
    private static void restore(ServerPlayer p,CompoundTag snapshot,boolean legacy) throws ReflectiveOperationException{
        if(legacy){
            // Old entries never isolated the attachment. Do not clear it.
            new Bag((ListTag)snapshot.get("Items"),snapshot.getInt("Selected")).apply(p);
            return;
        }
        // Decode and plan against the saved mode, never the current spectator capacity.
        var contents=InventorySnapshot.prepare(p,snapshot,false);
        InventorySnapshot.clear(p,contents.slots());
        InventorySnapshot.setMode(p,GameType.byId(snapshot.getInt("mode")));
        InventorySnapshot.write(p,contents,snapshot);
    }
    static boolean leave(ServerPlayer p){
        try{
            PortReturn.restore(p.getPersistentData(),(snapshot,legacy)->restore(p,snapshot,legacy));
            return true;
        }catch(ReflectiveOperationException|RuntimeException|LinkageError failure){
            com.mojang.logging.LogUtils.getLogger().error("Unrestored Rainport entry inventory for {}",p.getUUID(),failure);
            p.connection.disconnect(Component.literal("原背包无法完整还原，备份仍在。请让管理员恢复入场时的物品模组与枪包后重新登录。"));
            return false;
        }
    }
    static ItemStack tag(ItemStack stack,String key){
        CustomData.update(DataComponents.CUSTOM_DATA,stack,n->n.putString(KIND,key));return stack;
    }
    static String role(ItemStack stack){
        return stack.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag().getString(KIND);
    }
    static void armor(ServerPlayer p,int tier){
        for(int i=0;i<4;i++){
            var next=tag(new ItemStack(ARMOR[tier][i]),"armor");
            if(tier==4)next.enchant(p.registryAccess().lookupOrThrow(Registries.ENCHANTMENT)
                    .getOrThrow(Enchantments.PROTECTION),1);
            p.getInventory().setItem(36+i,next);
        }
    }
    private static int locate(Inventory inv,String key){
        int found=-1;
        for(int i=0;i<inv.getContainerSize();i++){
            if(!role(inv.getItem(i)).equals(key))continue;
            if(found!=-1)throw new IllegalStateException("配装槽位异常，请重新整理背包。");
            found=i;
        }
        return found;
    }
    private static void clear(Inventory inv,String key){
        for(int i=0;i<inv.getContainerSize();i++)if(role(inv.getItem(i)).equals(key))inv.setItem(i,ItemStack.EMPTY);
    }
    private static void put(Inventory inv,int preferred,ItemStack stack){
        int slot=inv.getItem(preferred).isEmpty()?preferred:inv.getFreeSlot();
        if(slot<0)throw new IllegalStateException("请留出空位后再试。");
        inv.setItem(slot,stack);
    }
    static void initial(ServerPlayer p,String first,String second){
        Inventory inv=p.getInventory();
        if(!inv.isEmpty())throw new IllegalStateException("初始配装需要空背包。");
        if(first.equals("bow")){
            var bow=tag(new ItemStack(Items.BOW),"primary");
            var ench=p.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
            bow.enchant(ench.getOrThrow(Enchantments.POWER),5);
            bow.enchant(ench.getOrThrow(Enchantments.INFINITY),1);
            bow.enchant(ench.getOrThrow(Enchantments.UNBREAKING),3);
            put(inv,0,bow);put(inv,9,new ItemStack(Items.ARROW,64));
        }else{
            var main=PortGuns.make(p,first,0);
            var side=PortGuns.make(p,second,0);
            put(inv,0,tag(main.gun(),"primary"));
            put(inv,1,tag(side.gun(),"secondary"));
            put(inv,9,tag(main.box(),"ammo"));
            if(!main.ammo().equals(side.ammo()))put(inv,10,tag(side.box(),"ammo"));
        }
        put(inv,2,tag(new ItemStack(Items.IRON_SWORD),"blade"));
        armor(p,0);
        sync(p);
    }
    static void swap(ServerPlayer p,String first,String second,int tier,boolean replace){
        Inventory inv=p.getInventory();
        int mainSlot=locate(inv,"primary"),sideSlot=locate(inv,"secondary");
        if(mainSlot<0||sideSlot<0)throw new IllegalStateException("请将两把战役武器放回背包。");
        var main=PortGuns.make(p,first,tier);
        var side=PortGuns.make(p,second,tier);
        if(main.gun().isEmpty() || side.gun().isEmpty() || !java.util.Objects.equals(
                PortGuns.gunId(side.gun()),PortGuns.gunId(inv.getItem(sideSlot))))
            throw new IllegalStateException("当前枪包和副武器不匹配。");
        if(replace)inv.setItem(mainSlot,tag(main.gun(),"primary"));
        clear(inv,"ammo");
        put(inv,9,tag(main.box(),"ammo"));
        if(!main.ammo().equals(side.ammo()))put(inv,10,tag(side.box(),"ammo"));
    }
    static void service(ServerPlayer p,int tier){
        if(!p.containerMenu.getCarried().isEmpty()||!p.inventoryMenu.getCraftSlots().isEmpty())
            Bag.read(p).apply(p);
        replaceArmor(p,tier);
        CampaignSupplies.refill(p);
    }
    static void replaceArmor(ServerPlayer p,int tier){
        clear(p.getInventory(),"armor");
        armor(p,tier);
    }
    public static final int FRAG_MODEL=729301;
    public static final int KIT_MODEL=729303;
    // Both the held stack and the flight display resolve our standalone models via PortItemModels.
    static ItemStack grenade(int count){
        var stack=new ItemStack(Items.SLIME_BALL,count);
        stack.set(DataComponents.CUSTOM_MODEL_DATA,new CustomModelData(FRAG_MODEL));
        return stack;
    }
    static ItemStack medkit(int count){
        var stack=new ItemStack(Items.RED_DYE,count);
        stack.set(DataComponents.CUSTOM_MODEL_DATA,new CustomModelData(KIT_MODEL));
        return stack;
    }
    public static boolean isFragModel(ItemStack stack){
        if(!stack.is(Items.SLIME_BALL))return false;
        var cmd=stack.get(DataComponents.CUSTOM_MODEL_DATA);
        return cmd!=null && cmd.value()==FRAG_MODEL || "grenade".equals(role(stack));
    }
    public static boolean isKitModel(ItemStack stack){
        if(!stack.is(Items.RED_DYE))return false;
        var cmd=stack.get(DataComponents.CUSTOM_MODEL_DATA);
        return cmd!=null && cmd.value()==KIT_MODEL || "kit".equals(role(stack));
    }
    static void consumables(ServerPlayer p,CampaignTeam.Seat s){
        var inv=p.getInventory();
        for(String key:List.of("kit","grenade","ticket")){
            int count=switch(key){case "kit"->s.packs;case "grenade"->s.grenades;default->s.ticket?1:0;};
            int old=-1;
            for(int i=0;i<inv.getContainerSize();i++)if(role(inv.getItem(i)).equals(key)){
                if(old<0)old=i;
                inv.setItem(i,ItemStack.EMPTY);
            }
            if(count==0)continue;
            var item=switch(key){
                case "kit"->medkit(count);
                case "grenade"->grenade(count);
                default->new ItemStack(Items.PAPER,count);
            };
            String label=switch(key){
                case "kit"->"§c急救针 · 右键治疗";
                case "grenade"->"§6破片手雷 · 右键投掷";
                default->"§b复活券 · 倒地时右键";
            };
            var stack=tag(item,key);
            stack.set(DataComponents.CUSTOM_NAME,Component.literal(label));
            if(old>=0)inv.setItem(old,stack);else put(inv,key.equals("kit")?3:key.equals("grenade")?4:5,stack);
        }
        sync(p);
    }
    private PortKit(){}
}
