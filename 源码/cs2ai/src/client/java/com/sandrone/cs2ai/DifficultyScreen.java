package com.sandrone.cs2ai;

import java.util.EnumMap;
import java.util.function.BiConsumer;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;

final class DifficultyScreen extends Screen {
    private final Screen parent;
    private final BiConsumer<String,CompoundTag> save;
    private final EnumMap<BotDifficulty,String> values = new EnumMap<>(BotDifficulty.class);
    private String name;
    private String message = "";
    private int page;

    DifficultyScreen(Screen parent, String name, CompoundTag data, BiConsumer<String, CompoundTag> save) {
        super(Component.literal("自定义难度"));
        this.parent=parent; this.name=name; this.save=save;
        for (var field:BotDifficulty.values()) values.put(field,Double.toString(field.get(data,field.defaultValue)));
    }

    @Override protected void init() {
        int w=Math.min(width-20,270), x=(width-w)/2;
        var field=addRenderableWidget(new EditBox(font,x,23,w,18,Component.literal("难度名称")));
        field.setMaxLength(48); field.setValue(name); field.setResponder(v->name=v);
        int count=Math.max(1,(height-86)/22);
        var fields=BotDifficulty.values();
        page=Math.min(page,(fields.length-1)/count);
        for (int i=page*count;i<Math.min(fields.length,(page+1)*count);i++) {
            var parameter=fields[i];
            int y=45+(i-page*count)*22;
            var input=addRenderableWidget(new EditBox(font,x+w/2,y,w/2,18,Component.literal(parameter.label)));
            input.setMaxLength(12); input.setValue(values.get(parameter)); input.setResponder(v->values.put(parameter,v));
            var label=addRenderableWidget(Button.builder(Component.literal(parameter.label),b->input.setValue(Double.toString(parameter.defaultValue)))
                    .bounds(x,y,w/2-4,18).build());
            label.setTooltip(Tooltip.create(Component.literal(parameter.min+"–"+parameter.max+" · 点击恢复 "+parameter.defaultValue)));
        }
        button(x,height-25,44,"上一页",()->{page=Math.max(0,page-1);rebuildWidgets();});
        button(x+48,height-25,44,"下一页",()->{page=Math.min((fields.length-1)/count,page+1);rebuildWidgets();});
        button(x+w-87,height-25,40,"取消",this::onClose);
        button(x+w-43,height-25,43,"保存",()->{
            var data=new CompoundTag();
            if (name.isBlank()) {message="请输入难度名称";return;}
            try {
                for(var parameter:fields) {
                    double n=Double.parseDouble(values.get(parameter));
                    if(!Double.isFinite(n) || n<parameter.min || n>parameter.max) {message=parameter.label+"须在 "+parameter.min+"–"+parameter.max;return;}
                    data.putDouble(parameter.name(),n);
                }
            } catch(NumberFormatException error) {message="请填写有效数值";return;}
            onClose(); save.accept(name.strip(),data);
        });
    }

    private void button(int x,int y,int w,String label,Runnable action) {
        addRenderableWidget(Button.builder(Component.literal(label),b->action.run()).bounds(x,y,w,20).build());
    }
    @Override public void render(GuiGraphics g,int x,int y,float delta) {
        g.fill(0,0,width,height,0xFF14212C);
        g.drawCenteredString(font,title,width/2,9,0xFFFFFFFF);
        g.drawCenteredString(font,message,width/2,height-37,0xFFFFDD95);
        super.render(g,x,y,delta);
    }
    @Override public void onClose(){minecraft.setScreen(parent);}
    @Override public boolean isPauseScreen(){return false;}
}
