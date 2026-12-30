package com.sandrone.cs2ai;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;

/** All icons are copies. No client stack or client-provided gun id is used for issue. */
final class TerminalMenu extends ChestMenu {
    private static final int PRIMARY = 0, SECONDARY = 1, SUPPLIES = 2, BAG = 3, TEAM = 4;
    private final ServerPlayer owner;
    private final TerminalCampaign lobby;
    private final Map<Integer, String> picks = new HashMap<>();
    private int tab, page, revision;
    private String hint = "";

    static void open(TerminalCampaign campaign, ServerPlayer viewer) {
        viewer.openMenu(new SimpleMenuProvider((id, inv, user) -> new TerminalMenu(id, inv, viewer, campaign),
                Component.literal("终点站  ·  港区撤离")));
    }

    TerminalMenu(int id, Inventory inv, ServerPlayer owner, TerminalCampaign campaign) {
        super(MenuType.GENERIC_9x6, id, inv, new SimpleContainer(54), 6);
        this.owner = owner;
        this.lobby = campaign;
        tab = lobby.seat(owner) == null ? TEAM : PRIMARY;
        draw();
    }

    private void put(int slot, ItemStack icon, String title, String... lines) {
        icon.set(DataComponents.CUSTOM_NAME, Component.literal(title));
        icon.set(DataComponents.LORE, new ItemLore(Arrays.stream(lines).<Component>map(Component::literal).toList()));
        getContainer().setItem(slot, icon);
    }

    private void draw() {
        revision = lobby.revision;
        var inv = getContainer();
        inv.clearContent();
        picks.clear();
        var seat = lobby.seat(owner);
        var kit = seat == null ? new TerminalKit() : seat.kit;
        var arsenal = lobby.arsenal();
        String[] labels = {"主武器 " + kit.guns(arsenal, false) + "/2", "副武器 " + kit.guns(arsenal, true) + "/1",
                "备弹与物资", "背包 " + kit.used() + "/36", "小队 " + lobby.size() + "/3"};
        var icons = List.of(Items.CROSSBOW, Items.BOW, Items.BARREL, Items.CHEST, Items.PLAYER_HEAD);
        for (int i = 0; i < icons.size(); i++) {
            var item = new ItemStack(icons.get(i));
            item.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, tab == i);
            put(i, item, (tab == i ? "§a" : "§f") + labels[i]);
        }
        var pass = TerminalAccess.summary(owner.server, owner.getUUID());
        put(6, TerminalArt.icon("pass", ""), "§6港口通行证 × " + pass.getInt("Tickets"),
                "§7每人出击消耗一张", "§7点击兑换一张 · " + pass.getInt("ExchangeCost") + " 分",
                "§7可用兑换积分 " + pass.getLong("ExchangePoints"));
        var alpha = pass.getBoolean("Alpha1Unlocked");
        put(7, TerminalArt.icon("alpha1", ""), (kit.alpha ? "§a已申请" : "§e申请") + "携带 Alpha-1",
                alpha ? "§7在军械库领取，占一格背包" : "§7通关三项困难以上挑战 · " + pass.getInt("ClearedCount") + "/3",
                "§7持箱登船可解锁真相结局");
        put(8, new ItemStack(Items.WRITABLE_BOOK), "出击须知", "§7入场携带满配 AK-47 与两组备弹",
                "§7到军械库换取个人配装，回收应急装备", "§7单命，存活队员须在时限内全部登船");
        if (tab == TEAM) {
            int slot = 20;
            for (var member : lobby.roster()) {
                put(slot, new ItemStack(member.ready ? Items.LIME_WOOL : Items.YELLOW_WOOL),
                        member.player.getScoreboardName(), member.ready ? "§a已准备" : "§e配装中",
                        member.kit.alpha ? "§b申请携带 Alpha-1" : "§7普通撤离");
                slot += 2;
            }
            if (lobby.size() == 0) put(22, new ItemStack(Items.COMPASS), "等待队员加入");
            put(31, new ItemStack(Items.CLOCK), lobby.lobbyStatus(owner), "§7限时 45 分钟 · 检票后 3 分钟登船");
        } else if (tab <= SECONDARY) {
            var guns = arsenal.list(tab == SECONDARY);
            int pages = Math.max(1, (guns.size() + 35) / 36);
            page = Math.clamp(page, 0, pages - 1);
            for (int i = page * 36; i < guns.size() && i < (page + 1) * 36; i++) {
                var gun = guns.get(i);
                int slot = 9 + i % 36;
                picks.put(slot, gun.id());
                put(slot, gun.weapon(), "§f" + gun.name() + amount(kit, gun.id()),
                        "§7满配 · " + gun.parts().size() + " 件配件 · " + caliber(gun),
                        "§7左键加入，右键移除", "§7在备弹与物资页选择备弹");
            }
            if (page > 0) put(45, new ItemStack(Items.ARROW), "上一页");
            if (page + 1 < pages) put(46, new ItemStack(Items.ARROW), "下一页");
        } else if (tab == SUPPLIES) {
            int i = 9;
            for (var gun : kit.ammoOptions(arsenal)) {
                var key = TerminalKit.ammoKey(gun);
                picks.put(i, key);
                put(i++, gun.reserve(), "§e" + caliber(gun) + amount(kit, key), "§7每组 " + gun.rounds() + " 发",
                        "§7左键加入，右键移除");
            }
            if (i == 9) put(9, new ItemStack(Items.ARROW), "选枪后可添加备弹");
            i = 18;
            for (var key : TerminalKit.SUPPLIES) {
                picks.put(i, key);
                var stack = kit.stack(arsenal, key);
                String action = TerminalRations.food(stack)
                        ? "§7入场领取 · 每份 " + stack.getCount() + " · 左键加入，右键移除" : "§7左键加入，右键移除";
                put(i++, stack, "§f" + TerminalKit.LABELS.get(key) + amount(kit, key), action);
            }
            for (int tier = 4; tier <= 6; tier++) {
                put(36 + tier - 4, RaidArmor.create(tier, net.minecraft.world.entity.EquipmentSlot.CHEST, owner.registryAccess()),
                        tier + " 级护甲套装" + worn(kit.armor == tier), "§7穿戴不占背包，再点取消");
            }
            put(40, TerminalArt.icon("mask", ""), "防毒面具" + worn(kit.face == TerminalKit.Face.MASK),
                    "§7与夜视仪二选一，再点取消");
            put(41, TerminalArt.icon("vision", ""), "夜视仪" + worn(kit.face == TerminalKit.Face.VISION),
                    "§7与防毒面具二选一，再点取消");
        } else {
            int i = 9;
            for (var key : kit.items()) {
                picks.put(i, key);
                var item = kit.stack(arsenal, key);
                put(i++, item, item.getHoverName().getString(), "§7右键移除这一件");
            }
            put(45, new ItemStack(Items.BARRIER), "右键清空配装");
        }
        put(48, new ItemStack(Items.ARROW), "返回战术撤离");
        put(47, new ItemStack(Items.OAK_DOOR), seat == null ? "关闭" : "退出小队");
        put(49, new ItemStack(Items.BUNDLE), "§b战备免费 · " + kit.used() + "/36",
                "§7" + (kit.armor == 0 ? "无护甲" : kit.armor + " 级护甲") + " · " + switch (kit.face) {
                    case MASK -> "防毒面具";
                    case VISION -> "夜视仪";
                    case NONE -> "无面部装备";
                }, hint.isEmpty() ? "§7主副武器和物资需分别选择" : "§e" + hint);
        if (seat == null) {
            put(52, new ItemStack(Items.LIME_WOOL), "§a加入小队", "§7加入后选择个人装备");
        } else {
            put(51, new ItemStack(seat.ready ? Items.YELLOW_WOOL : Items.LIME_WOOL),
                    seat.ready ? "取消准备" : "§a准备",
                    kit.guns(arsenal, false) + kit.guns(arsenal, true) == 0
                            ? "§e未选枪械，军械库领装后将没有枪" : "§7更改装备将取消准备");
            put(53, new ItemStack(Items.EMERALD), "§a出击", "§7所有队员准备后任意一人可发起");
        }
    }

    private static String caliber(TerminalArsenal.Gun gun) {
        return switch (gun.ammo().getPath()) {
            case "762x39" -> "7.62×39";
            case "556x45" -> "5.56×45";
            case "58x42" -> "5.8×42";
            case "57x28" -> "5.7×28";
            case "792x57" -> "7.92×57";
            case "762x54" -> "7.62×54";
            case "30_06" -> ".30-06";
            case "45_70" -> ".45-70";
            default -> gun.ammo().getPath().toUpperCase(java.util.Locale.ROOT);
        };
    }

    private static String worn(boolean active) { return active ? " §a✓" : ""; }
    private static String amount(TerminalKit kit, String key) {
        int n = kit.count(key);
        return n > 0 ? " §a× " + n : "";
    }

    @Override public void broadcastChanges() {
        if (owner != null && revision != lobby.revision) {
            if (!lobby.staging()) { owner.closeContainer(); return; }
            draw();
        }
        super.broadcastChanges();
    }

    @Override public ItemStack quickMoveStack(Player player, int slot) { return ItemStack.EMPTY; }

    @Override public void clicked(int slot, int button, ClickType type, Player player) {
        if (player != owner || owner.containerMenu != this || !lobby.staging() || type != ClickType.PICKUP
                || button < 0 || button > 1 || slot < 0 || slot >= 54) return;
        if (revision != lobby.revision) { draw(); return; }
        var seat = lobby.seat(owner);
        boolean left = button == 0;
        hint = "";
        if (left && slot <= TEAM) {
            tab = slot;
            page = 0;
        } else if (slot == 6 && left) TerminalCommands.exchange(owner);
        else if (slot == 48 && left) {
            RaidOwnership.returnToExtractions(owner);
            return;
        } else if (slot == 47 && left) {
            if (seat != null) lobby.leave(owner);
            owner.closeContainer();
            return;
        } else if (tab <= SECONDARY && left && (slot == 45 || slot == 46)) {
            page += slot == 45 ? -1 : 1;
        } else if (seat == null) {
            if (slot == 52 && left && lobby.join(owner)) { tab = PRIMARY; page = 0; }
            else hint = "请先加入小队";
        } else if (left && slot == 51) {
            lobby.ready(owner);
        } else if (left && slot == 53) {
            lobby.start(owner);
        } else {
            var kit = seat.kit;
            if (left && slot == 7) {
                if (!kit.alpha && !TerminalAccess.isAlpha1Unlocked(owner.server, owner.getUUID())) hint = "尚未解锁 Alpha-1";
                else kit.alpha = !kit.alpha;
            } else if (tab == SUPPLIES && left && slot >= 36 && slot <= 38) {
                kit.armor = kit.armor == slot - 32 ? 0 : slot - 32;
            } else if (tab == SUPPLIES && left && (slot == 40 || slot == 41)) {
                var face = slot == 40 ? TerminalKit.Face.MASK : TerminalKit.Face.VISION;
                kit.face = kit.face == face ? TerminalKit.Face.NONE : face;
            } else if (tab == BAG && slot == 45 && !left) kit.reset();
            else if (picks.containsKey(slot)) {
                var key = picks.get(slot);
                if (left && tab != BAG) hint = kit.add(lobby.arsenal(), key);
                else if (!left) kit.remove(lobby.arsenal(), key);
                else return;
            } else return;
            if (hint.isEmpty()) { seat.ready = false; lobby.revision++; }
        }
        if (owner.containerMenu == this && lobby.staging()) {
            draw();
            sendAllDataToRemote();
            if (!hint.isEmpty()) owner.displayClientMessage(Component.literal(hint), true);
        }
    }
}
