package com.sandrone.cs2ai;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

final class BotPointsScreen extends FittedEditorScreen {
    private static final int WIDTH = 266;
    private static final int HEIGHT = 169;
    private final CompoundTag data;
    private String kind = "path";
    private int index;

    BotPointsScreen(CompoundTag data) {
        super(Component.literal("Bot 生成点和巡逻路径"));
        this.data = data;
    }

    private ListTag points() {
        return data.getList(kind.equals("path") ? "route_points" : "spawn_points", Tag.TAG_COMPOUND);
    }

    @Override
    protected void init() {
        fit(WIDTH, HEIGHT);
        var points = points();
        boolean exists = !points.isEmpty();
        button(kind.equals("path") ? "巡逻点" : "生成点", 12, 29, 115, () -> {
            kind = kind.equals("path") ? "spawns" : "path";
            index = 0;
            rebuildWidgets();
        });
        button(data.getBoolean("patrol_return") ? "折返巡逻" : "循环巡逻", 136, 29, 118, () -> send(15, "return"));
        button("‹", 12, 55, 28, () -> select(-1)).active = points.size() > 1;
        String place = exists ? (index + 1) + "/" + points.size() + " · "
                + BlockPos.of(points.getCompound(index).getLong("pos")).toShortString() : "尚无点位";
        button(place, 44, 55, 178, () -> point("locate")).active = exists;
        button("›", 226, 55, 28, () -> select(1)).active = points.size() > 1;
        button("前移顺序", 12, 103, 77, () -> point("up")).active = exists && index > 0;
        button("后移顺序", 94, 103, 77, () -> point("down")).active = exists && index + 1 < points.size();
        button("删除选中点", 177, 103, 77, () -> minecraft.setScreen(new net.minecraft.client.gui.screens.ConfirmScreen(ok -> {
            minecraft.setScreen(this);
            if (ok) point("delete");
        }, Component.literal("删除点位"), Component.literal("删除 " + place + "？")))).active = exists;
        button("改位置", 12, 129, 77, () -> move("move")).active = exists;
        button("在其后插入", 94, 129, 77, () -> move("insert")).active = exists && points.size() < 64;
        button("返回", 177, 129, 77, () -> send(14, ""));
    }

    private void select(int offset) {
        index = Math.floorMod(index + offset, points().size());
        rebuildWidgets();
    }

    private Button button(String label, int x, int y, int span, Runnable action) {
        return addRenderableWidget(Button.builder(Component.literal(label), ignored -> action.run())
                .bounds((editorWidth - WIDTH) / 2 + x, (editorHeight - HEIGHT) / 2 + y, span, 20).build());
    }

    private void point(String op) {
        send(15, kind + ":" + index + ":" + op);
    }

    private void move(String op) {
        point(op);
        onClose();
    }

    private void send(int action, String value) {
        PacketDistributor.sendToServer(new BotEditorWire.Edit(data.getInt("token"), action, data.getString("map"), value, 0, 20, 0, ""));
    }

    @Override public boolean isPauseScreen() { return false; }

    @Override
    protected void renderEditor(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        int x = (editorWidth - WIDTH) / 2;
        int y = (editorHeight - HEIGHT) / 2;
        graphics.fill(0, 0, width, height, 0x99101A21);
        graphics.fill(x, y, x + WIDTH, y + HEIGHT, 0xFF172630);
        graphics.drawString(font, title, x + 12, y + 12, 0xFFF6FAFF);
        if (!points().isEmpty()) {
            var row = points().getCompound(index);
            String label = row.getString("dimension") + " · 朝向 " + Math.round(row.getFloat("yaw")) + "°";
            graphics.drawString(font, font.plainSubstrByWidth(label, WIDTH - 24), x + 12, y + 82, 0xFFC2D0D8);
        }
    }
}