package com.sandrone.cs2shop;

import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 用原版箱子界面承载商店，行数按菜单定义来（1~6 行）。
 * 点击不搬物品，而是把这一格当按钮：满足条件就执行该商品的指令，然后刷新显示。
 */
public class ShopMenu extends AbstractContainerMenu {

    private ShopDefinition def;
    private final Container container;
    private final ChallengeShop challenge;
    private boolean packMenu;
    private final ServerPlayer owner;
    private final int shopSlots;
    private final int[] lastPurchaseState;
    private int layoutState;
    /** 实际上屏的位置 -> 条目（重排后 original slot 已经不等于显示位置）。 */
    private final Map<Integer, ShopDefinition.ShopEntry> shown = new LinkedHashMap<>();
    private int page;
    private int totalPages = 1;
    private int prevPageSlot = -1;
    private int nextPageSlot = -1;

    private static MenuType<?> typeForRows(int rows) {
        return switch (rows) {
            case 1 -> MenuType.GENERIC_9x1;
            case 2 -> MenuType.GENERIC_9x2;
            case 3 -> MenuType.GENERIC_9x3;
            case 4 -> MenuType.GENERIC_9x4;
            case 5 -> MenuType.GENERIC_9x5;
            default -> MenuType.GENERIC_9x6;
        };
    }

    public ShopMenu(int id, Inventory playerInv, ShopDefinition def, ServerPlayer owner) {
        super(typeForRows(def.rows()), id);
        this.def = def;
        this.owner = owner;
        this.challenge = ChallengeShop.ID.equals(def.id()) ? new ChallengeShop(owner) : null;
        this.packMenu = ShopLoader.get(def.id()) == def;
        int rows = def.rows();
        this.shopSlots = rows * 9;
        this.lastPurchaseState = new int[shopSlots];
        this.container = new SimpleContainer(shopSlots);

        for (int row = 0; row < rows; row++) {
            for (int col = 0; col < 9; col++) {
                int index = row * 9 + col;
                this.addSlot(new Slot(container, index, 8 + col * 18, 18 + row * 18) {
                    @Override
                    public boolean mayPickup(Player player) {
                        return false;
                    }

                    @Override
                    public boolean mayPlace(ItemStack stack) {
                        return false;
                    }
                });
            }
        }
        int invY = 18 + rows * 18 + 14;
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) {
                this.addSlot(new Slot(playerInv, col + row * 9 + 9, 8 + col * 18, invY + row * 18));
            }
        }
        for (int col = 0; col < 9; col++) {
            this.addSlot(new Slot(playerInv, col, 8 + col * 18, invY + 58));
        }
        refresh();
    }


    /** 在同一个容器里换页：不重开界面，鼠标位置不会被打回中心。 */
    public boolean switchTo(ShopDefinition next) {
        if (next == null || next.rows() != this.def.rows() || challenge != null
                || DeathmatchShop.challengePage(next.id())) {
            return false;
        }
        this.def = next;
        this.packMenu = ShopLoader.get(next.id()) == next;
        this.page = 0;
        this.shown.clear();
        for (int i = 0; i < this.shopSlots; i++) {
            this.container.setItem(i, ItemStack.EMPTY);
        }
        this.refresh();
        return true;
    }

    boolean displays(net.minecraft.resources.ResourceLocation page) {
        return def.id().equals(page);
    }

    /** 玩家的阵营分（1=T，2=CT，0=观战）。 */
    private int playerTeam() {
        var board = owner.server.getScoreboard();
        var obj = board.getObjective("cs2_team");
        if (obj == null) {
            return 0;
        }
        return board.getOrCreatePlayerScore(
                net.minecraft.world.scores.ScoreHolder.forNameOnly(owner.getScoreboardName()), obj).get();
    }

    private static final int[] INNER_COLS = {1, 2, 3, 4, 5, 6, 7};
    private static final int[] INNER_ROWS = {1, 2, 3, 4};

    private boolean hasGroups(List<ShopDefinition.ShopEntry> list) {
        for (ShopDefinition.ShopEntry e : list) {
            if (!e.group().isEmpty()) {
                return true;
            }
        }
        return false;
    }

    /** 同一 group 相邻摆放，组间空一列，排满 4 行自动分页，不截断任何枪械。 */
    private List<Map<Integer, ShopDefinition.ShopEntry>> reflowPages(List<ShopDefinition.ShopEntry> list) {
        List<ShopDefinition.ShopEntry> goods = new ArrayList<>();
        List<ShopDefinition.ShopEntry> fixed = new ArrayList<>();
        for (ShopDefinition.ShopEntry e : list) {
            if (!e.group().isEmpty()) {
                goods.add(e);
            } else if (e.slot() >= 0) {
                fixed.add(e);
            }
        }
        List<Map<Integer, ShopDefinition.ShopEntry>> pages = new ArrayList<>();
        Map<Integer, ShopDefinition.ShopEntry> current = new LinkedHashMap<>();
        int rowIdx = 0;
        int cursor = 0;
        int i = 0;
        while (i < goods.size()) {
            String group = goods.get(i).group();
            List<ShopDefinition.ShopEntry> block = new ArrayList<>();
            block.add(goods.get(i));
            int j = i + 1;
            while (j < goods.size() && block.size() < 2 && goods.get(j).group().equals(group)) {
                block.add(goods.get(j));
                j++;
            }
            if (cursor > 0 && cursor + block.size() > INNER_COLS.length) {
                rowIdx++;
                cursor = 0;
            }
            if (rowIdx >= INNER_ROWS.length) {
                pages.add(current);
                current = new LinkedHashMap<>();
                rowIdx = 0;
                cursor = 0;
            }
            for (int k = 0; k < block.size(); k++) {
                int slot = INNER_ROWS[rowIdx] * 9 + INNER_COLS[cursor + k];
                current.put(slot, block.get(k));
            }
            cursor += block.size() + 1;
            i = j;
        }
        if (!current.isEmpty() || pages.isEmpty()) {
            pages.add(current);
        }
        // 装饰、返回按钮等没有 group 的条目每页保持原位
        for (Map<Integer, ShopDefinition.ShopEntry> pageMap : pages) {
            for (ShopDefinition.ShopEntry e : fixed) {
                pageMap.putIfAbsent(e.slot(), e);
            }
        }
        return pages;
    }

    private boolean isSlotFreeForPager(Map<Integer, ShopDefinition.ShopEntry> pageMap, int slot) {
        if (slot < 45 || slot >= shopSlots || slot == def.balanceSlot()) {
            return false;
        }
        ShopDefinition.ShopEntry existing = pageMap.get(slot);
        return existing == null || existing.commands().isEmpty();
    }

    private int pickPagerSlot(Map<Integer, ShopDefinition.ShopEntry> pageMap, int... candidates) {
        for (int slot : candidates) {
            if (isSlotFreeForPager(pageMap, slot)) {
                return slot;
            }
        }
        return -1;
    }

    private ItemStack pagerButton(String title, String hint) {
        ItemStack stack = new ItemStack(Items.ARROW);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal(title).withStyle(ChatFormatting.YELLOW));
        stack.set(DataComponents.LORE, new ItemLore(List.of(Component.literal(hint).withStyle(ChatFormatting.GRAY))));
        return stack;
    }

    private ItemStack pageIndicator(int currentPage, int pageCount, int totalGoods) {
        ItemStack stack = new ItemStack(Items.PAPER);
        stack.set(DataComponents.CUSTOM_NAME,
                Component.literal("第 " + (currentPage + 1) + " / " + pageCount + " 页").withStyle(ChatFormatting.AQUA));
        stack.set(DataComponents.LORE, new ItemLore(List.of(
                Component.literal("本类共 " + totalGoods + " 件商品").withStyle(ChatFormatting.GRAY))));
        return stack;
    }

    private boolean allowedForTeam(ShopDefinition.ShopEntry e, int team) {
        return e.requiresTeam() == 0 || e.requiresTeam() == team;
    }

    /** 余额分（cs2_money）。 */
    private int playerMoney() {
        var board = owner.server.getScoreboard();
        var obj = board.getObjective(DeathmatchShop.challengePage(def.id()) ? "cs2_pve_credit" : "cs2_money");
        if (obj == null) {
            return 0;
        }
        return board.getOrCreatePlayerScore(
                net.minecraft.world.scores.ScoreHolder.forNameOnly(owner.getScoreboardName()), obj).get();
    }

    /** 右下角显示余额的格子。 */
    private ItemStack balanceIcon() {
        ItemStack stack = new ItemStack(Items.GOLD_INGOT);
        stack.set(DataComponents.CUSTOM_NAME,
                Component.literal(DeathmatchShop.challengePage(def.id())
                        ? "补给积分 " + playerMoney() : "余额：$" + playerMoney())
                        .withStyle(s -> s.withColor(ChatFormatting.GOLD)));
        stack.set(DataComponents.LORE,
                new ItemLore(List.of(
                        Component.literal(challenge == null ? "本回合可用资金" : "仅本局可用 · 个人积分").withStyle(ChatFormatting.GRAY))));
        return stack;
    }

    /** 按定义把格子填成商品图标；阵营不符的直接不显示；超过单页容量自动分页。 */
    public final void refresh() {
        for (int i = 0; i < shopSlots; i++) {
            container.setItem(i, ItemStack.EMPTY);
        }
        int team = playerTeam();
        // 过滤掉本队买不了的；剩下的按「枪族成对、族间空一列」重新排，超过一页自动分页
        List<ShopDefinition.ShopEntry> visible = new ArrayList<>();
        int goodsCount = 0;
        for (ShopDefinition.ShopEntry e : def.entries()) {
            if (allowedForTeam(e, team)) {
                visible.add(e);
                if (!e.group().isEmpty()) {
                    goodsCount++;
                }
            }
        }
        shown.clear();
        prevPageSlot = -1;
        nextPageSlot = -1;
        totalPages = 1;
        if (shopSlots >= 54 && hasGroups(visible)) {
            List<Map<Integer, ShopDefinition.ShopEntry>> pages = reflowPages(visible);
            totalPages = Math.max(1, pages.size());
            if (page >= totalPages) {
                page = totalPages - 1;
            }
            if (page < 0) {
                page = 0;
            }
            Map<Integer, ShopDefinition.ShopEntry> currentMap = pages.get(page);
            for (Map.Entry<Integer, ShopDefinition.ShopEntry> en : currentMap.entrySet()) {
                if (en.getKey() >= 0 && en.getKey() < shopSlots) {
                    container.setItem(en.getKey(), display(en.getValue()));
                    shown.put(en.getKey(), en.getValue());
                }
            }
            if (totalPages > 1) {
                int prevSlot = pickPagerSlot(currentMap, 46, 45, 47);
                int nextSlot = pickPagerSlot(currentMap, 52, 51, 50);
                if (prevSlot >= 0 && page > 0) {
                    prevPageSlot = prevSlot;
                    shown.remove(prevSlot);
                    container.setItem(prevSlot, pagerButton("上一页", "切换到第 " + page + " / " + totalPages + " 页"));
                }
                if (nextSlot >= 0 && page + 1 < totalPages) {
                    nextPageSlot = nextSlot;
                    shown.remove(nextSlot);
                    container.setItem(nextSlot, pagerButton("下一页", "切换到第 " + (page + 2) + " / " + totalPages + " 页"));
                }
                int indicatorSlot = pickPagerSlot(currentMap, 48, 50, 47, 51, 45);
                if (indicatorSlot >= 0 && indicatorSlot != prevSlot && indicatorSlot != nextSlot) {
                    shown.remove(indicatorSlot);
                    container.setItem(indicatorSlot, pageIndicator(page, totalPages, goodsCount));
                }
            }
        } else {
            page = 0;
            for (ShopDefinition.ShopEntry e : visible) {
                if (e.slot() >= 0 && e.slot() < shopSlots) {
                    container.setItem(e.slot(), display(e));
                    shown.put(e.slot(), e);
                }
            }
        }
        if (def.balanceSlot() >= 0 && def.balanceSlot() < shopSlots) {
            container.setItem(def.balanceSlot(), balanceIcon());
        }
        if (challenge != null) {
            challenge.render(container, true);
        }
        if (challenge != null || isRegularDeathmatchPage()) {
            // Publish a new layout revision even when two pages use identical item icons.
            broadcastFullState();
            layoutState = getStateId();
            Arrays.fill(lastPurchaseState, -1);
        } else {
            broadcastChanges();
        }
    }

    /** 展示物品统一清掉属性修饰符，避免悬停出现原版攻击力与攻速。 */
    private static ItemStack display(ShopDefinition.ShopEntry entry) {
        ItemStack stack = entry.display().copy();
        stack.set(DataComponents.ATTRIBUTE_MODIFIERS,
                new net.minecraft.world.item.component.ItemAttributeModifiers(List.of(), false));
        // 选中项的附魔光效在部分物品（例如头颅）上会随 copy 丢失，这里显式再写一次。
        var glint = entry.display().get(DataComponents.ENCHANTMENT_GLINT_OVERRIDE);
        if (glint != null && glint) {
            stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        }
        return stack;
    }


    private HuntLobby.View lastHunt;
    void tickChallenge() {
        if (LobbyMenu.isPage(def.id()) && (owner.tickCount + owner.getId()) % 20 == 0 && shown.containsKey(4)) {
            var commands = shown.get(4).commands();
            boolean team = commands.equals(List.of("cs2lobby click hunt team"));
            if (team || commands.equals(List.of("cs2lobby click hunt home"))) {
                var snapshot = HuntLobby.view(owner.server);
                if (!HuntLobby.selected(owner.server) || !snapshot.equals(lastHunt)) {
                    lastHunt = snapshot;
                    LobbyMenu.show(owner, team ? "team" : "home");
                }
            }
        }
        if (LobbyMenu.isPage(def.id()) && (owner.tickCount + owner.getId()) % 20 == 0) {
            boolean modes = shown.containsKey(19) && shown.get(19).commands().equals(List.of("cs2lobby click mode bomb"));
            List<ShopDefinition.ShopEntry> cards = modes ? LobbyMenu.liveModes(owner) : List.of();
            if (!modes && shown.containsKey(4)) {
                var commands = shown.get(4).commands();
                String prefix = "cs2lobby click page ";
                if (commands.size() == 1 && commands.getFirst().startsWith(prefix)) {
                    String page = commands.getFirst().substring(prefix.length());
                    if (PveCatalog.catalog(page)) cards = PveCatalog.entries(owner, page).stream()
                            .map(PveCatalog.Entry::card).toList();
                }
            }
            for (var entry : cards) {
                var current = display(entry);
                if (!ItemStack.matches(container.getItem(entry.slot()), current)) {
                    container.setItem(entry.slot(), current);
                    shown.put(entry.slot(), entry);
                }
            }
            LobbyPickerAccess.refreshCatalog(owner, modes ? cards : List.of());
        }
        if (challenge != null && owner.tickCount % 10 == 0) {
            challenge.render(container, false);
            container.setItem(49, balanceIcon());
        }
    }

    public boolean handleDeathmatchPurchaseClick(ServerPlayer player, ServerboundContainerClickPacket packet) {
        if (player != owner || player.isSpectator() || packet.getContainerId() != containerId
                || packet.getClickType() != ClickType.PICKUP || !stillValid(player)) return false;
        int slot = packet.getSlotNum();
        if (challenge != null) {
            player.resetLastActionTime();
            if ((ChallengeShop.button(slot) || shown.containsKey(slot))
                    && ChallengeCatalog.currentClick(getStateId(), layoutState, packet.getStateId())) {
                challenge.click(slot);
                if (player.containerMenu == this) refresh();
            } else {
                broadcastFullState();
            }
            return true;
        }
        var entry = shown.get(slot);
        if (entry == null || !isDeathmatchPurchase(entry)) return false;

        player.resetLastActionTime();
        int requestState = packet.getStateId();
        int currentState = getStateId();
        int requestAge = stateAge(currentState, requestState);
        int layoutAge = stateAge(currentState, layoutState);
        int previous = lastPurchaseState[slot];
        // Inventory updates can advance the revision without changing this page's products.
        // Accept the first click on the displayed layout and reject replays for the same button.
        if (requestState >= 0 && requestState <= 0x7fff && requestAge < 0x4000 && requestAge <= layoutAge
                && (previous == -1 || requestAge < stateAge(currentState, previous))) {
            lastPurchaseState[slot] = requestState;
            clicked(slot, packet.getButtonNum(), packet.getClickType(), player);
        }
        if (player.containerMenu == this) broadcastFullState();
        return true;
    }

    private static int stateAge(int current, int previous) {
        // AbstractContainerMenu wraps state IDs at 32768.
        return (current - previous) & 0x7fff;
    }

    private boolean isRegularDeathmatchPage() {
        return DeathmatchShop.isPage(def.id()) && !DeathmatchShop.challengePage(def.id());
    }

    private boolean isDeathmatchPurchase(ShopDefinition.ShopEntry entry) {
        return isRegularDeathmatchPage() && entry.commands().stream().anyMatch(command -> command.startsWith("function cs2:deathmatch/shop/")
                        || command.startsWith("function cs2:shop/items/"));
    }

    @Override
    public void clicked(int slotId, int button, ClickType clickType, Player player) {
        // Challenge orders require a packet with the current layout revision.
        if (challenge != null || !stillValid(player)) return;
        Cs2Shop.debug("点击槽位 {} 按钮 {}", slotId, button);
        if (clickType != ClickType.PICKUP) {
            return;
        }
        if (!HistoryPage.acceptsRaidClick(def.id(), slotId, button)) return;
        if (slotId >= 0 && slotId < shopSlots) {
            if (slotId == prevPageSlot && page > 0) {
                page--;
                refresh();
                return;
            }
            if (slotId == nextPageSlot && page + 1 < totalPages) {
                page++;
                refresh();
                return;
            }
            ShopDefinition.ShopEntry entry = shown.get(slotId);
            if (entry != null && !allowedForTeam(entry, playerTeam())) {
                if (player instanceof ServerPlayer sp2) {
                    sp2.displayClientMessage(Component.literal("这件装备本队买不了"), true);
                }
                entry = null;
            }
            if (entry != null && player instanceof ServerPlayer sp) {
                try {
                    for (String cond : entry.conditions()) {
                        if (!ShopActions.testCondition(sp.server, sp, cond)) {
                            sp.displayClientMessage(Component.literal("条件不满足，买不了"), true);
                            return;
                        }
                    }
                    if (isDeathmatchPurchase(entry)) {
                        if (!ShopActions.beginPurchase(sp, entry.commands())) return;
                        if (def.id().getPath().equals("deathmatch/utility") && sp.getInventory().getFreeSlot() < 0) {
                            sp.displayClientMessage(Component.literal("背包已满，无法领取投掷物"), true);
                            return;
                        }
                        ShopActions.runDeathmatchPurchase(sp, entry.commands());
                        return;
                    }
                    // 选边后要立即复核队伍。嵌套在 click 指令中的退队函数会排到本次指令结束后。
                    String teamAction = sp.containerMenu == this && LobbyMenu.isPage(def.id())
                            ? LobbyMenu.teamAction(entry.commands()) : null;
                    if (teamAction != null) {
                        LobbyMenu.click(sp, teamAction);
                    } else if (sp.containerMenu == this && LobbyMenu.isPage(def.id()) && def.title().equals("大厅")
                            && LobbyMenu.startButton(slotId, button, entry.commands())) {
                        // Always use the real viewer, never the generic shop command source.
                        LobbyMenu.startFromMenu(sp, entry.commands().getFirst());
                    } else {
                        ShopActions.runCommands(sp, entry.commands());
                    }
                } catch (Exception ex) {
                    Cs2Shop.LOGGER.warn("执行商品指令失败: {}", ex.toString());
                    sp.displayClientMessage(Component.literal("购买失败，请联系管理员查看日志"), true);
                }
            }
            // 只刷新余额格，避免整页重建导致光标跳动
            if (def.balanceSlot() >= 0 && def.balanceSlot() < shopSlots) {
                container.setItem(def.balanceSlot(), balanceIcon());
                this.broadcastChanges();
            }
            return;
        }
        // 背包区不做任何事，避免把展示物品拖出来
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        return ItemStack.EMPTY;
    }

    @Override
    public boolean stillValid(Player player) {
        if (player != owner) return false;
        if (challenge != null) return challenge.valid();
        if (packMenu && DeathmatchShop.challengeRunning(owner)) return false;
        return !DeathmatchShop.isPage(def.id()) || DeathmatchShop.menuAllowed(owner, def.id());
    }
}
