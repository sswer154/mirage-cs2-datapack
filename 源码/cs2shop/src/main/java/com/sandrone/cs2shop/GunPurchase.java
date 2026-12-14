package com.sandrone.cs2shop;

import java.util.ArrayList;
import java.util.Set;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

final class GunPurchase {
    private static final ResourceLocation GUN = ResourceLocation.fromNamespaceAndPath("tacz", "modern_kinetic_gun");
    private static final String PURCHASE_PRICE = "cs2_shop_purchase_price";
    private static final String PURCHASE_OWNER = "cs2_shop_purchase_owner";

    private static final String PURCHASE_SESSION = "cs2_shop_session";

    enum Slot {
        PRIMARY("cs2_primary_gun", Set.of(
                "bf1:chauchat", "bf1:lewis", "bf1:liu", "bf1:m2_2", "bf1:man_m95",
                "bf1:mg42", "bf1:vg15", "bf1:vp1915", "bf1:zk383",
                "tacz:aa12", "tacz:ai_awp", "tacz:ak47", "tacz:aug", "tacz:db_long",
                "tacz:fn_fal", "tacz:g36k", "tacz:hk416d", "tacz:hk_mp5a5",
                "tacz:kar98", "tacz:m1014", "tacz:m16a4", "tacz:m249",
                "tacz:m4a1", "tacz:m870", "tacz:mk14", "tacz:p90",
                "tacz:qbz_191", "tacz:qbz_95", "tacz:scar_l",
                "tacz:sks_tactical", "tacz:spr15hb", "tacz:springfield1873",
                "tacz:ump45", "tacz:vector45")),
        SECONDARY("cs2_secondary_gun", Set.of(
                "tacz:glock_17", "tacz:m9a4", "tacz:cz75", "tacz:m1911", "tacz:p320", "tacz:deagle",
                "bf1:handgun", "bf1:sw_model3", "bf1:obrez"));

        private final String marker;
        private final Set<String> legacyIds;

        Slot(String marker, Set<String> legacyIds) {
            this.marker = marker;
            this.legacyIds = legacyIds;
        }

        boolean matches(CompoundTag tag) {
            return tag.getBoolean(marker) || legacyIds.contains(tag.getString("GunId"));
        }

        void mark(ItemStack stack) {
            CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.putBoolean(marker, true));
        }
    }

    private GunPurchase() {}

    private record Exchange(ArrayList<Integer> replaced, int refund) {}

    private static Exchange exchange(ServerPlayer player, Slot slot, int session) {
        var inventory = player.getInventory();
        var replaced = new ArrayList<Integer>();
        int refund = 0;
        for (int index = 0; index < inventory.getContainerSize(); index++) {
            if (index >= Inventory.INVENTORY_SIZE && index != Inventory.SLOT_OFFHAND) {
                continue;
            }
            var oldGun = inventory.getItem(index);
            var data = oldGun.get(DataComponents.CUSTOM_DATA);
            if (!isGun(oldGun) || data == null) {
                continue;
            }
            var tag = data.copyTag();
            if (!slot.matches(tag)) {
                continue;
            }
            replaced.add(index);
            // The match allows one gun per slot. Legacy duplicates may be removed, but only one is refunded.
            if (tag.getInt(PURCHASE_SESSION) == session && tag.getBoolean(slot.marker)
                    && tag.contains(PURCHASE_PRICE, Tag.TAG_INT)
                    && tag.hasUUID(PURCHASE_OWNER) && player.getUUID().equals(tag.getUUID(PURCHASE_OWNER))) {
                refund = Math.max(refund, tag.getInt(PURCHASE_PRICE));
            }
        }

        return new Exchange(replaced, refund);
    }

    static int targetSlot(java.util.List<Integer> replaced, int free) {
        // Only a vacated inventory slot can be reused. The offhand stays reserved.
        return !replaced.isEmpty() && replaced.getFirst() < Inventory.INVENTORY_SIZE ? replaced.getFirst() : free;
    }

    static int refund(ServerPlayer player, Slot slot, int session) {
        return exchange(player, slot, session).refund();
    }

    static int buy(ServerPlayer player, Slot slot, int price, ItemStack gun) {
        if (DeathmatchShop.challengeRunning(player)) return 0;
        return buy(player, slot, price, gun, 0, 0);
    }

    static int buyChallenge(ServerPlayer player, ChallengeCatalog.Offer offer, ItemStack stack,
                            ChallengeCatalog.Window window, int expectedRefund) {
        if (!ChallengeShop.valid(player, window) || !offer.unlocked(window.wave())) return 0;
        return buy(player, offer.primary() ? Slot.PRIMARY : Slot.SECONDARY, offer.cost(),
                stack, window.session(), expectedRefund);
    }

    private static int buy(ServerPlayer player, Slot slot, int price, ItemStack gun, int session, int expectedRefund) {
        var newData = gun.get(DataComponents.CUSTOM_DATA);
        if (!isGun(gun) || newData == null || !newData.copyTag().getBoolean(slot.marker)) {
            return 0;
        }
        var board = player.getScoreboard();
        boolean challenge = session != 0;
        var money = board.getObjective(challenge ? "cs2_pve_credit" : "cs2_money");
        var balance = money == null ? null : board.getPlayerScoreInfo(player, money);
        boolean free = DeathmatchShop.allowed(player);
        if (!free && (balance == null || DeathmatchShop.isRunning(player)
                || DeathmatchShop.challengeRunning(player) && !challenge)) {
            return 0;
        }

        var inventory = player.getInventory();
        var exchange = exchange(player, slot, session);
        int refund = exchange.refund();
        if (challenge && expectedRefund != refund) {
            player.sendSystemMessage(Component.literal("已持有的装备有变化，请重新选择商品。"));
            return 0;
        }
        var replaced = exchange.replaced();
        int remaining = free ? 0 : ChallengeCatalog.balanceAfter(balance.value(), refund, price);
        if (remaining < 0) {
            player.sendSystemMessage(Component.literal(challenge
                    ? "补给积分不足，新枪需要 " + price + " 分，旧枪可退 " + refund + " 分。"
                    : "资金不足：新枪售价 $" + price + "，旧枪可退 $" + refund + "。"));
            return 0;
        }
        int target = targetSlot(replaced, inventory.getFreeSlot());
        if (target < 0) {
            player.sendSystemMessage(Component.literal("背包已满，无法购买枪械。"));
            return 0;
        }
        removeExternalAttachmentComponents(gun);
        if (free) {
            clearPurchase(gun);
        } else {
            CustomData.update(DataComponents.CUSTOM_DATA, gun, tag -> {
                if (challenge) tag.putInt(PURCHASE_SESSION, session);
                else tag.remove(PURCHASE_SESSION);
                tag.putInt(PURCHASE_PRICE, price);
                tag.putUUID(PURCHASE_OWNER, player.getUUID());
            });
        }
        for (int index : replaced) {
            inventory.setItem(index, ItemStack.EMPTY);
        }
        inventory.setItem(target, gun);
        inventory.setChanged();
        if (!free) {
            board.getOrCreatePlayerScore(player, money).set(remaining);
            if (refund > 0) player.sendSystemMessage(Component.literal(challenge
                    ? "旧枪退回 " + refund + " 份补给积分。" : "旧枪退款 $" + refund + "。"));
        }
        return 1;
    }

    private static void removeExternalAttachmentComponents(ItemStack stack) {
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> {
            for (String key : tag.getAllKeys()) {
                if (!key.startsWith("Attachment")) continue;
                var attachment = tag.getCompound(key);
                if (!attachment.contains("components", Tag.TAG_COMPOUND)) continue;
                var components = attachment.getCompound("components");
                for (String component : Set.copyOf(components.getAllKeys())) {
                    if (component.startsWith("cmagic:")) components.remove(component);
                }
            }
        });
    }

    static Slot slotOf(ItemStack stack) {
        var data = stack.get(DataComponents.CUSTOM_DATA);
        if (!isGun(stack) || data == null) {
            return null;
        }
        var tag = data.copyTag();
        if (Slot.PRIMARY.matches(tag)) {
            return Slot.PRIMARY;
        }
        return Slot.SECONDARY.matches(tag) ? Slot.SECONDARY : null;
    }

    static void clearPurchase(ItemStack stack) {
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> {
            tag.remove(PURCHASE_SESSION);
            tag.remove(PURCHASE_PRICE);
            tag.remove(PURCHASE_OWNER);
        });
    }

    private static boolean isGun(ItemStack stack) {
        return !stack.isEmpty() && GUN.equals(BuiltInRegistries.ITEM.getKey(stack.getItem()));
    }
}
