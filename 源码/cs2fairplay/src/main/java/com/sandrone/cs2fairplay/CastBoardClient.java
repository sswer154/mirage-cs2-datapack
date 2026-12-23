package com.sandrone.cs2fairplay;

import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

final class CastBoardClient {
    private static final String[] LABEL = {"雷","快","碰","闪","烟","火","医","膏"};
    private static CastBoard.Frame frame = CastBoard.CLEAR;
    private static boolean hidden;
    private static final Map<String, Component> names = new HashMap<>();

    static void accept(CastBoard.Frame next) {
        frame = next;
        if (next.phase() == 0) names.clear();
    }

    static void toggle() {
        if (frame.phase() != 0) hidden = !hidden;
    }

    private static String equipment(CastBoard.Row r) {
        if ((r.flags() & CastBoard.DEAD) != 0) return "阵亡";
        StringBuilder text = new StringBuilder();
        if ((r.flags() & CastBoard.KIT) != 0) text.append("钳 ");
        if ((r.flags() & CastBoard.BOMB) != 0) text.append("C4 ");
        for (int i = 0; i < LABEL.length; i++) {
            int n = (r.items() >>> (4 * i)) & 15;
            if (n > 0) {
                text.append(LABEL[i]);
                if (n > 1) text.append(n);
            }
        }
        return text.toString();
    }

    private static String weapon(String raw) {
        if (raw.isEmpty()) return "—";
        if (!raw.contains(":") || ResourceLocation.tryParse(raw) == null) return raw;
        if (names.size() >= 256) names.clear();
        var text = names.computeIfAbsent(raw, key -> KillFeedHandler.gunName(ResourceLocation.parse(key))).getString();
        return text.equals(raw) ? raw.substring(raw.indexOf(':') + 1).toUpperCase(Locale.ROOT) : text;
    }

    static void render(GuiGraphics g) {
        if (hidden || frame.rows().isEmpty()) return;
        var left = new ArrayList<CastBoard.Row>();
        var right = new ArrayList<CastBoard.Row>();
        for (var r : frame.rows()) {
            boolean first = r.side() == 1 || r.side() == 0 && left.size() <= right.size();
            (first ? left : right).add(r);
        }
        boolean solo = frame.rows().getFirst().side() == 0;
        float scale = Math.min(1f, Math.min((g.guiWidth() - 110f) / 374f,
                (g.guiHeight() * .63f - 10) / (14 + 26 * Math.max(left.size(), right.size()))));
        if (scale <= 0) return;
        g.pose().pushPose();
        g.pose().scale(scale, scale, 1);
        int bottom = (int)((g.guiHeight() - 9) / scale);
        column(g, left, 5, bottom, solo ? "个人死斗" : frame.bomb() == 3 ? "T   C4 已安装" : "T", 0xFFFFB65E);
        column(g, right, (int)(g.guiWidth() / scale) - 185, bottom, solo ? "个人死斗" : "CT", 0xFF76CBFF);
        g.pose().popPose();
    }

    private static void column(GuiGraphics g, List<CastBoard.Row> rows, int x, int bottom, String title, int color) {
        if (rows.isEmpty()) return;
        var font = Minecraft.getInstance().font;
        int y = bottom - rows.size() * 26;
        long alive = rows.stream().filter(r -> (r.flags() & CastBoard.DEAD) == 0).count();
        g.fill(x, y - 14, x + 180, y - 1, 0xDF101821);
        g.drawString(font, title + "  " + alive + "/" + rows.size(), x + 5, y - 11, color);
        for (var r : rows) {
            boolean focus = frame.target() == r.entity();
            boolean dead = (r.flags() & CastBoard.DEAD) != 0;
            int ink = focus ? 0xFFFFE981 : dead ? 0xFF97A1A9 : 0xFFF5F6FA;
            g.fill(x, y, x + 180, y + 25, focus ? 0xE64B4023 : 0xCB101821);
            g.fill(x, y, x + 2, y + 25, focus ? ink : color);
            g.drawString(font, font.plainSubstrByWidth(r.name(), 104), x + 5, y + 2, ink);
            String stats = r.hp() + "/" + r.max() + "  甲" + r.armor();
            g.drawString(font, stats, x + 175 - font.width(stats), y + 2, ink);
            g.fill(x + 5, y + 12, x + 175, y + 14, 0xAA505961);
            g.fill(x + 5, y + 12, x + 5 + Math.min(170, 170 * r.hp() / r.max()), y + 14, color);
            String items = equipment(r);
            int width = font.width(items);
            if (!dead) g.drawString(font, font.plainSubstrByWidth(weapon(r.weapon()), 166 - width), x + 5, y + 16, ink);
            g.drawString(font, items, x + 175 - width, y + 16, dead ? ink : color);
            y += 26;
        }
    }
}
