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

final class RegionEditorScreen extends Screen {
    private static final int PANEL = 264;
    private final List<CompoundTag> maps;
    private final int token;
    private final boolean previewOnly;
    private final BlockPos first;
    private final BlockPos second;
    private int selected;
    private boolean boundary = true;
    private EditBox name;
    private Button mapButton;
    private Button save;
    private Button expedition;

    RegionEditorScreen(CompoundTag data) {
        super(Component.literal(data.getBoolean("preview_only") ? "CS2 地图预览" : "CS2 地图区域"));
        previewOnly = data.getBoolean("preview_only");
        var rows = data.getList("maps", Tag.TAG_COMPOUND);
        maps = java.util.stream.IntStream.range(0, rows.size()).mapToObj(rows::getCompound).toList();
        token = data.getInt("token");
        first = BlockPos.of(data.getLong("first"));
        second = BlockPos.of(data.getLong("second"));
    }

    @Override
    protected void init() {
        int left = (width - PANEL) / 2;
        int top = (height - 168) / 2;
        var previous = addRenderableWidget(Button.builder(Component.literal("‹"), button -> choose(-1))
                .bounds(left + 12, top + 34, 22, 20).build());
        mapButton = addRenderableWidget(Button.builder(mapLabel(), button -> choose(1))
                .bounds(left + 38, top + 34, PANEL - 76, 20).build());
        var next = addRenderableWidget(Button.builder(Component.literal("›"), button -> choose(1))
                .bounds(left + PANEL - 34, top + 34, 22, 20).build());
        previous.active = next.active = mapButton.active = maps.size() > 1;
        var mode = addRenderableWidget(Button.builder(typeLabel(), button -> {
            boundary = !boundary;
            button.setMessage(typeLabel());
        }).bounds(left + 12, top + 62, 110, 20).build());
        String savedName = name == null ? "" : name.getValue();
        name = addRenderableWidget(new EditBox(font, left + 127, top + 62, PANEL - 139, 20, Component.literal("区域名称")));
        name.setMaxLength(48);
        name.setHint(Component.literal("输入区域名称"));
        name.setValue(savedName);
        name.setResponder(value -> refreshSave());

        save = addRenderableWidget(Button.builder(Component.literal("保存区域"), button -> {
            var map = maps.get(selected);
            PacketDistributor.sendToServer(new RegionEditorWire.Save(token, map.getString("key"), name.getValue(), boundary));
        }).bounds(left + 12, top + 132, 110, 20).build());
        var preview = addRenderableWidget(Button.builder(Component.literal("现场预览"), button -> {
            PacketDistributor.sendToServer(new RegionEditorWire.Preview(maps.get(selected).getString("key")));
            onClose();
        }).bounds(left + PANEL - 122, top + 132, 110, 20).build());
        preview.active = !maps.isEmpty();
        if (previewOnly && !maps.isEmpty()) {
            expedition = addRenderableWidget(Button.builder(Component.literal("副本编辑"), button -> {
                var request = new CompoundTag();
                request.putString("op", "open");
                request.putString("map", maps.get(selected).getString("key"));
                PacketDistributor.sendToServer(new ExpeditionEditorWire.Edit(request));
            }).bounds(left + 12, top + 132, 110, 20).build());
            refreshExpedition();
        }
        mode.visible = name.visible = save.visible = !previewOnly;
        refreshSave();
    }

    private void refreshSave() {
        if (save != null) save.active = token != 0 && !maps.isEmpty() && !name.getValue().isBlank();
    }

    private void choose(int offset) {
        if (maps.isEmpty()) return;
        selected = Math.floorMod(selected + offset, maps.size());
        mapButton.setMessage(mapLabel());
        refreshExpedition();
    }

    private void refreshExpedition() {
        if (expedition != null) expedition.active = maps.get(selected).getString("submode").equals("expedition");
    }

    private Component mapLabel() {
        if (maps.isEmpty()) return Component.literal("没有可编辑地图");
        var map = maps.get(selected);
        String label = map.getString("name") + " · " + (selected + 1) + "/" + maps.size();
        return Component.literal(font.plainSubstrByWidth(label, PANEL - 88));
    }

    private Component typeLabel() {
        return Component.literal(boundary ? "地图边界" : "具名区域");
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        int left = (width - PANEL) / 2;
        int top = (height - 168) / 2;
        graphics.fill(0, 0, width, height, 0xA0091118);
        graphics.fill(left, top, left + PANEL, top + 168, 0xFF172630);
        graphics.drawString(font, title, left + 12, top + 12, 0xFFF6FAFF);
        if (token != 0) {
            graphics.drawString(font, "起点 " + first.toShortString(), left + 12, top + 92, 0xFFC2D0D8);
            graphics.drawString(font, "对角 " + second.toShortString(), left + 12, top + 109, 0xFFC2D0D8);
            if (!maps.isEmpty()) {
                int regions = maps.get(selected).getInt("regions");
                graphics.drawString(font, "已有区域 " + regions, left + 161, top + 109, 0xFF9DE9D7);
            }
        } else if (!previewOnly) {
            graphics.drawString(font, "右键两个方块选择对角，再回来保存。", left + 12, top + 98, 0xFFC2D0D8);
        }
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    @Override public boolean isPauseScreen() { return false; }
}
