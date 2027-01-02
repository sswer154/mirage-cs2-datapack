package com.sandrone.cs2shop;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.Predicate;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.scores.ScoreHolder;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

final class GunPurchase {
    private static final ResourceLocation GUN = ResourceLocation.fromNamespaceAndPath("tacz", "modern_kinetic_gun");
    private static final String PURCHASE_PRICE = "cs2_shop_purchase_price";
    private static final String PURCHASE_ROUND = "cs2_shop_purchase_round";
    private static final String PURCHASE_OWNER = "cs2_shop_purchase_owner";
    private static final String PURCHASE_SESSION = "cs2_shop_session";
    private static final String PURCHASE_RECEIPT = "cs2_shop_receipt";
    private static final Map<MinecraftServer, Ledger> LEDGERS = new WeakHashMap<>();
    private static final Method AVAILABLE_SLOTS = findAvailableSlots();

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

        boolean matchesGun(ItemStack stack) {
            var data = stack.get(DataComponents.CUSTOM_DATA);
            return data != null && isGun(stack) && matches(data.copyTag());
        }

        boolean inTransit(ServerPlayer player) {
            return GunPurchase.inTransit(player.containerMenu.getCarried(), player.inventoryMenu.getCraftSlots(), this::matchesGun);
        }

        void mark(ItemStack stack) {
            CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.putBoolean(marker, true));
        }
    }

    private GunPurchase() {}

    record Quote(int discount, String reason) {}
    private record Exchange(List<Integer> replaced, int target, int slots, Quote quote) {}
    private record Account(UUID owner, Slot slot) {}

    // Only the latest successful purchase of this player and slot is eligible for trade-in.
    // The physical stack must still carry its matching receipt, even after reconnecting.
    record Receipt(UUID owner, int session, Slot slot, int wave, String source, int price, String item, UUID serial) {
        static Receipt issue(UUID owner, ChallengeCatalog.Window window, ChallengeCatalog.Offer offer, String item) {
            return new Receipt(owner, window.session(), channel(offer), window.wave(), offer.source(),
                    offer.cost(), item, UUID.randomUUID());
        }

        void stamp(CompoundTag tag) {
            tag.remove(PURCHASE_ROUND);
            tag.putUUID(PURCHASE_RECEIPT, serial);
            tag.putInt(PURCHASE_SESSION, session);
            tag.putUUID(PURCHASE_OWNER, owner);
            tag.putInt(PURCHASE_PRICE, price);
        }

        boolean matches(CompoundTag tag) {
            return tag.getBoolean(slot.marker) && item.equals(tag.getString("GunId"))
                    && tag.hasUUID(PURCHASE_RECEIPT) && serial.equals(tag.getUUID(PURCHASE_RECEIPT))
                    && tag.hasUUID(PURCHASE_OWNER) && owner.equals(tag.getUUID(PURCHASE_OWNER))
                    && tag.contains(PURCHASE_SESSION, Tag.TAG_INT) && session == tag.getInt(PURCHASE_SESSION)
                    && tag.contains(PURCHASE_PRICE, Tag.TAG_INT) && price == tag.getInt(PURCHASE_PRICE);
        }
    }

    static final class Ledger {
        private final Map<Account, Receipt> receipts = new HashMap<>();
        private int session;

        Receipt last(UUID owner, Slot slot, int currentSession) {
            if (session != currentSession) {
                receipts.clear();
                session = currentSession;
            }
            return receipts.get(new Account(owner, slot));
        }

        void record(Receipt receipt) {
            receipts.put(new Account(receipt.owner(), receipt.slot()), receipt);
        }
    }

    static void cleanup(ServerTickEvent.Post event) {
        if (LEDGERS.isEmpty()) return;
        var server = event.getServer();
        var board = server.getScoreboard();
        var state = board.getObjective("cs2_state");
        var phase = state == null ? null : board.getPlayerScoreInfo(ScoreHolder.forNameOnly("#state"), state);
        if (phase == null || phase.value() != 9) LEDGERS.remove(server);
    }

    private static Slot channel(ChallengeCatalog.Offer offer) {
        return offer.primary() ? Slot.PRIMARY : Slot.SECONDARY;
    }

    static Quote appraise(ChallengeCatalog.Offer offer, ChallengeCatalog.Window window, Receipt previous,
                          boolean held, int target) {
        if (!offer.unlocked(window.wave())) return new Quote(0, "第 " + offer.unlock() + " 波解锁");
        if (previous != null && previous.wave() >= window.wave()) return new Quote(0, "本次休整已购买该槽位商品");
        if (previous != null && previous.source().equals(offer.source())) return new Quote(0, "不能重复购买同一件商品");
        if (target < 0) return new Quote(0, "背包已满，无法购买商品");
        // floor(oldPrice * 70% / 10) * 10, with a hard cap at the new price.
        int discount = previous != null && held ? (int) Math.min(offer.cost(), previous.price() * 7L / 100 * 10) : 0;
        return new Quote(discount, "");
    }

    static boolean inTransit(ItemStack carried, Container grid, Predicate<ItemStack> matches) {
        if (matches.test(carried)) return true;
        for (int i = 0; i < grid.getContainerSize(); i++) if (matches.test(grid.getItem(i))) return true;
        return false;
    }

    // A gun in the offhand counts towards the limit but is never a delivery target.
    static List<Integer> matchingSlots(Container inventory, int slots, Predicate<ItemStack> matches) {
        var found = new ArrayList<Integer>();
        for (int index = 0; index < inventory.getContainerSize(); index++) {
            if (index >= slots && index != Inventory.SLOT_OFFHAND) continue;
            if (matches.test(inventory.getItem(index))) found.add(index);
        }
        return found;
    }

    // Use the same monotonically increasing round as MatchLoot. The displayed
    // round number repeats on rematches and after a restart vote.
    static int purchaseRound(int phase, int epoch) {
        return phase == 2 && epoch > 0 ? epoch : 0;
    }

    static void stampPurchase(CompoundTag tag, UUID owner, int price, int round) {
        tag.remove(PURCHASE_RECEIPT);
        tag.remove(PURCHASE_SESSION);
        tag.putInt(PURCHASE_PRICE, price);
        tag.putUUID(PURCHASE_OWNER, owner);
        tag.putInt(PURCHASE_ROUND, round);
    }

    static int bombRefund(CompoundTag tag, UUID owner, Slot slot, int round) {
        if (round <= 0 || !tag.contains(PURCHASE_ROUND, Tag.TAG_INT) || tag.getInt(PURCHASE_ROUND) != round
                || tag.contains(PURCHASE_SESSION) || tag.contains(PURCHASE_RECEIPT)
                || !tag.getBoolean(slot.marker) || !tag.contains(PURCHASE_PRICE, Tag.TAG_INT)
                || !tag.hasUUID(PURCHASE_OWNER) || !owner.equals(tag.getUUID(PURCHASE_OWNER))) return 0;
        return Math.max(0, tag.getInt(PURCHASE_PRICE));
    }

    private static Exchange exchange(ServerPlayer player, Slot slot, ChallengeCatalog.Offer offer,
                                     ChallengeCatalog.Window window, int round) {
        // Reject a hidden cursor or 2x2 crafting-slot gun both on preview and on purchase.
        if (slot.inTransit(player))
            return new Exchange(List.of(), -1, 0, new Quote(0, "请先把同类枪械放回背包再换购。"));
        var previous = window == null ? null : LEDGERS.computeIfAbsent(player.server, ignored -> new Ledger())
                .last(player.getUUID(), slot, window.session());
        var inventory = player.getInventory();
        int slots = availableSlots(player);
        var replaced = matchingSlots(inventory, slots, slot::matchesGun);
        boolean held = false;
        int refund = 0;
        for (int index : replaced) {
            var tag = inventory.getItem(index).getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
            if (window != null) {
                held |= previous != null && previous.matches(tag);
                continue;
            }
            // The match allows one gun per slot. Legacy duplicates may be removed, but only one is refunded.
            refund = Math.max(refund, bombRefund(tag, player.getUUID(), slot, round));
        }

        // The challenge reserve planner can also use non-standard slots in a full hotbar.
        var preferred = slot == Slot.PRIMARY ? MatchSlot.PRIMARY : MatchSlot.SECONDARY;
        int target = preferred.destination(inventory, replaced, slots);
        if (window != null && target < 0) target = targetSlot(inventory, replaced, slots);
        return new Exchange(replaced, target, slots, window == null ? new Quote(refund, "")
                : appraise(offer, window, previous, held, target));
    }

    private static Method findAvailableSlots() {
        try {
            return Class.forName("kirderf1.inventoryfree.PlayerData", false, GunPurchase.class.getClassLoader())
                    .getMethod("getAvailableSlots", ServerPlayer.class);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException unavailable) {
            return null;
        }
    }

    // Resolve the method once, but take a fresh per-player limit for every quote and purchase.
    static int availableSlots(ServerPlayer player) {
        if (AVAILABLE_SLOTS == null || player == null || player.isFakePlayer()) return Inventory.INVENTORY_SIZE;
        try {
            return Math.clamp((int) AVAILABLE_SLOTS.invoke(null, player), 1, Inventory.INVENTORY_SIZE);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException unavailable) {
            return Inventory.INVENTORY_SIZE;
        }
    }

    static int targetSlot(Container inventory, List<Integer> replaced, int availableSlots) {
        int slots = Math.min(availableSlots, Math.min(Inventory.INVENTORY_SIZE, inventory.getContainerSize()));
        for (int slot : replaced) if (slot >= 0 && slot < slots) return slot;
        for (int slot = 0; slot < slots; slot++) if (inventory.getItem(slot).isEmpty()) return slot;
        return -1;
    }

    static Quote quote(ServerPlayer player, ChallengeCatalog.Offer offer, ChallengeCatalog.Window window) {
        if (!ChallengeShop.valid(player, window)) return new Quote(0, "本次休整已结束");
        return exchange(player, channel(offer), offer, window, 0).quote();
    }

    // Practice permits collecting multiple guns. Only trade out the free starting pistol.
    static int practiceSidearm(ServerPlayer player, ItemStack gun) {
        if (!Slot.SECONDARY.matchesGun(gun) || Slot.SECONDARY.inTransit(player)) return 0;
        var bag = player.getInventory();
        int slots = availableSlots(player);
        var replaced = new ArrayList<Integer>();
        for (int i = 0; i < bag.getContainerSize(); i++) {
            if (i >= slots && i != Inventory.SLOT_OFFHAND) continue;
            var stack = bag.getItem(i);
            if (!isGun(stack)) continue;
            var id = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag().getString("GunId");
            if (id.equals("tacz:glock_17") || id.equals("tacz:m9a4")) replaced.add(i);
        }
        int target = MatchSlot.SECONDARY.destination(bag, replaced, slots);
        if (target < 0) {
            player.sendSystemMessage(Component.literal("背包已满，无法领取副武器。"));
            return 0;
        }
        deliver(bag, replaced, target, gun, Map.of(), () -> {}, () -> {});
        return 1;
    }

    static int buy(ServerPlayer player, Slot slot, int price, ItemStack gun) {
        if (DeathmatchShop.challengeRunning(player)) return 0;
        return buy(player, slot, price, gun, null, null, 0);
    }

    static int buyChallenge(ServerPlayer player, ChallengeCatalog.Offer offer, ItemStack stack,
                            ChallengeCatalog.Window window, int expectedDiscount) {
        if (!ChallengeShop.valid(player, window) || !offer.unlocked(window.wave())) return 0;
        return buy(player, channel(offer), offer.cost(), stack, offer, window, expectedDiscount);
    }

    private static int buy(ServerPlayer player, Slot slot, int price, ItemStack gun, ChallengeCatalog.Offer offer,
                           ChallengeCatalog.Window window, int expectedDiscount) {
        var newData = gun.get(DataComponents.CUSTOM_DATA);
        if (!isGun(gun) || newData == null || !newData.copyTag().getBoolean(slot.marker)) {
            return 0;
        }
        var board = player.getScoreboard();
        boolean challenge = window != null;
        var money = board.getObjective(challenge ? "cs2_pve_credit" : "cs2_money");
        var balance = money == null ? null : board.getPlayerScoreInfo(player, money);
        boolean free = DeathmatchShop.allowed(player);
        if (!free && (balance == null || DeathmatchShop.isRunning(player)
                || DeathmatchShop.challengeRunning(player) && !challenge)) {
            return 0;
        }

        int round = challenge || free ? 0 : purchaseRound(LobbyMenu.state(player.server),
                DeathmatchShop.score(player, ScoreHolder.forNameOnly("#epoch"), "cs2_health_round"));
        var inventory = player.getInventory();
        var exchange = exchange(player, slot, offer, window, round);
        var quote = exchange.quote();
        if (!quote.reason().isEmpty()) {
            player.sendSystemMessage(Component.literal(quote.reason()));
            return 0;
        }
        int refund = quote.discount();
        if (challenge && expectedDiscount != refund) {
            player.sendSystemMessage(Component.literal("已持有的装备有变化，请重新选择商品。"));
            return 0;
        }
        var replaced = exchange.replaced();
        int remaining = free ? 0 : ChallengeCatalog.balanceAfter(balance.value(), refund, price);
        if (remaining < 0) {
            player.sendSystemMessage(Component.literal(challenge
                    ? "补给积分不足，折抵 " + refund + " 分后还需支付 " + (price - refund) + " 分。"
                    : "资金不足：新枪售价 $" + price + "，旧枪可退 $" + refund + "。"));
            return 0;
        }
        int target = exchange.target();
        if (target < 0) {
            player.sendSystemMessage(Component.literal("背包已满，无法购买枪械。"));
            return 0;
        }
        removeExternalAttachmentComponents(gun);
        var vacated = replaced;
        Map<Integer, ItemStack> reserve = Map.of();
        if (challenge) {
            String newId = newData.copyTag().getString("GunId");
            for (int index : replaced) {
                var old = inventory.getItem(index).getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY);
                if (old.copyTag().getString("GunId").equals(newId)) {
                    player.sendSystemMessage(Component.literal("已有同款装备，不能重复购买。"));
                    return 0;
                }
            }
            var supply = ChallengeReserve.from(gun);
            // Only the gun receipt contributes to the quote. Discarded boxes free space at zero credit.
            vacated = supply.vacatedSlots(inventory, replaced, stack -> isGun(stack) ? ChallengeReserve.caliber(stack) : null);
            var plan = supply.plan(inventory, vacated, target, exchange.slots());
            if (plan.isEmpty()) {
                player.sendSystemMessage(Component.literal("背包装不下随附的 " + supply.count() + " 发备弹，未换购、未扣分。"));
                return 0;
            }
            reserve = plan.get();
        }
        Receipt receipt = challenge ? Receipt.issue(player.getUUID(), window, offer,
                newData.copyTag().getString("GunId")) : null;
        if (receipt != null) {
            CustomData.update(DataComponents.CUSTOM_DATA, gun, receipt::stamp);
        } else if (free || round == 0) {
            clearPurchase(gun);
        } else {
            CustomData.update(DataComponents.CUSTOM_DATA, gun, tag -> stampPurchase(tag, player.getUUID(), price, round));
        }
        int oldBalance = free ? 0 : balance.value();
        deliver(inventory, vacated, target, gun, reserve, () -> {
            if (!free) board.getOrCreatePlayerScore(player, money).set(remaining);
            if (receipt != null) LEDGERS.get(player.server).record(receipt);
        }, () -> {
            if (!free) board.getOrCreatePlayerScore(player, money).set(oldBalance);
        });
        if (!free && refund > 0) player.sendSystemMessage(Component.literal(challenge
                ? "旧品折抵 " + refund + " 分，实付 " + (price - refund) + " 分。" : "旧枪退款 $" + refund + "。"));
        return 1;
    }

    static void deliver(Container inventory, List<Integer> vacated, int target, ItemStack gun,
                        Map<Integer, ItemStack> reserve, Runnable settle, Runnable rollback) {
        var before = new HashMap<Integer, ItemStack>();
        for (int index : vacated) before.put(index, inventory.getItem(index));
        for (int index : reserve.keySet()) before.put(index, inventory.getItem(index));
        before.put(target, inventory.getItem(target));
        try {
            for (int index : vacated) inventory.setItem(index, ItemStack.EMPTY);
            inventory.setItem(target, gun);
            reserve.forEach(inventory::setItem);
            inventory.setChanged();
            settle.run();
        } catch (RuntimeException | LinkageError ex) {
            before.forEach(inventory::setItem);
            inventory.setChanged();
            rollback.run();
            throw ex;
        }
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
            tag.remove(PURCHASE_RECEIPT);
            tag.remove(PURCHASE_SESSION);
            tag.remove(PURCHASE_PRICE);
            tag.remove(PURCHASE_ROUND);
            tag.remove(PURCHASE_OWNER);
        });
    }

    private static boolean isGun(ItemStack stack) {
        return !stack.isEmpty() && GUN.equals(BuiltInRegistries.ITEM.getKey(stack.getItem()));
    }
}
