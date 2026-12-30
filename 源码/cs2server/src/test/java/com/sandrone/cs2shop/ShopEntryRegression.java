package com.sandrone.cs2shop;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.arguments.item.ItemInput;
import net.minecraft.commands.arguments.item.ItemParser;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextColor;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;

final class ShopEntryRegression {
    private static void check(boolean pass, String label) {
        if (!pass) throw new AssertionError(label);
    }

    static ItemStack verify(ChallengeCatalog.Resources files, RegistryAccess registries) throws Exception {
        var prefix = "item replace entity @s hotbar.3 with ";
        var line = files.read("function/challenge/equip.mcfunction").lines()
                .filter(row -> row.startsWith(prefix)).findFirst().orElseThrow();
        var reader = new StringReader(line.substring(prefix.length()));
        var parsed = new ItemParser(registries).parse(reader);
        var diamond = new ItemInput(parsed.item(), parsed.components()).createItemStack(1, false);
        check(!reader.canRead() && diamond.is(Items.DIAMOND) && diamond.getMaxStackSize() == 1
                && diamond.hasFoil() && diamond.getHoverName().getString().equals("补给商店")
                && diamond.get(DataComponents.LORE).lines().getFirst().getString().contains("波间休整"),
                "challenge equip item components");
        check(ChallengeShop.ID.equals(Cs2Shop.handheldTarget(diamond)), "challenge handheld route");
        check(ShopCommand.unavailable(ChallengeShop.ID).getString().contains("波间休整"),
                "closed challenge menu explains when to return");
        var stack = new ItemStack(Items.DIAMOND);
        check(Cs2Shop.handheldTarget(stack) == null, "plain diamond");
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.putBoolean("cs2_shop_item", true));
        check(ResourceLocation.parse("cs2:main").equals(Cs2Shop.handheldTarget(stack)), "regular shop");
        for (String id : List.of("cs2:challenge/main", "cs2:lobby/menu", "cs2:deathmatch/main")) {
            CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.putString("cs2_shop_id", id));
            check(ResourceLocation.parse(id).equals(Cs2Shop.handheldTarget(stack)), id);
        }
        raid();
        LobbyAdmissionRegression.verify();
        System.out.println("Shop entry regression passed (handheld item, raid layout, styles, search and command routing)");
        return diamond;
    }

    private static void raid() {
        var history = ResourceLocation.parse("cs2:career_raid");
        check(HistoryPage.acceptsRaidClick(history, 32, 0)
                        && !HistoryPage.acceptsRaidClick(history, 32, 1)
                        && HistoryPage.acceptsRaidClick(history, 35, 1)
                        && HistoryPage.acceptsRaidClick(ResourceLocation.parse("cs2:main"), 32, 1),
                "only left-click may spend points on the raid history page");
        check(TerminalBridge.statusLore(null).equals(List.of("通行证信息暂不可用")),
                "unavailable bridge has a player-facing message");
        var entries = LobbyMenu.modeEntries(LobbyMenu.Mode.PVE);
        check(entries.stream().map(ShopDefinition.ShopEntry::slot).toList().equals(List.of(19, 21, 23, 25, 31)),
                "raid centred below the four modes");
        var entry = entries.getLast();
        var star = entry.display().copy();
        check(star.is(Items.NETHER_STAR) && Boolean.TRUE.equals(star.get(DataComponents.ENCHANTMENT_GLINT_OVERRIDE)),
                "glowing nether star");
        var title = star.get(DataComponents.CUSTOM_NAME);
        var red = TextColor.fromLegacyFormat(ChatFormatting.RED);
        check(title.getString().equals("【高难】破冰船 · 黑狐突袭") && red.equals(title.getStyle().getColor())
                && title.getStyle().isBold() && TextColor.fromLegacyFormat(ChatFormatting.WHITE)
                .equals(title.getSiblings().getFirst().getStyle().getColor()), "red warning, white name");
        var lore = star.get(DataComponents.LORE).lines();
        check(red.equals(lore.getFirst().getStyle().getColor()) && lore.getFirst().getString().contains("【高难】")
                && lore.stream().anyMatch(line -> line.getString().contains("战备配装"))
                && lore.stream().anyMatch(line -> line.getString().contains("撤离")), "raid instructions");
        var picker = LobbyMenu.modeOptions(LobbyMenu.Mode.PVE);
        for (var state : List.of("4/4 · 队伍已满", "1/4 · 可加入", "3/4 · 突袭进行中", "暂未开放 · 缺少 cs2ai")) {
            var live = LobbyMenu.modeEntries(LobbyMenu.Mode.PVE,
                    java.util.Map.of(LobbyMenu.Mode.PVE, List.of("1–4 人", "标准 10 波", "2/4 人 · 待准备 1 人")), state);
            var options = LobbyMenu.modeOptions(LobbyMenu.Mode.PVE, live);
            var detail = live.getLast().display().get(DataComponents.LORE).lines().stream().map(Component::getString).toList();
            check(options.getLast().status().equals(state) && options.getLast().detail().equals(detail)
                    && options.getLast().detail().getFirst().contains("50 分钟")
                    && options.get(3).status().equals("2/4 人 · 待准备 1 人"), "picker mirrors live cards: " + state);
        }
        var option = picker.getLast();
        check(option.name().equals(title.getString()) && !option.selected() && picker.get(3).selected()
                && option.action().equals("icebreaker") && LobbyMenu.Mode.byId(option.action()) == null
                && entry.commands().equals(List.of("cs2lobby click " + option.action())), "independent picker route");

        var dispatcher = new CommandDispatcher<String>();
        var hints = new ArrayList<Component>();
        for (int location : List.of(24, 38)) {
            var terminal = LobbyMenu.terminalShortcut(location);
            check(terminal.slot() == location && terminal.commands().equals(List.of("cs2lobby click terminal"))
                    && terminal.display().getHoverName().getString().contains("终点站"), "terminal preview route");
        }
        check(LobbyMenu.raidShortcut().slot() == 22 && LobbyMenu.raidShortcut().commands().equals(entry.commands())
                && lore.stream().anyMatch(line -> line.getString().contains("查看不会入队")),
                "home, modes and picker route to the same preview");
        check(LobbyMenu.openRaidLobby(dispatcher, "player", hints::add) == 0
                && hints.getFirst().getString().contains("暂未开放"), "optional mod missing");
        var clicks = new ArrayList<String>();
        dispatcher.register(LiteralArgumentBuilder.<String>literal("cs2raid")
                .then(LiteralArgumentBuilder.<String>literal("join").executes(ctx -> {
                    clicks.add("join:" + ctx.getSource());
                    return 1;
                })));
        check(LobbyMenu.openRaidLobby(dispatcher, "player", hints::add) == 0 && clicks.isEmpty()
                && hints.getLast().getString().contains("升级 cs2ai"), "old mod cannot silently join");
        dispatcher.register(LiteralArgumentBuilder.<String>literal("cs2raid")
                .then(LiteralArgumentBuilder.<String>literal("lobby").executes(ctx -> {
                    clicks.add("lobby:" + ctx.getSource());
                    return 1;
                })));
        for (int i = 0; i < 2; i++) check(LobbyMenu.openRaidLobby(dispatcher, "player", hints::add) == 1, "raid preview");
        check(clicks.equals(List.of("lobby:player", "lobby:player")) && hints.size() == 2,
                "repeated previews never dispatch join");
        check(LobbyMenu.openTerminalLobby(dispatcher, "player", hints::add) == 0
                && hints.getLast().getString().contains("终点站暂未开放"), "terminal dependency unavailable");
        dispatcher.register(LiteralArgumentBuilder.<String>literal("cs2terminal")
                .then(LiteralArgumentBuilder.<String>literal("lobby").executes(ctx -> ctx.getSource().equals("ready") ? 1 : 0)));
        check(LobbyMenu.openTerminalLobby(dispatcher, "unbound", hints::add) == 0
                && LobbyMenu.openTerminalLobby(dispatcher, "ready", hints::add) == 1,
                "a missing site must not discard the lobby selection");
    }
}
