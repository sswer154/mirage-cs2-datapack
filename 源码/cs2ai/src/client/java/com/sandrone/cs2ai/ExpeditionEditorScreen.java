package com.sandrone.cs2ai;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

final class ExpeditionEditorScreen extends FittedEditorScreen {
    private static final int WIDTH = 314;
    private static final int HEIGHT = 238;
    private static final List<String> PAGES = List.of("phases", "groups", "interactions", "plans");
    private static final Map<String, String> ACTIONS = Map.of("", "本方案停用", "activate_group", "激活小队", "stop_group", "停止补员",
            "evacuate", "撤离", "open_door", "打开门", "unlock_container", "解锁容器", "update_task", "更新任务");
    private static final Map<String, String> EVENTS = Map.of("", "默认", "click", "右键", "enter", "进入",
            "leave", "离开", "hold", "持续停留", "auto", "阶段自动");
    private final CompoundTag data;
    private final Map<String, EditBox> fields = new LinkedHashMap<>();
    private CompoundTag form;
    private CompoundTag baseline;
    private CompoundTag submitted;
    private int page;
    private int selected;
    private Button rowPicker;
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
            if (rows.get(index).getString("id").equals(page == 3 ? data.getString("plan") : data.getString("selected"))) selected = index;
        }
        form = rows.isEmpty() ? new CompoundTag() : rows.get(selected).copy();
        baseline = form.copy();
    }

    void resumeDraft(ExpeditionEditorScreen previous) {
        if (!data.getBoolean("retry") || previous.submitted == null || page != previous.page
                || !data.getString("map").equals(previous.data.getString("map"))
                || !data.getString("plan").equals(previous.data.getString("plan"))) return;
        selected = previous.selected;
        baseline = previous.baseline.copy();
        form = previous.submitted.copy();
    }

    private List<CompoundTag> rows() {
        return entries(PAGES.get(page));
    }

    private List<CompoundTag> entries(String key) {
        return data.getList(key, Tag.TAG_COMPOUND).stream().map(t -> (CompoundTag)t).toList();
    }

    @Override
    protected void init() {
        fit(WIDTH, HEIGHT);
        x = (editorWidth - WIDTH) / 2;
        y = (editorHeight - HEIGHT) / 2;
        fields.clear();
        String[] titles = {"阶段", "小队与补员", "交互条件", "方案"};
        for (int i = 0; i < titles.length; i++) {
            int tab = i;
            button(titles[i], 14 + i * 72, 25, 68, () -> discardThen(() -> {
                page = tab;
                select(tab == 3 ? indexOfPlan() : 0);
            })).active = i != page;
        }
        var entries = rows();
        rowPicker = button(form.getString("name").isBlank() ? "未选择" : form.getString("name"),
                14, 50, page == 0 ? 209 : 286, this::pickRow);
        rowPicker.active = !entries.isEmpty();
        rowPicker.setTooltip(Tooltip.create(Component.literal(entries.isEmpty() ? "列表暂无可选项" : "打开可搜索列表")));
        if (page == 3) {
            field("plan_name", "输入新方案名称", 14, 82, 286, 48, "");
            button("新建空方案", 14, 111, 90, () -> send("new_plan"));
            button("复制当前方案", 112, 111, 91, () -> send("copy_plan"));
            button("重命名当前方案", 210, 111, 90, () -> send("rename_plan"));
            button("关闭", 254, 208, 46, this::onClose);
            return;
        }
        if (page == 0) {
            button("新建阶段", 231, 50, 69, () -> discardThen(() -> select(-1)));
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
            choice("action", "动作", 14, 75, 141, List.of("", "activate_group", "stop_group", "evacuate", "open_door", "unlock_container", "update_task"), ACTIONS);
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
        var save = button("保存", 14, 208, 38, () -> send("save"));
        save.active = page == 0 || !entries.isEmpty();
        if (!save.active) save.setTooltip(Tooltip.create(Component.literal("请先布置并选择可编辑的项目")));
        button("撤销", 56, 208, 56, this::undo)
                .setTooltip(Tooltip.create(Component.literal("撤销草稿，或撤回当前方案的上一次保存")));
        button("检查流程", 116, 208, 58, () -> discardThen(() -> send("check")));
        var trial = button("试跑", 178, 208, 36, () -> discardThen(() -> send("trial")));
        trial.active = form.contains("id");
        if (!trial.active) trial.setTooltip(Tooltip.create(Component.literal("试跑需要先保存并选择项目")));
        button("清理试跑", 218, 208, 48, () -> discardThen(this::confirmStopTrial));
        button("关闭", 270, 208, 30, this::onClose);
    }

    private int indexOfPlan() {
        var entries = rows();
        for (int i = 0; i < entries.size(); i++) {
            if (entries.get(i).getString("id").equals(data.getString("plan"))) return i;
        }
        return 0;
    }

    private void pickRow() {
        captureFields();
        var entries = rows();
        var choices = entries.stream().map(row -> new EditorPicker.Choice(row.getString("id"), row.getString("name"))).toList();
        minecraft.setScreen(new EditorPicker(this, page == 3 ? "选择并启用关卡方案" : "选择编辑项目", choices,
                form.getString("id"), choice -> {
                    if (choice.key().equals(form.getString("id"))) return;
                    discardThen(() -> {
                        if (page == 3) send("select_plan", choice.key());
                        else for (int i = 0; i < entries.size(); i++) {
                            if (entries.get(i).getString("id").equals(choice.key())) {
                                select(i);
                                break;
                            }
                        }
                    });
                }, anchor(rowPicker)));
    }

    private boolean dirty() {
        var draft = form.copy();
        for (var entry : fields.entrySet()) {
            String key = entry.getKey();
            String value = entry.getValue().getValue();
            if (value.equals(initialValue(key, baseline))) {
                if (baseline.contains(key)) draft.put(key, baseline.get(key).copy());
                else draft.remove(key);
            } else draft.putString(key, value);
        }
        return !draft.equals(baseline);
    }

    private void captureFields() {
        for (var field : fields.entrySet()) {
            String value = field.getValue().getValue();
            if (!value.equals(initialValue(field.getKey(), form))) form.putString(field.getKey(), value);
        }
    }

    private void restoreDraft() {
        form = baseline.copy();
        message = "已恢复到上次保存的内容。";
        rebuildWidgets();
    }

    private void discardThen(Runnable action) {
        if (!dirty()) {
            action.run();
            return;
        }
        captureFields();
        minecraft.setScreen(new ConfirmScreen(accepted -> {
            minecraft.setScreen(this);
            if (accepted) {
                restoreDraft();
                action.run();
            }
        }, Component.literal("放弃未保存的编辑？"), Component.literal("继续操作会丢弃本次修改。")));
    }

    private void undo() {
        if (dirty()) {
            restoreDraft();
            return;
        }
        if (!data.getBoolean("can_undo")) {
            message = "当前方案没有可撤回的保存。";
            return;
        }
        minecraft.setScreen(new ConfirmScreen(accepted -> {
            minecraft.setScreen(this);
            if (accepted) send("undo");
        }, Component.literal("撤回上一次保存？"), Component.literal("该操作将还原当前方案的上一次编辑。")));
    }

    private void confirmStopTrial() {
        minecraft.setScreen(new ConfirmScreen(accepted -> {
            minecraft.setScreen(this);
            if (accepted) send("stop_trial");
        }, Component.literal("清理试跑 Bot？"), Component.literal("本次试跑生成的 Bot 会被移除。")));
    }

    @Override public void onClose() {
        discardThen(super::onClose);
    }

    private void select(int index) {
        selected = index;
        var available = rows();
        form = selected < 0 || available.isEmpty() ? new CompoundTag() : available.get(selected).copy();
        baseline = form.copy();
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
        input.setValue(initialValue(key, form, fallback));
        input.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal(hint)));
        fields.put(key, input);
    }

    private static String initialValue(String key, CompoundTag source) {
        return initialValue(key, source, switch (key) {
            case "simultaneous" -> "16";
            case "delay" -> "100";
            case "replacements", "hold" -> "0";
            case "players" -> "1";
            default -> "";
        });
    }

    private static String initialValue(String key, CompoundTag source, String fallback) {
        String value = source.contains(key, Tag.TAG_INT) ? Integer.toString(source.getInt(key)) : source.getString(key);
        return value.isEmpty() && !source.contains(key) ? fallback : value;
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
            captureFields();
            String old = key.equals("entry") ? Boolean.toString(form.getBoolean("entry")) : form.getString(key);
            var choices = values.stream().map(value -> new EditorPicker.Choice(value, labels.getOrDefault(value, value))).toList();
            minecraft.setScreen(new EditorPicker(this, label, choices, old, choice -> {
                if (key.equals("entry")) form.putBoolean(key, Boolean.parseBoolean(choice.key()));
                else form.putString(key, choice.key());
                rebuildWidgets();
            }, anchor(widget)));
        }).bounds(x + left, y + top, span, 20).build());
    }

    private Component label(String title, int span, String value) {
        return Component.literal(font.plainSubstrByWidth(title + " · " + value, span - 8));
    }

    private void send(String op) {
        send(op, "");
    }

    private void send(String op, String planId) {
        var request = form.copy();
        request.putString("op", op);
        request.putString("plan_id", planId);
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
        captureFields();
        submitted = form.copy();
        PacketDistributor.sendToServer(new ExpeditionEditorWire.Edit(request));
    }

    @Override public boolean isPauseScreen() { return false; }

    @Override
    protected void renderEditor(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        graphics.fill(0, 0, width, height, 0x99101A21);
        graphics.fill(x, y, x + WIDTH, y + HEIGHT, 0xFF172630);
        graphics.drawString(font, title, x + 14, y + 9, 0xFFF6FAFF);
        var active = entries("plans").stream().filter(row -> row.getString("id").equals(data.getString("plan"))).findFirst();
        if (active.isPresent()) {
            String context = data.getString("map") + " · " + active.get().getString("name") + (dirty() ? " · 未保存" : "");
            var label = font.plainSubstrByWidth(context, 181);
            graphics.drawString(font, label, x + WIDTH - 14 - font.width(label), y + 9, 0xFFC2D0D8);
        }
        if (page == 3) graphics.drawString(font, "切换方案会决定此地图下一次开赛的关卡。", x + 14, y + 144, 0xFFC2D0D8);
        if (page == 1 && !rows().isEmpty()) {
            graphics.drawString(font, "同时存活上限", x + 14, y + 103, 0xFFC2D0D8);
            graphics.drawString(font, "补员总数", x + 111, y + 103, 0xFFC2D0D8);
            graphics.drawString(font, "补员间隔（刻）", x + 208, y + 103, 0xFFC2D0D8);
        }
        graphics.drawString(font, font.plainSubstrByWidth(message, WIDTH - 28), x + 14, y + 194, 0xFFFFE4AE);
    }
}