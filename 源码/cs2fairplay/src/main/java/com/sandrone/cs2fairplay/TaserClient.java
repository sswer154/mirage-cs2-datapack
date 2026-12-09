package com.sandrone.cs2fairplay;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;

final class TaserClient {
    private static int seconds = Taser.HIDDEN;

    private TaserClient() {}

    static void accept(int status) {
        seconds = status;
    }

    static void clear() {
        seconds = Taser.HIDDEN;
    }

    static void render(GuiGraphics graphics, DeltaTracker delta) {
        var client = Minecraft.getInstance();
        var player = client.player;
        if (seconds == Taser.HIDDEN || player == null || player.isSpectator() || client.screen != null
                || client.getCameraEntity() != player || !Taser.marked(player.getMainHandItem())) return;
        int color = seconds == 0 ? 0xff76ebff : seconds > 0 ? 0xffffd27c : 0xffc2c9ce;
        graphics.drawCenteredString(client.font, Taser.statusLabel(seconds), graphics.guiWidth() / 2,
                graphics.guiHeight() / 2 + 13, color);
    }
}
