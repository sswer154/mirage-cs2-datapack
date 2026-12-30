package com.sandrone.cs2ai;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetCarriedItemPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;

/** Only keys from the server catalog cross the staging/run boundary. A repeated key is one more slot. */
final class TerminalKit {
    static final int SIZE = Inventory.INVENTORY_SIZE;
    static final String AMMO = "ammo/";
    static final List<String> SUPPLIES = List.of("he", "impact", "flash", "smoke", "teargas",
            "medkit", "bandage", "repair_kit", "heal", "regen", "speed", "strength",
            "kelp", "salmon", "steak", "carrot");
    static final Map<String, String> LABELS = Map.ofEntries(
            Map.entry("he", "破片手雷"), Map.entry("impact", "碰炸手雷"), Map.entry("flash", "闪光弹"),
            Map.entry("smoke", "烟雾弹"), Map.entry("teargas", "催泪弹"), Map.entry("medkit", "医疗包"),
            Map.entry("bandage", "绷带"), Map.entry("repair_kit", "护甲维修套件"),
            Map.entry("heal", "治疗 II"), Map.entry("regen", "再生"), Map.entry("speed", "迅捷"),
            Map.entry("strength", "力量 · 单人推开油库重门"), Map.entry("kelp", "干海带"),
            Map.entry("salmon", "熟鲑鱼"), Map.entry("steak", "牛排"), Map.entry("carrot", "金胡萝卜"));
    enum Face { NONE, MASK, VISION }

    private final List<String> items = new ArrayList<>();
    int armor;
    Face face = Face.NONE;
    boolean alpha;

    List<String> items() { return List.copyOf(items); }
    int used() { return items.size(); }
    int count(String key) { return java.util.Collections.frequency(items, key); }
    int guns(TerminalArsenal catalog, boolean pistol) {
        return (int) items.stream().map(catalog::get).filter(g -> g != null && g.pistol() == pistol).count();
    }

    String add(TerminalArsenal catalog, String key) {
        if (used() >= SIZE) return "背包已满";
        var gun = catalog.get(key);
        if (gun != null) {
            if (gun.pistol() && guns(catalog, true) >= 1) return "最多携带一把副武器";
            if (!gun.pistol() && guns(catalog, false) >= 2) return "最多携带两把主武器";
        } else if (key.startsWith(AMMO)) {
            if (items.stream().map(catalog::get).noneMatch(g -> g != null && key.equals(ammoKey(g)))) {
                return "请先选择对应枪械";
            }
        } else if (!SUPPLIES.contains(key)) return "这件物资不可携带";
        items.add(key);
        return "";
    }

    void remove(TerminalArsenal catalog, String key) {
        if (!items.remove(key)) return;
        var gun = catalog.get(key);
        if (gun == null) return;
        if (items.stream().map(catalog::get).noneMatch(g -> g != null && g.ammo().equals(gun.ammo()))) {
            items.removeIf(ammoKey(gun)::equals);
        }
    }

    void reset() {
        items.clear();
        alpha = false;
        armor = 0;
        face = Face.NONE;
    }

    static String ammoKey(TerminalArsenal.Gun gun) { return AMMO + gun.ammo(); }

    List<TerminalArsenal.Gun> ammoOptions(TerminalArsenal catalog) {
        var result = new ArrayList<TerminalArsenal.Gun>();
        for (var key : items) {
            var gun = catalog.get(key);
            if (gun != null && result.stream().noneMatch(g -> g.ammo().equals(gun.ammo()))) result.add(gun);
        }
        return result;
    }

    /** Equipment may have disappeared during a gun-pack reload. Stale keys must never reach the preview. */
    void reconcile(TerminalArsenal catalog) {
        items.removeIf(key -> !key.startsWith(AMMO) && !SUPPLIES.contains(key) && catalog.get(key) == null);
        var ammo = ammoOptions(catalog).stream().map(TerminalKit::ammoKey).toList();
        items.removeIf(key -> key.startsWith(AMMO) && !ammo.contains(key));
    }

    String validate(TerminalArsenal catalog) {
        if (used() > SIZE || guns(catalog, true) > 1 || guns(catalog, false) > 2) return "请重新核对配装";
        if (armor != 0 && (armor < 4 || armor > 6)) return "护甲等级不可用";
        for (var key : items) {
            if (key.startsWith(AMMO)) {
                if (ammoOptions(catalog).stream().noneMatch(g -> key.equals(ammoKey(g)))) return "备弹与枪械不匹配";
            } else if (!SUPPLIES.contains(key) && catalog.get(key) == null) return "枪械或配件不可用，请重新配装";
        }
        return "";
    }

    ItemStack stack(TerminalArsenal catalog, String key) {
        var gun = catalog.get(key);
        if (gun != null) return gun.weapon();
        if (key.startsWith(AMMO)) {
            return ammoOptions(catalog).stream().filter(g -> key.equals(ammoKey(g)))
                    .findFirst().orElseThrow().reserve();
        }
        return supply(key);
    }

    static ItemStack supply(String key) {
        if (!SUPPLIES.contains(key)) throw new IllegalArgumentException(key);
        ItemStack supplied = switch (key) {
            case "kelp", "salmon", "steak", "carrot" -> TerminalRations.serving(key);
            case "heal" -> PotionContents.createItemStack(Items.POTION, Potions.STRONG_HEALING);
            case "regen" -> PotionContents.createItemStack(Items.POTION, Potions.REGENERATION);
            case "strength" -> PotionContents.createItemStack(Items.POTION, Potions.STRENGTH);
            case "speed" -> PotionContents.createItemStack(Items.POTION, Potions.SWIFTNESS);
            default -> {
                var item = RaidKit.supply(key);
                item.set(DataComponents.ITEM_NAME, Component.literal(LABELS.get(key)));
                yield item;
            }
        };
        return TerminalRations.food(supplied) ? supplied : TerminalArt.mark(supplied, key);
    }

    record Order(List<ItemStack> items, int armor, Face face, List<ItemStack> provisions) {
        void issue(ServerPlayer player) {
            var inv = player.getInventory();
            if (items.size() > SIZE || RaidKit.available(player) != SIZE) throw new IllegalStateException("终点站背包未开放");
            // Clear the cursor and crafting slots too. No emergency stack may survive the swap.
            if (player.containerMenu != player.inventoryMenu) throw new IllegalStateException("请先关闭容器");
            inv.clearContent();
            player.inventoryMenu.setCarried(ItemStack.EMPTY);
            for (int i = 1; i <= 4; i++) player.inventoryMenu.getSlot(i).set(ItemStack.EMPTY);
            for (int i = 0; i < items.size(); i++) inv.setItem(i, items.get(i).copy());
            if (armor > 0) {
                for (var piece : RaidArmor.SLOTS) {
                    player.setItemSlot(piece, RaidArmor.create(armor, piece, player.registryAccess()));
                }
            }
            if (face == Face.MASK) player.addTag("cs2_gasmask_active");
            else player.removeTag("cs2_gasmask_active");
            inv.selected = 0;
            inv.setChanged();
            player.inventoryMenu.sendAllDataToRemote();
            player.connection.send(new ClientboundSetCarriedItemPacket(0));
        }
    }

    static Order emergency(TerminalArsenal catalog) {
        var ak = catalog.get(TerminalArsenal.AK);
        if (ak == null) throw new IllegalStateException("应急 AK-47 缺少兼容配件");
        return new Order(List.of(ak.weapon(), ak.reserve(), ak.reserve()), 0, Face.NONE, List.of());
    }

    Order pack(TerminalArsenal catalog) {
        String error = validate(catalog);
        if (!error.isEmpty()) throw new IllegalStateException(error);
        var primary = new ArrayList<ItemStack>();
        var rest = new ArrayList<ItemStack>();
        var provisions = new ArrayList<ItemStack>();
        var pistol = ItemStack.EMPTY;
        for (var key : items) {
            var item = stack(catalog, key);
            if (item.isEmpty() || item.getCount() > item.getMaxStackSize()) throw new IllegalStateException(key);
            var gun = catalog.get(key);
            if (TerminalRations.food(item)) provisions.add(item);
            else if (gun == null) rest.add(item);
            else if (gun.pistol()) pistol = item;
            else primary.add(item);
        }
        if (!pistol.isEmpty()) primary.add(Math.min(1, primary.size()), pistol);
        primary.addAll(rest);
        return new Order(List.copyOf(primary), armor, face, List.copyOf(provisions));
    }
}
