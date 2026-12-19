package com.sandrone.cs2shop;

import com.mojang.brigadier.StringReader;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.world.Container;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.arguments.item.ItemInput;
import net.minecraft.commands.arguments.item.ItemParser;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.scores.ScoreHolder;

/** The catalogue is server data. A selection is local to one open menu and one rest. */
final class ChallengeShop {
    static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("cs2", "challenge/main");
    private static final List<String> CATEGORIES = List.of("pistols", "smg", "rifles", "shotguns", "dmr", "mg", "sniper");
    private record Product(int slot, String key, int cost, int unlock, ItemStack icon, String category,
                           ChallengeCatalog.Offer offer) {}
    private record Stock(List<Product> products) {}
    private static Stock stock = new Stock(List.of());

    private final ServerPlayer owner;
    private final Stock displayed = stock;
    private final ChallengeCatalog.Window window;
    private Product selected;
    private int discount;
    private final List<UUID> seats = new ArrayList<>(4);
    private UUID recipient;
    // cs2_pve_service is a read-only view. Fair Play rechecks every order against the run ledger.
    private static final int AMMO_FULL = 1, GIFT_USED = 8, REROLL = 16, WEEKLY = 32,
            ROLL_LIMIT = 64, NO_ALTERNATIVE = 128, UNCLAIMED = 256, ACTIVE = 512,
            AMMO_ONCE = 1024, ROLLED_OFFER = 2048, ROLLED_ONCE = 4096, EXTRA = 8192,
            EXTRA_USED = 16384, MAXED = 32768, UPGRADED = 1 << 27;

    ChallengeShop(ServerPlayer owner) {
        this.owner = owner;
        seats.add(owner.getUUID());
        recipient = owner.getUUID();
        this.window = window(owner);
    }

    private static int score(ServerPlayer player, String holder) {
        return DeathmatchShop.score(player, ScoreHolder.forNameOnly(holder), "cs2_pve");
    }

    private static ChallengeCatalog.Window window(ServerPlayer player) {
        return new ChallengeCatalog.Window(score(player, "#shop_session"), score(player, "#shop_wave"),
                score(player, "#shop_end"));
    }

    static boolean active(ServerPlayer player) {
        return (flags(player) & ACTIVE) != 0 && window(player).active(player.server.getTickCount());
    }

    static boolean valid(ServerPlayer player, ChallengeCatalog.Window opened) {
        return DeathmatchShop.challengeAllowed(player) && (flags(player) & ACTIVE) != 0
                && opened.accepts(window(player), player.server.getTickCount());
    }

    boolean valid() {
        return displayed == stock && valid(owner, window);
    }

    // Called on the game executor, after ShopLoader has installed the corresponding deathmatch pages.
    static void install(List<ChallengeCatalog.Offer> offers) {
        var products = new ArrayList<Product>();
        for (var offer : offers) {
            var matches = new ArrayList<Product>();
            for (var category : CATEGORIES) {
                var menu = ShopLoader.get(ResourceLocation.fromNamespaceAndPath("cs2", "test_" + category));
                if (menu == null) continue;
                for (var item : menu.entries()) {
                    if (!item.commands().equals(List.of("function cs2:test_items/" + offer.source()))) continue;
                    var icon = item.display();
                    var name = icon.get(DataComponents.CUSTOM_NAME);
                    if (icon.isEmpty() || name == null || name.getString().isBlank()) continue;
                    matches.add(new Product(offer.slot(), offer.sku(), offer.cost(), offer.unlock(), icon.copy(),
                            menu.title().replaceFirst("^测试商店\\s*·\\s*", ""), offer));
                }
            }
            if (matches.size() == 1) products.add(matches.getFirst());
            else Cs2Shop.LOGGER.warn("挑战商品 {} 无法唯一匹配死斗分类页，暂停销售", offer.sku());
        }
        products.add(new Product(24, "armor", 280, 1, icon(Items.IRON_CHESTPLATE, "护甲补给"), "补齐或修复挑战全套四件铁甲（头盔、胸甲、护腿、靴子）", null));
        products.add(new Product(25, "heal", 180, 1, icon(Items.GLISTERING_MELON_SLICE, "医疗补给"), "回满生命 · 下波临时护盾 +4（上限 24）", null));
        products.add(new Product(27, "upgrade", 500, 1, icon(Items.NETHERITE_CHESTPLATE, "护甲升级"), "仅本人 · 本局一次 · 全套铁甲升级为下界合金", null));
        products.add(new Product(26, "reroll", 300, 3, icon(Items.AMETHYST_SHARD, "强化重抽"), "仅本人 · 每组候选可重抽一次 · 每周禁用", null));
        products.add(new Product(41, "extra", 1200, 3, icon(Items.ENCHANTED_BOOK, "额外强化抽选"), "仅本人 · 每次休整一次 · 购买后立即选择", null));
        stock = new Stock(List.copyOf(products));
    }

    static ShopDefinition page(ServerPlayer player) {
        return page(window(player).wave());
    }

    static ShopDefinition page(int wave) {
        var entries = new ArrayList<ShopDefinition.ShopEntry>();
        for (var product : stock.products()) {
            var display = product.icon().copy();
            var status = product.unlock() <= wave
                    ? Component.literal("点击选择，再点右下角确认").withStyle(ChatFormatting.GREEN)
                    : Component.literal("第 " + product.unlock() + " 波解锁").withStyle(ChatFormatting.RED);
            display.set(DataComponents.LORE, new ItemLore(List.of(
                    Component.literal(product.category()).withStyle(ChatFormatting.GRAY),
                    Component.literal(product.cost() + " 积分").withStyle(ChatFormatting.GOLD), status)));
            entries.add(new ShopDefinition.ShopEntry(product.slot(), display, List.of(), List.of(), 0, ""));
        }
        return new ShopDefinition(ID, "潮汐补给站 · 第 " + wave + " 波", 6, 49, entries);
    }

    private static ItemStack icon(Item item, String name, Component... lore) {
        var icon = new ItemStack(item);
        icon.set(DataComponents.CUSTOM_NAME, Component.literal(name));
        icon.set(DataComponents.LORE, new ItemLore(List.of(lore)));
        return icon;
    }

    private static int flags(ServerPlayer player) {
        return DeathmatchShop.score(player, player, "cs2_pve_service");
    }

    private boolean activeMember(ServerPlayer player) {
        return player != null && DeathmatchShop.challengeAllowed(player) && (flags(player) & ACTIVE) != 0;
    }

    private ServerPlayer member(UUID id) {
        return id == null ? null : owner.server.getPlayerList().getPlayer(id);
    }

    static boolean service(int slot) { return slot >= 23 && slot <= 25; }

    private static int extrasBought(int flags) { return (flags >>> 16) & 3; }

    static String quota(int slot, int payer, int receiver) {
        return switch (slot) {
            case 24, 25 -> "本次休整已领 " + (((receiver & (1 << (slot - 23))) != 0) ? 1 : 0) + "/1";
            case 27 -> (payer & UPGRADED) != 0 ? "本局已升级合金护甲" : "本局一次 · 铁甲升级为下界合金";
            case 26 -> "本十波已重抽 " + ((payer & ROLL_LIMIT) != 0 ? 2 : (payer & ROLLED_ONCE) != 0 ? 1 : 0) + "/2";
            case 41 -> "本十波已购买 " + extrasBought(payer) + "/3";
            default -> "随附两个满弹匣的备弹";
        };
    }

    static String unavailable(int slot, int wave, int payer, int receiver, boolean gift) {
        if ((payer & ACTIVE) == 0) return "当前无法购买";
        if ((slot == 26 || slot == 41) && gift) return "强化仅限本人";
        if ((slot == 26 || slot == 41) && wave < 3) return "第 3 波解锁";
        if (slot == 26) {
            if ((payer & WEEKLY) != 0) return "每周挑战禁用";
            if ((payer & ROLL_LIMIT) != 0) return "本周期重抽次数已用完";
            if ((payer & UNCLAIMED) == 0) return "没有待选强化";
            if ((payer & ROLLED_OFFER) != 0) return "本组候选已重抽";
            if ((payer & NO_ALTERNATIVE) != 0 || (payer & REROLL) == 0) return "没有可替换的强化";
        }
        if (slot == 41) {
            if ((payer & UNCLAIMED) != 0) return "请先领取待选强化";
            if ((payer & EXTRA_USED) != 0) return "本次休整已购买额外抽选";
            if (extrasBought(payer) >= 3) return "本周期额外抽选次数已用完";
            if ((payer & MAXED) != 0) return "可选强化均已满级";
            if ((payer & EXTRA) == 0) return "当前无法额外抽选";
        }
        if (slot == 27) {
            if (gift) return "护甲升级仅限本人";
            if ((payer & UPGRADED) != 0) return "本局已升级合金护甲";
        }
        if (service(slot)) {
            if ((receiver & ACTIVE) == 0) return "请重新选择在线队员";
            if ((receiver & (1 << (slot - 23))) != 0) return "本次休整领取次数已用完";
            if (gift && (payer & GIFT_USED) != 0) return "本次休整已代付";
        }
        return "";
    }

    private String restriction(Product product) {
        if (product.unlock() > window.wave()) return "第 " + product.unlock() + " 波解锁";
        if (product.offer() != null) return "";
        var player = member(recipient);
        return unavailable(product.slot(), window.wave(), flags(owner), activeMember(player) ? flags(player) : 0,
                !recipient.equals(owner.getUUID()));
    }

    private static Component line(String text, ChatFormatting color) {
        return Component.literal(text).withStyle(color);
    }

    private static ItemStack label(Item item, String name, String hint) {
        return icon(item, name, line(hint, ChatFormatting.GRAY));
    }

    private String recipientName() {
        var player = member(recipient);
        return player == owner ? "本人" : activeMember(player) ? player.getScoreboardName() : "队员不可用";
    }

    private int balance() { return DeathmatchShop.score(owner, owner, "cs2_pve_credit"); }

    static boolean button(int slot) {
        return slot >= 32 && slot <= 35 || slot == 42 || slot == 46 || slot == 52 || slot == 53;
    }

    void render(Container grid, boolean layout) {
        if (layout) decorate(grid, window.wave());
        renderStatus(grid, layout);
    }

    static void decorate(Container grid, int upcoming) {
        for (int i = 0; i < 54; i++)
            if (grid.getItem(i).isEmpty()) grid.setItem(i, icon(Items.GRAY_STAINED_GLASS_PANE, " "));
        grid.setItem(1, label(Items.CHEST, "主槽", "每次休整可购一件，禁止重复购买同款"));
        grid.setItem(5, label(Items.CHEST, "副槽", "与主槽分别限购"));
        grid.setItem(22, label(Items.BREAD, "补给与强化", "选中后在下方指定补给领取人"));
        grid.setItem(31, label(Items.NAME_TAG, "领取人", "仅三种补给可以代付，每次休整最多一次"));
        grid.setItem(46, label(Items.BARRIER, "清空选择", "领取人重置为本人"));
        grid.setItem(50, label(Items.BOOK, "换购说明", "旧价七折，向下取整到十位，最多抵到新价"));
        grid.setItem(53, label(Items.OAK_DOOR, "关闭", "未经确认不会扣款"));
        int[] unlocks = {1, 3, 5, 8};
        for (int row = 0; row < unlocks.length; row++) {
            boolean open = upcoming >= unlocks[row];
            grid.setItem(9 * (row + 1), icon(open ? Items.LIME_STAINED_GLASS_PANE : Items.RED_STAINED_GLASS_PANE,
                    "第 " + unlocks[row] + " 波 · " + (open ? "已开放" : "未解锁")));
        }
    }

    private void renderStatus(Container grid, boolean layout) {
        // Never move a teammate to a different seat while the menu is open.
        for (var player : owner.server.getPlayerList().getPlayers()) {
            if (seats.size() == 4) break;
            if (activeMember(player) && !seats.contains(player.getUUID())) seats.add(player.getUUID());
        }
        for (int i = 0; i < 4; i++) {
            var id = i < seats.size() ? seats.get(i) : null;
            var player = member(id);
            if (!activeMember(player)) {
                grid.setItem(32 + i, icon(Items.GRAY_DYE, id == null ? "空位" : "队员不可用"));
                continue;
            }
            int bits = flags(player);
            String name = (id.equals(recipient) ? "✓ " : "") + (player == owner ? "本人 · " : "") + player.getScoreboardName();
            var face = icon(Items.PLAYER_HEAD, name,
                    Component.literal("生命 " + (int)Math.ceil(player.getHealth()) + "/" + (int)player.getMaxHealth()),
                    Component.literal((bits & UPGRADED) != 0 ? "护甲 · 合金已升级" : "护甲 · 铁甲可升级"),
                    Component.literal("护甲 " + received(bits, 2) + "  医疗 " + received(bits, 4)));
            face.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, id.equals(recipient));
            grid.setItem(32 + i, face);
        }
        int payer = flags(owner);
        var target = member(recipient);
        int receiver = activeMember(target) ? flags(target) : 0;
        for (var product : displayed.products()) {
            if (!layout && product.offer() != null) continue;
            var display = product.icon().copy();
            var reason = restriction(product);
            if (product.offer() != null && reason.isEmpty())
                reason = GunPurchase.quote(owner, product.offer(), window).reason();
            var lines = new ArrayList<Component>();
            lines.add(line(product.category(), ChatFormatting.GRAY));
            lines.add(line(product.cost() + " 积分", ChatFormatting.GOLD));
            if (service(product.slot())) {
                lines.add(Component.literal("领取人 · " + recipientName()));
                lines.add(line((payer & GIFT_USED) != 0 ? "本次休整已代付" : "本次休整可为队友代付一次", ChatFormatting.GRAY));
            }
            if (!service(product.slot()) || receiver != 0)
                lines.add(line(quota(product.slot(), payer, receiver), ChatFormatting.AQUA));
            if (product.slot() == 41 && (payer & WEEKLY) != 0)
                lines.add(line("每周挑战按购买次序固定抽选种子", ChatFormatting.GRAY));
            lines.add(reason.isEmpty() ? line("点击选择，再点右下角确认", ChatFormatting.GREEN)
                    : line(reason, ChatFormatting.RED));
            display.set(DataComponents.LORE, new ItemLore(lines));
            display.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, selected == product);
            grid.setItem(product.slot(), display);
        }
        grid.setItem(42, readyButton(payer));
        int ticks = window(owner).deadline() - owner.server.getTickCount();
        grid.setItem(4, label(Items.CLOCK, "距开波 " + Math.max(0, (ticks + 19) / 20) + " 秒", "开波自动关闭"));
        grid.setItem(45, bill());
        grid.setItem(52, confirm());
    }

    private static String received(int flags, int bit) { return (flags & bit) != 0 ? "已领" : "未领"; }

    static ItemStack readyButton(int flags) {
        boolean ready = (flags & (1 << 19)) != 0;
        boolean locked = (flags & (1 << 26)) != 0;
        int count = (flags >>> 20) & 7;
        int total = (flags >>> 23) & 7;
        String name = locked ? "开波倒计时已锁定" : ready ? "取消准备" : "准备下一波";
        return icon(locked ? Items.CLOCK : ready ? Items.LIME_DYE : Items.EMERALD, name,
                line("已准备 " + count + "/" + total, ChatFormatting.GREEN),
                Component.literal("全员准备后 3 秒开波，待选强化默认领第一项"));
    }

    static int giftRefund(int flags, boolean gift, int price) {
        return gift && (flags & (1 << 18)) != 0 ? price / 5 : 0;
    }

    private ItemStack bill() {
        if (selected == null) return icon(Items.PAPER, "账单 · 请选择商品");
        int after = ChallengeCatalog.balanceAfter(balance(), discount, selected.cost());
        int refund = giftRefund(flags(owner), service(selected.slot()) && !owner.getUUID().equals(recipient), selected.cost());
        return icon(Items.PAPER, "账单 · " + selected.icon().getHoverName().getString(),
                Component.literal("领取人 · " + (service(selected.slot()) ? recipientName() : "本人")),
                Component.literal("原价 " + selected.cost() + " · 折抵 " + discount + " · 实付 " + (selected.cost() - discount)),
                line(after < 0 ? "积分不足" : (refund > 0 ? "成功代付返还 " + refund + " · " : "") + "预计余额 " + (after + refund), after < 0 ? ChatFormatting.RED : ChatFormatting.GOLD));
    }

    private ItemStack confirm() {
        if (selected == null) return icon(Items.GRAY_DYE, "尚未选购");
        String block = restriction(selected);
        if (block.isEmpty() && balance() < selected.cost() - discount) block = "积分不足";
        if (!block.isEmpty()) return icon(Items.RED_DYE, block);
        return label(Items.LIME_DYE, "确认 · " + selected.icon().getHoverName().getString(),
                "实付 " + (selected.cost() - discount) + " 积分 · " + (service(selected.slot()) ? recipientName() : "本人"));
    }

    private void warn(String message) {
        owner.sendSystemMessage(line(message, ChatFormatting.RED));
    }

    static ItemStack delivery(net.minecraft.core.HolderLookup.Provider registries, String item, ItemStack icon)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        var reader = new StringReader(item);
        var parsed = new ItemParser(registries).parse(reader);
        var stack = new ItemInput(parsed.item(), parsed.components()).createItemStack(1, false);
        var expected = icon.get(DataComponents.CUSTOM_DATA);
        var actual = stack.get(DataComponents.CUSTOM_DATA);
        if (reader.canRead() || expected == null || actual == null || !icon.is(stack.getItem())
                || expected.copyTag().getString("GunId").isBlank()
                || !expected.copyTag().getString("GunId").equals(actual.copyTag().getString("GunId")))
            throw new IllegalArgumentException("展示与交付不一致");
        return stack;
    }

    void click(int slot) {
        if (!valid()) return;
        if (slot == 42) {
            ShopActions.runCommands(owner, List.of("cs2challenge ready " + window.session() + " " + window.wave()));
            return;
        }
        if (slot == 53) { owner.closeContainer(); return; }
        if (slot == 46) { selected = null; recipient = owner.getUUID(); return; }
        if (slot >= 32 && slot <= 35) {
            int index = slot - 32;
            if (index >= seats.size() || !activeMember(member(seats.get(index)))) {
                warn("该队员不可用");
                return;
            }
            recipient = seats.get(index);
            if (selected != null && !service(selected.slot())) selected = null;
            return;
        }
        if (slot != 52) {
            selected = null;
            for (var product : displayed.products()) {
                if (product.slot() != slot) continue;
                discount = 0;
                if (product.unlock() > window.wave()) { warn(restriction(product)); return; }
                if (!service(slot)) recipient = owner.getUUID();
                if (product.offer() != null) {
                    var quote = GunPurchase.quote(owner, product.offer(), window);
                    if (!quote.reason().isEmpty()) { warn(quote.reason()); return; }
                    discount = quote.discount();
                }
                selected = product;
                break;
            }
            return;
        }
        var order = selected;
        selected = null;
        if (order == null) return;
        String block = restriction(order);
        if (!block.isEmpty()) { warn(block); return; }
        if (balance() < order.cost() - discount) { warn("补给积分不足"); return; }
        if (!ShopActions.beginPurchase(owner, List.of("challenge/" + order.key()))) return;
        if (order.offer() == null) {
            String action = service(order.slot()) ? "supply " + order.key() + " " + recipient : order.key();
            recipient = owner.getUUID();
            ShopActions.runCommands(owner, List.of("cs2challenge " + action));
            return;
        }
        try {
            var stack = delivery(owner.registryAccess(), order.offer().item(), order.icon());
            if (GunPurchase.buyChallenge(owner, order.offer(), stack, window, discount) == 1)
                owner.displayClientMessage(Component.literal("已购买 " + order.icon().getHoverName().getString()), true);
        } catch (Exception ex) {
            Cs2Shop.LOGGER.warn("挑战商品 {} 无法交付: {}", order.key(), ex.toString());
            owner.sendSystemMessage(Component.literal("商品暂不可用，请联系管理员检查数据包。"));
        }
    }
}
