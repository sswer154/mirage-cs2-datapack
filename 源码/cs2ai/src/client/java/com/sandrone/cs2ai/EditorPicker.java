package com.sandrone.cs2ai;

import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;
import net.minecraft.world.item.ItemStack;

final class EditorPicker extends Screen {
    record Choice(String key, String name, ItemStack item, String details) {
        Choice(String key, String name, ItemStack item) { this(key, name, item, ""); }
        Choice(String key, String name) { this(key, name, ItemStack.EMPTY); }
    }
    record Anchor(int left, int top, int right, int bottom) {}
    private final Screen parent;
    private List<Choice> source;
    private String current;
    private int lobbyToken;
    private final Consumer<Choice> select;
    private final Anchor anchor;
    private List<Choice> filtered;
    private int offset, cursor, left, top, boxWidth, rows;
    private boolean dragging;
    private EditBox search;

    EditorPicker(Screen parent, String title, List<Choice> choices, String current, Consumer<Choice> select) {
        this(parent, title, choices, current, select, null);
    }

    EditorPicker(Screen parent, String title, List<Choice> choices, String current, Consumer<Choice> select, Anchor anchor) {
        super(Component.literal(title));
        this.parent = parent; this.source = choices; this.current = current; this.select = select;
        this.filtered = choices;
        this.anchor = anchor;
    }

    @Override protected void init() {
        boxWidth = Math.max(20, Math.min(320, width - 20));
        int desiredRows = Math.max(1, Math.min(10, source.size()));
        rows = Math.max(1, Math.min(desiredRows, (height - 92) / 18));
        int popupHeight = 53 + rows * 18;
        left = Math.max(4, (width - boxWidth) / 2);
        top = Math.max(8, Math.min((height - popupHeight) / 2, height - popupHeight - 8));
        cursor = 0;
        for (int index = 0; index < filtered.size(); index++) {
            if (filtered.get(index).key.equals(current)) {
                cursor = index;
                break;
            }
        }
        offset = Math.min(cursor, maxOffset());
        search = addRenderableWidget(new EditBox(font, left + 8, top + 23, boxWidth - 16, 18, Component.literal("搜索")));
        search.setHint(Component.literal("按名称搜索"));
        search.setResponder(query -> {
            String normalized = query.strip().toLowerCase(Locale.ROOT);
            filtered = source.stream().filter(c -> c.name.toLowerCase(Locale.ROOT).contains(normalized)).toList();
            offset = cursor = 0;
        });
        setInitialFocus(search);
    }

    private int listTop() { return top + 45; }

    EditorPicker lobby(int token) {
        this.lobbyToken = token;
        return this;
    }

    void refreshLobby(int token, List<Choice> choices, String current) {
        if (token == 0 || token != lobbyToken || search == null) return;
        this.source = choices;
        this.current = current;
        String query = search.getValue().strip().toLowerCase(Locale.ROOT);
        filtered = source.stream().filter(c -> c.name.toLowerCase(Locale.ROOT).contains(query)).toList();
        cursor = Math.min(cursor, Math.max(0, filtered.size() - 1));
        offset = Math.min(offset, maxOffset());
    }
    private int maxOffset() { return Math.max(0, filtered.size() - rows); }
    private int trackX() { return left + boxWidth - 12; }

    @Override public void renderBackground(GuiGraphics g, int x, int y, float delta) {
        // 不用原版菜单模糊，否则会把已经画好的列表文字盖一层。
    }

    @Override public void render(GuiGraphics g, int x, int y, float delta) {
        g.fill(0,0,width,height,0xF00A1016);
        g.fill(left,top,left+boxWidth,top+53+rows*18,0xFF15232F);
        g.drawString(font,title,left+8,top+8,0xFFFFFFFF);
        ItemStack hovered = ItemStack.EMPTY;
        String details = "";
        for (int row=0;row<rows && row+offset<filtered.size();row++) {
            int index=row+offset, y0=listTop()+row*18;
            var choice=filtered.get(index);
            if (x >= left + 8 && x < trackX() && y >= y0 && y < y0 + 17) details = choice.details;
            boolean marked=choice.key.equals(current);
            g.fill(left+8,y0,trackX()-3,y0+17,index==cursor ? 0xFF395C76 : marked ? 0xFF2A4740 : 0xFF223342);
            int textLeft = left + 12;
            if (!choice.item.isEmpty()) {
                g.renderItem(choice.item, left + 9, y0);
                textLeft += 18;
                if (x >= left + 8 && x < trackX() && y >= y0 && y < y0 + 17) hovered = choice.item;
            }
            g.drawString(font, font.plainSubstrByWidth((marked ? "✓ " : "") + choice.name, trackX() - textLeft - 4),
                    textLeft, y0 + 4, 0xFFFFFFFF);
        }
        if (filtered.isEmpty()) g.drawString(font,"没有匹配项",left+12,listTop()+4,0xFFCCD9E0);
        if (maxOffset()>0) {
            int bar = listTop() + offset*(rows*18-10)/maxOffset();
            g.fill(trackX(),listTop(),trackX()+4,listTop()+rows*18,0xFF294052);
            g.fill(trackX(),bar,trackX()+4,bar+10,0xFF93C4E4);
        }
        super.render(g,x,y,delta);
        if (!hovered.isEmpty()) g.renderTooltip(font, hovered, x, y);
        else if (!details.isBlank()) {
            int lineWidth = Math.max(100, Math.min(220, Math.max(x, width - x) - 26));
            var lines = details.lines().flatMap(line -> font.split(Component.literal(line), lineWidth).stream()).toList();
            g.renderTooltip(font, lines, x, y);
        }
    }

    private void choose(int index) {
        if (index < 0 || index >= filtered.size()) return;
        minecraft.setScreen(parent);
        select.accept(filtered.get(index));
    }

    @Override public boolean mouseClicked(double x,double y,int button) {
        if (anchor != null && button == 0 && x >= anchor.left && x < anchor.right && y >= anchor.top && y < anchor.bottom
                && (y < top || y >= top + 53 + rows * 18)) {
            onClose();
            return true;
        }
        if (button==0 && y>=listTop() && y<listTop()+rows*18 && x>=left+8 && x<=left+boxWidth) {
            if (x>=trackX() && maxOffset()>0) {
                dragging=true;
                dragTo(y);
            } else choose(offset+(int)((y-listTop())/18));
            return true;
        }
        if (x<left || x>left+boxWidth || y<top || y>listTop()+rows*18+8) { onClose(); return true; }
        return super.mouseClicked(x,y,button);
    }

    private void dragTo(double y) {
        offset=Math.clamp((int)Math.round((y-listTop()-5)*maxOffset()/Math.max(1,rows*18-10)),0,maxOffset());
    }

    @Override public boolean mouseDragged(double x,double y,int button,double dx,double dy) {
        if (!dragging) return super.mouseDragged(x,y,button,dx,dy);
        dragTo(y);
        return true;
    }

    @Override public boolean mouseReleased(double x,double y,int button) {
        boolean was=dragging;
        dragging=false;
        return was || super.mouseReleased(x,y,button);
    }

    @Override public boolean mouseScrolled(double x,double y,double horizontal,double vertical) {
        offset=Math.clamp(offset-(int)Math.signum(vertical),0,maxOffset());
        return true;
    }

    @Override public boolean keyPressed(int key,int scan,int modifiers) {
        if (key==GLFW.GLFW_KEY_UP || key==GLFW.GLFW_KEY_DOWN) {
            cursor=Math.clamp(cursor+(key==GLFW.GLFW_KEY_UP ? -1 : 1),0,Math.max(0,filtered.size()-1));
            offset=Math.clamp(offset,Math.max(0,cursor-rows+1),Math.min(cursor,maxOffset()));
            return true;
        }
        if (key==GLFW.GLFW_KEY_ENTER || key==GLFW.GLFW_KEY_KP_ENTER) { choose(cursor); return true; }
        return super.keyPressed(key,scan,modifiers);
    }

    @Override public void onClose() { minecraft.setScreen(parent); }
    @Override public boolean isPauseScreen() { return false; }
}
