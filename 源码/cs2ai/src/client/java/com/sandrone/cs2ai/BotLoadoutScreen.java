package com.sandrone.cs2ai;

import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.IGun;
import java.util.ArrayList;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

final class BotLoadoutScreen extends FittedEditorScreen {
    private static final int WIDTH = 216;
    private static final int HEIGHT = 280;
    private final BotEditorScreen parent;
    private final String kit;
    private final CompoundTag slots;
    private final int capacity;
    private final boolean customized;
    private String message;
    private String capacityInput;
    private int x;
    private int y;

    BotLoadoutScreen(BotEditorScreen parent, String kit, CompoundTag slots, int capacity, boolean customized, String feedback) {
        super(Component.literal("Bot 武器与背包"));
        this.parent = parent;
        this.kit = kit;
        this.slots = BotLoadout.slots(slots);
        this.capacity = Math.clamp(capacity, 0, BotLoadout.MAX_BACKPACK);
        this.customized = customized;
        this.message = feedback;
        capacityInput = Integer.toString(this.capacity);
    }

    @Override protected void init() {
        fit(WIDTH, HEIGHT);
        x = (editorWidth - WIDTH) / 2;
        y = (editorHeight - HEIGHT) / 2;
        if (minecraft.level == null) return;
        slot(BotLoadout.PRIMARY, "主武器", x + 11, y + 42, 94, 24, "");
        slot(BotLoadout.SECONDARY, "副武器", x + 111, y + 42, 94, 24, "");

        var input = addRenderableWidget(new EditBox(font, x + 11, y + 76, 44, 20, Component.literal("背包容量")));
        input.setMaxLength(2);
        input.setFilter(value -> value.matches("[0-9]{0,2}"));
        input.setValue(capacityInput);
        input.setResponder(value -> capacityInput = value);
        input.setTooltip(Tooltip.create(Component.literal("背包容量 0–36 格")));
        button(59, 76, 57, "设置容量", () -> {
            if (capacityInput.isEmpty() || Integer.parseInt(capacityInput) > BotLoadout.MAX_BACKPACK) {
                message = "请输入 0–36 格。";
                return;
            }
            resize(Integer.parseInt(capacityInput));
        });
        button(121, 76, 84, "使用类型默认", () -> resize(-1)).active = customized;

        for (int index = 0; index < capacity; index++) {
            String number = Integer.toString(index + 1);
            slot(BotLoadout.BACKPACK.get(index), "背包 " + number, x + 11 + index % 6 * 33,
                    y + 115 + index / 6 * 20, 30, 18, number);
        }
        button(153, 254, 52, "返回", this::onClose);
    }

    private Button button(int left, int top, int width, String label, Runnable action) {
        return addRenderableWidget(Button.builder(Component.literal(label), button -> action.run())
                .bounds(x + left, y + top, width, 20).build());
    }

    private void slot(String key, String label, int left, int top, int width, int height, String index) {
        var item = BotLoadout.read(minecraft.level.registryAccess(), slots, key);
        var tile = addRenderableWidget(new SlotButton(left, top, width, height, label, index, item,
                button -> pick(key, label, button)));
        String summary = item.isEmpty() ? slots.contains(key) ? "物品缺失" : "空" : item.getHoverName().getString();
        tile.setTooltip(Tooltip.create(Component.literal(label + " · " + summary)));
    }

    private void pick(String key, String label, Button tile) {
        if (minecraft.player == null || minecraft.level == null) return;
        var inventory = minecraft.player.getInventory();
        var registry = minecraft.level.registryAccess();
        var options = new ArrayList<EditorPicker.Choice>();
        boolean gunSlot = BotLoadout.gunSlot(key);
        if (gunSlot) {
            for (var entry : TimelessAPI.getAllClientGunIndex()) {
                var stack = com.tacz.guns.api.item.builder.GunItemBuilder.create()
                        .setId(entry.getKey()).build(registry);
                if (stack.isEmpty()) continue;
                options.add(new EditorPicker.Choice("gun:" + entry.getKey(),
                        stack.getHoverName().getString(), stack));
            }
            options.sort(java.util.Comparator.comparing(EditorPicker.Choice::name));
        } else {
            var seen = new java.util.HashSet<String>();
            for (int index = 0; index < inventory.items.size(); index++) {
                var stack = inventory.getItem(index);
                if (stack.isEmpty()) continue;
                String place = index < 9 ? "快捷栏 " + (index + 1) : "背包 " + (index - 8);
                options.add(new EditorPicker.Choice("inv:" + index,
                        stack.getHoverName().getString() + " ×" + stack.getCount() + " · " + place, stack.copy()));
                seen.add(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
            }
            for (var item : net.minecraft.core.registries.BuiltInRegistries.ITEM) {
                if (item == net.minecraft.world.item.Items.AIR) continue;
                String id = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(item).toString();
                if (!seen.add(id)) continue;
                var stack = new ItemStack(item);
                options.add(new EditorPicker.Choice("item:" + id, stack.getHoverName().getString(), stack));
            }
            options.sort(java.util.Comparator.comparing(EditorPicker.Choice::name));
        }
        if (slots.contains(key)) options.add(new EditorPicker.Choice("", "清空此格"));
        minecraft.setScreen(new EditorPicker(this, label, options, "", choice -> {
            var request = new CompoundTag();
            request.putString("slot", key);
            if (choice.key().isEmpty()) {
                parent.submitLoadout(30, kit, request);
                return;
            }
            if (choice.key().startsWith("inv:")) {
                request.putInt("inventory_slot", Integer.parseInt(choice.key().substring(4)));
                request.putInt("fingerprint", BotLoadout.fingerprint(registry, choice.item()));
                parent.submitLoadout(29, kit, request);
                return;
            }
            if (choice.key().startsWith("gun:")) {
                request.putString("item", "tacz:modern_kinetic_gun");
                request.putString("gun", choice.key().substring(4));
                request.putInt("count", 1);
            } else {
                request.putString("item", choice.key().substring(5));
                request.putInt("count", 1);
            }
            parent.submitLoadout(32, kit, request);
        }, anchor(tile)));
    }

    private void resize(int size) {
        var request = new CompoundTag();
        request.putInt("capacity", size);
        parent.submitLoadout(31, kit, request);
    }

    @Override protected void renderEditor(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
        graphics.fill(x, y, x + WIDTH, y + HEIGHT, 0xFF172630);
        graphics.drawString(font, font.plainSubstrByWidth(kit, WIDTH - 24), x + 11, y + 11, 0xFFF6FAFF);
        graphics.drawString(font, "主武器", x + 11, y + 30, 0xFFC2D0D8);
        graphics.drawString(font, "副武器", x + 111, y + 30, 0xFFC2D0D8);
        graphics.drawString(font, "背包 · " + capacity + " 格" + (customized ? "" : "（随类型）"), x + 11, y + 102, 0xFFC2D0D8);
        graphics.drawString(font, font.plainSubstrByWidth(message, WIDTH - 22), x + 11, y + 242, 0xFFFFE4AE);
    }

    @Override public void onClose() { minecraft.setScreen(parent); }
    @Override public boolean isPauseScreen() { return false; }

    private final class SlotButton extends Button {
        private final String index;
        private final ItemStack item;

        private SlotButton(int left, int top, int width, int height, String label, String index, ItemStack item, OnPress press) {
            super(left, top, width, height, Component.literal(label), press, DEFAULT_NARRATION);
            this.index = index;
            this.item = item;
        }

        @Override protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
            int x = getX(), y = getY();
            graphics.fill(x, y, x + getWidth(), y + getHeight(), isHoveredOrFocused() ? 0xFF395C76 : 0xFF233743);
            if (!item.isEmpty()) {
                int iconX = x + (getWidth() - 16) / 2;
                int iconY = y + (getHeight() - 16) / 2;
                graphics.renderItem(item, iconX, iconY);
                graphics.renderItemDecorations(font, item, iconX, iconY);
            } else {
                String text = index.isEmpty() ? "+" : index;
                graphics.drawCenteredString(font, text, x + getWidth() / 2, y + (getHeight() - 8) / 2, 0xFFC2D0D8);
            }
        }
    }
}
