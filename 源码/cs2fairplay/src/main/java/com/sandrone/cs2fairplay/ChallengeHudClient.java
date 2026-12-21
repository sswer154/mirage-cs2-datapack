package com.sandrone.cs2fairplay;

import com.sandrone.cs2fairplay.ChallengeHud.Frame;
import com.sandrone.cs2fairplay.ChallengeHud.Layout;
import com.sandrone.cs2fairplay.ChallengeHud.Member;
import com.sandrone.cs2fairplay.ChallengeHud.Status;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/** Left-side roster in GUI pixels. Drawn only while the server supplies a challenge team. */
final class ChallengeHudClient {
    private static final ChallengeHud.View VIEW = new ChallengeHud.View();
    private static final int MINT = 0xFF72EAC4, BLUE = 0xFF83CCFF, MUTED = 0xFFA0AEBD;
    private static final int AMBER = 0xFFFFD381, RED = 0xFFFF8780, WHITE = 0xFFF3F8FA;
    private static final String[] TAGS = {"火", "壁", "游", "援"};
    private static final int[] COLORS = {0xFFFF967D, BLUE, AMBER, MINT};

    private ChallengeHudClient() {}

    static void accept(Frame next) {
        VIEW.accept(next);
        var player = Minecraft.getInstance().player;
        if (next == Frame.TOGGLE && player != null) {
            player.displayClientMessage(Component.literal(VIEW.hidden() ? "队伍面板已隐藏" : "队伍面板已开启"), true);
        }
    }

    static boolean canCast(String name) { return VIEW.canCast(name); }

    static String waveSummary() {
        var frame = VIEW.visible();
        return frame == null ? "" : frame.waveDetail();
    }

    static void tick() { VIEW.tick(); }

    static void clear() { VIEW.accept(Frame.CLEAR); }

    static void render(GuiGraphics g, DeltaTracker delta) {
        var frame = VIEW.visible();
        if (frame == null) return;
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.screen != null || mc.options.hideGui
                || mc.getDebugOverlay().showDebugScreen()) return;
        var layout = Layout.fit(g.guiWidth(), g.guiHeight(), frame.cards().size());
        var font = mc.font;
        int width = layout.width();
        var pose = g.pose();
        pose.pushPose();
        try {
            pose.translate(layout.left(), layout.top(), 0);
            pose.scale(layout.scale(), layout.scale(), 1);
            int headerAccent = switch (frame.difficulty()) {
                case HELL -> RED;
                case HARD -> AMBER;
                case NORMAL -> MINT;
            };
            g.fill(0, 0, width, Layout.HEADER - 1, 0xD5112733);
            g.fill(0, 0, 2, Layout.HEADER - 1, headerAccent);
            var progress = frame.progress(VIEW.age());
            int right = width - 5 - font.width(progress);
            var title = frame.modeLabel() + " " + frame.waveLabel();
            g.drawString(font, font.plainSubstrByWidth(title, Math.max(0, right - 9)), 6, 4, WHITE, false);
            g.drawString(font, progress, right, 4, frame.restTicks() >= 0 ? AMBER : MINT, false);
            int y = Layout.HEADER;
            for (var member : frame.cards()) {
                boolean self = mc.player.getScoreboardName().equals(member.name());
                card(g, font, member, frame.restTicks() >= 0, self, y, width);
                y += Layout.CARD;
            }
            if (frame.totalWaves() > 0 || "ENDLESS".equals(frame.baseMode())) {
                g.fill(0, y, width, y + 12, 0xC5112733);
                g.fill(0, y, 2, y + 12, headerAccent);
                String detail = frame.waveDetail();
                g.drawString(font, font.plainSubstrByWidth(detail, Math.max(0, width - 10)), 6, y + 2, AMBER, false);
            }
        } finally {
            pose.popPose();
        }
    }

    private static void card(GuiGraphics g, Font font, Member member, boolean rest,
                             boolean self, int y, int width) {
        boolean live = member.status() == Status.ACTIVE || member.status() == Status.DOWN;
        boolean ready = rest && member.ready();
        int accent = switch (member.status()) {
            case ACTIVE -> rest && !ready ? AMBER : MINT;
            case DOWN -> member.rescuing() ? MINT : RED;
            case SPECTATOR -> BLUE;
            case OFFLINE -> MUTED;
        };
        String label = switch (member.status()) {
            case ACTIVE -> !rest ? "行动" : ready ? "已准备" : "未准备";
            case DOWN -> member.downLabel(VIEW.age());
            case SPECTATOR -> "观战";
            case OFFLINE -> "离线";
        };

        g.fill(0, y, width, y + Layout.CARD - 1, self ? 0xBB0F313D : 0xA90B1720);
        g.fill(0, y, 2, y + Layout.CARD - 1, accent);
        int statusX = width - 5 - font.width(label);
        int nameWidth = statusX - (ready ? 19 : 10);
        String name = font.plainSubstrByWidth(member.name(), Math.max(nameWidth, 0));
        g.drawString(font, name, 6, y + 3, !live ? MUTED : self ? MINT : WHITE, false);
        g.drawString(font, label, statusX, y + 3, accent, false);
        if (ready) {
            // Draw the check directly so packs without the Unicode checkmark glyph remain legible.
            for (int i = 0; i < 7; i++) {
                int step = y + 9 - Math.abs(i - 2);
                g.fill(statusX - 10 + i, step, statusX - 9 + i, step + 2, MINT);
            }
        }

        int line = y + 15;
        String hp = live ? ChallengeHud.amount(member.health()) + "/" + ChallengeHud.amount(member.maxHealth()) : "—";
        String shield = live ? "盾 " + ChallengeHud.amount(member.shield()) : "盾 —";
        int tag = width - 5;
        for (int i = TAGS.length - 1; i >= 0; i--) {
            if ((member.builds() & (1 << i)) == 0) continue;
            tag -= 12;
            g.fill(tag, line - 1, tag + 11, line + 10, 0x96253644);
            g.drawString(font, TAGS[i], tag + 1, line, COLORS[i], false);
        }
        int shieldX = Math.min(13 + font.width(hp), tag - 2 - font.width(shield));
        g.drawString(font, font.plainSubstrByWidth(hp, Math.max(0, shieldX - 9)), 6, line, live ? WHITE : MUTED, false);
        g.drawString(font, shield, shieldX, line, live ? BLUE : MUTED, false);

        int lane = width - 11;
        g.fill(6, y + 26, width - 5, y + 30, 0xFF344451);
        if (live && member.maxHealth() > 0) {
            float hpRatio = member.health() / member.maxHealth();
            int color = member.status() == Status.DOWN || hpRatio < .3f ? RED : hpRatio < .6f ? AMBER : MINT;
            g.fill(6, y + 26, 6 + Math.round(lane * hpRatio), y + 28, color);
            g.fill(6, y + 29, 6 + Math.round(lane * Math.min(1f, member.shield() / ChallengePerks.SHIELD_CAP)),
                    y + 30, BLUE);
        }
    }
}
