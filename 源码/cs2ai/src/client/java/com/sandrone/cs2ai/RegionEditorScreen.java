package com.sandrone.cs2ai;

import java.util.List;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

final class RegionEditorScreen extends FittedEditorScreen {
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
    private boolean submitted;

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
        fit(PANEL, 168);
        int left = (editorWidth - PANEL) / 2;
        int top = (editorHeight - 168) / 2;
        mapButton = addRenderableWidget(Button.builder(mapLabel(), button -> {
            var choices = maps.stream().map(row -> new EditorPicker.Choice(row.getString("key"), row.getString("name"))).toList();
            minecraft.setScreen(new EditorPicker(this, "选择地图", choices, maps.get(selected).getString("key"), choice -> {
                for (int i = 0; i < maps.size(); i++) {
                    if (maps.get(i).getString("key").equals(choice.key())) { selected = i; break; }
                }
                rebuildWidgets();
            }, anchor(button)));
        }).bounds(left + 12, top + 34, PANEL - 24, 20).build());
        mapButton.active = !maps.isEmpty();
        var mode = addRenderableWidget(Button.builder(typeLabel(), button -> {
            boundary = !boundary;
            submitted = false;
            button.setMessage(typeLabel());
        }).bounds(left + 12, top + 62, 110, 20).build());
        String savedName = name == null ? "" : name.getValue();
        name = addRenderableWidget(new EditBox(font, left + 127, top + 62, PANEL - 139, 20, Component.literal("区域名称")));
        name.setMaxLength(48);
        name.setHint(Component.literal("输入区域名称"));
        name.setValue(savedName);
        name.setResponder(value -> {
            submitted = false;
            refreshSave();
        });

        save = addRenderableWidget(Button.builder(Component.literal("保存区域"), button -> {
            var map = maps.get(selected);
            submitted = true;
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
        if (save == null || name == null) return;
        String reason = token == 0 ? "先选择区域两个对角" : maps.isEmpty() ? "请先登记地图"
                : name.getValue().isBlank() ? "请输入区域名称" : "";
        save.active = reason.isEmpty();
        save.setTooltip(reason.isEmpty() ? null : Tooltip.create(Component.literal(reason)));
    }

    private void refreshExpedition() {
        if (expedition == null) return;
        var map = maps.get(selected);
        expedition.active = map.getBoolean("expedition") || map.getString("submode").equals("expedition");
        expedition.setTooltip(expedition.active ? null : Tooltip.create(Component.literal("地图需要支持 PvE 探索模式")));
    }

    @Override public void onClose() {
        if (previewOnly || submitted || name == null || name.getValue().isBlank() && boundary) {
            super.onClose();
            return;
        }
        minecraft.setScreen(new ConfirmScreen(accepted -> {
            if (accepted) super.onClose();
            else minecraft.setScreen(this);
        }, Component.literal("放弃未保存的区域编辑？"), Component.literal("区域选择仍可从手持工具打开。")));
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
    protected void renderEditor(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        int left = (editorWidth - PANEL) / 2;
        int top = (editorHeight - 168) / 2;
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
    }

    @Override public boolean isPauseScreen() { return false; }
}
