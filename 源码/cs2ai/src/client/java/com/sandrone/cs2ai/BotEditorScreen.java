package com.sandrone.cs2ai;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.Vindicator;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;

final class BotEditorScreen extends Screen {
    private enum Page { ROLE, EQUIPMENT, LAYOUT, TRIAL }
    private static Page lastPage = Page.ROLE;
    private static final List<String> BUILTINS = List.of("SCAV","Raider","PMC","Boss");
    private final CompoundTag data;
    private final CompoundTag setup;
    private Page page = lastPage;
    private String name, health, armor, weapon, map, difficultyId, equipment;
    private String equipmentTarget = "", message = "";
    private String equipmentName = "";
    private String reopenLoadout;
    private int difficulty, panelWidth, left, top;
    private boolean dirty, waiting;
    private boolean importSlim;
    private float rotation, zoom = 1;
    private Vindicator model;

    BotEditorScreen(CompoundTag data) {
        super(Component.literal("Bot 编辑器"));
        this.data = data;
        setup = data.getCompound("setup");
        message = data.getString("feedback");
        name = setup.getString("name");
        health = Integer.toString(Math.clamp(setup.getInt("health"),1,1024));
        armor = Integer.toString(setup.getInt("armor_points"));
        weapon = setup.getString("weapon");
        difficulty = Math.clamp(setup.getInt("difficulty"),0,3);
        difficultyId = setup.getString("difficulty_id");
        equipment = setup.getString("equipment");
        equipmentTarget = equipment;
        map = data.getString("map");
    }

    @Override protected void init() {
        panelWidth=Math.min(520,Math.max(360,Math.round(width*.58f)));
        left=(width-panelWidth)/2;
        top=Math.max(4,(height-224)/2);
        int content=top+46, col=(panelWidth-28)/3;
        String[] names={"角色","装备","点位与小队","试跑"};
        for (int i=0;i<names.length;i++) {
            var target=Page.values()[i];
            int tab=(panelWidth-14)/4;
            button(left+7+i*tab,top+21,tab-2,(page==target?"§a":"")+names[i],null,()->{
                page=target;
                lastPage=target;
                rebuildWidgets();
            });
        }
        switch(page) {
            case ROLE -> role(content,col);
            case EQUIPMENT -> equipment(content,col);
            case LAYOUT -> layout(content,col);
            case TRIAL -> trial(content,col);
        }
        int y=height-25;
        button(left+7,y,col,"关闭",null,this::onClose);
        button(left+12+col,y,col,"另存方案",null,()->apply(1));
        button(left+17+2*col,y,col,"保存布置",null,()->apply(12));
    }

    private void role(int y,int col) {
        field(left+7,y,2*col+4,"方案名称",name,48,v->{name=v;changed();});
        field(left+7,y+24,col,"生命值",health,4,v->{health=v;changed();});
        field(left+12+col,y+24,col,"护甲 0–30",armor,2,v->{armor=v;changed();});
        gunButton(left+7,y+48,2*col+4,"武器",weapon);
        if (y+144<height-39) {
            button(left+7,y+120,2*col+4,"编辑物品栏（主/副/背包）",null,()->{
                if (equipmentTarget.isEmpty()) equipmentTarget="当前";
                editLoadout(equipmentTarget);
            });
        }
        button(left+7,y+72,col,"难度 · "+difficultyName(),null,this::pickDifficulty);
        button(left+12+col,y+72,col,"编辑难度",null,()->editDifficulty(false));
        if (y+116<height-39) {
            button(left+7,y+96,col,"另存难度",null,()->editDifficulty(true));
            button(left+12+col,y+96,col,"设为大厅难度",null,()->perform(24,difficultyId,new CompoundTag(),false));
        }
        if(model==null && minecraft.level!=null) model=EntityType.VINDICATOR.create(minecraft.level);
        updatePreview();
        if (model != null) Cs2AiClient.preview(model, data.getByteArray("skin_png"), data.getBoolean("skin_slim"));
    }

    private void pickWeapon() {
        if (minecraft.level == null || minecraft.player == null) return;
        var options = new java.util.ArrayList<EditorPicker.Choice>();
        var inventory = minecraft.player.getInventory();
        for (int index = 0; index < inventory.items.size(); index++) {
            var stack = inventory.getItem(index);
            var gun = com.tacz.guns.api.item.IGun.getIGunOrNull(stack);
            if (gun == null) continue;
            options.add(new EditorPicker.Choice(gun.getGunId(stack).toString(),
                    stack.getHoverName().getString(), stack.copy()));
        }
        options.sort(java.util.Comparator.comparing(EditorPicker.Choice::name));
        EditorPicker.Choice empty = new EditorPicker.Choice("", "不使用枪械");
        options.addFirst(empty);
        minecraft.setScreen(new EditorPicker(this, "选择武器", options, weapon,
                choice -> { weapon = choice.key(); changed(); rebuildWidgets(); }));
    }

    private void gunButton(int x, int y, int w, String label, String gun) {
        ItemStack stack = ItemStack.EMPTY;
        if (minecraft.level != null && gun != null && !gun.isBlank()) {
            var id = net.minecraft.resources.ResourceLocation.tryParse(gun);
            if (id != null && com.tacz.guns.api.TimelessAPI.getClientGunIndex(id).isPresent()) {
                stack = com.tacz.guns.api.item.builder.GunItemBuilder.create().setId(id).build(minecraft.level.registryAccess());
            }
        }
        String name = stack.isEmpty() ? (gun == null || gun.isBlank() ? "未选择" : gun) : stack.getHoverName().getString();
        var button = addRenderableWidget(new ItemButton(x, y, w, 20, label + " · " + name, stack, b -> pickWeapon()));
        button.setTooltip(net.minecraft.client.gui.components.Tooltip.create(
                Component.literal("当前武器 · " + name + "，点击选择")));
    }

    private static final class ItemButton extends Button {
        private final ItemStack item;
        private ItemButton(int x, int y, int w, int h, String label, ItemStack item, OnPress press) {
            super(x, y, w, h, Component.literal(label), press, DEFAULT_NARRATION);
            this.item = item;
        }
        @Override protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
            super.renderWidget(graphics, mouseX, mouseY, delta);
            if (!item.isEmpty()) graphics.renderItem(item, getX() + 3, getY() + 2);
        }
    }

    private void updatePreview() {
        if (model==null || minecraft.level==null) return;
        var loads=setup.getCompound("loadouts");
        String selected=equipment.isEmpty()?loads.getAllKeys().stream().sorted().findFirst().orElse(""):equipment;
        var slots=BotLoadout.slots(loads.getCompound(selected));
        var item=BotLoadout.read(minecraft.level.registryAccess(),slots,BotLoadout.PRIMARY);
        if (weapon.isBlank()) {
            model.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
            updateArmorPreview();
            return;
        }
        if(item.isEmpty()) {
            var id=weapon.isBlank()?null:net.minecraft.resources.ResourceLocation.tryParse(weapon);
            if(id!=null && com.tacz.guns.api.TimelessAPI.getClientGunIndex(id).isPresent()) {
                item=com.tacz.guns.api.item.builder.GunItemBuilder.create().setId(id).build(minecraft.level.registryAccess());
            }
        }
        model.setItemSlot(EquipmentSlot.MAINHAND,item);
        updateArmorPreview();
    }

    private void updateArmorPreview() {
        int armorValue=0;
        try { armorValue=Integer.parseInt(armor); } catch(NumberFormatException ignored) {}
        model.setItemSlot(EquipmentSlot.HEAD, armorValue>0?new ItemStack(net.minecraft.world.item.Items.NETHERITE_HELMET):ItemStack.EMPTY);
        model.setItemSlot(EquipmentSlot.CHEST, armorValue>10?new ItemStack(net.minecraft.world.item.Items.NETHERITE_CHESTPLATE):ItemStack.EMPTY);
    }

    private void equipment(int y,int col) {
        var sets=setup.getCompound("loadouts");
        field(left+7,y,col*2+5,"新装备名称",equipmentName,48,v->equipmentName=v);
        button(left+17+2*col,y,col,"新建装备预设",null,()->editLoadout(equipmentName));
        button(left+7,y+24,col*2+5,"装备 · "+(equipmentTarget.isEmpty()?"请选择":equipmentTarget),sets.isEmpty()?"没有已保存的装备":null,
                ()->pick("装备预设",choices(sets),equipmentTarget,c->{equipmentTarget=c.key(); rebuildWidgets();}));
        button(left+17+2*col,y+24,col,"固定使用",equipmentTarget.isEmpty()?"先选择装备":null,()->perform(18,equipmentTarget,new CompoundTag(),false));
        button(left+7,y+48,col,"复制预设",equipmentTarget.isEmpty()?"先选择装备":null,()->equipmentEdit(20));
        button(left+12+col,y+48,col,"重命名",equipmentTarget.isEmpty()?"先选择装备":null,()->equipmentEdit(19));
        button(left+17+2*col,y+48,col,"删除预设",equipmentTarget.isEmpty()?"先选择装备":null,()->perform(17,equipmentTarget,new CompoundTag(),true));
        button(left+7,y+72,col,"随机装备",sets.isEmpty()?"没有可用装备":null,()->perform(18,"",new CompoundTag(),false));
        button(left+12+col,y+72,col,"应用到 Bot",null,()->apply(5));
        button(left+17+2*col,y+72,col,"编辑武器与背包",equipmentTarget.isEmpty()?"先选择装备":null,()->editLoadout(equipmentTarget));

        int skinY = y+96;
        if (skinY + 20 < height - 39) {
            button(left+7,skinY,col,"皮肤",null,this::skinPicker);
            button(left+12+col,skinY,col,importSlim?"导入 · 细臂":"导入 · 宽臂",null,()->{
                importSlim=!importSlim; message="将 PNG 拖入本窗口导入"; rebuildWidgets();
            });
        }
    }

    private void editLoadout(String label) {
        String kit = label.strip();
        if (kit.isBlank()) {
            message = "请先填写装备预设名称";
            return;
        }
        equipmentTarget = kit;
        minecraft.setScreen(new BotLoadoutScreen(this, kit, setup.getCompound("loadouts").getCompound(kit),
                data.getInt("backpack_size"), setup.contains("backpack_capacity"), message));
    }

    void submitLoadout(int action, String kit, CompoundTag options) {
        if (waiting) return;
        reopenLoadout = kit;
        minecraft.setScreen(this);
        send(action, kit, options);
    }

    void resumeLoadout(BotEditorScreen previous) {
        if (previous.reopenLoadout == null) return;
        if (previous.dirty) {
            name = previous.name;
            health = previous.health;
            armor = previous.armor;
            weapon = previous.weapon;
            difficulty = previous.difficulty;
            difficultyId = previous.difficultyId;
            dirty = true;
        }
        equipmentName = previous.equipmentName;
        editLoadout(previous.reopenLoadout);
    }

    private void skinPicker() {
        var result=new ArrayList<EditorPicker.Choice>();
        result.add(new EditorPicker.Choice("","默认模型"));
        result.addAll(choices(data.getCompound("skins")));
        pick("Bot 皮肤",result,setup.getString("skin"),choice->{
            String key=choice.key();
            if(key.isEmpty()) {perform(27,"",new CompoundTag(),false);return;}
            pick("管理皮肤",List.of(new EditorPicker.Choice("apply","应用 "+key),
                    new EditorPicker.Choice("delete","删除 "+key)),"",op->perform(op.key().equals("apply")?27:28,
                            key,new CompoundTag(),op.key().equals("delete")));
        });
    }

    @Override public void onFilesDrop(List<java.nio.file.Path> paths) {
        if (paths.size()!=1) {message="请一次拖入一个皮肤 PNG";return;}
        var path=paths.getFirst();
        if (!path.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith(".png")) {
            message="仅接受 PNG 文件";return;
        }
        try (var input=java.nio.file.Files.newInputStream(path)) {
            byte[] data=input.readNBytes(BotSkinWire.MAX_BYTES+1);
            if (!BotSkins.valid(data)) {message="皮肤须为 64×64 或 64×32 PNG，最多 32 KiB";return;}
            var options=new CompoundTag();
            options.putByteArray("png",data);
            options.putBoolean("slim",importSlim);
            String filename=path.getFileName().toString();
            perform(26,filename.substring(0,filename.length()-4),options,false);
        } catch(java.io.IOException error) {message="无法读取皮肤文件";}
    }

    @Override public void removed() {
        if (model != null) Cs2AiClient.forgetPreview(model.getUUID());
        super.removed();
    }

    private void layout(int y,int col) {
        button(left+7,y,col*2+5,"地图 · "+mapName(),null,()->{
            var maps=new ArrayList<EditorPicker.Choice>();
            maps.add(new EditorPicker.Choice("","仅召唤测试"));
            maps.addAll(rows(data.getList("maps",Tag.TAG_COMPOUND),"key"));
            pick("选择地图",maps,map,c->{map=c.key(); perform(10,"",new CompoundTag(),false);});
        });
        button(left+17+2*col,y,col,"加载方案",data.getList("presets",Tag.TAG_COMPOUND).isEmpty()?"没有已存方案":null,
                ()->pick("加载方案",rows(data.getList("presets",Tag.TAG_COMPOUND),"name"),name,c->perform(25,c.key(),new CompoundTag(),dirty)));
        button(left+7,y+24,col,"打开布置",data.getList("placements",Tag.TAG_COMPOUND).isEmpty()?"当前地图无布置":null,
                ()->pick("打开布置",rows(data.getList("placements",Tag.TAG_COMPOUND),"id"),data.getString("placement"),c->perform(8,c.key(),new CompoundTag(),dirty)));
        button(left+12+col,y+24,col,"创建小队",map.isEmpty()?"请先选地图":null,()->perform(6,name,new CompoundTag(),false));
        button(left+17+2*col,y+24,col,"选小队",data.contains("placement")?null:"请先打开布置",
                ()->pick("小队",rows(data.getList("groups",Tag.TAG_COMPOUND),"id"),data.getString("group"),c->perform(7,c.key(),new CompoundTag(),false)));
        button(left+7,y+48,col,"编辑点位",data.contains("placement")?null:"请先打开布置",()->perform(14,"",new CompoundTag(),false));
        button(left+12+col,y+48,col,"撤销点",null,()->perform(9,"undo",new CompoundTag(),false));
        button(left+17+2*col,y+48,col,"退出小队",data.getString("group").isEmpty()?"当前没有小队":null,()->perform(7,"",new CompoundTag(),true));
        button(left+7,y+72,col,"选用方案",null,()->apply(0));
        button(left+12+col,y+72,col,"皮肤",null,this::skinPicker);
    }

    private void trial(int y,int col) {
        button(left+7,y,col,"试跑路线",data.getInt("path")==0?"请先配置巡逻点":null,()->perform(2,"",new CompoundTag(),false));
        button(left+12+col,y,col,"重置生成",null,()->perform(3,"",new CompoundTag(),true));
        button(left+17+2*col,y,col,"清理 Bot",null,()->perform(4,"",new CompoundTag(),true));
        button(left+7,y+24,col*2+5,"预览小队",data.getString("group").isEmpty()?"当前没有小队":null,()->perform(11,data.getString("group"),new CompoundTag(),false));
        button(left+17+2*col,y+24,col,"停止",null,()->perform(13,"",new CompoundTag(),false));
        button(left+7,y+48,col,"应用到 Bot",null,()->apply(5));
        button(left+17+2*col,y+48,col,"复跑上次场景",data.getBoolean("can_replay")?null:"请先试跑一次",
                ()->perform(33,"",new CompoundTag(),false));
        button(left+12+col,y+48,col,"还原数值",dirty?null:"没有未保存的数值",()->{
            name=setup.getString("name"); health=Integer.toString(setup.getInt("health")); armor=Integer.toString(setup.getInt("armor_points"));
            weapon=setup.getString("weapon"); difficultyId=setup.getString("difficulty_id"); difficulty=setup.getInt("difficulty");
            dirty=false;message="已还原未保存修改";rebuildWidgets();
        });
    }

    private String mapName() {
        return rows(data.getList("maps",Tag.TAG_COMPOUND),"key").stream().filter(c->c.key().equals(map))
                .map(EditorPicker.Choice::name).findFirst().orElse("仅召唤测试");
    }
    private String difficultyName(){return difficultyId.isEmpty()?BUILTINS.get(difficulty):difficultyId;}
    private static List<EditorPicker.Choice> choices(CompoundTag c) {
        return c.getAllKeys().stream().sorted().map(k->new EditorPicker.Choice(k,k)).toList();
    }
    private static List<EditorPicker.Choice> rows(ListTag tags,String key) {
        return tags.stream().map(t->(CompoundTag)t).map(t->{
            String id=t.getString(key), label=t.getString("name");
            return new EditorPicker.Choice(id,label.isBlank()?id:label);
        }).toList();
    }
    private void pick(String title,List<EditorPicker.Choice> choices,String current,Consumer<EditorPicker.Choice> select) {
        minecraft.setScreen(new EditorPicker(this,title,choices,current,select));
    }
    private void pickDifficulty() {
        var entries=new ArrayList<EditorPicker.Choice>();
        for(int i=0;i<BUILTINS.size();i++) entries.add(new EditorPicker.Choice("#"+i,BUILTINS.get(i)));
        choices(data.getCompound("difficulties")).forEach(c->entries.add(new EditorPicker.Choice("@"+c.key(),c.name())));
        pick("AI 难度",entries,difficultyId.isEmpty()?"#"+difficulty:"@"+difficultyId,c->{
            if(c.key().startsWith("#")) {difficulty=Integer.parseInt(c.key().substring(1));difficultyId="";}
            else {
                difficultyId=c.key().substring(1);
                var profile=data.getCompound("difficulties").getCompound(difficultyId);
                health=Integer.toString((int)BotDifficulty.HEALTH.get(profile,20));
                armor=Integer.toString((int)BotDifficulty.ARMOR.get(profile,0));
            }
            changed(); rebuildWidgets();
        });
    }
    private void editDifficulty(boolean copy) {
        var previous=data.getCompound("difficulties").getCompound(difficultyId);
        if (!copy && !difficultyId.isEmpty() && !previous.isEmpty()) {
            pick("管理难度 · "+difficultyId,List.of(new EditorPicker.Choice("edit","编辑数值"),
                    new EditorPicker.Choice("copy","复制"),new EditorPicker.Choice("rename","重命名"),
                    new EditorPicker.Choice("delete","删除"),new EditorPicker.Choice("lobby","设为大厅使用")),"",option->{
                switch(option.key()) {
                    case "delete" -> perform(22,difficultyId,new CompoundTag(),true);
                    case "lobby" -> perform(24,difficultyId,new CompoundTag(),false);
                    case "rename" -> difficultyWindow(difficultyId,previous,23);
                    case "copy" -> difficultyWindow(difficultyId+" 副本",previous,21);
                    default -> difficultyWindow(difficultyId,previous,21);
                }
            });
        } else difficultyWindow(difficultyId.isEmpty()?BUILTINS.get(difficulty)+" 副本":difficultyId+" 副本",previous,21);
    }
    private void difficultyWindow(String name,CompoundTag previous,int action) {
        minecraft.setScreen(new DifficultyScreen(this,name,previous,(label,values)->{
            var options=new CompoundTag();
            options.put("values",values);
            options.putString("source",difficultyId);
            perform(action,label,options,false);
        }));
    }
    private void equipmentEdit(int action) {
        var options=new CompoundTag();
        options.putString("source",equipmentTarget);
        perform(action,equipmentName,options,false);
    }
    private void field(int x,int y,int w,String label,String value,int max,Consumer<String> update) {
        var widget=addRenderableWidget(new EditBox(font,x,y,w,20,Component.literal(label)));
        widget.setMaxLength(max); widget.setValue(value); widget.setHint(Component.literal(label));
        widget.setTooltip(Tooltip.create(Component.literal(label)));
        widget.setResponder(update);
    }
    private void button(int x,int y,int w,String label,String denied,Runnable run) {
        var widget=addRenderableWidget(Button.builder(Component.literal(font.plainSubstrByWidth(label,w-6)),b->run.run()).bounds(x,y,w,20).build());
        widget.active=denied==null;
        if(denied!=null) widget.setTooltip(Tooltip.create(Component.literal(denied)));
    }
    private void changed(){dirty=true;message="";}
    private void apply(int action){
        perform(action,name,new CompoundTag(),action==12);
    }
    private void perform(int action,String label,CompoundTag options,boolean confirm) {
        if(waiting)return;
        if(confirm) {
            minecraft.setScreen(new ConfirmScreen(ok->{minecraft.setScreen(this);if(ok) send(action,label,options);},
                    Component.literal("确认操作"),Component.literal("将修改当前布置或预设，是否继续？")));
        } else send(action,label,options);
    }
    private void send(int action,String label,CompoundTag options) {
        boolean apply=action==0 || action==1 || action==5 || action==12;
        int hp=20, armorPoints=0;
        if (apply) {
            try {
                hp=Integer.parseInt(health);
                armorPoints=Integer.parseInt(armor);
                if(hp<1||hp>1024||armorPoints<0||armorPoints>30) {message="生命值 1–1024，护甲 0–30";return;}
            } catch(NumberFormatException invalid) {message="生命值和护甲需要填写整数";return;}
        }
        if(label.length()>48){message="名称超过 48 字符";return;}
        options.putString("difficulty_id",difficultyId);
        PacketDistributor.sendToServer(new BotEditorWire.Edit(data.getInt("token"),action,map,label,difficulty,hp,armorPoints,weapon,options));
        waiting=true;
        if(action==2 || action==11) minecraft.setScreen(null);
    }

    @Override public void onClose() {
        if(!dirty) {super.onClose();return;}
        minecraft.setScreen(new ConfirmScreen(ok->minecraft.setScreen(ok?null:this),Component.literal("有未保存修改"),
                Component.literal("关闭会放弃当前表单里的数值。")));
    }
    @Override public boolean mouseDragged(double x,double y,int b,double dx,double dy) {
        if(page==Page.ROLE && b==0 && x>left+panelWidth*2/3 && y>top+42 && y<height-40) {
            rotation = net.minecraft.util.Mth.wrapDegrees(rotation + (float) dx * 1.5f);
            return true;
        }
        return super.mouseDragged(x,y,b,dx,dy);
    }
    @Override public boolean mouseScrolled(double x,double y,double h,double v) {
        if(page==Page.ROLE && x>left+panelWidth*2/3 && y>top+42 && y<height-40) {zoom=Math.clamp(zoom+(float)v*.1f,.65f,1.5f);return true;}
        return super.mouseScrolled(x,y,h,v);
    }
    @Override public void renderBackground(GuiGraphics g,int x,int y,float delta) {
        // 不使用原版菜单模糊：它会把已经画好的文字一起盖掉，按钮因为后画才保持清晰。
    }

    @Override public void render(GuiGraphics g,int x,int y,float delta) {
        g.fill(0,0,width,height,0xC0060C10);
        g.fill(left,top,left+panelWidth,height-3,0xFF172630);
        g.drawString(font,title,left+8,top+7,0xFFFFFFFF);
        if(page==Page.ROLE && model!=null) {
            int x0=left+panelWidth*2/3+3, x1=left+panelWidth-8, y0=top+46, y1=height-42;
            g.fill(x0,y0,x1,y1,0xFF0D1821);
            if (y1 > y0 + 20) {
                float scale = Math.max(12, Math.min(41, (y1 - y0) / 3) * zoom);
                model.setYRot(180);
                model.yRotO = model.yBodyRot = model.yBodyRotO = model.yHeadRot = model.yHeadRotO = 180;
                var orientation = new org.joml.Quaternionf().rotateZ((float) Math.PI)
                        .rotateY((float) Math.toRadians(rotation));
                g.enableScissor(x0, y0, x1, y1);
                try {
                    InventoryScreen.renderEntityInInventory(g, (x0 + x1) / 2f, (y0 + y1) / 2f, scale,
                            new org.joml.Vector3f(0, model.getBbHeight() / 2 + .07f, 0),
                            orientation, null, model);
                } finally {
                    g.disableScissor();
                }
            }
        }
        String status=message.isEmpty()?(waiting?"正在保存或加载…":mapName()+" · "+difficultyName()
                +" · 生成点 "+data.getInt("spawns")+" / 巡逻 "+data.getInt("path")+(dirty?" · 未保存":"")):message;
        g.drawString(font,font.plainSubstrByWidth(status,panelWidth-16),left+8,height-37,0xFFFFFFFF);
        super.render(g,x,y,delta);
    }
    @Override public boolean isPauseScreen(){return false;}
}
