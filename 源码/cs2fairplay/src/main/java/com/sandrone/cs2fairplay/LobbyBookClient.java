package com.sandrone.cs2fairplay;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.BookEditScreen;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

public final class LobbyBookClient {
    private static final Map<BookEditScreen, UUID> EDITORS = new WeakHashMap<>();

    private LobbyBookClient() {}

    static void open(UUID token) {
        var game = Minecraft.getInstance();
        if (game.player == null) return;
        // The item only supplies the vanilla editor's initial page data.
        var screen = new BookEditScreen(game.player, new ItemStack(Items.WRITABLE_BOOK), InteractionHand.MAIN_HAND);
        EDITORS.put(screen, token);
        game.setScreen(screen);
    }

    public static boolean finish(BookEditScreen screen, List<String> pages) {
        UUID token = EDITORS.remove(screen);
        if (token == null) return false;
        String text = pages.isEmpty() ? "" : pages.getFirst().trim();
        if (text.length() > 32) {
            var player = Minecraft.getInstance().player;
            if (player != null) player.displayClientMessage(net.minecraft.network.chat.Component.literal("预设名称最多 32 个字符"), false);
            return true;
        }
        PacketDistributor.sendToServer(new LobbyBook.Save(token, text));
        return true;
    }
}
