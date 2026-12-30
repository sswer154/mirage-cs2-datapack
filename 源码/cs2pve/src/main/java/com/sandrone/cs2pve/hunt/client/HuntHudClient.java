package com.sandrone.cs2pve.hunt.client;

import com.sandrone.cs2pve.hunt.HuntFrenzySpec;
import com.sandrone.cs2pve.hunt.HuntWire;
import net.minecraft.client.Minecraft;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.neoforged.neoforge.client.event.RenderGuiEvent;

/** Compact Hunt HUD showing objective, coins, upgrade summary, frenzy bar & real-time DPS %. */
public final class HuntHudClient {
    private static HuntWire.HitType marker;
    private static long shownAt;
    private static long lastSound;

    static void clearHit() {
        marker = null;
        lastSound = 0;
    }

    static void hit(HuntWire.HitFeedbackPayload feedback) {
        var mc = Minecraft.getInstance();
        if (mc.player == null || !HuntClientState.hud().active()) return;
        long now = net.minecraft.Util.getMillis();
        if (marker != null && now - shownAt < 70 && marker.ordinal() > feedback.hit().ordinal()) return;
        marker = feedback.hit();
        shownAt = now;
        if (now - lastSound < 55) return;
        lastSound = now;
        var sound = switch (marker) {
            case WEAK -> SoundEvents.AMETHYST_BLOCK_CHIME;
            case BREAK -> SoundEvents.ITEM_BREAK;
            case SHIELD -> SoundEvents.SHIELD_BLOCK;
            case NORMAL -> switch (feedback.target()) {
                case NEST -> SoundEvents.SLIME_SQUISH;
                case BARRICADE -> SoundEvents.WOOD_HIT;
                case PILLAR, CRYO, BARREL -> SoundEvents.METAL_HIT;
                default -> SoundEvents.ARROW_HIT;
            };
        };
        mc.player.playSound(sound, .42f, marker == HuntWire.HitType.WEAK ? 1.6f
                : marker == HuntWire.HitType.SHIELD ? .74f : 1.15f);
    }

    private static void renderHit(GuiGraphics g) {
        if (marker == null) return;
        long age = net.minecraft.Util.getMillis() - shownAt;
        int duration = marker == HuntWire.HitType.BREAK ? 310 : 185;
        if (age < 0 || age >= duration) { marker = null; return; }
        int rgb = switch (marker) {
            case NORMAL -> 0xFFFFFF;
            case WEAK -> 0xFFAE42;
            case SHIELD -> 0x66CBFF;
            case BREAK -> 0xFF5959;
        };
        int alpha = (int) Math.min(255, (duration - age) * 3);
        int length = marker == HuntWire.HitType.BREAK ? 7 : marker == HuntWire.HitType.WEAK ? 6
                : marker == HuntWire.HitType.SHIELD ? 3 : 4;
        int centerX = g.guiWidth() / 2, centerY = g.guiHeight() / 2;
        for (int dx = -1; dx <= 1; dx += 2) for (int dy = -1; dy <= 1; dy += 2) {
            for (int step = 4; step < 4 + length; step++) {
                int x = centerX + dx * step, y = centerY + dy * step;
                g.fill(x, y, x + 2, y + 2, (alpha << 24) | rgb);
            }
        }
    }

    public static void render(RenderGuiEvent.Post event) {
        HuntWire.HudPayload h = HuntClientState.hud();
        if (!h.active()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.options.hideGui) return;
        GuiGraphics g = event.getGuiGraphics();
        renderHit(g);
        Font font = mc.font;
        int height = g.guiHeight();

        // Top-left stage card
        int x = 10, y = 10;
        int cardWidth = Math.max(190, Math.max(font.width(h.stageName()), font.width(h.objectiveText())) + 6);
        g.fill(x - 3, y - 3, x + cardWidth, y + (h.inSafehouse() ? 43 : 32), 0x9910141A);
        g.drawString(font, "§6" + h.mapName() + " §7[" + h.stageIndex() + "/" + h.totalStages() + "]", x, y, 0xFFFFFF);
        g.drawString(font, "§f" + h.stageName(), x, y + 11, 0xFFFFFF);
        g.drawString(font, "§e" + h.objectiveText(), x, y + 22, 0xFFEE88);
        if (h.inSafehouse()) {
            g.drawString(font, "§a安全屋 · 可补给", x, y + 32, 0x55FF88);
        }

        // Bottom-left economy + Frenzy bar + DPS %
        // Keep the status panel above the hotbar on narrow or high GUI-scale displays.
        int bx = 10, by = height - (g.guiWidth() < 590 ? 102 : 54);
        g.fill(bx - 3, by - 3, bx + 186, by + 44, 0x9910141A);
        HuntFrenzySpec spec = HuntFrenzySpec.parse(h.frenzySpecId());
        g.drawString(font, "§e金币 " + h.coins() + "  §bDPS " + String.format("%.1f%%", h.dpsSharePct()), bx, by, 0xFFFFFF);
        g.drawString(font, "§7攻" + h.atkLv() + " 血" + h.hpLv() + " 速" + h.handLv() + " 弹" + h.logLv(), bx, by + 11, 0xCCCCCC);

        int barW = 160;
        int barY = by + 25;
        g.fill(bx, barY, bx + barW, barY + 8, 0xFF222830);
        float fill = h.frenzyActiveTicks() > 0
                ? h.frenzyActiveTicks() / (float) spec.durationTicks
                : h.frenzyCharge() / 100f;
        int color = 0xFF000000 | spec.colorRgb;
        g.fill(bx, barY, bx + Math.round(barW * Math.clamp(fill, 0f, 1f)), barY + 8, color);
        String fLabel = h.frenzyActiveTicks() > 0
                ? "狂热中 " + String.format("%.1fs", h.frenzyActiveTicks() / 20f)
                : (h.frenzyCharge() >= 100 ? "[" + HuntClientInit.frenzyKey() + "] 释放 " + spec.label : spec.label + " " + h.frenzyCharge() + "%");
        g.drawString(font, fLabel, bx + 2, barY + 10, 0xFFFFFF);
    }

    private HuntHudClient() {}
}
