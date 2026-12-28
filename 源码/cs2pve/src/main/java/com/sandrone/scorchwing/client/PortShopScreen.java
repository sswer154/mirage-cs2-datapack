package com.sandrone.scorchwing.client;

import com.sandrone.scorchwing.ShopView;
import com.sandrone.scorchwing.ShopView.Gun;
import com.sandrone.scorchwing.ShopView.Mate;
import com.sandrone.scorchwing.ShopView.Offer;
import com.sandrone.scorchwing.ShopWire;
import java.util.List;
import java.util.function.BiConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** A preview never gives items. All transactions use a fresh server quotation. */
public final class PortShopScreen extends Screen {
    private enum Page { SELECT, SHOP, SWAP }
    private static final int W=476,H=264;
    private static final int DEEP=0xff09141d, DARK=0xff10212c, PANEL=0xff162d39, HOVER=0xff234352;
    private static final int LINE=0xff315063, INK=0xfff3f8fb, DIM=0xffabc2ce, MUTE=0xff829dab;
    private static final int MINT=0xff63eed6, SEA=0xff1a4447, GOLD=0xffffbd69, WARN=0xffff907d;
    private static final List<String> GROUPS=List.of("突击步枪","冲锋枪","霰弹枪","精确射手步枪","狙击枪","轻机枪");
    private static final List<String> SHORT=List.of("突击","冲锋","霰弹","射手","狙击","机枪");
    private static final List<String> STATS=List.of("伤害","射速","续航","穿甲","机动");
    private static final List<String> BOX=List.of("铁盒","金盒","钻石盒");
    private static final List<String> ARMOR=List.of("皮革","锁链","铁","钻石","合金");
    private ShopView view;
    private Page page;
    private String main="",side="",preview="",item="attack",feedback="";
    private int group,pending;
    private boolean secondary,help,backup,rebuild,serverClosed;
    private float scale,dx,dy;

    private PortShopScreen(ShopView v) {
        super(Component.literal("雨夜临港 · 战备终端"));
        accept(v);
    }

    public static void receive(ShopView v) {
        var mc=Minecraft.getInstance();
        if (mc.screen instanceof PortShopScreen current) {
            if ("close".equals(v.page())) {
                current.serverClosed=true;
                mc.setScreen(null);
            } else current.accept(v);
        } else if ("select".equals(v.page()) || "shop".equals(v.page())) {
            mc.setScreen(new PortShopScreen(v));
        } else if ("update".equals(v.page()) && !v.message().isBlank() && mc.player!=null) {
            // A receipt may arrive after the player closed the screen.
            mc.player.displayClientMessage(net.minecraft.network.chat.Component.literal(v.message()),false);
        }
    }

    private void accept(ShopView v) {
        boolean broadcast="update".equals(v.page()) && v.message().isBlank();
        if (!broadcast) {
            pending=0;
            feedback=v.message();
        }
        view=v;
        if ("select".equals(v.page()) && page!=Page.SELECT) {
            page=Page.SELECT;
            main=v.primary();
            side=v.secondary();
            showSlot(false);
        }
        if ("shop".equals(v.page())) {
            page=Page.SHOP;
            secondary=help=backup=false;
        }
        if (page==Page.SHOP) {
            // Undo may restore a previous gun, not just the player's balance.
            main=v.primary();
            side=v.secondary();
            if (offer(item)==null && !v.offers().isEmpty()) item=v.offers().getFirst().id();
        }
        if (!broadcast) backup=false;
        rebuild=true;
    }

    private Gun gun(String id) {
        for (var gun:view.guns()) if (gun.id().equals(id)) return gun;
        return null;
    }
    private Offer offer(String id) {
        for (var o:view.offers()) if (o.id().equals(id)) return o;
        return null;
    }
    private String name(String id) {
        Gun g=gun(id);
        return g==null ? (id.isBlank()?"待选":"训练弓") : g.name();
    }
    private boolean usable(String id) {
        var g=gun(id);
        return g!=null && g.available();
    }
    private String selected() {return secondary?side:main;}
    private String category() {return secondary?"手枪":GROUPS.get(group);}
    private List<Gun> visibleGuns() {
        String key=category();
        return view.guns().stream().filter(g->g.category().equals(key)).toList();
    }
    private void showSlot(boolean pistol) {
        secondary=pistol;
        var chosen=gun(selected());
        if (!pistol && chosen!=null) group=Math.max(0,GROUPS.indexOf(chosen.category()));
        showGroup(group);
    }
    private void showGroup(int index) {
        group=index;
        var guns=visibleGuns();
        var chosen=gun(selected());
        preview=chosen!=null && guns.contains(chosen) ? chosen.id() :
            guns.isEmpty() ? "" : guns.getFirst().id();
        rebuild=true;
    }

    private void pick(Gun entry) {
        preview=entry.id();
        if (entry.available()) {
            if (secondary)side=preview;else main=preview;
        }
        rebuild=true;
    }
    private void beginSwap() {
        page=Page.SWAP;
        main=view.primary();
        side=view.secondary();
        showSlot(false);
    }
    private void submit(String action,String a,String b) {
        if (pending>0)return;
        pending=100;
        rebuild=true;
        ShopWire.send(view.token(),action,a,b);
    }
    @Override public void tick() {
        super.tick();
        if (pending>0 && --pending==0) {
            feedback="响应超时，请重新打开终端核对余额和装备";
            rebuild=true;
        }
    }
    @Override public void removed() {
        if (!serverClosed && minecraft.getConnection()!=null) {
            serverClosed=true;
            ShopWire.send(view.token(),"cancel","","");
        }
        super.removed();
    }
    @Override public void onClose() {
        if (help||backup) {
            help=backup=false;
        } else if (page==Page.SWAP) {
            page=Page.SHOP;main=view.primary();side=view.secondary();
        } else {super.onClose();return;}
        feedback="";rebuild=true;
    }
    @Override public boolean isPauseScreen(){return false;}

    // Retain keyboard focus, UI click sounds and narration for the custom-drawn tiles.
    private static final class Tile extends Button {
        private final BiConsumer<GuiGraphics,Boolean> painter;
        Tile(int x,int y,int w,int h,String title,boolean enabled,Runnable click,BiConsumer<GuiGraphics,Boolean> painter) {
            super(x,y,w,h,Component.literal(title),b->click.run(),DEFAULT_NARRATION);
            this.painter=painter;active=enabled;
        }
        @Override protected void renderWidget(GuiGraphics g,int mouseX,int mouseY,float partial) {
            painter.accept(g,active&&isHoveredOrFocused());
        }
    }
    private void tile(int x,int y,int w,int h,String title,boolean enabled,Runnable click,BiConsumer<GuiGraphics,Boolean> painter) {
        addRenderableWidget(new Tile(x,y,w,h,title,enabled && pending==0,()->{
            if (pending>0||rebuild)return;
            feedback="";
            click.run();
        },painter));
    }
    private void button(int x,int y,int w,int h,String title,boolean enabled,int colour,Runnable click) {
        tile(x,y,w,h,title,enabled,click,(g,hot)->{
            boolean ok=enabled && pending==0;
            boolean primary=colour==MINT||colour==GOLD;
            rect(g,x,y,w,h,!ok?PANEL:hot?(primary?INK:HOVER):primary?colour:PANEL);
            if (hot)frame(g,x,y,w,h,MINT);
            center(g,title,x,y+(h-8)/2,w,!ok?MUTE:primary?DEEP:colour);
        });
    }

    @Override protected void init() {
        rebuild=false;
        scale=Math.max(.1f,Math.min(1.6f,Math.min((width-4f)/W,(height-4f)/H)));
        dx=(width-W*scale)/2;dy=(height-H*scale)/2;
        if (help||backup) {
            button(110,205,backup?110:256,22,backup?"返回选枪":"返回终端",true,INK,this::onClose);
            if (backup)button(225,205,141,22,"确认使用弓剑",view.fallback(),MINT,()->submit("fallback","",""));
            return;
        }
        button(415,4,31,16,"帮助",true,DIM,()->{help=true;rebuild=true;});
        button(449,4,19,16,"×",true,INK,this::onClose);
        if (page==Page.SELECT) {
            slotButton(8,182,false);slotButton(194,170,true);
        }
        if (page==Page.SHOP)shopTiles();else weaponTiles();
        button(8,231,57,25,page==Page.SWAP?"返回":"退出",true,INK,this::onClose);
        if (page==Page.SELECT && view.fallback())
            button(278,231,89,25,"备用弓剑",true,GOLD,()->{backup=true;rebuild=true;});
        switch(page){
            case SELECT -> {
                boolean complete=usable(main)&&usable(side);
                if (!complete && usable(selected()))
                    button(371,231,97,25,secondary?"选择主武器":"选择副武器",true,MINT,()->showSlot(!secondary));
                else button(371,231,97,25,"确认配装",complete,MINT,()->submit("select",main,side));
            }
            case SWAP -> {
                var o=offer("swap");
                boolean allowed=o!=null && o.enabled() && usable(main) && !main.equals(view.primary())
                        && main.equals(preview) && view.shopping() && o.cost()<=view.balance();
                button(371,231,97,25,"确认更换",allowed,MINT,()->submit("swap",main,""));
            }
            case SHOP -> {
                var o=offer(item);
                String action=switch(item){
                    case "undo" -> "确认撤销";
                    case "swap" -> "挑选主武器";
                    case "refill" -> "确认补给";
                    default -> "确认购买";
                };
                boolean enabled=view.shopping() && o!=null && o.enabled() && o.cost()<=view.balance();
                button(371,231,97,25,action,enabled,item.equals("undo")?GOLD:MINT,()->{
                    if (item.equals("swap"))beginSwap();else submit("buy",item,"");
                });
            }
        }
    }

    private void slotButton(int x,int w,boolean pistol){
        tile(x,29,w,22,(pistol?"副武器 ":"主武器 ")+name(pistol?side:main),true,()->showSlot(pistol),
                (g,hot)->slot(g,x,w,pistol,hot));
    }
    private void weaponTiles() {
        if (!secondary)for(int i=0;i<GROUPS.size();i++){
            int idx=i,x=8+33*i;
            tile(x,56,31,17,GROUPS.get(i),true,()->showGroup(idx),(g,hot)->{
                boolean current=idx==group;
                rect(g,x,56,31,17,current?SEA:hot?HOVER:PANEL);
                if(current||hot)rect(g,x,71,31,2,MINT);
                center(g,SHORT.get(idx),x,61,31,current?MINT:hot?INK:DIM);
            });
        }
        int i=0;
        for(Gun weapon:visibleGuns()){
            int y=77+31*i++;
            tile(8,y,196,28,weapon.name()+" "+weapon.role()+(weapon.available()?"":" · 未载入"),true,
                    ()->pick(weapon),(g,hot)->weaponRow(g,y,weapon,hot));
        }
    }
    private void shopTiles() {
        int i=0;
        for(var o:view.offers()){
            int x=8+97*(i%3),y=56+48*(i/3);i++;
            tile(x,y,94,45,o.name()+" "+price(o)+" "+o.reason(),true,()->{item=o.id();rebuild=true;},
                    (g,hot)->offerCard(g,x,y,o,hot));
        }
    }

    private static void rect(GuiGraphics g,int x,int y,int w,int h,int c){g.fill(x,y,x+w,y+h,c);}
    private static void frame(GuiGraphics g,int x,int y,int w,int h,int c){
        rect(g,x,y,w,1,c);rect(g,x,y+h-1,w,1,c);rect(g,x,y,1,h,c);rect(g,x+w-1,y,1,h,c);
    }
    private void text(GuiGraphics g,String s,int x,int y,int c){g.drawString(font,s,x,y,c,false);}
    private void fit(GuiGraphics g,String s,int x,int y,int width,int c){
        int pixels=font.width(s);
        if(pixels<=width){text(g,s,x,y,c);return;}
        float ratio=(float)width/pixels;
        var pose=g.pose();
        pose.pushPose();pose.translate(x,y+(1-ratio)*3.5f,0);pose.scale(ratio,ratio,1);
        text(g,s,0,0,c);
        pose.popPose();
    }
    private void center(GuiGraphics g,String s,int x,int y,int width,int c){
        fit(g,s,x+Math.max(2,(width-font.width(s))/2),y,width-4,c);
    }
    private void end(GuiGraphics g,String s,int right,int y,int width,int c){
        fit(g,s,right-Math.min(width,font.width(s)),y,width,c);
    }
    private void lines(GuiGraphics g,String s,int x,int y,int width,int rows,int c){
        String rest=s.replace('\n',' ').strip();
        for(int i=0;i<rows&&!rest.isEmpty();i++){
            String part=i==rows-1?rest:font.plainSubstrByWidth(rest,width);
            if(part.length()<rest.length()){
                // Prefer complete Chinese clauses to a single hanging punctuation mark.
                int split=Math.max(part.lastIndexOf('。'),part.lastIndexOf('，'));
                if(split>=4 && font.width(rest.substring(split+1))<=(rows-i-1)*width)
                    part=part.substring(0,split+1);
                else if("。，、！；？".indexOf(rest.charAt(part.length()))>=0)
                    part=rest.substring(0,part.length()+1);
            }
            fit(g,part,x,y+i*10,width,c);
            rest=rest.substring(part.length()).stripLeading();
        }
    }
    private static void tickMark(GuiGraphics g,int x,int y){
        rect(g,x,y+2,2,2,MINT);rect(g,x+2,y+4,2,2,MINT);
        for(int i=0;i<5;i++)rect(g,x+3+i,y+4-i,2,2,MINT);
    }
    private void slot(GuiGraphics g,int x,int w,boolean pistol,boolean hot){
        boolean active=page==Page.SELECT && secondary==pistol;
        String id=pistol?side:main;
        rect(g,x,29,w,22,hot?HOVER:active?SEA:PANEL);
        if(active)rect(g,x,29,3,22,MINT);
        text(g,pistol?"副武器":"主武器",x+7,36,active?MINT:DIM);
        fit(g,pistol&&main.equals("bow")?"铁剑":name(id),x+42,36,w-58,id.isBlank()?MUTE:INK);
        if(!id.isBlank())tickMark(g,x+w-14,37);
    }
    private void header(GuiGraphics g){
        rect(g,0,0,W,H,DEEP);frame(g,0,0,W,H,LINE);
        rect(g,1,1,W-2,23,DARK);
        rect(g,1,1,3,23,MINT);
        PortPictograms.icon(g,"logo",10,5,MINT);
        fit(g,"雨夜临港",30,8,43,INK);
        text(g,"/",76,8,MUTE);
        text(g,switch(page){case SELECT->"入场配装";case SHOP->"战备商店";case SWAP->"更换主武器";},86,8,MINT);
        if(page==Page.SELECT){
            fit(g,"队友可重复选枪",154,8,157,DIM);
            int picked=(usable(main)?1:0)+(usable(side)?1:0);
            rect(g,368,29,100,22,DARK);
            text(g,"配装进度",374,36,DIM);end(g,picked+" / 2",460,36,34,MINT);
        }else{
            fit(g,view.rooftop()?"天台整备":"第 "+view.wave()+" / 15 波",146,8,74,DIM);
            fit(g,"收入 "+view.earned()+"   支出 "+view.spent(),224,8,103,DIM);
            slot(g,8,182,false,false);slot(g,194,170,true,false);
            rect(g,368,29,100,22,DARK);
            center(g,!view.shopping()?"交易已关闭":main.equals("bow")?"弓剑训练配装":
                            view.rooftop()?(view.free()?"免费更换可用":"免费更换已用"):"整备窗口开放",
                    368,36,100,view.shopping()?MINT:WARN);
        }
        end(g,"余额 "+view.balance(),406,8,73,GOLD);
    }
    private void weaponRow(GuiGraphics g,int y,Gun weapon,boolean hot){
        boolean chosen=weapon.id().equals(selected()),shown=weapon.id().equals(preview);
        rect(g,8,y,196,28,chosen?SEA:hot?HOVER:PANEL);
        if(shown||hot)frame(g,8,y,196,28,hot?MINT:LINE);
        if(chosen)rect(g,8,y,3,28,MINT);
        rect(g,13,y+3,46,22,DARK);
        PortPictograms.gun(g,weapon.id(),16,y+6,1);
        fit(g,weapon.name(),65,y+4,chosen?119:133,weapon.available()?INK:MUTE);
        fit(g,weapon.available()?weapon.role():"缺少枪械或预设",65,y+16,131,
                !weapon.available()?WARN:weapon.id().equals("scar_full")?GOLD:DIM);
        if(chosen)tickMark(g,189,y+5);
    }
    private void arsenal(GuiGraphics g){
        rect(g,8,56,196,141,DARK);
        if(secondary)fit(g,"手枪   /   应急副武器",15,61,182,MINT);
        int start=77+31*visibleGuns().size();
        if(start<190) {
            int bottom=197-start;
            if(bottom>=24)fit(g,page==Page.SWAP?"更换主武器时保留副武器":"同口径武器共用一盒弹药",15,start+6,182,DIM);
        }
        var weapon=gun(preview);
        rect(g,209,56,259,141,PANEL);
        if(weapon==null){
            center(g,"此分类暂无预设",209,117,259,DIM);
            return;
        }
        // Blueprint header, cartridge strip, ratings and use notes.
        rect(g,209,56,259,42,DARK);
        for(int x=357;x<468;x+=9)rect(g,x,56,1,42,0xff18323f);
        for(int y=59;y<98;y+=9)rect(g,357,y,111,1,0xff18323f);
        rect(g,209,56,3,42,MINT);
        fit(g,weapon.name(),219,64,134,INK);
        fit(g,weapon.category()+" · "+weapon.role(),219,80,134,MINT);
        PortPictograms.gun(g,weapon.id(),363,58,2.4f);
        rect(g,209,98,259,17,0xff203b49);
        fit(g,"弹匣 "+weapon.magazine()+" 发",217,103,61,INK);
        center(g,weapon.caliber(),281,103,85,DIM);
        String reserve=weapon.available()?BOX.get(Math.clamp(view.ammo(),0,2))+" "+weapon.reserve()+" 发":"未载入";
        end(g,reserve,460,103,89,weapon.available()?GOLD:WARN);
        for(int i=0;i<5;i++){
            int y=120+i*11;
            text(g,STATS.get(i),217,y,DIM);
            int stars=weapon.stars().length()>i?Character.digit(weapon.stars().charAt(i),10):0;
            for(int j=0;j<5;j++)PortPictograms.star(g,240+j*9,y,stars>j?GOLD:LINE);
        }
        rect(g,290,119,1,52,LINE);
        fit(g,(secondary?"":"目标  ")+weapon.target(),298,120,162,secondary?GOLD:MINT);
        lines(g,weapon.tip()==null?"请选择其他武器":weapon.tip(),298,133,162,4,INK);
        var other=gun(secondary?main:side);
        boolean shared=other!=null && other.available() && weapon.available()
                && !weapon.caliber().isBlank() && weapon.caliber().equals(other.caliber());
        boolean chosen=weapon.id().equals(selected());
        rect(g,209,176,259,21,shared?SEA:DARK);
        if(page==Page.SWAP){
            var current=gun(view.primary());
            String before=current==null?name(view.primary()):current.name()+" "+current.caliber();
            fit(g,before+"  →  "+weapon.name()+" "+weapon.caliber(),216,178,245,INK);
            String detail=!weapon.available()?"暂不可用":!chosen?"预览中 · 点击枪械选择":
                    shared?"共用一盒备弹 · 副武器保留":"保留副武器、攻击强化和弹药盒等级";
            fit(g,detail,216,188,245,shared?MINT:DIM);
        }else{
            String tag=chosen?"已选用":"点击左侧选择";
            String note=shared?"主副同口径 · 共用一盒弹药":"星级仅作武器池内比较";
            fit(g,weapon.available()?tag+"    /    "+note:"该预设暂不可用，检查服务端配套枪包",217,183,243,
                    weapon.available()?(shared?MINT:DIM):WARN);
        }
    }
    private String price(Offer o) {
        if(o.cost()<0)return "退回 "+(-o.cost())+" 分";
        if(o.cost()==0)return o.id().equals("undo")?"撤销":o.enabled()?"免费":"—";
        return o.cost()+" 分";
    }
    private void offerCard(GuiGraphics g,int x,int y,Offer o,boolean hot){
        boolean selected=o.id().equals(item);
        rect(g,x,y,94,45,selected?SEA:hot?HOVER:PANEL);
        if(selected||hot)frame(g,x,y,94,45,selected?MINT:LINE);
        PortPictograms.icon(g,o.id(),x+5,y+5,o.enabled()?MINT:MUTE);
        fit(g,o.name(),x+23,y+8,65,o.enabled()?INK:DIM);
        String next=o.next().isBlank()?o.current():o.next();
        fit(g,next,x+6,y+22,82,o.enabled()?DIM:MUTE);
        fit(g,price(o),x+6,y+33,82,o.enabled()?GOLD:MUTE);
    }
    private static String details(String key) {
        return switch(key) {
            case "attack" -> "每级增加 5% 枪械伤害，最多 20%。不影响手雷。";
            case "ammo" -> "金盒容量翻倍，钻石盒为三倍。升级时立即补满。";
            case "armor" -> "整套换新，购买后满耐久。最高为合金套装加保护 I。";
            case "kit" -> "最多带两支。用 /rainport heal 恢复 8 点生命。";
            case "grenade" -> "最多带三枚。用 /rainport frag 投出破片手雷。";
            case "ticket" -> "限持一张。倒地后用 /rainport revive 自救。";
            case "swap" -> "更换主武器，保留副武器和强化。登顶后首次免费。";
            case "refill" -> "补满有限弹药盒并维修护甲，保留装备档位。";
            case "undo" -> "撤销上一笔可退交易。只退还该笔实际支付的积分。";
            default -> "";
        };
    }
    private void shop(GuiGraphics g){
        rect(g,8,56,288,141,DARK);
        rect(g,301,56,167,141,PANEL);
        var o=offer(item);
        if(o==null){
            center(g,"暂无可用商品",301,119,167,DIM);
            return;
        }
        rect(g,301,56,167,23,SEA);
        fit(g,o.name(),309,64,85,INK);
        end(g,price(o),460,64,61,GOLD);
        fit(g,"当前  "+o.current(),309,85,150,DIM);
        fit(g,"下步  "+o.next(),309,97,150,MINT);
        rect(g,309,109,151,1,LINE);
        lines(g,details(item),309,115,151,3,INK);
        rect(g,308,148,153,1,LINE);
        fit(g,"攻击 +"+view.attack()*5+"%   "+ARMOR.get(Math.clamp(view.armor(),0,4))+"甲   "
                +BOX.get(Math.clamp(view.ammo(),0,2)),309,154,152,DIM);
        fit(g,"针 "+view.kits()+"/2    雷 "+view.grenades()+"/3    券 "+(view.ticket()?1:0)+"/1",309,166,151,DIM);
        rect(g,301,179,167,18,DARK);
        String support=view.support().replace("✓","已获").replace("—","未获");
        fit(g,support.isBlank()?"暂无跨幕支援":support,309,184,151,MINT);
    }
    private void team(GuiGraphics g) {
        rect(g,8,202,460,24,DARK);
        fit(g,"小队",15,210,26,MINT);
        int i=0;
        for(Mate m:view.team()){
            int x=41+107*i++;
            rect(g,x,206,1,16,LINE);
            fit(g,m.name(),x+6,205,96,INK);
            fit(g,m.weapon().isBlank()?"选择中":m.weapon(),x+6,216,96,DIM);
            if(i==4)break;
        }
    }
    private void footer(GuiGraphics g) {
        int width=page==Page.SELECT&&view.fallback()?196:287;
        if(pending>0){fit(g,"正在核对配装与余额…",74,239,width,MINT);return;}
        if(!feedback.isBlank()){
            lines(g,feedback,74,234,width,2,GOLD);return;
        }
        if(page==Page.SELECT){
            boolean noPair=view.fallback() && (view.guns().stream().noneMatch(e->e.available()&&e.category().equals("手枪")) ||
                    view.guns().stream().noneMatch(e->e.available()&&!e.category().equals("手枪")));
            String note=noPair?"当前无法配齐枪械，请选备用弓剑":
                    !usable(main)?"点击一把主武器":!usable(side)?"请选择副武器":"确认后领取配装";
            fit(g,note,74,239,width,DIM);
            return;
        }
        var o=offer(page==Page.SWAP?"swap":item);
        if(o==null)return;
        if(!view.shopping()||!o.enabled()){
            lines(g,o.reason().isBlank()?"暂时不能交易":o.reason(),74,234,width,2,WARN);return;
        }
        int left=view.balance()-o.cost();
        String action=page==Page.SWAP?"更换费用":o.cost()<0?"退回":"本次费用";
        String note=action+" "+Math.abs(o.cost())+" 分    余额 "+view.balance()+" → "+left;
        fit(g,note,74,234,width,left<0?WARN:GOLD);
        String hint=page==Page.SWAP?main.equals(view.primary())?"请选择另一把主武器":
                !main.equals(preview)?"点击候选枪，确认后才会更换":"仅成功更换才扣费或消耗免费机会":"";
        fit(g,hint,74,246,width,DIM);
    }
    private void dialog(GuiGraphics g){
        rect(g,0,0,W,H,0xdf07121a);
        rect(g,96,34,284,207,PANEL);frame(g,96,34,284,207,LINE);
        rect(g,96,34,284,25,SEA);
        PortPictograms.icon(g,"logo",107,39,MINT);
        text(g,backup?"备用配装":"战备终端 · 操作说明",127,43,MINT);
        if(backup){
            text(g,"使用原版弓剑入场？",111,76,INK);
            lines(g,"备用配装仅提供弓和剑。",111,99,254,4,DIM);
            lines(g,"点返回可继续预览枪械，当前选择不会丢失。",111,154,254,3,GOLD);
        }else{
            String[] hints={
                "点击左侧类别和枪械，主、副武器各选一把。",
                "队友可重复选枪。同口径主副武器共用备弹。",
                "星级用于比较可选枪械。",
                "选中商品查看价格和余额变化，再按确认。",
                "天台首次换枪免费。单纯预览不会扣分。",
                "治疗 /rainport heal    投雷 /rainport frag",
                "持券自救 /rainport revive",
                "Tab 切换焦点，空格确认当前按钮，Esc 返回。"
            };
            for(int i=0;i<hints.length;i++)fit(g,hints[i],111,68+16*i,254,i>=5?MINT:INK);
        }
    }
    @Override public void renderBackground(GuiGraphics g,int mx,int my,float tick) {
        // The terminal owns its dimmer; avoid a second blur pass on text.
    }
    @Override public void render(GuiGraphics g,int mx,int my,float tick) {
        if(rebuild)rebuildWidgets();
        rect(g,0,0,width,height,0xa5071018);
        var stack=g.pose();stack.pushPose();
        stack.translate(dx,dy,0);
        stack.scale(scale,scale,1);
        try{
            header(g);
            if(page==Page.SHOP)shop(g);else arsenal(g);
            team(g);footer(g);
            if(help||backup)dialog(g);
            super.render(g,(int)Math.floor(localX(mx)),(int)Math.floor(localY(my)),tick);
        }finally{
            stack.popPose();
        }
    }
    private double localX(double x){return (x-dx)/scale;}
    private double localY(double y){return (y-dy)/scale;}
    @Override public boolean mouseClicked(double x,double y,int key){
        return super.mouseClicked(localX(x),localY(y),key);
    }
    @Override public boolean mouseReleased(double x,double y,int key){
        return super.mouseReleased(localX(x),localY(y),key);
    }
    @Override public boolean mouseDragged(double x,double y,int key,double lx,double ly){
        return super.mouseDragged(localX(x),localY(y),key,lx/scale,ly/scale);
    }
    @Override public boolean mouseScrolled(double x,double y,double h,double v){
        if(!help&&!backup&&page!=Page.SHOP&&!secondary&&pending==0&&localX(x)>=8&&localX(x)<204
                &&localY(y)>=56&&localY(y)<198&&v!=0){
            showGroup(Math.floorMod(group+(v>0?-1:1),GROUPS.size()));
            return true;
        }
        return super.mouseScrolled(localX(x),localY(y),h,v);
    }
}
