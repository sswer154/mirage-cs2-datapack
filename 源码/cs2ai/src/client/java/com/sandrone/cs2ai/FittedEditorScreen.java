package com.sandrone.cs2ai;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

abstract class FittedEditorScreen extends Screen {
    private float scale = 1;
    private float offsetX;
    private float offsetY;
    protected int editorWidth, editorHeight;

    FittedEditorScreen(Component title) { super(title); }

    protected void fit(int panelWidth, int panelHeight) {
        editorWidth = Math.max(width, panelWidth + 10);
        editorHeight = Math.max(height, panelHeight + 10);
        scale = Math.min(1, Math.min((float) width / editorWidth, (float) height / editorHeight));
        offsetX = (width - editorWidth * scale) * .5f;
        offsetY = (height - editorHeight * scale) * .5f;
    }

    protected EditorPicker.Anchor anchor(net.minecraft.client.gui.components.AbstractWidget widget) {
        int x = widget.getX(), y = widget.getY();
        return new EditorPicker.Anchor(Math.round(offsetX + x * scale), Math.round(offsetY + y * scale),
                Math.round(offsetX + (x + widget.getWidth()) * scale), Math.round(offsetY + (y + widget.getHeight()) * scale));
    }

    private double mouseX(double value) { return (value - offsetX) / scale; }
    private double mouseY(double value) { return (value - offsetY) / scale; }

    @Override public void renderBackground(GuiGraphics graphics,int x,int y,float tick) {
        // 编辑器自绘暗色背景，跳过原版模糊以免文字发虚。
    }

    @Override public final void render(GuiGraphics graphics,int x,int y,float tick) {
        graphics.fill(0,0,width,height,0xB0091118);
        var pose = graphics.pose();
        pose.pushPose();
        pose.translate(offsetX,offsetY,0);
        pose.scale(scale,scale,1);
        int logicalX = (int)mouseX(x), logicalY = (int)mouseY(y);
        renderEditor(graphics,logicalX,logicalY,tick);
        super.render(graphics,logicalX,logicalY,tick);
        pose.popPose();
    }

    protected abstract void renderEditor(GuiGraphics graphics,int x,int y,float tick);

    @Override public boolean mouseClicked(double x,double y,int button) {
        return super.mouseClicked(mouseX(x),mouseY(y),button);
    }
    @Override public boolean mouseReleased(double x,double y,int button) {
        return super.mouseReleased(mouseX(x),mouseY(y),button);
    }
    @Override public boolean mouseDragged(double x,double y,int button,double dx,double dy) {
        return super.mouseDragged(mouseX(x),mouseY(y),button,dx/scale,dy/scale);
    }
    @Override public boolean mouseScrolled(double x,double y,double h,double v) {
        return super.mouseScrolled(mouseX(x),mouseY(y),h,v);
    }
}
