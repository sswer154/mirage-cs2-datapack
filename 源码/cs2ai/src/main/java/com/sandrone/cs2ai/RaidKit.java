package com.sandrone.cs2ai;

import com.google.gson.JsonParser;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.sandrone.cs2grenade.GrenadeManager;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.init.ModItems;
import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.TagParser;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetCarriedItemPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.CustomModelData;

/** A cart contains choices only. No real inventory state is changed until the team's start transaction. */
final class RaidKit {
    record Offer(String id, String name, int price, CompoundTag gun) {}
    private record Catalog(Offer[] slots, int baseGroups, List<RaidThrowables.Limit> limits) {}
    private static Catalog catalog;
    private static final int[] PACKS = {9, 12, 18, 27};
    static final int MASK_SLOT = 27, C4_SLOT = 28, REPAIR_SLOT = 38, VISION_SLOT = 39, SLOT_COUNT = VISION_SLOT + 1;
    private static final List<String> TOOLS = List.of("armor_0", "armor_4", "armor_5", "armor_6", "",
            "pack_9", "pack_12", "pack_18", "pack_27", "mask", "c4", "cs2:he", "cs2:impact",
            "cs2:flash", "cs2:smoke", "cs2:teargas", "medkit", "bandage", "primary_ammo", "secondary_ammo",
            "repair_kit", "night_vision");

    private RaidKit() {}

    static void load(MinecraftServer server) {
        var path = ResourceLocation.fromNamespaceAndPath("cs2", "icebreaker/loadout.json");
        try (var reader = server.getResourceManager().openAsReader(path)) {
            read(reader);
        } catch (IOException | CommandSyntaxException e) {
            throw new IllegalStateException("破冰船配装读取失败", e);
        }
    }

    static void read(Reader reader) throws CommandSyntaxException {
        var json = JsonParser.parseReader(reader).getAsJsonObject();
        int groups = json.get("baseGroups").getAsInt();
        if (groups < 1 || groups > 5) throw new IllegalArgumentException("baseGroups");
        var slots = new Offer[SLOT_COUNT];
        var unique = new HashSet<String>();
        for (var element : json.getAsJsonArray("items")) {
            var obj = element.getAsJsonObject();
            int slot = obj.get("slot").getAsInt();
            int price = obj.get("price").getAsInt();
            String id = obj.get("id").getAsString();
            if (slot < 0 || slot >= slots.length || slot == 22 || slots[slot] != null || !unique.add(id)
                    || price < 0 || price > 5200 || (price == 0) != (slot == 18 || slot == 23)) {
                throw new IllegalArgumentException("无效商品 " + id);
            }
            CompoundTag data = null;
            if (slot < 18) {
                data = TagParser.parseTag(obj.get("customData").getAsString());
                if (!id.equals(data.getString("GunId")) || id.equals("tacz:aug") || id.equals("tacz:aa12")
                        || !data.getBoolean(slot < 16 ? "cs2_primary_gun" : "cs2_secondary_gun")
                        || data.getInt("GunCurrentAmmoCount") <= 0 || !attachment(data, "SCOPE")
                        || !attachment(data, "EXTENDED_MAG")) {
                    throw new IllegalArgumentException("无效满改配置 " + id);
                }
            } else if (!TOOLS.get(slot - 18).equals(id)) {
                throw new IllegalArgumentException("禁止上架 " + id);
            }
            slots[slot] = new Offer(id, obj.get("name").getAsString(), price, data);
        }
        // Relocated packs sometimes override the entire older loadout. Migrate only
        // the complete legacy table and its stock mask price. Preserve custom prices.
        if (slots[VISION_SLOT] == null && unique.size() == slots.length - 2) {
            var old = slots[MASK_SLOT];
            if (old.price == 350) slots[MASK_SLOT] = new Offer(old.id, old.name, 300, null);
            slots[VISION_SLOT] = new Offer("night_vision", "夜视仪", 300, null);
            unique.add("night_vision");
        }
        if (unique.size() != slots.length - 1) throw new IllegalArgumentException("配装表不完整");
        catalog = new Catalog(slots, groups, RaidThrowables.limits(json));
    }

    private static boolean attachment(CompoundTag data, String kind) {
        var part = data.getCompound("Attachment" + kind);
        return part.getString("id").equals("tacz:attachment") && part.getInt("count") == 1
                && !part.getCompound("components").getCompound("minecraft:custom_data").getString("AttachmentId").isBlank();
    }

    static Offer offer(int slot) { return catalog.slots[slot]; }
    static int baseGroups() { return catalog.baseGroups; }

    static RaidThrowables.Limit limit(int partySize) {
        return catalog.limits().get(partySize - 1);
    }

    static final class Cart {
        boolean warned, ready, guide;
        private final int[] quantities = new int[SLOT_COUNT];

        Cart() { quantities[18] = quantities[23] = 1; }

        int count(int slot) { return quantities[slot]; }

        int selected(int first, int last) {
            for (int i = first; i <= last; i++) if (quantities[i] != 0) return i;
            return -1;
        }

        private void choose(int first, int last, int slot) {
            for (int i = first; i <= last; i++) quantities[i] = i == slot ? 1 : 0;
        }

        void change(int slot, boolean add, int maxGroups) {
            if (slot < 0 || slot >= quantities.length || slot == 22) return;
            if (!add && quantities[slot] == 0) return;
            if (slot < 18) {
                if (slot < 16) choose(0, 15, add ? slot : -1);
                else choose(16, 17, add ? slot : -1);
                if (!add) quantities[slot < 16 ? 36 : 37] = 0;
            } else if (slot <= 21) choose(18, 21, add ? slot : 18);
            else if (slot <= 26) choose(23, 26, add ? slot : 23);
            else if (slot == MASK_SLOT || slot == VISION_SLOT) {
                quantities[slot] = add ? 1 : 0;
                if (add) quantities[slot == MASK_SLOT ? VISION_SLOT : MASK_SLOT] = 0;
            } else {
                if (slot == 36 && selected(0, 15) < 0 || slot == 37 && selected(16, 17) < 0) return;
                int limit = switch (slot) {
                    case C4_SLOT -> 1;
                    case 36, 37 -> Math.max(0, maxGroups - baseGroups());
                    case REPAIR_SLOT -> 4;
                    default -> 36;
                };
                quantities[slot] = Math.clamp(quantities[slot] + (add ? 1 : -1), 0, limit);
            }
        }

        int pack() { return PACKS[selected(23, 26) - 23]; }
    }

    static int cost(Cart cart) {
        int sum = 0;
        for (int i = 0; i < SLOT_COUNT; i++) if (cart.count(i) > 0) sum += offer(i).price * cart.count(i);
        return sum;
    }

    static boolean carriedSupply(int slot) {
        return (slot >= 28 && slot <= 35) || slot == REPAIR_SLOT;
    }

    static int used(Cart cart) {
        int slots = 0;
        for (int i = 0; i < 18; i++) slots += 2 * cart.count(i);
        for (int i = 28; i < SLOT_COUNT; i++) if (carriedSupply(i)) slots += cart.count(i);
        return slots;
    }

    static boolean mask(Cart cart) { return cart.count(MASK_SLOT) > 0; }
    static boolean nightVision(Cart cart) { return cart.count(VISION_SLOT) > 0 && !mask(cart); }
    static boolean c4(Cart cart) { return cart.count(C4_SLOT) > 0; }
    static int unlocked(ServerPlayer player) { return RaidKitSlots.unlocked(player); }
    static int available(ServerPlayer player) { return RaidKitSlots.available(player); }
    static void restoreSlots(ServerPlayer player, int count) { RaidKitSlots.set(player, count); }
    static int capacity(ServerPlayer player, Cart cart) {
        return unlocked(player) < 0 ? Inventory.INVENTORY_SIZE : cart.pack();
    }

    static void open(ServerPlayer player, Cart cart, int budget) {
        player.openMenu(new SimpleMenuProvider((id, inv, user) ->
                new RaidKitMenu(id, inv, player, cart, budget), Component.literal("黑狐突袭  " + RaidLoop.seats().size() + "/4  ·  " + budget + " 分")));
    }

    static ItemStack gun(Offer offer) {
        var gun = new ItemStack(ModItems.MODERN_KINETIC_GUN.get());
        gun.set(DataComponents.CUSTOM_DATA, CustomData.of(offer.gun));
        return gun;
    }

    static ResourceLocation ammo(ItemStack gun) {
        var api = IGun.getIGunOrNull(gun);
        return api == null ? null : TimelessAPI.getCommonGunIndex(api.getGunId(gun))
                .map(index -> index.getGunData().getAmmoId()).orElse(null);
    }

    static boolean registered(Offer offer) {
        var id = ammo(gun(offer));
        if (id == null || TimelessAPI.getCommonAmmoIndex(id).isEmpty()) return false;
        for (String key : offer.gun.getAllKeys()) {
            if (!key.startsWith("Attachment")) continue;
            var part = offer.gun.getCompound(key).getCompound("components").getCompound("minecraft:custom_data");
            var attachment = ResourceLocation.tryParse(part.getString("AttachmentId"));
            if (attachment == null || TimelessAPI.getCommonAttachmentIndex(attachment).isEmpty()) return false;
        }
        return true;
    }

    static ItemStack supply(String id) {
        if (id.equals("ammo")) return RaidKitAmmo.box(ResourceLocation.parse("tacz:58x42"), 1);
        if (id.equals("c4")) return RaidLoop.item(id);
        if (id.equals("repair_kit")) {
            var stack = new ItemStack(Items.IRON_INGOT);
            var tag = new CompoundTag();
            tag.putBoolean("cs2_raid", true);
            tag.putString("cs2_util", id);
            stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
            stack.set(DataComponents.ITEM_NAME, Component.literal("护甲维修套件"));
            stack.set(DataComponents.MAX_STACK_SIZE, 1);
            return stack;
        }
        if (!id.equals("smoke") && !id.equals("medkit") && !id.equals("bandage")) {
            var grenade = GrenadeManager.raidItem(id, 1);
            grenade.set(DataComponents.MAX_STACK_SIZE, 1);
            return grenade;
        }
        boolean smoke = id.equals("smoke"), kit = id.equals("medkit");
        var stack = new ItemStack(smoke ? Items.SNOWBALL : Items.PAPER);
        stack.set(DataComponents.MAX_STACK_SIZE, 1);
        var tag = new CompoundTag();
        tag.putBoolean("cs2_raid", true);
        tag.putString("cs2_util", smoke ? "smoke" : kit ? "surgery_kit" : "golden_star");
        if (!smoke) {
            int uses = kit ? 3 : 1;
            tag.putString("cs2_type", "medical");
            tag.putInt("cs2_uses", uses);
            stack.set(DataComponents.MAX_DAMAGE, kit ? 15 : 8);
            stack.setDamageValue(stack.getMaxDamage() - uses);
        }
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        stack.set(DataComponents.ITEM_NAME, Component.literal(smoke ? "烟雾弹" : kit ? "医疗包" : "绷带"));
        stack.set(DataComponents.CUSTOM_MODEL_DATA, new CustomModelData(smoke ? 722001 : kit ? 724001 : 724002));
        return stack;
    }

    static boolean isRepairKit(ItemStack stack) {
        if (stack.isEmpty() || !stack.is(Items.IRON_INGOT)) return false;
        var data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) return false;
        var tag = data.copyTag();
        return tag.getBoolean("cs2_raid") && "repair_kit".equals(tag.getString("cs2_util"));
    }

    static ItemStack armor(ServerPlayer player, int slot, EquipmentSlot piece) {
        // The catalog binds slots 19–21 to tiers 4–6.
        return RaidArmor.create(slot - 15, piece, player.registryAccess());
    }

    static void equip(ServerPlayer player, Cart cart) {
        var gear = new ArrayList<ItemStack>();
        var boxes = new ArrayList<ItemStack>();
        for (int i = 0; i < 18; i++) {
            if (cart.count(i) == 0) continue;
            if (!registered(offer(i))) throw new IllegalStateException("枪包或配件未加载");
            var gun = gun(offer(i));
            gear.add(gun);
            // Combine purchased groups with the matching starter box, never with the gun's magazine.
            boxes.add(RaidKitAmmo.box(ammo(gun), baseGroups() + cart.count(i < 16 ? 36 : 37)));
        }
        gear.addAll(boxes);
        for (int slot = 28; slot < SLOT_COUNT; slot++) {
            if (!carriedSupply(slot)) continue;
            for (int n = 0; n < cart.count(slot); n++) gear.add(supply(offer(slot).id.replace("cs2:", "")));
        }

        RaidKitSlots.set(player, cart.pack());
        if (gear.size() != used(cart) || gear.size() > available(player)) throw new IllegalStateException("背包空间不足");
        var inv = player.getInventory();
        for (int i = 0; i < gear.size(); i++) inv.setItem(i, gear.get(i));
        int armorSlot = cart.selected(18, 21);
        if (armorSlot > 18) {
            for (var piece : RaidArmor.SLOTS) player.setItemSlot(piece, armor(player, armorSlot, piece));
        }
        if (mask(cart)) player.addTag("cs2_gasmask_active");
        else player.removeTag("cs2_gasmask_active");
        inv.selected = 0;
        inv.setChanged();
        player.inventoryMenu.sendAllDataToRemote();
        player.connection.send(new ClientboundSetCarriedItemPacket(0));
    }

    static boolean give(ServerPlayer player, ItemStack item) {
        if (item.isEmpty()) return false;
        var inv = player.getInventory();
        int limit = available(player);
        for (int i = 0; i < limit; i++) {
            if (!inv.getItem(i).isEmpty()) continue;
            inv.setItem(i, item.copy());
            inv.setChanged();
            player.containerMenu.broadcastChanges();
            return true;
        }
        return false;
    }

    static RaidKitAmmo.Refill refill(ServerPlayer player) {
        return RaidKitAmmo.refill(player, available(player));
    }
}
