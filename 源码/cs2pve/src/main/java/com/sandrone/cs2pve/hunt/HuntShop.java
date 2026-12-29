package com.sandrone.cs2pve.hunt;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Unit;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;

/** Option-1 Safehouse Shop & Linear Upgrade Station (54-slot categorized ChestMenu). */
public final class HuntShop {
    static final String MEDKIT_TAG = "cs2hunt_medkit";
    static final float MEDKIT_HEAL_RATIO = 0.60f;
    static final float MEDKIT_ABSORPTION = 4.0f;
    static final int MEDKIT_ABSORPTION_TICKS = 20 * 60;

    static float medkitHealAmount(float maxHealth) {
        return Math.max(0f, maxHealth) * MEDKIT_HEAL_RATIO;
    }

    static ItemStack createMedkit(int count) {
        ItemStack stack = new ItemStack(Items.BREEZE_ROD, Math.max(1, count));
        stack.set(DataComponents.MAX_STACK_SIZE, 8);
        stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        stack.set(DataComponents.ITEM_NAME, Component.literal("§a急救针"));
        stack.set(DataComponents.LORE, new ItemLore(List.of(
                Component.literal("§7右键立即注射").withStyle(st -> st.withItalic(false)),
                Component.literal("§a直接恢复 60% 最大生命").withStyle(st -> st.withItalic(false)),
                Component.literal("§e获得 4 点伤害吸收（60 秒）").withStyle(st -> st.withItalic(false)))));
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.putBoolean(MEDKIT_TAG, true));
        return stack;
    }

    static boolean isMedkit(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        var data = stack.get(DataComponents.CUSTOM_DATA);
        return data != null && data.copyTag().getBoolean(MEDKIT_TAG);
    }

    static boolean useMedkit(ServerPlayer player, ItemStack stack, HuntSession session) {
        if (!isMedkit(stack) || !session.isCombatant(player)) return false;
        if (player.getHealth() >= player.getMaxHealth() && player.getAbsorptionAmount() >= MEDKIT_ABSORPTION) {
            player.displayClientMessage(Component.literal("§e生命与护盾已满"), true);
            return false;
        }
        float heal = medkitHealAmount(player.getMaxHealth());
        float before = player.getHealth();
        player.heal(heal);
        player.addEffect(new MobEffectInstance(MobEffects.ABSORPTION, MEDKIT_ABSORPTION_TICKS, 0, false, false, true));
        player.setAbsorptionAmount(Math.max(player.getAbsorptionAmount(), MEDKIT_ABSORPTION));
        stack.shrink(1);
        HuntEffects.sound(session, player.blockPosition(), SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.PLAYERS, 0.9f, 1.45f);
        HuntEffects.particles(session, ParticleTypes.HEART, player.getX(), player.getY() + 1.1, player.getZ(),
                6, 0.35, 0.35, 0.35, 0.02);
        player.displayClientMessage(Component.literal(
                String.format("§a[急救针] 恢复 %.1f 生命 · 伤害吸收 +4", Math.max(0f, player.getHealth() - before))), true);
        HuntLoadout.sync(player);
        return true;
    }

    public static boolean isShop(AbstractContainerMenu menu) {
        return menu instanceof ShopMenu;
    }

    public static boolean giveStarterLoadout(ServerPlayer player) {
        for (HuntConfig.ShopItemDef starter : HuntLoader.shop().starters()) {
            if (!grantShopItem(player, starter, 0)) return false;
        }
        var inv = player.getInventory();
        if (HuntTaCZBridge.available() && inv.getItem(2).isEmpty()) inv.setItem(2, new ItemStack(Items.IRON_SWORD));
        if (!HuntTaCZBridge.ensurePrimaryAmmoBox(player, 0, false)) return false;
        inv.selected = inv.getItem(0).isEmpty() ? 1 : 0;
        HuntLoadout.sync(player);
        return true;
    }

    public static void open(ServerPlayer player, HuntPlayerState ps, HuntSession session, boolean upgradeTab) {
        if (!session.isInSafehouse(player) || session.stateOf(player.getUUID()) != ps) return;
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
        if (track == HuntUpgrades.Track.LOGISTICS) {
            var before = HuntLoadout.capture(player);
            if (!HuntTaCZBridge.upgradeLogisticsGear(player, cur + 1)) {
                before.restore(player);
                player.sendSystemMessage(Component.literal("§c后勤升级失败，已恢复装备，未扣金币。请检查背包空间和弹药类型。"));
                return false;
            }
        }
        ps.coins -= cost;
        ps.setUpgradeLevel(track, cur + 1);
        applyHealthAttribute(player, ps, true);
        HuntFairPlayBridge.syncGunModifier(player, ps);
        player.playNotifySound(SoundEvents.PLAYER_LEVELUP, SoundSource.PLAYERS, 0.8f, 1.35f);
        String extra = switch (track) {
            case LOGISTICS -> switch (ps.logisticsLv) {
                case 1 -> "（金弹药盒 + 主武器弹匣 +50%）";
                case 2 -> "（钻石弹药盒 + 主武器弹匣 +100%）";
                case 3 -> "（机动装填：换弹移速 +30%）";
                default -> "";
            };
            default -> "";
        };
        player.sendSystemMessage(Component.literal("§a[成长] 「" + track.label + "」升至 Lv." + (cur + 1) + extra));
        return true;
    }

    private static String starterPistolId() {
        for (HuntConfig.ShopItemDef s : HuntLoader.shop().starters()) {
            if (s.isGun() && HuntConfig.WeaponCategory.classifyGunId(s.itemId()) == HuntConfig.WeaponCategory.PISTOL) {
                return s.itemId();
            }
        }
        return "";
    }

    public static boolean buyItem(ServerPlayer player, HuntPlayerState ps, HuntConfig.ShopItemDef item) {
        if (item == null) return false;
        if (item.isAmmo()) {
            if (ps.coins < item.cost()) {
                player.sendSystemMessage(Component.literal("§c金币不足，需要 " + item.cost() + "（当前 " + ps.coins + "）。"));
                return false;
            }
            var res = HuntTaCZBridge.refillPrimaryAmmoBox(player, ps);
            if (res == HuntTaCZBridge.RefillResult.ALREADY_FULL) {
                player.sendSystemMessage(Component.literal("§e弹药已满，未扣金币。"));
                return false;
            }
            if (res != HuntTaCZBridge.RefillResult.REFILLED) {
                player.sendSystemMessage(Component.literal("§c补弹失败，未扣金币。"));
                return false;
            }
            ps.coins -= item.cost();
            player.playNotifySound(SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.PLAYERS, 0.9f, 1.2f);
            player.sendSystemMessage(Component.literal("§a[补给] " + item.name() + " 已补满。"));
            return true;
        }
        boolean isSidearm = item.isGun() && gunSlot(item) == 1;
        String trackedGun = isSidearm ? (ps.sidearmGun.isEmpty() ? starterPistolId() : ps.sidearmGun) : ps.tradeGun;
        int trackedCredit = isSidearm ? (ps.sidearmGun.isEmpty() ? 0 : ps.sidearmCredit) : ps.tradeCredit;
        int oldSlot = item.isGun() && item.tradeInEligible() ? HuntTaCZBridge.findGun(player, trackedGun) : -1;
        if (oldSlot >= 0 && trackedGun.equals(item.itemId())) {
            player.sendSystemMessage(Component.literal("§e已装备这把枪，需要子弹请购买补弹。"));
            return false;
        }
        int refund = oldSlot < 0 ? 0 : Math.min(trackedCredit, item.cost());
        int netCost = item.cost() - refund;
        if (ps.coins < netCost) {
            player.sendSystemMessage(Component.literal("§c金币不足，需要 " + netCost + "（当前 " + ps.coins + "）。"));
            return false;
        }
        String oldSidearmAmmo = isSidearm && oldSlot >= 0
                ? HuntTaCZBridge.ammoIdString(player.getInventory().getItem(oldSlot)) : "";
        var before = HuntLoadout.capture(player);
        if (oldSlot >= 0) player.getInventory().setItem(oldSlot, ItemStack.EMPTY);
        if (!oldSidearmAmmo.isEmpty()) {
            String newAmmo = HuntTaCZBridge.ammoForGun(item.itemId());
            if (!newAmmo.isEmpty() && !oldSidearmAmmo.equals(newAmmo)
                    && !oldSidearmAmmo.equals(HuntTaCZBridge.primaryAmmoIdString(player))) {
                HuntTaCZBridge.clearLooseAmmo(player, oldSidearmAmmo);
            }
        }
        if (!grantShopItem(player, item, ps.logisticsLv)) {
            before.restore(player);
            player.sendSystemMessage(Component.literal("§c发放失败，未扣金币。请检查背包空间、武器和弹药类型。"));
            return false;
        }
        ps.coins -= netCost;
        if (item.isGun()) {
            if (isSidearm) {
                ps.sidearmGun = item.itemId();
                ps.sidearmCredit = item.tradeInRefund();
            } else {
                ps.tradeGun = item.itemId();
                ps.tradeCredit = item.tradeInRefund();
            }
            player.getInventory().selected = gunSlot(item);
        }
        HuntLoadout.sync(player);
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

    private static int gunSlot(HuntConfig.ShopItemDef item) {
        return HuntConfig.WeaponCategory.classifyGunId(item.itemId()) == HuntConfig.WeaponCategory.PISTOL ? 1 : 0;
    }

    private static boolean grantShopItem(ServerPlayer player, HuntConfig.ShopItemDef item, int logisticsLv) {
        if (item.isGun()) {
            return HuntTaCZBridge.giveGun(player, item.itemId(), item.ammoAmount(),
                    item.fallbackItem(), gunSlot(item), logisticsLv, item.fireMode(), item.attachments());
        }
        if (item.isArmor()) {
            boolean full = hasFreshIron(player, EquipmentSlot.HEAD, Items.IRON_HELMET)
                    && hasFreshIron(player, EquipmentSlot.CHEST, Items.IRON_CHESTPLATE)
                    && hasFreshIron(player, EquipmentSlot.LEGS, Items.IRON_LEGGINGS)
                    && hasFreshIron(player, EquipmentSlot.FEET, Items.IRON_BOOTS);
            if (full) return false;
            player.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
            player.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
            player.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.IRON_LEGGINGS));
            player.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.IRON_BOOTS));
            return true;
        }
        if (item.isHeal()) {
            return HuntTaCZBridge.giveStack(player, createMedkit(Math.max(1, item.amount())));
        }
        return HuntTaCZBridge.giveItem(player, item.itemId(), item.amount());
    }

    private static boolean hasFreshIron(ServerPlayer player, EquipmentSlot slot, Item item) {
        ItemStack stack = player.getItemBySlot(slot);
        return !stack.isEmpty() && stack.is(item) && !stack.isDamaged();
    }

    private static final class ShopMenu extends ChestMenu {
        private final ServerPlayer owner;
        private final HuntPlayerState state;
        private final HuntSession session;
        private final boolean upgradeTab;
        private final SimpleContainer container;
        private final Map<Integer, HuntConfig.ShopItemDef> itemSlots = new HashMap<>();

        ShopMenu(int syncId, Inventory inv, ServerPlayer owner, HuntPlayerState state,
                 HuntSession session, boolean upgradeTab) {
            this(syncId, inv, owner, state, session, upgradeTab, new SimpleContainer(54));
        }

        private ShopMenu(int syncId, Inventory inv, ServerPlayer owner, HuntPlayerState state,
                         HuntSession session, boolean upgradeTab, SimpleContainer container) {
            super(MenuType.GENERIC_9x6, syncId, inv, container, 6);
            this.owner = owner;
            this.state = state;
            this.session = session;
            this.upgradeTab = upgradeTab;
            this.container = container;
            populate();
        }

        private void populate() {
            container.clearContent();
            itemSlots.clear();
            container.setItem(0, icon(Items.IRON_SWORD, "§b军械购枪", List.of("点击切换至枪械/补给商店")));
            container.setItem(1, icon(Items.ANVIL, "§6属性成长", List.of("点击升级属性")));
            String boxName = switch (HuntUpgrades.ammoBoxLevel(state.logisticsLv)) {
                case 1 -> "金弹药盒（6组）";
                case 2 -> "钻石弹药盒（9组）";
                default -> "铁弹药盒（3组）";
            };
            container.setItem(8, icon(Items.GOLD_INGOT, "§e当前金币: " + state.coins,
                    List.of("狂热专精: " + state.spec.label,
                            "后勤 Lv." + state.logisticsLv + " · " + boxName,
                            "弹匣容量 +" + HuntUpgrades.magazineBonusPct(state.logisticsLv) + "%"
                                    + (state.effectiveReloadMoveBonusPct() > 0 ? " · 换弹移速 +30%" : ""))));
            if (!upgradeTab) {
                populateShopItems();
            } else {
                populateUpgrades();
            }
            broadcastChanges();
        }

        private void populateShopItems() {
            List<HuntConfig.ShopItemDef> items = HuntLoader.shop().items();
            List<HuntConfig.ShopItemDef> smg = new ArrayList<>();
            List<HuntConfig.ShopItemDef> shotgun = new ArrayList<>();
            List<HuntConfig.ShopItemDef> rifle = new ArrayList<>();
            List<HuntConfig.ShopItemDef> mg = new ArrayList<>();
            List<HuntConfig.ShopItemDef> sniper = new ArrayList<>();
            List<HuntConfig.ShopItemDef> pistol = new ArrayList<>();
            List<HuntConfig.ShopItemDef> supply = new ArrayList<>();
            List<HuntConfig.ShopItemDef> other = new ArrayList<>();
            for (HuntConfig.ShopItemDef it : items) {
                if (!it.isGun()) {
                    supply.add(it);
                    continue;
                }
                switch (HuntConfig.WeaponCategory.classifyGunId(it.itemId())) {
                    case SMG -> smg.add(it);
                    case SHOTGUN -> shotgun.add(it);
                    case RIFLE -> rifle.add(it);
                    case MG -> mg.add(it);
                    case SNIPER -> sniper.add(it);
                    case PISTOL -> pistol.add(it);
                    default -> other.add(it);
                }
            }
            List<HuntConfig.ShopItemDef> overflow = new ArrayList<>();
            place(smg, 9, 12, overflow);
            place(shotgun, 14, 17, overflow);
            place(rifle, 18, 26, overflow);
            place(mg, 27, 30, overflow);
            place(sniper, 32, 35, overflow);
            place(pistol, 36, 37, overflow);
            place(supply, 39, 44, overflow);
            overflow.addAll(other);
            int nextSlot = 45;
            for (HuntConfig.ShopItemDef it : overflow) {
                while (nextSlot < 54 && itemSlots.containsKey(nextSlot)) nextSlot++;
                if (nextSlot >= 54) {
                    for (int s = 9; s < 54; s++) {
                        if (!itemSlots.containsKey(s)) {
                            nextSlot = s;
                            break;
                        }
                    }
                }
                if (nextSlot < 54 && !itemSlots.containsKey(nextSlot)) {
                    putShopItem(nextSlot++, it);
                }
            }
        }

        private void place(List<HuntConfig.ShopItemDef> list, int from, int to, List<HuntConfig.ShopItemDef> overflow) {
            int slot = from;
            for (HuntConfig.ShopItemDef it : list) {
                if (slot <= to) putShopItem(slot++, it);
                else overflow.add(it);
            }
        }

        private void putShopItem(int slot, HuntConfig.ShopItemDef it) {
            itemSlots.put(slot, it);
            HuntConfig.WeaponCategory cat = it.isGun()
                    ? HuntConfig.WeaponCategory.classifyGunId(it.itemId())
                    : HuntConfig.WeaponCategory.OTHER;
            ItemStack display = HuntTaCZBridge.shopIcon(owner, it);
            if (display.isEmpty()) display = new ItemStack(Items.BARRIER);
            List<String> lore = new ArrayList<>();
            int refund = 0;
            boolean equipped = it.isGun() && HuntTaCZBridge.findGun(owner, it.itemId()) >= 0;
            if (!equipped && it.isGun() && it.tradeInEligible()) {
                boolean isSidearm = cat == HuntConfig.WeaponCategory.PISTOL;
                String tracked = isSidearm ? state.sidearmGun : state.tradeGun;
                int credit = isSidearm ? state.sidearmCredit : state.tradeCredit;
                if (!tracked.equals(it.itemId()) && HuntTaCZBridge.findGun(owner, tracked) >= 0) {
                    refund = Math.min(credit, it.cost());
                }
            }
            lore.add("§e价格: " + it.cost() + " 金币" + (refund > 0 ? " §a(折抵后 " + (it.cost() - refund) + ")" : ""));
            if (it.isGun()) {
                if (!it.attachments().isEmpty()) {
                    lore.add("§b配置: 已装 " + it.attachments().size() + " 项满改配件");
                }
                if (cat.bonusAgainstStructures()) lore.add("§6特性: 路障/母巢伤害 1.5×");
                if (cat.bonusAgainstBossWeakpoint()) lore.add("§d特性: 首领弱点伤害 1.25×");
                lore.add(cat == HuntConfig.WeaponCategory.PISTOL
                        ? "§7副武器放入第 2 格，自动同步并灌满副武器弹药盒"
                        : "§7自动切换主弹药盒口径并灌满（含旧枪 7 折折抵）");
            } else if (it.isAmmo()) {
                lore.add("§7将主、副武器弹药盒一键灌满");
                lore.add("§7跳过 RPG-7 等限时重武器");
            } else if (it.isHeal()) {
                lore.add("§a右键立即注射：直接恢复 60% 最大生命");
                lore.add("§e获得 4 点伤害吸收（60 秒）");
            } else if (it.isArmor()) {
                lore.add("§7穿戴或修满全套铁甲（头盔/胸甲/护腿/靴子）");
            }
            display.set(DataComponents.CUSTOM_NAME, Component.literal((equipped ? "§a[已装备] §f" : "§f") + it.name())
                    .withStyle(st -> st.withItalic(false)));
            if (equipped) display.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
            if (it.isGun()) display.set(DataComponents.HIDE_ADDITIONAL_TOOLTIP, Unit.INSTANCE);
            List<Component> lines = new ArrayList<>();
            for (String l : lore) {
                lines.add(Component.literal(l).withStyle(st -> st.withColor(ChatFormatting.GRAY).withItalic(false)));
            }
            display.set(DataComponents.LORE, new ItemLore(lines));
            container.setItem(slot, display);
        }

        private void populateUpgrades() {
            HuntUpgrades table = HuntLoader.upgrades();
            HuntUpgrades.Track[] tracks = HuntUpgrades.Track.values();
            int[] slots = {19, 21, 23, 25};
            for (int i = 0; i < tracks.length; i++) {
                HuntUpgrades.Track t = tracks[i];
                int lv = state.upgradeLevel(t);
                int next = table.nextCost(t, lv);
                List<String> lore = new ArrayList<>();
                if (t == HuntUpgrades.Track.LOGISTICS) {
                    lore.add("§7Lv.0: 铁弹药盒（3 组）");
                    lore.add((lv >= 1 ? "§a" : "§7") + "Lv.1: 金弹药盒（6 组）+ 主武器弹匣容量 +50%");
                    lore.add((lv >= 2 ? "§a" : "§7") + "Lv.2: 钻石弹药盒（9 组）+ 主武器弹匣容量 +100%");
                    lore.add((lv >= 3 ? "§a" : "§7") + "Lv.3: 换弹期间全方向移速 +30%（抵消减速）");
                } else {
                    lore.add("§7" + t.description);
                }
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

        @Override
        public void clicked(int slotId, int button, ClickType clickType, Player player) {
            if (!stillValid(player) || owner.containerMenu != this || clickType != ClickType.PICKUP
                    || button != 0 || slotId < 0 || slotId >= 54) return;
            if (slotId == 0 && upgradeTab) {
                open(owner, state, session, false);
                return;
            }
            if (slotId == 1 && !upgradeTab) {
                open(owner, state, session, true);
                return;
            }
            if (!upgradeTab) {
                HuntConfig.ShopItemDef picked = itemSlots.get(slotId);
                if (picked != null && buyItem(owner, state, picked)) {
                    populate();
                    session.syncHudImmediate();
                }
            } else {
                HuntUpgrades.Track track = switch (slotId) {
                    case 19 -> HuntUpgrades.Track.ATTACK;
                    case 21 -> HuntUpgrades.Track.HEALTH;
                    case 23 -> HuntUpgrades.Track.HANDLING;
                    case 25 -> HuntUpgrades.Track.LOGISTICS;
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
        public boolean stillValid(Player player) {
            return player == owner && state == session.stateOf(owner.getUUID()) && session.isInSafehouse(owner);
        }

        private static ItemStack icon(Item item, String name, List<String> lore) {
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
