package com.sandrone.cs2ai;

import java.util.List;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

final class BotEditorScreen extends Screen {
    private static final int WIDTH = 274;
    private static final int HEIGHT = 292;
    private static final List<String> DIFFICULTIES = List.of("SCAV", "Raider", "PMC", "Boss");
    private static final List<String> ARMORS = List.of("无护甲", "半甲", "全甲");

    private final CompoundTag data;
    private final List<CompoundTag> maps;
    private final List<CompoundTag> presets;
    private int map;
    private int preset = -1;
    private int placement = -1;
    private int group = -1;
    private int difficulty;
    private int armor;
    private EditBox name;
    private EditBox health;
    private EditBox weapon;
    private Button difficultyButton;
    private Button armorButton;
    private String message = "";

    BotEditorScreen(CompoundTag data) {
        super(Component.literal("Bot 方案与试跑"));
        this.data = data;
        maps = rows(data.getList("maps", Tag.TAG_COMPOUND));
        presets = rows(data.getList("presets", Tag.TAG_COMPOUND));
        map = -1;
        for (int i = 0; i < maps.size(); i++) if (maps.get(i).getString("key").equals(data.getString("map"))) map = i;
    }

    private static List<CompoundTag> rows(ListTag rows) {
        return rows.stream().map(tag -> (CompoundTag) tag).toList();
    }

    @Override
    protected void init() {
        int left = (width - WIDTH) / 2;
        int top = (height - HEIGHT) / 2;
        var mapButton = addRenderableWidget(Button.builder(mapLabel(), button -> {
            if (!maps.isEmpty()) {
                map = map >= maps.size() - 1 ? -1 : map + 1;
                button.setMessage(mapLabel());
                send(10, "", 20);
            }
        }).bounds(left + 12, top + 31, 250, 20).build());
        mapButton.active = !maps.isEmpty();
        var stored = addRenderableWidget(Button.builder(Component.literal("加载已存方案"), button -> {
            preset = (preset + 1) % presets.size();
            load(presets.get(preset));
            button.setMessage(Component.literal("方案 " + (preset + 1) + "/" + presets.size()));
        }).bounds(left + 12, top + 57, 118, 20).build());
        stored.active = !presets.isEmpty();
        name = box(48, "方案名称", left + 136, top + 57, 126);
        health = box(4, "生命值", left + 12, top + 82, 58);
        difficultyButton = addRenderableWidget(Button.builder(Component.empty(), button -> {
            difficulty = (difficulty + 1) % DIFFICULTIES.size();
            button.setMessage(Component.literal(DIFFICULTIES.get(difficulty)));
        }).bounds(left + 76, top + 82, 91, 20).build());
        armorButton = addRenderableWidget(Button.builder(Component.empty(), button -> {
            armor = (armor + 1) % ARMORS.size();
            button.setMessage(Component.literal(ARMORS.get(armor)));
        }).bounds(left + 173, top + 82, 89, 20).build());
        weapon = box(96, "TaCZ 枪械 ID（可留空）", left + 12, top + 108, 250);
        load(data.getCompound("setup"));
        action(left + 12, top + 151, "选用方案", 0);
        action(left + 98, top + 151, "另存方案", 1);
        action(left + 184, top + 151, "应用到 Bot", 5);
        action(left + 12, top + 178, "试跑路线", 2);
        action(left + 98, top + 178, "重置生成", 3);
        action(left + 184, top + 178, "清理 Bot", 4);
        var placements = rows(data.getList("placements", Tag.TAG_COMPOUND));
        var groups = rows(data.getList("groups", Tag.TAG_COMPOUND));
        for (int i = 0; i < placements.size(); i++) {
            if (placements.get(i).getString("id").equals(data.getString("placement"))) placement = i;
        }
        for (int i = 0; i < groups.size(); i++) {
            if (groups.get(i).getString("id").equals(data.getString("group"))) group = i;
        }
        var saved = addRenderableWidget(Button.builder(Component.literal("打开布置 · " + placements.size()), button -> {
            placement = (placement + 1) % placements.size();
            send(8, placements.get(placement).getString("id"), 20);
        }).bounds(left + 12, top + 203, 118, 20).build());
        saved.active = !placements.isEmpty();
        addRenderableWidget(Button.builder(Component.literal("创建小队（用名称框）"), button -> send(6, name.getValue(), 20))
                .bounds(left + 136, top + 203, 126, 20).build());
        String activeGroup = groups.stream().filter(g -> g.getString("id").equals(data.getString("group")))
                .map(g -> g.getString("name")).findFirst().orElse("无小队");
        var assign = addRenderableWidget(Button.builder(Component.literal(font.plainSubstrByWidth("编组 · " + activeGroup, 112)), button -> {
            group = (group + 1) % groups.size();
            send(7, groups.get(group).getString("id"), 20);
        }).bounds(left + 12, top + 229, 118, 20).build());
        assign.active = !groups.isEmpty() && data.contains("placement");
        addRenderableWidget(Button.builder(Component.literal("移出"), button -> send(7, "", 20))
                .bounds(left + 136, top + 229, 36, 20).build());
        addRenderableWidget(Button.builder(Component.literal("撤销点"), button -> send(9, "undo", 20))
                .bounds(left + 176, top + 229, 41, 20).build());
        addRenderableWidget(Button.builder(Component.literal("点位"), button -> send(14, "", 20))
                .bounds(left + 221, top + 229, 41, 20).build()).active = data.contains("placement");
        var groupPreview = addRenderableWidget(Button.builder(Component.literal("预览当前小队"), button -> {
            send(11, data.getString("group"), 20);
            onClose();
        }).bounds(left + 12, top + 254, 118, 20).build());
        groupPreview.active = !data.getString("group").isEmpty();
        addRenderableWidget(Button.builder(Component.literal("停止"), button -> send(13, "", 20))
                .bounds(left + 135, top + 254, 44, 20).build());
        action(left + 184, top + 254, "保存布置", 12);
    }

    private Component mapLabel() {
        if (map < 0) return Component.literal("选地图 · 当前仅召唤测试");
        return Component.literal(font.plainSubstrByWidth(maps.get(map).getString("name"), 236));
    }

    private EditBox box(int length, String hint, int x, int y, int width) {
        var field = addRenderableWidget(new EditBox(font, x, y, width, 20, Component.literal(hint)));
        field.setMaxLength(length);
        field.setHint(Component.literal(hint));
        return field;
    }

    private void load(CompoundTag setup) {
        name.setValue(setup.getString("name"));
        health.setValue(Integer.toString(Math.clamp(setup.getInt("health"), 1, 1024)));
        weapon.setValue(setup.getString("weapon"));
        difficulty = Math.clamp(setup.getInt("difficulty"), 0, DIFFICULTIES.size() - 1);
        armor = Math.clamp(setup.getInt("armor"), 0, ARMORS.size() - 1);
        difficultyButton.setMessage(Component.literal(DIFFICULTIES.get(difficulty)));
        armorButton.setMessage(Component.literal(ARMORS.get(armor)));
    }

    private void action(int x, int y, String label, int action) {
        addRenderableWidget(Button.builder(Component.literal(label), button -> {
            int hp = 20;
            if (action <= 1 || action == 5 || action == 12) {
                try {
                    hp = Integer.parseInt(health.getValue());
                } catch (NumberFormatException invalid) {
                    message = "生命值需要填写整数";
                    return;
                }
            }
            send(action, name.getValue(), hp);
            if (action == 2) onClose();
        }).bounds(x, y, 78, 20).build());
    }

    private void send(int action, String value, int hp) {
        PacketDistributor.sendToServer(new BotEditorWire.Edit(data.getInt("token"), action,
                map < 0 ? "" : maps.get(map).getString("key"), value, difficulty, hp, armor, weapon.getValue()));
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        int left = (width - WIDTH) / 2;
        int top = (height - HEIGHT) / 2;
        graphics.fill(0, 0, width, height, 0xA0091118);
        graphics.fill(left, top, left + WIDTH, top + HEIGHT, 0xFF172630);
        graphics.drawString(font, title, left + 12, top + 12, 0xFFF6FAFF);
        String info = message.isEmpty() ? "生成点 " + data.getInt("spawns") + "   巡逻点 " + data.getInt("path") : message;
        graphics.drawString(font, info, left + 12, top + 133, 0xFFC2D0D8);
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    @Override public boolean isPauseScreen() { return false; }
}
