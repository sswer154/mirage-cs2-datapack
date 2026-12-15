package com.sandrone.cs2ai;

import java.util.Arrays;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;

/** Read-only vanilla chest. No click is forwarded to vanilla inventory transfer or slot swapping. */
final class RaidKitMenu extends ChestMenu {
    private final ServerPlayer owner;
    private final RaidKit.Cart cart;
    private final int budget;
    private boolean warned, ready;

    RaidKitMenu(int id, Inventory inv, ServerPlayer owner, RaidKit.Cart cart, int budget) {
        super(MenuType.GENERIC_9x6, id, inv, new SimpleContainer(54), 6);
        this.owner = owner;
        this.cart = cart;
        this.budget = budget;
        if (RaidRecords.get(owner.server).firstVisit(owner.getUUID())) cart.guide = true;
        draw();
    }

    private void put(int slot, ItemStack stack, String title, String... lines) {
        stack.set(DataComponents.CUSTOM_NAME, Component.literal(title));
        stack.set(DataComponents.LORE, new ItemLore(Arrays.stream(lines).<Component>map(Component::literal).toList()));
        getContainer().setItem(slot, stack);
    }

    private ItemStack icon(int slot, RaidKit.Offer offer) {
        if (slot < 18) return RaidKit.gun(offer);
        if (slot >= 19 && slot <= 21) return RaidKit.armor(owner, slot, EquipmentSlot.CHEST);
        if (RaidKit.carriedSupply(slot)) return RaidKit.supply(offer.id().replace("cs2:", ""));
        return new ItemStack(switch (slot) {
            case 18 -> Items.ARMOR_STAND;
            case 23 -> Items.LEATHER;
            case 24 -> Items.CHEST;
            case 25 -> Items.BARREL;
            case 26 -> Items.ENDER_CHEST;
            case 27 -> Items.TINTED_GLASS;
            default -> Items.DIAMOND;
        });
    }

    private String note(int slot) {
        if (slot < 18) return (slot < 16 ? "主武器" : "副武器") + " · 附 " + RaidKit.baseGroups() + " 组钻石盒备弹";
        if (slot < 22) return slot == 18 ? "不穿戴防具" : "含全套四件护甲，不影响背包容量；6 级甲附保护 I";
        if (slot < 27) return RaidKit.unlocked(owner) < 0 ? "未启用锁格，当前可用 36 格" : "固定解锁格数，与护甲独立";
        if (slot == 27) return "出击时自动启用，/cs2raid mask 切换，不占头盔";
        if (slot == 28) return "炸开锁链门，前往 Wedge 战区";
        if (slot < 36) return "每份占用 1 格";
        if (slot == RaidKit.REPAIR_SLOT) return "持续右键 10 秒修满全身护甲耐久 · 每份占用 1 格";
        return "先选对应武器，备弹并入随枪钻石盒";
    }

    private void draw() {
        getContainer().clearContent();
        warned = cart.warned;
        ready = cart.ready;
        if (cart.guide) {
            put(4, new ItemStack(Items.NETHER_STAR), "§b破冰船 · 黑狐突袭", "§c高难 · 1–4 人 · 限时 50 分钟",
                    "§7悬停查看四步引导，本次预算 " + budget + " 分");
            for (var step : RaidGuide.steps()) put(step.slot(), new ItemStack(step.icon()), "§e" + step.title(),
                    "§f" + step.first(), "§7" + step.second());
            put(31, new ItemStack(Items.MAP), "§b撤离提示", "§7标准地图扣除全队 1500 分，留在 H 区 15 秒。",
                    "§7倒地或离开区域会中断。当局以提示为准。");
            put(45, new ItemStack(Items.ARROW), "§7跳过引导", "配装页可回看，也可使用 /cs2raid guide");
            put(49, new ItemStack(Items.CHEST), "§a返回战备配装", "不会自动准备或变更已选装备");
            return;
        }
        for (int i = 0; i < RaidKit.SLOT_COUNT; i++) {
            var offer = RaidKit.offer(i);
            if (offer == null) continue;
            if (i < 18 && !RaidKit.registered(offer)) {
                put(i, new ItemStack(Items.BARRIER), "§c" + offer.name(), "服务器缺少枪包或配件，暂不可选");
                continue;
            }
            var preview = icon(i, offer);
            int n = cart.count(i);
            if (n > 0) preview.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
            String prefix = n > 0 ? "§a✓ " : "§f";
            put(i, preview, prefix + offer.name() + "  §6" + offer.price() + " 分",
                    "§7" + note(i), "§b已选 " + n + "   §7左键选择 · 右键撤回");
        }
        int cost = RaidKit.cost(cart), left = budget - cost;
        int used = RaidKit.used(cart), limit = RaidKit.capacity(owner, cart);
        String space = "已占格 " + used + " / 解锁格 " + limit;
        put(45, new ItemStack(Items.GOLD_INGOT), "§6预算 " + budget + "  ·  已花 " + cost,
                (left < 0 ? "§c超出 " + -left + " 分" : "§a留存 " + left + " 分并入全队行动积分池"),
                "§7停机坪撤离需要绿色信号棒和全队 1500 分");
        put(47, new ItemStack(Items.BOOK), "§b战备说明", "上两行选择主、副武器，第三行选择护甲和背包",
                "第四行选择道具，第五行购买同口径备弹与维修套件（限 4 份）", "左键加购，右键退回，重复选择武器将替换同类");
        put(49, new ItemStack(Items.CHEST), (used > limit ? "§c" : "§a") + space,
                "枪与基础盒各占一格，额外备弹并入盒内", "预留空间用于搜刮与任务物品");
        put(51, new ItemStack(Items.WRITABLE_BOOK), "§b回看突袭引导", "预算、准备、救援和撤离", "/cs2raid guide");
        if (used > limit || left < 0) {
            put(53, new ItemStack(Items.RED_CONCRETE), "§c无法出击",
                    used > limit ? "§c格数不足，请升级背包或减少道具" : "§c超出预算，请减少装备", space);
        } else if (ready) {
            put(53, new ItemStack(Items.LIME_STAINED_GLASS_PANE), "§a已准备，等待全员确认", "改变配装将取消准备");
        } else if (warned) {
            put(53, new ItemStack(Items.TNT), "§c全队无 C4 · 再次点击继续出击",
                    "§c无法炸开锁链门进入 Wedge 与舰桥", "§e只能搜寻信号棒并花费留存积分在停机坪撤离");
        } else {
            put(53, new ItemStack(Items.LIME_CONCRETE), "§a确认准备 · 出击", space, "§6留存 " + left + " 分");
        }
    }

    @Override public void broadcastChanges() {
        if (cart != null && (cart.ready != ready || cart.warned != warned)) draw();
        super.broadcastChanges();
    }

    @Override public ItemStack quickMoveStack(Player player, int slot) { return ItemStack.EMPTY; }

    @Override public void clicked(int slot, int button, ClickType type, Player player) {
        if (player != owner || owner.containerMenu != this) return;
        if (type == ClickType.PICKUP && (button == 0 || button == 1)) {
            if (cart.guide) {
                if (button == 0 && (slot == 45 || slot == 49)) cart.guide = false;
            } else if (slot == 51 && button == 0) {
                cart.guide = true;
            } else if (slot == 53 && button == 0) {
                RaidLoop.ready(owner);
            } else if (slot >= 0 && slot < RaidKit.SLOT_COUNT && RaidKit.offer(slot) != null) {
                if (slot < 18 && button == 0 && !RaidKit.registered(RaidKit.offer(slot))) {
                    owner.sendSystemMessage(Component.literal("§c服务器缺少对应枪包或配件"));
                } else {
                    int previous = cart.count(slot);
                    cart.change(slot, button == 0, RaidKitAmmo.maxGroups());
                    if (cart.count(slot) != previous) RaidLoop.changed(owner);
                }
            }
        }
        if (owner.containerMenu == this) {
            draw();
            sendAllDataToRemote();
        }
    }
}
