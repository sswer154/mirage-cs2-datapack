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
    private String member = "";
    private boolean controls;

    private void simulationPanel() {
        String[] titles = {"暂停", "继续", "单步 1 tick", "跳过等待", "重置模拟", "查看撤离条件"};
        String[] ops = {"pause", "resume", "step", "skip", "reset", "inspect"};
        for (int i = 0; i < ops.length; i++) {
            String op = ops[i];
            button(titles[i], 14 + i % 2 * 145, 55 + i / 2 * 24, 141, () -> send("sim_" + op));
        }
        if (page == 1) button("手动激活选中小队", 14, 133, 141, () -> send("sim_group"));
        if (page == 2) button("模拟选中交互", 14, 133, 141, () -> send("sim_trigger"));
        if (page == 0) button("从选中阶段开始", 14, 133, 141, () -> send("simulate"));
        button("停止并清理", 159, 133, 141, this::confirmStopTrial);
        button("返回", 14, 208, 90, () -> { controls = false; rebuildWidgets(); });
    }

    private void editMembers() {
        var rows = entries("members").stream().filter(row -> row.getString("group").equals(form.getString("id"))).toList();
        if (rows.isEmpty()) { message = "请先为小队添加成员"; member = ""; return; }
        if (rows.stream().noneMatch(row -> row.getString("id").equals(member))) member = rows.getFirst().getString("id");
        var current = rows.stream().filter(row -> row.getString("id").equals(member)).findFirst().orElseThrow();
        button(font.plainSubstrByWidth("切换成员 · " + current.getString("name"), 182), 14, 50, 190, () -> {
            int i = rows.indexOf(current);
            member = rows.get((i + 1) % rows.size()).getString("id");
            rebuildWidgets();
        });
        button("返回小队", 209, 50, 91, () -> { member = ""; rebuildWidgets(); });
        var options = form.getCompound("members");
        var unit = options.getCompound(member);
        memberChoice("身份", "identity", 14, 77, unit, List.of("", "scav", "raider", "pmc", "boss", "guard"),
                List.of("兼容", "Scav", "Raider", "PMC", "Boss", "护卫"));
        memberChoice("职责", "role", 159, 77, unit, List.of("", "LEADER", "ASSAULT", "SUPPORT", "SNIPER"),
                List.of("自动", "队长", "突击", "支援", "狙击"));
        for (String key : List.of("patrol","collect")) memberChoice(key.equals("patrol") ? "巡逻" : "搜集", key,
                key.equals("patrol") ? 14 : 159, 101, unit, List.of("", "on", "off"), List.of("默认", "开", "关"));
        memberChoice("任务", "task", 14, 125, unit, List.of("", "hold", "escort", "patrol"), List.of("默认", "驻守", "跟随", "巡逻"));
        memberReference("生效阶段", "phase", 159, 125, unit, entries("phases"));
        memberReference("保护", "guard", 14, 149, unit, rows.stream().filter(r -> r != current).toList());
        choice("succession", "自动继任", 159, 149, 141, List.of("on","off"), Map.of("", "开","on","开","off","关"));
        button("保存小队和成员", 14, 208, 140, () -> send("save"));
    }

    private void memberReference(String label, String key, int left, int top, CompoundTag unit, List<CompoundTag> rows) {
        var ids = new ArrayList<>(List.of(""));
        var names = new ArrayList<>(List.of("默认"));
        for (var row : rows) { ids.add(row.getString("id")); names.add(row.getString("name")); }
        memberChoice(label, key, left, top, unit, ids, names);
    }

    private void memberChoice(String label, String key, int left, int top, CompoundTag unit, List<String> ids, List<String> names) {
        int index = ids.indexOf(unit.getString(key));
        button(font.plainSubstrByWidth(label + " · " + (index < 0 ? "失效" : names.get(index)), 133), left, top, 141, () -> {
            var rows = form.getCompound("members");
            var updated = rows.getCompound(member);
            updated.putString(key, ids.get((index + 1) % ids.size()));
            rows.put(member, updated);
            form.put("members", rows);
            rebuildWidgets();
        });
    }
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
        if (previous.controls && page == previous.page && data.getString("map").equals(previous.data.getString("map")))
            controls = true;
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
        if (controls) { simulationPanel(); return; }
        if (!member.isEmpty()) { editMembers(); if (!member.isEmpty()) return; }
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
            button("成员身份、职责与继任", 159, 168, 141, () -> {
                captureFields();
                member = "first";
                rebuildWidgets();
            });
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
        button("撤销", 56, 208, 32, this::undo)
                .setTooltip(Tooltip.create(Component.literal("撤销草稿，或撤回当前方案的上一次保存")));
        button("检查流程", 90, 208, 48, () -> discardThen(() -> send("check")));
        var trial = button("路线", 140, 208, 34, () -> discardThen(() -> send("trial")));
        trial.active = form.contains("id");
        var simulate = button("模拟", 176, 208, 38, () -> discardThen(() -> send("simulate")));
        simulate.active = trial.active;
        simulate.setTooltip(Tooltip.create(Component.literal("按副本规则模拟生成、职责、巡逻和补员，不结算")));
        trial.setTooltip(Tooltip.create(Component.literal("简易路线检查，不应用副本规则")));
        if (!trial.active) trial.setTooltip(Tooltip.create(Component.literal("试跑需要先保存并选择项目")));
        button("调试", 218, 208, 48, () -> discardThen(() -> { controls = true; rebuildWidgets(); }));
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
        if (!member.isEmpty()) for (var k : List.of("simultaneous","replacements","delay")) {
            if (form.contains(k, Tag.TAG_STRING)) {
                try { request.putInt(k, Integer.parseInt(form.getString(k))); }
                catch (NumberFormatException invalid) { message = "补员参数必须是整数"; return; }
            }
        }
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
        if (controls) graphics.drawString(font, font.plainSubstrByWidth(data.getString("simulation"), 285), x + 14, y + 32, 0xFFAAEECC);
        if (!controls && page == 1 && member.isEmpty() && !rows().isEmpty()) {
            graphics.drawString(font, "同时存活上限", x + 14, y + 103, 0xFFC2D0D8);
            graphics.drawString(font, "补员总数", x + 111, y + 103, 0xFFC2D0D8);
            graphics.drawString(font, "补员间隔（刻）", x + 208, y + 103, 0xFFC2D0D8);
        }
        graphics.drawString(font, font.plainSubstrByWidth(message, WIDTH - 28), x + 14, y + 194, 0xFFFFE4AE);
    }
}