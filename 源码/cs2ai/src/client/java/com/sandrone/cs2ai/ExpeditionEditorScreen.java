package com.sandrone.cs2ai;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

final class ExpeditionEditorScreen extends Screen {
    private static final int WIDTH = 314;
    private static final int HEIGHT = 238;
    private static final List<String> PAGES = List.of("phases", "groups", "interactions");
    private static final Map<String, String> ACTIONS = Map.of("activate_group", "激活小队", "stop_group", "停止补员",
            "evacuate", "撤离", "open_door", "打开门", "unlock_container", "解锁容器", "update_task", "更新任务");
    private static final Map<String, String> EVENTS = Map.of("", "默认", "click", "右键", "enter", "进入",
            "leave", "离开", "hold", "持续停留", "auto", "阶段自动");
    private final CompoundTag data;
    private final Map<String, EditBox> fields = new LinkedHashMap<>();
    private CompoundTag form;
    private int page;
    private int selected;
    private int x;
    private int y;
    private String message;

    ExpeditionEditorScreen(CompoundTag data) {
        super(Component.literal("PvE 副本编辑"));
        this.data = data;
        page = Math.max(0, PAGES.indexOf(data.getString("page")));
        message = data.getString("message");
        var rows = rows();
        for (int index = 0; index < rows.size(); index++) {
            if (rows.get(index).getString("id").equals(data.getString("selected"))) selected = index;
        }
        form = rows.isEmpty() ? new CompoundTag() : rows.get(selected).copy();
    }

    private List<CompoundTag> rows() {
        return entries(PAGES.get(page));
    }

    private List<CompoundTag> entries(String key) {
        return data.getList(key, Tag.TAG_COMPOUND).stream().map(t -> (CompoundTag)t).toList();
    }

    @Override
    protected void init() {
        x = (width - WIDTH) / 2;
        y = (height - HEIGHT) / 2;
        fields.clear();
        String[] titles = {"阶段", "小队与补员", "交互条件"};
        for (int i = 0; i < titles.length; i++) {
            int tab = i;
            button(titles[i], 14 + i * 96, 25, 92, () -> {
                page = tab;
                select(0);
            }).active = i != page;
        }
        var entries = rows();
        button("‹", 14, 50, 20, () -> select(Math.floorMod(selected - 1, entries.size()))).active = entries.size() > 1;
        String title = form.getString("name");
        if (!title.isBlank() && selected >= 0) title += " · " + (selected + 1) + "/" + entries.size();
        button(title.isEmpty() ? "未选择" : title, 39, 50, 159, () -> {}).active = false;
        button("›", 203, 50, 20, () -> select(Math.floorMod(selected + 1, entries.size()))).active = entries.size() > 1;
        if (page == 0) {
            button("新建阶段", 231, 50, 69, () -> select(-1));
            field("name", "阶段名称", 14, 77, 169, 48, "");
            choice("entry", "入口", 189, 77, 111, List.of("false", "true"),
                    Map.of("false", "普通阶段", "true", "初始阶段"));
            field("hint", "阶段提示", 14, 106, 286, 120, "");
        } else if (page == 1 && !entries.isEmpty()) {
            field("name", "小队名称", 14, 77, 286, 48, "");
            field("simultaneous", "同时存活", 14, 117, 90, 2, "16");
            field("replacements", "补员总数", 111, 117, 90, 2, "0");
            field("delay", "补员间隔刻", 208, 117, 92, 5, "100");
            reference("spawn_area", "出生区域", 14, 144, "regions");
            reference("patrol_area", "巡逻区域", 159, 144, "regions");
            reference("chase_area", "追击边界", 14, 168, "regions");
        } else if (page == 2 && !entries.isEmpty()) {
            choice("action", "动作", 14, 75, 141, List.of("activate_group", "stop_group", "evacuate", "open_door", "unlock_container", "update_task"), ACTIONS);
            reference("group", "操作小队", 159, 75, "groups");
            reference("phase", "当前阶段", 14, 99, "phases");
            reference("next", "切换阶段", 159, 99, "phases");
            reference("cleared", "已清除小队", 14, 123, "groups");
            var events = form.contains("region") ? List.of("", "enter", "hold", "leave", "auto") : List.of("", "click", "auto");
            choice("event", "时机", 159, 123, 141, events, EVENTS);
            field("requires", "所需任务标记", 14, 147, 99, 32, "");
            field("sets", "写入任务标记", 117, 147, 99, 32, "");
            field("hold", "持续刻", 220, 147, 45, 5, "0");
            field("players", "人数", 269, 147, 31, 2, "1");
        }
        button("保存", 14, 208, 49, () -> send("save")).active = page == 0 || !entries.isEmpty();
        button("检查流程", 68, 208, 64, () -> send("check"));
        button("试跑", 137, 208, 43, () -> send("trial")).active = form.contains("id");
        button("清理试跑", 185, 208, 64, () -> send("stop_trial"));
        button("关闭", 254, 208, 46, this::onClose);
    }

    private void select(int index) {
        selected = index;
        var available = rows();
        form = selected < 0 || available.isEmpty() ? new CompoundTag() : available.get(selected).copy();
        message = "";
        rebuildWidgets();
    }

    private Button button(String title, int left, int top, int span, Runnable run) {
        return addRenderableWidget(Button.builder(Component.literal(font.plainSubstrByWidth(title, span - 8)),
                button -> run.run()).bounds(x + left, y + top, span, 20).build());
    }

    private void field(String key, String hint, int left, int top, int span, int length, String fallback) {
        var input = addRenderableWidget(new EditBox(font, x + left, y + top, span, 20, Component.literal(hint)));
        input.setMaxLength(length);
        input.setHint(Component.literal(hint));
        String value = form.contains(key, Tag.TAG_INT) ? Integer.toString(form.getInt(key)) : form.getString(key);
        input.setValue(value.isEmpty() ? fallback : value);
        input.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal(hint)));
        fields.put(key, input);
    }

    private void reference(String key, String label, int left, int top, String list) {
        var values = new ArrayList<String>();
        var labels = new LinkedHashMap<String, String>();
        values.add("");
        labels.put("", "无");
        for (var row : entries(list)) {
            String id = row.getString("id");
            values.add(id);
            labels.put(id, row.getString("name"));
        }
        choice(key, label, left, top, 141, values, labels);
    }

    private void choice(String key, String label, int left, int top, int span, List<String> values, Map<String, String> labels) {
        String before = key.equals("entry") ? Boolean.toString(form.getBoolean("entry")) : form.getString(key);
        addRenderableWidget(Button.builder(label(label, span, labels.getOrDefault(before, "无")), widget -> {
            String old = key.equals("entry") ? Boolean.toString(form.getBoolean("entry")) : form.getString(key);
            String value = values.get((values.indexOf(old) + 1) % values.size());
            if (key.equals("entry")) form.putBoolean(key, Boolean.parseBoolean(value));
            else form.putString(key, value);
            widget.setMessage(label(label, span, labels.get(value)));
        }).bounds(x + left, y + top, span, 20).build());
    }

    private Component label(String title, int span, String value) {
        return Component.literal(font.plainSubstrByWidth(title + " · " + value, span - 8));
    }

    private void send(String op) {
        var request = form.copy();
        request.putString("op", op);
        request.putString("page", PAGES.get(page));
        request.putString("selected", form.getString("id"));
        request.putInt("token", data.getInt("token"));
        for (var entry : fields.entrySet()) {
            String key = entry.getKey();
            String value = entry.getValue().getValue();
            if (List.of("simultaneous", "replacements", "delay", "hold", "players").contains(key)) {
                try {
                    request.putInt(key, Integer.parseInt(value));
                } catch (NumberFormatException e) {
                    if (op.equals("save")) {
                        message = "人数、计时和补员参数需要填写整数。";
                        return;
                    }
                }
            } else request.putString(key, value);
        }
        PacketDistributor.sendToServer(new ExpeditionEditorWire.Edit(request));
    }

    @Override public boolean isPauseScreen() { return false; }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        graphics.fill(0, 0, width, height, 0x99101A21);
        graphics.fill(x, y, x + WIDTH, y + HEIGHT, 0xFF172630);
        graphics.drawString(font, title, x + 14, y + 9, 0xFFF6FAFF);
        if (page == 1 && !rows().isEmpty()) {
            graphics.drawString(font, "同时存活上限", x + 14, y + 103, 0xFFC2D0D8);
            graphics.drawString(font, "补员总数", x + 111, y + 103, 0xFFC2D0D8);
            graphics.drawString(font, "补员间隔（刻）", x + 208, y + 103, 0xFFC2D0D8);
        }
        graphics.drawString(font, font.plainSubstrByWidth(message, WIDTH - 28), x + 14, y + 194, 0xFFFFE4AE);
        super.render(graphics, mouseX, mouseY, partialTick);
    }
}