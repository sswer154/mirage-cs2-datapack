package com.sandrone.cs2shop;

import com.mojang.brigadier.StringReader;
import java.util.ArrayList;
import java.util.List;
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
    private int refund;

    ChallengeShop(ServerPlayer owner) {
        this.owner = owner;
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
        return window(player).active(player.server.getTickCount());
    }

    static boolean valid(ServerPlayer player, ChallengeCatalog.Window opened) {
        return DeathmatchShop.challengeAllowed(player) && opened.active(player.server.getTickCount())
                && opened.equals(window(player));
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
        products.add(new Product(23, "ammo", 100, 1, icon(Items.ARROW, "常规补给"), "个人补给", null));
        products.add(new Product(24, "armor", 280, 1, icon(Items.IRON_CHESTPLATE, "护甲补给"), "个人补给", null));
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

    ItemStack timer() {
        int ticks = window.deadline() - owner.server.getTickCount();
        return icon(Items.CLOCK, "距开波 " + Math.max(0, (ticks + 19) / 20) + " 秒",
                Component.literal("开波自动关闭，未确认的选择作废。"));
    }

    ItemStack bill() {
        if (selected == null) return icon(Items.PAPER, "账单 · 请选择商品");
        int balance = DeathmatchShop.score(owner, owner, "cs2_pve_credit");
        int after = ChallengeCatalog.balanceAfter(balance, refund, selected.cost());
        return icon(Items.PAPER, "账单 · " + selected.icon().getHoverName().getString(),
                Component.literal("标价 " + selected.cost() + " · 旧品返还 " + refund),
                Component.literal(after < 0 ? "积分不足" : "预计余额 " + after)
                        .withStyle(after < 0 ? ChatFormatting.RED : ChatFormatting.GOLD));
    }

    ItemStack confirm() {
        return selected == null ? icon(Items.GRAY_DYE, "尚未选购")
                : icon(Items.LIME_DYE, "确认购买 · " + selected.icon().getHoverName().getString(),
                        Component.literal("点击后按本人的补给积分结算"));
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
        if (slot != 52) {
            selected = null;
            for (var product : displayed.products()) {
                if (product.slot() != slot) continue;
                if (window.wave() < product.unlock()) {
                    owner.displayClientMessage(Component.literal("第 " + product.unlock() + " 波解锁"), true);
                    return;
                }
                selected = product;
                refund = product.offer() == null ? 0 : GunPurchase.refund(owner,
                        product.offer().primary() ? GunPurchase.Slot.PRIMARY : GunPurchase.Slot.SECONDARY, window.session());
                break;
            }
            return;
        }
        var order = selected;
        selected = null; // Consume before invoking other code. A repeated confirmation cannot spend twice.
        if (order == null || order.unlock() > window.wave()
                || !ShopActions.beginPurchase(owner, List.of("challenge/" + order.key()))) return;
        if (order.offer() == null) {
            ShopActions.runCommands(owner, List.of("cs2challenge supply " + order.key()));
            return;
        }
        try {
            var stack = delivery(owner.registryAccess(), order.offer().item(), order.icon());
            if (GunPurchase.buyChallenge(owner, order.offer(), stack, window, refund) == 1)
                owner.displayClientMessage(Component.literal("已购买 " + order.icon().getHoverName().getString()), true);
        } catch (Exception ex) {
            Cs2Shop.LOGGER.warn("挑战商品 {} 无法交付: {}", order.key(), ex.toString());
            owner.sendSystemMessage(Component.literal("商品暂不可用，请联系管理员检查数据包。"));
        }
    }
}
