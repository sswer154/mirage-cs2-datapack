package com.sandrone.cs2ai;

import java.util.List;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

final class InteractionEditorScreen extends Screen {
    private static final int WIDTH = 268;
    private static final int HEIGHT = 176;
    private final CompoundTag data;
    private final List<CompoundTag> maps;
    private final List<CompoundTag> regions;
    private final List<CompoundTag> groups;
    private int map = -1;
    private int target = -1;
    private int group = -1;
    private int action = 1;
    private EditBox name;
    private Button save;
    private Button groupButton;

    InteractionEditorScreen(CompoundTag data) {
        super(Component.literal("玩家交互布置"));
        this.data = data;
        maps = rows("maps");
        regions = rows("regions");
        groups = rows("groups");
        for (int i = 0; i < maps.size(); i++) if (maps.get(i).getString("key").equals(data.getString("map"))) map = i;
    }

    private List<CompoundTag> rows(String key) {
        return data.getList(key, Tag.TAG_COMPOUND).stream().map(t -> (CompoundTag) t).toList();
    }

    @Override
    protected void init() {
        int x = (width - WIDTH) / 2;
        int y = (height - HEIGHT) / 2;
        var mapButton = addRenderableWidget(Button.builder(Component.literal(map < 0 ? "选择地图" : maps.get(map).getString("name")),
                button -> {
                    map = (map + 1) % maps.size();
                    send(0);
                }).bounds(x + 12, y + 30, 244, 20).build());
        mapButton.active = !maps.isEmpty();
        addRenderableWidget(Button.builder(targetLabel(), button -> {
            target = target >= regions.size() - 1 ? -1 : target + 1;
            button.setMessage(targetLabel());
            refresh();
        }).bounds(x + 12, y + 55, 244, 20).build());
        addRenderableWidget(Button.builder(actionLabel(), button -> {
            action = action == 3 ? 1 : action + 1;
            button.setMessage(actionLabel());
            refresh();
        }).bounds(x + 12, y + 80, 119, 20).build());
        groupButton = addRenderableWidget(Button.builder(Component.literal("选择小队"), button -> {
            group = (group + 1) % groups.size();
            button.setMessage(Component.literal(font.plainSubstrByWidth(groups.get(group).getString("name"), 108)));
            refresh();
        }).bounds(x + 137, y + 80, 119, 20).build());
        name = addRenderableWidget(new EditBox(font, x + 12, y + 105, 244, 20, Component.literal("交互名称")));
        name.setHint(Component.literal("输入交互名称"));
        name.setMaxLength(48);
        name.setResponder(ignored -> refresh());
        save = addRenderableWidget(Button.builder(Component.literal("保存布置"), button -> send(action))
                .bounds(x + 12, y + 139, 119, 20).build());
        addRenderableWidget(Button.builder(Component.literal("返回"), button -> onClose())
                .bounds(x + 137, y + 139, 119, 20).build());
        refresh();
    }

    private void refresh() {
        if (groupButton != null) groupButton.active = action == 1 && !groups.isEmpty();
        if (save != null) save.active = map >= 0 && !name.getValue().isBlank()
                && (action == 2 ? target >= 0 : (action == 3 || group >= 0) && (target >= 0 || data.contains("point")));
    }

    private Component targetLabel() {
        return Component.literal(target < 0 ? data.contains("point")
                ? "单点 · " + BlockPos.of(data.getLong("point")).toShortString() : "未选择单点或区域"
                : "区域 · " + regions.get(target).getString("region_name"));
    }

    private Component actionLabel() {
        return Component.literal(switch (action) {
            case 2 -> "撤离布置";
            case 3 -> "任务交互";
            default -> "小队激活布置";
        });
    }

    private void send(int action) {
        PacketDistributor.sendToServer(new InteractionWire.Edit(data.getInt("token"), action,
                maps.get(map).getString("key"), target < 0 ? "" : regions.get(target).getString("region_id"),
                group < 0 ? "" : groups.get(group).getString("id"), name.getValue()));
    }

    @Override public boolean isPauseScreen() { return false; }

    @Override public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        graphics.fill(0, 0, width, height, 0xA0091118);
        int x = (width - WIDTH) / 2;
        int y = (height - HEIGHT) / 2;
        graphics.fill(x, y, x + WIDTH, y + HEIGHT, 0xFF172630);
        graphics.drawString(font, title, x + 12, y + 12, 0xFFF6FAFF);
        super.render(graphics, mouseX, mouseY, partialTick);
    }
}
