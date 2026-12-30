package com.sandrone.cs2shop;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.commands.arguments.item.ItemInput;
import net.minecraft.commands.arguments.item.ItemParser;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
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
        check(entries.stream().map(ShopDefinition.ShopEntry::slot).toList().equals(List.of(19, 21, 23, 25)),
                "exactly four primary modes");
        var picker = LobbyMenu.modeOptions(LobbyMenu.Mode.PVE);
        check(picker.size() == 4 && picker.getLast().selected() && picker.getLast().action().equals("mode pve"),
                "one cooperative entry");
        var live = LobbyMenu.modeEntries(LobbyMenu.Mode.PVE,
                java.util.Map.of(LobbyMenu.Mode.PVE, List.of("1–4 人", "标准 10 波", "2/4 人 · 待准备 1 人")));
        var options = LobbyMenu.modeOptions(LobbyMenu.Mode.PVE, live);
        check(options.getLast().status().equals("2/4 人 · 待准备 1 人"), "live mode status");
        for (int i = 0; i < entries.size(); i++)
            check(entries.get(i).commands().equals(List.of("cs2lobby click " + picker.get(i).action())), "top picker parity");
        check(PveCatalog.categories().stream().map(PveCatalog.Entry::action).toList().equals(List.of(
                "page pve_extraction", "page pve_story", "page pve_waves", "page pve_maps_expedition")), "PvE branches");
        for (var row : PveCatalog.categories()) {
            check(row.card().commands().equals(List.of("cs2lobby click " + row.option().action())), "catalog parity");
            check(PveCatalog.parent(row.action().substring(5)).equals("pve"), "nested return");
        }
        for (var rule : List.of("standard", "campaign", "endless", "weekly")) {
            var page = PveCatalog.pageFor(rule, "tidal");
            check(PveCatalog.listMode(page).equals(rule) && PveCatalog.parent(page).equals(PveCatalog.WAVES), "wave list");
        }
        check(PveCatalog.pageFor("campaign", RainportLobby.KEY).equals(PveCatalog.STORY)
                && PveCatalog.pageFor("hunt", HuntLobby.KEY).equals(PveCatalog.STORY)
                && !PveCatalog.ordinaryMap(HuntLobby.KEY, HuntLobby.MAP, "hunt")
                && PveCatalog.listMode("pve_maps_hunt").isEmpty(), "no special maps in local wave lists");

        var dispatcher = new CommandDispatcher<String>();
        var hints = new ArrayList<Component>();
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
