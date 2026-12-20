package com.sandrone.scorchwing.client;

import com.sandrone.scorchwing.PortResult;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.DeathScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** A read-only debrief. Switching tabs and viewing teammates never requests rewards. */
public final class PortResultScreen extends Screen {
    private static final int H=232, MIN_W=312, MAX_W=448;
    private static final int DEEP=0xff09141d, DARK=0xff10212c, PANEL=0xff162d39, HOVER=0xff234352;
    private static final int LINE=0xff315063, INK=0xfff3f8fb, DIM=0xffabc2ce;
    private static final int MINT=0xff63eed6, SEA=0xff1a4447, GOLD=0xffffbd69, WARN=0xffff907d;
    private static final String[] TABS={"战役总览","队员贡献","我的纪录"};
    private static final String[] ACTS={"雨夜泊位","箱城龙息","罐林火雨","天台终局"};
    private static final String[] SUPPORT={"保全吊机","切断补给","启动防空炮"};
    private static final String[] METRICS={"有效伤害","有效击杀","精英击杀","特种击杀",
            "灼翼伤害","弱点命中","引撞立柱","解除殉爆","救援","承受伤害","倒地","收入 / 消费"};
    private final PortResult report;
    private int w,page,member;
    private float scale,dx,dy;
    private boolean rebuild;

    private PortResultScreen(PortResult result){
        super(Component.literal("雨夜临港 · 战役结算"));
        report=result;
        member=Math.clamp(result.self(),0,Math.max(0,result.members().size()-1));
    }

    public static void receive(PortResult result){
        var mc=Minecraft.getInstance();
        if(mc.player==null || !mc.player.isAlive() || mc.level==null || mc.getConnection()==null
                || mc.screen instanceof DeathScreen || mc.screen instanceof DisconnectedScreen)return;
        mc.setScreen(new PortResultScreen(result));
    }

    @Override public boolean isPauseScreen(){return false;}

    @Override protected void init(){
        rebuild=false;
        // Keep the regular font at 320x240. On widescreen give long names more room.
        scale=Math.max(.1f,Math.min(2f,Math.min((width-8f)/MIN_W,(height-8f)/H)));
        w=Math.clamp((int)((width-8f)/scale),MIN_W,MAX_W);
        dx=(width-w*scale)/2;dy=(height-H*scale)/2;
        for(int i=0;i<TABS.length;i++){
            int slot=i;
            button(i,3,27,TABS[i],()->page==slot,()->{page=slot;rebuild=true;});
        }
        if(page==1){
            int count=Math.min(4,report.members().size());
            for(int i=0;i<count;i++){
                int slot=i;
                String label=(slot==report.self()?"我 · ":"")+report.members().get(i).name();
                button(i,count,49,label,()->member==slot,()->member=slot);
            }
        }
        control(w-43,4,36,16,"关闭",()->false,this::onClose);
    }

    private int edge(int index,int count){return 7+(w-12)*index/count;}
    private void button(int index,int count,int y,String label,BooleanSupplier selected,Runnable click){
        int left=edge(index,count);
        control(left,y,edge(index+1,count)-left-2,19,label,selected,click);
    }

    private void control(int x,int y,int span,int h,String label,BooleanSupplier selected,Runnable click){
        addRenderableWidget(new Tab(x,y,span,h,label,selected,()->{if(!rebuild)click.run();}));
    }
    private final class Tab extends Button {
        private final BooleanSupplier selected;
        Tab(int x,int y,int span,int h,String label,BooleanSupplier selected,Runnable click){
            super(x,y,span,h,Component.literal(label),b->click.run(),DEFAULT_NARRATION);
            this.selected=selected;
        }
        @Override protected void renderWidget(GuiGraphics g,int mx,int my,float tick){
            boolean on=selected.getAsBoolean(),hot=isHoveredOrFocused();
            box(g,getX(),getY(),getWidth(),getHeight(),hot?HOVER:on?SEA:PANEL);
            if(on||hot)box(g,getX(),getY()+getHeight()-2,getWidth(),2,on?MINT:INK);
            center(g,getMessage().getString(),getX()+3,getY()+(getHeight()-8)/2,getWidth()-6,on?MINT:hot?INK:DIM);
        }
    }

    private static void box(GuiGraphics g,int x,int y,int width,int height,int color){
        g.fill(x,y,x+width,y+height,color);
    }
    private void label(GuiGraphics g,String text,int x,int y,int span,int color){
        int pixels=font.width(text);
        if(pixels<=span){g.drawString(font,text,x,y,color,false);return;}
        float ratio=(float)span/pixels;
        var pose=g.pose();
        pose.pushPose();
        pose.translate(x,y+4*(1-ratio),0);pose.scale(ratio,ratio,1);
        g.drawString(font,text,0,0,color,false);
        pose.popPose();
    }
    private void center(GuiGraphics g,String text,int x,int y,int span,int color){
        label(g,text,x+Math.max(0,(span-font.width(text))/2),y,span,color);
    }
    private void right(GuiGraphics g,String text,int end,int y,int span,int color){
        label(g,text,end-Math.min(span,font.width(text)),y,span,color);
    }
    private static String time(int seconds){
        if(seconds<=0)return "—";
        return String.format(Locale.ROOT,"%02d:%02d",seconds/60,seconds%60);
    }
    private static int at(List<Integer> values,int index){
        return index<values.size()?values.get(index):0;
    }

    private void frame(GuiGraphics g){
        box(g,0,0,w,H,LINE);box(g,1,1,w-2,H-2,DEEP);
        box(g,1,1,w-2,22,DARK);box(g,1,1,3,22,MINT);
        PortPictograms.icon(g,"logo",9,5,MINT);
        label(g,"雨夜临港",28,8,40,INK);
        label(g,"/",72,8,7,DIM);
        label(g,report.result(),82,8,Math.min(112,w-214),report.result().contains("胜利")?MINT:WARN);
        if(w>=412)label(g,"ROUTE LOG  /  V0.9.1",198,8,w-330,DIM);
        right(g,report.difficulty()+" · "+report.party()+" 人",w-51,8,76,GOLD);
        box(g,7,211,w-14,1,LINE);
        String note=switch(page){
            case 0 -> "总用时含重试，灼翼用时计入第四幕";
            case 1 -> "倒地按全程统计，失败段不重复计功";
            default -> "挑战按难度分别记录，可在不同场次达成";
        };
        label(g,note,9,218,w-80,DIM);
        right(g,"Esc 关闭",w-9,218,57,INK);
    }

    private void overview(GuiGraphics g){
        int badge=w/5;
        box(g,7,50,badge,47,PANEL);
        int accent=report.grade().startsWith("S")?GOLD:MINT;
        box(g,7,50,2,47,accent);
        var pose=g.pose();
        pose.pushPose();pose.translate(7+badge/2f,57,0);pose.scale(2.25f,2.25f,1);
        g.drawString(font,report.grade(),-font.width(report.grade())/2,0,accent,false);
        pose.popPose();
        center(g,report.grade().equals("—")?"不计分":report.score()+" 分",10,83,badge-6,INK);
        int start=badge+11,span=w-7-start;
        box(g,start,50,span,47,DARK);
        int cleared=Math.clamp(report.cleared(),0,15);
        String[] values={time(report.totalSeconds()),cleared+" / 15",report.retries()+" 次"};
        String[] titles={"总用时","通过波次","团队重试"};
        for(int i=0;i<3;i++){
            int x=start+span*i/3;
            if(i>0)box(g,x,57,1,22,LINE);
            center(g,titles[i],x+3,57,span/3-6,DIM);
            center(g,values[i],x+3,71,span/3-6,INK);
        }
        for(int i=0;i<15;i++){
            int x=start+6+(span-10)*i/15;
            box(g,x,87,start+6+(span-10)*(i+1)/15-x-2,4,i<cleared?MINT:LINE);
        }

        int left=edge(1,2)-9,right=edge(1,2);
        box(g,7,101,left,82,DARK);box(g,right,101,w-right-7,82,DARK);
        label(g,"分幕用时",13,107,left-12,MINT);
        label(g,"灼翼决战",right+6,107,w-right-13,GOLD);
        int peak=report.actSeconds().stream().mapToInt(Integer::intValue).max().orElse(0);
        for(int i=0;i<4;i++){
            int y=124+15*i;
            int seconds=at(report.actSeconds(),i);
            label(g,ACTS[i],13,y,41,DIM);
            int track=left-98;
            box(g,58,y+2,track,4,LINE);
            if(seconds>0)box(g,58,y+2,Math.max(1,Math.round(track*(seconds/(float)peak))),4,MINT);
            right(g,time(seconds),left+1,y,40,INK);
            label(g,i==3?"终战合计":"阶段 "+(i+1),right+6,y,60,i==3?GOLD:DIM);
            right(g,time(i==3?report.bossSeconds():at(report.phaseSeconds(),i)),w-14,y,52,INK);
        }
        for(int i=0;i<3;i++){
            boolean done=(report.flags()&(1<<i))!=0;
            int x=edge(i,3),spanX=edge(i+1,3)-x-2;
            box(g,x,187,spanX,20,done?SEA:PANEL);
            center(g,SUPPORT[i]+(done?" · 完成":" · 未完成"),x+3,193,spanX-6,done?MINT:DIM);
        }
    }

    private void personal(GuiGraphics g){
        if(report.members().isEmpty()){center(g,"本局没有队员记录",7,116,w-14,DIM);return;}
        var m=report.members().get(member);
        label(g,m.name()+" · "+m.state(),10,74,w/2-13,INK);
        right(g,"常用武器   "+m.weapon(),w-10,74,w/2-13,MINT);
        String[] values={""+m.damage(),""+m.kills(),""+m.elites(),""+m.special(),""+m.bossDamage(),
                ""+m.weakHits(),""+m.lures(),""+m.disarms(),""+m.rescues(),""+m.taken(),""+m.downs(),
                m.income()+" / "+m.spent()};
        for(int i=0;i<METRICS.length;i++){
            int col=i%4, x=edge(col,4), y=88+27*(i/4), span=edge(col+1,4)-x-2;
            box(g,x,y,span,25,i<4?PANEL:DARK);
            center(g,METRICS[i],x+3,y+3,span-6,DIM);
            center(g,values[i],x+3,y+14,span-6,i==11?GOLD:INK);
        }
        if(m.honors().isEmpty()){center(g,"本局未获荣誉",7,184,w-14,DIM);return;}
        int count=Math.min(m.honors().size(),7);
        for(int i=0;i<count;i++){
            int col=i%4,cols=i<4?Math.min(count,4):count-4;
            int x=edge(col,cols),span=edge(col+1,cols)-x-2,y=172+18*(i/4);
            box(g,x,y,span,16,SEA);
            PortPictograms.star(g,x+4,y+4,GOLD);
            center(g,m.honors().get(i),x+13,y+4,span-16,GOLD);
        }
    }

    private void records(GuiGraphics g){
        if(report.records().isEmpty()){center(g,"还没有通关纪录",7,116,w-14,DIM);return;}
        for(int i=0;i<Math.min(report.records().size(),3);i++){
            var best=report.records().get(i);
            int y=51+54*i;
            boolean cleared=best.wins()>0;
            box(g,7,y,w-14,48,DARK);
            box(g,7,y,3,48,cleared?MINT:LINE);
            label(g,best.difficulty(),16,y+7,41,INK);
            label(g,cleared?"通关 "+best.wins()+" 次":"尚未通关",60,y+7,67,DIM);
            if(cleared){
                label(g,"最快 "+time(best.seconds()),134,y+7,w-232,MINT);
                right(g,"最高评价 "+best.grade(),w-15,y+7,75,GOLD);
            }
            challenge(g,0,y+24,"全程无倒地",best.noDown());
            challenge(g,1,y+24,"未用复活券",best.noTicket());
            challenge(g,2,y+24,"未用重试",best.noRetry());
        }
    }
    private void challenge(GuiGraphics g,int index,int y,String title,boolean achieved){
        int start=14+(w-26)*index/3,span=(w-26)/3-2;
        box(g,start,y,span,18,achieved?SEA:PANEL);
        PortPictograms.star(g,start+5,y+5,achieved?GOLD:LINE);
        center(g,title,start+14,y+5,span-17,achieved?GOLD:DIM);
    }

    @Override public void renderBackground(GuiGraphics g,int mx,int my,float tick){}
    @Override public void render(GuiGraphics g,int mx,int my,float tick){
        if(rebuild)rebuildWidgets();
        box(g,0,0,width,height,0xa5071018);
        var pose=g.pose();
        pose.pushPose();pose.translate(dx,dy,0);pose.scale(scale,scale,1);
        try{
            frame(g);
            switch(page){
                case 0 -> overview(g);
                case 1 -> personal(g);
                case 2 -> records(g);
            }
            super.render(g,(int)Math.floor(localX(mx)),(int)Math.floor(localY(my)),tick);
        }finally{pose.popPose();}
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
}
