package com.sandrone.cs2pve.hunt;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;

/** Option-1 Safehouse Shop & Linear Upgrade Station (2-tab ChestMenu: 军械购枪 / 属性成长). */
public final class HuntShop {
    public static void giveStarterLoadout(ServerPlayer player) {
        for (HuntConfig.ShopItemDef starter : HuntLoader.shop().starters()) {
            grantShopItem(player, starter, 1.0f);
        }
    }

    public static void open(ServerPlayer player, HuntPlayerState ps, HuntSession session, boolean upgradeTab) {
        player.openMenu(new SimpleMenuProvider(
                (syncId, inv, p) -> new ShopMenu(syncId, inv, player, ps, session, upgradeTab),
                Component.literal(upgradeTab
                        ? "§6§l猎场成长站 §8| §e金币 " + ps.coins
                        : "§b§l猎场军械店 §8| §e金币 " + ps.coins)));
    }

    public static boolean buyUpgrade(ServerPlayer player, HuntPlayerState ps, HuntUpgrades.Track track) {
        HuntUpgrades table = HuntLoader.upgrades();
        int cur = ps.upgradeLevel(track);
        int cost = table.nextCost(track, cur);
        if (cost < 0) {
            player.sendSystemMessage(Component.literal("§e「" + track.label + "」已满级！"));
            return false;
        }
        if (ps.coins < cost) {
            player.sendSystemMessage(Component.literal("§c金币不足，需要 " + cost + "（当前 " + ps.coins + "）。"));
            return false;
        }
        ps.coins -= cost;
        ps.setUpgradeLevel(track, cur + 1);
        applyHealthAttribute(player, ps, true);
        HuntFairPlayBridge.syncGunModifier(player, ps);
        player.playNotifySound(SoundEvents.PLAYER_LEVELUP, SoundSource.PLAYERS, 0.8f, 1.35f);
        player.sendSystemMessage(Component.literal("§a[成长] 「" + track.label + "」升至 Lv." + (cur + 1)));
        return true;
    }

    public static boolean buyItem(ServerPlayer player, HuntPlayerState ps, HuntConfig.ShopItemDef item) {
        if (item == null) return false;
        int refund = 0;
        if (item.isGun() && item.tradeInEligible() && ps.lastShopSlot >= 0) {
            // Optional 70% trade-in against last purchased item cost tracked on item list
            List<HuntConfig.ShopItemDef> catalog = HuntLoader.shop().items();
            if (ps.lastShopSlot < catalog.size()) {
                HuntConfig.ShopItemDef prev = catalog.get(ps.lastShopSlot);
                if (prev.isGun() && !prev.id().equals(item.id())) {
                    refund = prev.tradeInRefund();
                }
            }
        }
        int netCost = Math.max(0, item.cost() - refund);
        if (ps.coins < netCost) {
            player.sendSystemMessage(Component.literal("§c金币不足，需要 " + netCost + "（当前 " + ps.coins + "）。"));
            return false;
        }
        ps.coins -= netCost;
        float logMult = HuntUpgrades.ammoRefillMultiplier(ps.logisticsLv);
        grantShopItem(player, item, logMult);
        if (item.isGun()) {
            ps.lastShopSlot = HuntLoader.shop().items().indexOf(item);
        }
        player.playNotifySound(SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.PLAYERS, 0.9f, 1.2f);
        player.sendSystemMessage(Component.literal("§a[购买] " + item.name()
                + (refund > 0 ? "（含旧枪折抵 -" + refund + "）" : "")));
        return true;
    }

    public static void applyHealthAttribute(ServerPlayer player, HuntPlayerState ps, boolean healDelta) {
        var maxHp = player.getAttribute(Attributes.MAX_HEALTH);
        if (maxHp == null) return;
        float target = HuntUpgrades.maxHealth(ps.healthLv);
        float prev = (float) maxHp.getBaseValue();
        maxHp.setBaseValue(target);
        if (healDelta && target > prev) {
            player.heal(target - prev);
        } else if (player.getHealth() > target) {
            player.setHealth(target);
        }
    }

    private static void grantShopItem(ServerPlayer player, HuntConfig.ShopItemDef item, float logisticsMult) {
        if (item.isGun()) {
            HuntTaCZBridge.giveGun(player, item.itemId(), Math.round(item.ammoAmount() * logisticsMult), item.fallbackItem());
        } else if (item.isAmmo()) {
            HuntTaCZBridge.refillAmmo(player, logisticsMult, Math.max(60, item.ammoAmount()));
        } else if (item.isHeal()) {
            HuntTaCZBridge.giveItem(player, item.itemId().isEmpty() ? "minecraft:golden_apple" : item.itemId(), item.amount());
        } else if (item.isArmor()) {
            player.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
        } else {
            HuntTaCZBridge.giveItem(player, item.itemId(), item.amount());
        }
    }

    private static final class ShopMenu extends ChestMenu {
        private final ServerPlayer owner;
        private final HuntPlayerState state;
        private final HuntSession session;
        private final boolean upgradeTab;
        private final SimpleContainer container;

        ShopMenu(int syncId, Inventory inv, ServerPlayer owner, HuntPlayerState state,
                 HuntSession session, boolean upgradeTab) {
            this(syncId, inv, owner, state, session, upgradeTab, new SimpleContainer(27));
        }

        private ShopMenu(int syncId, Inventory inv, ServerPlayer owner, HuntPlayerState state,
                         HuntSession session, boolean upgradeTab, SimpleContainer container) {
            super(MenuType.GENERIC_9x3, syncId, inv, container, 3);
            this.owner = owner;
            this.state = state;
            this.session = session;
            this.upgradeTab = upgradeTab;
            this.container = container;
            populate();
        }

        private void populate() {
            container.clearContent();
            container.setItem(0, icon(Items.IRON_SWORD, "§b军械购枪", List.of("点击切换至枪械/补给商店")));
            container.setItem(1, icon(Items.ANVIL, "§6属性成长", List.of("点击切换至线性属性升级")));
            container.setItem(8, icon(Items.GOLD_INGOT, "§e当前金币: " + state.coins,
                    List.of("狂热专精: " + state.spec.label)));
            if (!upgradeTab) {
                List<HuntConfig.ShopItemDef> items = HuntLoader.shop().items();
                for (int i = 0; i < Math.min(18, items.size()); i++) {
                    HuntConfig.ShopItemDef it = items.get(i);
                    ItemStack stack = icon(
                            it.isGun() ? Items.CROSSBOW : it.isAmmo() ? Items.ARROW : it.isHeal() ? Items.GOLDEN_APPLE : Items.IRON_CHESTPLATE,
                            "§f" + it.name(),
                            List.of("§e价格: " + it.cost() + " 金币",
                                    it.tradeInEligible() ? "§7同栏位换购享旧枪7折折抵" : "§7消耗品/补给"));
                    container.setItem(9 + i, stack);
                }
            } else {
                HuntUpgrades table = HuntLoader.upgrades();
                HuntUpgrades.Track[] tracks = HuntUpgrades.Track.values();
                int[] slots = {10, 12, 14, 16};
                for (int i = 0; i < tracks.length; i++) {
                    HuntUpgrades.Track t = tracks[i];
                    int lv = state.upgradeLevel(t);
                    int next = table.nextCost(t, lv);
                    List<String> lore = new ArrayList<>();
                    lore.add("§7" + t.description);
                    lore.add("§f当前等级: Lv." + lv + " / " + t.maxLevel);
                    lore.add(next < 0 ? "§a已满级" : "§e升级价格: " + next + " 金币");
                    container.setItem(slots[i], icon(
                            switch (t) {
                                case ATTACK -> Items.BLAZE_POWDER;
                                case HEALTH -> Items.REDSTONE;
                                case HANDLING -> Items.FEATHER;
                                case LOGISTICS -> Items.CHEST;
                            },
                            "§6" + t.label, lore));
                }
            }
            broadcastChanges();
        }

        @Override
        public void clicked(int slotId, int button, ClickType clickType, Player player) {
            if (slotId < 0 || slotId >= 27) return;
            if (slotId == 0 && upgradeTab) {
                open(owner, state, session, false);
                return;
            }
            if (slotId == 1 && !upgradeTab) {
                open(owner, state, session, true);
                return;
            }
            if (!upgradeTab && slotId >= 9) {
                int idx = slotId - 9;
                List<HuntConfig.ShopItemDef> items = HuntLoader.shop().items();
                if (idx < items.size() && buyItem(owner, state, items.get(idx))) {
                    populate();
                    session.syncHudImmediate();
                }
            } else if (upgradeTab) {
                HuntUpgrades.Track track = switch (slotId) {
                    case 10 -> HuntUpgrades.Track.ATTACK;
                    case 12 -> HuntUpgrades.Track.HEALTH;
                    case 14 -> HuntUpgrades.Track.HANDLING;
                    case 16 -> HuntUpgrades.Track.LOGISTICS;
                    default -> null;
                };
                if (track != null && buyUpgrade(owner, state, track)) {
                    populate();
                    session.syncHudImmediate();
                }
            }
        }

        @Override
        public ItemStack quickMoveStack(Player player, int index) { return ItemStack.EMPTY; }

        @Override
        public boolean stillValid(Player player) { return true; }

        private static ItemStack icon(net.minecraft.world.item.Item item, String name, List<String> lore) {
            ItemStack s = new ItemStack(item);
            s.set(DataComponents.ITEM_NAME, Component.literal(name));
            List<Component> lines = new ArrayList<>();
            for (String l : lore) {
                lines.add(Component.literal(l).withStyle(st -> st.withColor(ChatFormatting.GRAY).withItalic(false)));
            }
            s.set(DataComponents.LORE, new ItemLore(lines));
            return s;
        }
    }

    private HuntShop() {}
}
