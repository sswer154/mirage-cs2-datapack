package com.sandrone.cs2fairplay;

import net.minecraft.Util;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.util.Mth;

final class SpectatorFlashClient {
    private static SpectatorFlash.Snapshot snapshot;
    private static long receivedAt;

    private SpectatorFlashClient() {}

    static void accept(SpectatorFlash.Snapshot incoming) {
        snapshot = incoming.target() < 0 ? null : incoming;
        receivedAt = Util.getMillis();
    }

    static void clear() {
        snapshot = null;
    }

    static void render(GuiGraphics graphics, DeltaTracker delta) {
        int color = currentColor(Minecraft.getInstance(), Util.getMillis());
        if ((color >>> 24) != 0) graphics.fill(0, 0, graphics.guiWidth(), graphics.guiHeight(), color);
    }

    static int currentColor(Minecraft game, long now) {
        if (snapshot == null) return 0;
        var target = FairPlayClient.watchedPlayer(game);
        if (target == null && game.player != null && !game.player.isSpectator()) target = game.player;
        if (target == null || target.getId() != snapshot.target()) return 0;
        int alpha = snapshot.alpha();
        if (snapshot.fadeElapsedMillis() >= 0) {
            if (snapshot.fadeMillis() <= 0) return 0;
            float progress = Mth.clamp((snapshot.fadeElapsedMillis() + Math.max(0L, now - receivedAt))
                    / (float) snapshot.fadeMillis(), 0f, 1f);
            // Use the same smoothstep as the active player's Phantom Projection mask.
            alpha = (int) (alpha * (1f - progress * progress * (3f - 2f * progress)));
        }
        return (Mth.clamp(alpha, 0, 255) << 24) | (snapshot.color() & 0xffffff);
    }
}
