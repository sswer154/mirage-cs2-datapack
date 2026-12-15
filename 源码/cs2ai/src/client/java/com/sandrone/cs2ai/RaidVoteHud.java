package com.sandrone.cs2ai;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.List;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.nbt.CompoundTag;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.settings.IKeyConflictContext;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import net.neoforged.neoforge.common.NeoForge;
import org.lwjgl.glfw.GLFW;

/** The card is non-modal. A press casts at most one vote; holding a key does not repeat. */
final class RaidVoteHud {
    private static boolean playing;
    private static CompoundTag vote;
    private static int stale;

    private static final IKeyConflictContext RAID = new IKeyConflictContext() {
        public boolean isActive() {
            var mc = Minecraft.getInstance();
            return playing && mc.player != null && mc.player.isAlive() && !mc.player.isSpectator()
                    && mc.screen == null && mc.getOverlay() == null && mc.isWindowActive() && !mc.isPaused();
        }
        public boolean conflicts(IKeyConflictContext other) {
            return other == this || other == KeyConflictContext.IN_GAME || other == KeyConflictContext.UNIVERSAL;
        }
    };

    private record Option(String action, String label, KeyMapping key) {
        Option(String action, String label, int symbol) {
            this(action, label, new KeyMapping("key.cs2ai.raid." + action, RAID, InputConstants.Type.KEYSYM,
                    symbol, "key.categories.cs2ai.raid"));
        }
    }

    private static final List<Option> OPTIONS = List.of(
            new Option("vote", "发起", GLFW.GLFW_KEY_K), new Option("yes", "同意", GLFW.GLFW_KEY_Y),
            new Option("no", "反对", GLFW.GLFW_KEY_N), new Option("undo", "撤票", GLFW.GLFW_KEY_U));

    private RaidVoteHud() {}

    static void playing(boolean value) {
        playing = value;
        if (!value) vote = null;
    }

    static void register(IEventBus modBus) {
        modBus.addListener((RegisterKeyMappingsEvent e) -> OPTIONS.forEach(o -> e.register(o.key())));
        modBus.addListener((net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent event) ->
                RaidVoteWire.register(event, (payload, context) -> context.enqueueWork(() -> {
                    var data = payload.data();
                    vote = data.hasUUID("id") ? data : null;
                    stale = 0;
                })));
        NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post e) -> {
            if (vote != null && ++stale > 40) vote = null;
        });
        NeoForge.EVENT_BUS.addListener((InputEvent.Key e) -> {
            if (e.getAction() == GLFW.GLFW_PRESS) press(InputConstants.getKey(e.getKey(), e.getScanCode()));
        });
        NeoForge.EVENT_BUS.addListener((InputEvent.MouseButton.Pre e) -> {
            if (e.getAction() == GLFW.GLFW_PRESS && press(InputConstants.Type.MOUSE.getOrCreate(e.getButton())))
                e.setCanceled(true);
        });
        NeoForge.EVENT_BUS.addListener(RaidVoteHud::render);
    }

    private static boolean press(InputConstants.Key input) {
        if (!RAID.isActive()) return false;
        for (var option : OPTIONS) {
            var binding = option.key();
            if (binding.isUnbound() || !binding.isActiveAndMatches(input)) continue;
            binding.consumeClick();
            boolean start = option.action().equals("vote");
            if (!start && vote == null) continue;
            Minecraft.getInstance().player.connection.sendCommand(start ? "cs2raid forfeit"
                    : "cs2raid vote " + vote.getUUID("id") + " " + option.action());
            return true;
        }
        return false;
    }

    private static void render(RenderGuiEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (vote == null || !RAID.isActive() || mc.options.hideGui) return;
        var g = event.getGuiGraphics();
        var font = mc.font;
        int width = Math.min(174, (g.guiWidth() - 24) / 2);
        int x = g.guiWidth() - width - 6, y = 26;
        int left = Math.max(0, vote.getInt("left") - stale);
        var timer = Math.ceilDiv(left, 20) + "s";
        int accent = left <= 100 ? 0xFFFF977C : 0xFFFFC86D;
        g.fill(x, y, x + width, y + 77, 0xE1111C28);
        g.fill(x, y, x + width, y + 1, 0xFF596877);
        g.fill(x, y, x + Math.clamp(width * left / RaidBallot.DURATION, 0, width), y + 2, accent);
        g.drawString(font, "放弃突袭 · 全票判负", x + 6, y + 7, accent, false);
        g.drawString(font, timer, x + width - font.width(timer) - 5, y + 7, accent, false);
        g.drawString(font, font.plainSubstrByWidth("发起人 " + vote.getString("by"), width - 12), x + 6, y + 20, 0xFFD5DFEA, false);
        g.drawString(font, "同意 " + vote.getInt("yes") + "/" + vote.getInt("total") + "   反对 " + vote.getInt("no"),
                x + 6, y + 32, 0xFFFFFFFF, false);
        for (int i = 1; i <= 3; i++) {
            var option = OPTIONS.get(i);
            int dx = x + 3 + (i - 1) * (width - 6) / 3;
            int w = (width - 6) / 3 - 1;
            boolean mine = i != 3 && option.action().equalsIgnoreCase(vote.getString("mine"));
            g.fill(dx, y + 46, dx + w, y + 73, mine ? 0xFF216956 : 0xFF26384B);
            String key = font.plainSubstrByWidth(option.key().getTranslatedKeyMessage().getString(), w - 3);
            g.drawCenteredString(font, key, dx + w / 2, y + 49, 0xFF92DCF8);
            g.drawCenteredString(font, (mine ? "✓" : "") + option.label(), dx + w / 2, y + 61, 0xFFFFFFFF);
        }
    }
}
