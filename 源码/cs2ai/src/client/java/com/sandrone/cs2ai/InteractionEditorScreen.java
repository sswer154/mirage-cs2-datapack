package com.sandrone.cs2ai;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;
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

final class InteractionEditorScreen extends FittedEditorScreen {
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
    private static final List<String> ACTION_NAMES = List.of("小队激活布置", "撤离布置", "任务交互", "开启门或活板门");

    InteractionEditorScreen(CompoundTag data) {
        super(Component.literal("玩家交互布置"));
        this.data = data;
        maps = rows("maps");
        regions = rows("regions");
        groups = rows("groups");
        for (int i = 0; i < maps.size(); i++) if (maps.get(i).getString("key").equals(data.getString("map"))) map = i;
        if (data.contains("draft_action")) action = Math.clamp(data.getInt("draft_action"), 1, ACTION_NAMES.size());
        for (int i = 0; i < regions.size(); i++) if (regions.get(i).getString("region_id").equals(data.getString("draft_target"))) target = i;
        for (int i = 0; i < groups.size(); i++) if (groups.get(i).getString("id").equals(data.getString("draft_group"))) group = i;
    }

    private List<CompoundTag> rows(String key) {
        return data.getList(key, Tag.TAG_COMPOUND).stream().map(t -> (CompoundTag) t).toList();
    }

    @Override
    protected void init() {
        fit(WIDTH, HEIGHT);
        int x = (editorWidth - WIDTH) / 2;
        int y = (editorHeight - HEIGHT) / 2;
        var mapButton = addRenderableWidget(Button.builder(Component.literal(map < 0 ? "选择地图" : maps.get(map).getString("name")),
                button -> {
                    var options = maps.stream().map(row -> new EditorPicker.Choice(row.getString("key"), row.getString("name"))).toList();
                    minecraft.setScreen(new EditorPicker(this, "选择地图", options, map < 0 ? "" : maps.get(map).getString("key"), choice -> {
                        if (map >= 0 && maps.get(map).getString("key").equals(choice.key())) return;
                        discardThen(() -> {
                            for (int i = 0; i < maps.size(); i++) if (maps.get(i).getString("key").equals(choice.key())) { map = i; break; }
                            send(0);
                        });
                    }, anchor(button)));
                }).bounds(x + 12, y + 30, 244, 20).build());
        mapButton.active = !maps.isEmpty();
        var targetButton = addRenderableWidget(Button.builder(targetLabel(), button -> {
            var options = new ArrayList<String>();
            options.add(data.contains("point") ? "单点 · " + BlockPos.of(data.getLong("point")).toShortString() : "未选择区域");
            regions.forEach(row -> options.add(row.getString("region_name")));
            pick(button, "选择单点或区域", options, target + 1, value -> {
                target = value - 1;
                rebuildWidgets();
            });
        }).bounds(x + 12, y + 55, 244, 20).build());
        targetButton.active = !regions.isEmpty();
        if (!targetButton.active) targetButton.setTooltip(tip("当前地图暂无区域"));
        addRenderableWidget(Button.builder(Component.literal(ACTION_NAMES.get(action - 1)), button ->
                pick(button, "选择交互动作", ACTION_NAMES, action - 1, value -> {
                    action = value + 1;
                    rebuildWidgets();
                })).bounds(x + 12, y + 80, 119, 20).build());
        String groupName = group < 0 ? "选择小队" : groups.get(group).getString("name");
        groupButton = addRenderableWidget(Button.builder(Component.literal(font.plainSubstrByWidth(groupName, 108)), button ->
                pick(button, "选择小队", groups.stream().map(row -> row.getString("name")).toList(), group, value -> {
                    group = value;
                    rebuildWidgets();
                })).bounds(x + 137, y + 80, 119, 20).build());
        String currentName = name == null ? data.getString("draft_name") : name.getValue();
        name = addRenderableWidget(new EditBox(font, x + 12, y + 105, 244, 20, Component.literal("交互名称")));
        name.setHint(Component.literal("输入交互名称"));
        name.setMaxLength(48);
        name.setValue(currentName);
        name.setResponder(ignored -> refresh());
        save = addRenderableWidget(Button.builder(Component.literal("保存布置"), button -> send(action))
                .bounds(x + 12, y + 139, 119, 20).build());
        addRenderableWidget(Button.builder(Component.literal("返回"), button -> onClose())
                .bounds(x + 137, y + 139, 119, 20).build());
        refresh();
    }

    private void pick(Button button, String title, List<String> names, int current, IntConsumer selected) {
        var options = new ArrayList<EditorPicker.Choice>();
        for (int index = 0; index < names.size(); index++) {
            options.add(new EditorPicker.Choice(Integer.toString(index), names.get(index)));
        }
        minecraft.setScreen(new EditorPicker(this, title, options, Integer.toString(current),
                choice -> selected.accept(Integer.parseInt(choice.key())), anchor(button)));
    }

    private void refresh() {
        if (groupButton != null) {
            groupButton.active = action == 1 && !groups.isEmpty();
            groupButton.setTooltip(groupButton.active ? null : tip(action == 1 ? "当前地图暂无小队" : "该动作不需要小队"));
        }
        if (save == null || name == null) return;
        String reason = "";
        if (map < 0) reason = "请先选择地图";
        else if (name.getValue().isBlank()) reason = "请输入交互名称";
        else if (action == 2 && target < 0) reason = "撤离需要绑定区域";
        else if (action == 4 && target >= 0) reason = "请选中门或活板门的单点";
        else if (action == 1 && group < 0) reason = "请先选择激活的小队";
        else if (target < 0 && !data.contains("point")) reason = "请绑定单点或选择区域";
        save.active = reason.isEmpty();
        save.setTooltip(reason.isEmpty() ? null : tip(reason));
    }

    private static Tooltip tip(String message) {
        return Tooltip.create(Component.literal(message));
    }

    private void discardThen(Runnable action) {
        if (name == null || name.getValue().isBlank() && target < 0 && group < 0 && this.action == 1) {
            action.run();
            return;
        }
        minecraft.setScreen(new ConfirmScreen(accepted -> {
            minecraft.setScreen(this);
            if (accepted) action.run();
        }, Component.literal("放弃未保存的交互布置？"), Component.literal("继续操作会丢弃本次修改。")));
    }

    @Override public void onClose() {
        discardThen(super::onClose);
    }

    private Component targetLabel() {
        return Component.literal(target < 0 ? data.contains("point")
                ? "单点 · " + BlockPos.of(data.getLong("point")).toShortString() : "未选择单点或区域"
                : "区域 · " + regions.get(target).getString("region_name"));
    }

    private void send(int action) {
        PacketDistributor.sendToServer(new InteractionWire.Edit(data.getInt("token"), action,
                maps.get(map).getString("key"), target < 0 ? "" : regions.get(target).getString("region_id"),
                group < 0 ? "" : groups.get(group).getString("id"), name.getValue()));
    }

    @Override public boolean isPauseScreen() { return false; }

    @Override protected void renderEditor(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        int x = (editorWidth - WIDTH) / 2;
        int y = (editorHeight - HEIGHT) / 2;
        graphics.fill(x, y, x + WIDTH, y + HEIGHT, 0xFF172630);
        graphics.drawString(font, title, x + 12, y + 12, 0xFFF6FAFF);
        graphics.drawString(font, font.plainSubstrByWidth(data.getString("message"), WIDTH - 24),
                x + 12, y + 127, 0xFFFFE4AE);
    }
}
