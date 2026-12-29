package com.sandrone.scorchwing;

import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import com.sandrone.scorchwing.CampaignTeam.Receipt;
import com.sandrone.scorchwing.CampaignTeam.Seat;
import com.sandrone.scorchwing.ShopView.Offer;

/** All order paths, including chat shortcuts, use the same server-side quote and commit. */
final class CampaignExchange {
    private final Campaign c;
    private final Map<UUID,Long> sessions=new HashMap<>();
    private final Map<UUID,Deque<Undo>> receipts=new HashMap<>();
    private final Map<Integer,List<ShopView.Gun>> cards=new HashMap<>();
    private static final AtomicLong NEXT=new AtomicLong();
    private record Undo(Receipt before,Receipt after,String title,int paid){}
    CampaignExchange(Campaign campaign){c=campaign;}
    private boolean opening(){return c.state==Campaign.Step.LOADOUT;}
    private boolean rooftop(){return c.state==Campaign.Step.STAGING;}
    boolean inStore(ServerPlayer p){
        var point=c.terminal();
        return point!=null && c.active(p) && p.distanceToSqr(point)<=36 && c.seat(p).ready
                && (point!=c.map.SHOP1||p.getX()>=56+c.map.dx)
                && (point!=c.map.SHOP2||p.getX()>=231+c.map.dx)
                && (point!=c.map.SHOP3||p.getX()<198+c.map.dx)
                // Check the exposed top of the recessed lamp on open, request and session tick.
                && c.level.clip(new ClipContext(p.getEyePosition(),point.add(0,.025,0),
                    ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p)).getType()==HitResult.Type.MISS;
    }
    private boolean canChoose(ServerPlayer p){
        return opening() && c.active(p) && !c.seat(p).ready;
    }
    boolean browsing(ServerPlayer p){return sessions.containsKey(p.getUUID());}
    void seal(ServerPlayer p){
        var id=p.getUUID();receipts.remove(id);
        if(sessions.remove(id)!=null)ShopWire.show(p,new ShopView(0,"close","","","",
            0,0,0,0,0,0,false,false,false,false,false,0,0,0,"",List.of(),List.of(),List.of()));
    }
    void sealAll(){
        for(var p:c.online())seal(p);
        receipts.clear();sessions.clear();cards.clear();
    }
    void tick(){
        for(var p:c.online()){
            var id=p.getUUID();
            if(!inStore(p)&&!canChoose(p)){
                if(browsing(p)||receipts.containsKey(id))seal(p);
            }
        }
    }
    private List<ShopView.Gun> catalog(ServerPlayer p,int tier){
        return cards.computeIfAbsent(tier,t->PortCatalog.ALL.stream().map(e->{
            try{
                var gun=PortGuns.info(p,e.id(),t);
                return new ShopView.Gun(e.id(),e.name(),e.category(),e.role(),PortCatalog.caliber(gun.caliber()),
                    gun.magazine(),gun.reserve(),e.stars(),e.target(),e.tip(),true);
            }catch(IllegalStateException missing){
                com.mojang.logging.LogUtils.getLogger().warn("Rainport weapon {} unavailable",e.id(),missing);
                return new ShopView.Gun(e.id(),e.name(),e.category(),e.role(),"—",0,0,e.stars(),e.target(),"该武器暂不可用，请选其他武器。",false);
            }
        }).toList());
    }
    boolean open(ServerPlayer p){
        if(!canChoose(p)&&!inStore(p))return false;
        if(!PortKit.clearHands(p))return false;
        if(sessions.isEmpty())cards.clear();
        send(p,opening()?"select":"shop","");
        return true;
    }
    private void send(ServerPlayer p,String page,String msg){
        var s=c.seat(p);
        var guns=catalog(p,s.ammo);
        boolean passive=page.equals("update")&&msg.isBlank();
        long token=passive && browsing(p)?sessions.get(p.getUUID()):NEXT.incrementAndGet();
        sessions.put(p.getUUID(),token);
        var mates=c.online().stream().map(q->new ShopView.Mate(q.getScoreboardName(),PortCatalog.name(c.seat(q).primary))).toList();
        var offers=opening()?List.<Offer>of():PortPrices.IDS.stream().map(id->quote(p,id)).toList();
        ShopWire.show(p,new ShopView(token,page,msg,s.primary,s.secondary,s.balance(),s.attack,s.armor,
                s.ammo,s.packs,s.grenades,s.ticket,rooftop(),rooftop()&&!s.freeUsed,inStore(p),
                guns.stream().anyMatch(g->!g.available()),c.wave,s.balance()+s.spent,s.spent,
                c.bonuses(),guns,mates,offers));
    }
    private void broadcast(ServerPlayer changed){
        for(var q:c.online())if(q!=changed&&browsing(q)&&(inStore(q)||canChoose(q)))send(q,"update","");
    }
    void request(ServerPlayer p,long token,String action,String a,String b){
        if(!sessions.remove(p.getUUID(),token))return;
        if(action.equals("cancel"))return;
        sessions.put(p.getUUID(),token);
        transact(p,action,a,b,true);
    }
    private Undo previous(ServerPlayer p){
        var stack=receipts.get(p.getUUID());
        if(stack==null||stack.isEmpty())return null;
        var undo=stack.getFirst();
        if(!PortKit.clearHands(p)||!undo.after.matches(c.seat(p).capture(PortKit.Bag.read(p)))){
            receipts.remove(p.getUUID());return null;
        }
        return undo;
    }
    private static Offer offer(Seat s,String key,String title,String current,String next,int price,String unavailable){
        String reason=!unavailable.isEmpty()?unavailable:s.balance()<price?"积分不足，还差 "+(price-s.balance()):"";
        return new Offer(key,title,current,next,price,reason.isEmpty(),reason);
    }
    private Offer quote(ServerPlayer p,String id){
        var s=c.seat(p);
        boolean training=s.primary.equals("bow");
        String noGun=training?"训练弓不支持枪械服务":"";
        String max="已达上限";
        return switch(id){
            case "attack" -> offer(s,id,"枪械强化","+"+s.attack*5+"%","+"+Math.min(4,s.attack+1)*5+"%",
                s.attack==4?0:PortPrices.cost(id,s.attack,false),s.attack==4?max:noGun);
            case "armor" -> offer(s,id,"护甲强化",PortPrices.ARMOR[s.armor],PortPrices.ARMOR[Math.min(4,s.armor+1)],
                s.armor==4?0:PortPrices.cost(id,s.armor,false),s.armor==4?max:"");
            case "ammo" -> offer(s,id,"弹药盒",PortPrices.BOX[s.ammo],PortPrices.BOX[Math.min(2,s.ammo+1)],
                s.ammo==2?0:PortPrices.cost(id,s.ammo,false),s.ammo==2?max:noGun);
            case "swap" -> offer(s,id,"换主武器",PortCatalog.name(s.primary),"选择新枪",
                PortPrices.cost(id,0,rooftop()&&!s.freeUsed),noGun);
            case "kit" -> offer(s,id,"急救针",s.packs+" / 2","恢复 8 HP",PortPrices.cost(id,0,false),s.packs>=2?max:"");
            case "grenade" -> offer(s,id,"破片手雷",s.grenades+" / 3","半径 5 格",PortPrices.cost(id,0,false),s.grenades>=3?max:"");
            case "ticket" -> offer(s,id,"个人复活券",s.ticket?"持有 1 张":"未持有","半血复活",PortPrices.cost(id,0,false),s.ticket?max:"");
            case "refill" -> offer(s,id,"免费维护","补充弹药","修复护甲",0,"");
            case "undo" -> {
                var last=previous(p);
                yield offer(s,id,"撤销上笔",last==null?"无记录":last.title,last==null?"—":last.paid==0?"恢复权益":"退回积分",
                    last==null?0:-last.paid,last==null?"本次整备没有可撤销的订单":"");
            }
            default -> throw new IllegalStateException("未知商品");
        };
    }
    boolean transact(ServerPlayer p,String action,String a,String b){
        return transact(p,action,a,b,false);
    }
    private boolean transact(ServerPlayer p,String action,String a,String b,boolean fromScreen){
        if(!c.member(p))return false;
        boolean select=action.equals("select")||action.equals("fallback");
        String message;
        boolean ok=false;
        try{
            if(select?!canChoose(p):!inStore(p))throw new IllegalStateException("请在整备时靠近已开启终端，确保与海晶灯之间无遮挡。");
            if(!PortKit.clearHands(p))throw new IllegalStateException("请先停止使用物品、放下鼠标物品并清空合成栏。");
            if(select)message=choose(p,a,b,action.equals("fallback"));
            else if(action.equals("buy")&&a.equals("undo"))message=undo(p);
            else if(action.equals("swap"))message=purchase(p,"swap",a);
            else if(action.equals("buy")&&!a.equals("swap"))message=purchase(p,a,"");
            else throw new IllegalStateException("无效操作");
            c.seat(p).busyUntil=c.now()+20;
            ok=true;
        }catch(IllegalStateException invalid){
            message=invalid.getMessage()==null?"操作失败，未扣分":invalid.getMessage();
        }
        boolean open=inStore(p)||canChoose(p);
        boolean receipt=fromScreen && open && browsing(p);
        if(!receipt)p.sendSystemMessage(Component.literal((ok?"§a":"§e")+message+"  §7"+c.wallet(p)));
        if(!open)seal(p);
        else if(browsing(p))send(p,ok&&action.equals("swap")?"shop":"update",receipt?message:"");
        if(ok&&(select||action.equals("swap")||a.equals("undo")))broadcast(p);
        return ok;
    }
    private String choose(ServerPlayer p,String a,String b,boolean bow){
        if(bow){
            if(catalog(p,0).stream().allMatch(ShopView.Gun::available))throw new IllegalStateException("请从完整枪池选择主副武器。");
            a="bow";b="";
        }else if(!PortCatalog.keys(false).contains(a)||!PortCatalog.keys(true).contains(b)){
            throw new IllegalStateException("请分别选择一把主武器和一把副武器。");
        }
        var backup=PortKit.Bag.read(p);
        try{PortKit.initial(p,a,b);}
        catch(RuntimeException error){backup.apply(p);throw issue(error);}
        var s=c.seat(p);s.primary=a;s.secondary=b;s.ready=true;
        return "已确认 "+PortCatalog.name(a)+(bow?"":" + "+PortCatalog.name(b));
    }
    private String purchase(ServerPlayer p,String id,String gun){
        var s=c.seat(p);
        var q=quote(p,id);
        if(!q.enabled())throw new IllegalStateException(q.reason());
        if("swap".equals(id)&&(!PortCatalog.keys(false).contains(gun)||s.primary.equals(gun)))
            throw new IllegalStateException("请选择另一把主武器。");
        var before=s.capture(PortKit.Bag.read(p));
        try{
            switch(id){
                case "swap" -> {
                    PortKit.swap(p,gun,s.secondary,s.ammo,true);s.primary=gun;
                    if(q.cost()==0)s.freeUsed=true;
                }
                case "attack" -> s.attack++;
                case "armor" -> PortKit.replaceArmor(p,++s.armor);
                case "ammo" -> PortKit.swap(p,s.primary,s.secondary,++s.ammo,false);
                case "refill" -> PortKit.service(p,s.armor);
                case "kit","grenade","ticket" -> {
                    if(id.equals("kit"))s.packs++;else if(id.equals("grenade"))s.grenades++;else s.ticket=true;
                    PortKit.consumables(p,s);
                }
                default -> throw new IllegalStateException("未知商品");
            }
            PortKit.sync(p);
            s.credit-=q.cost();s.spent+=q.cost();
            if(id.equals("refill"))receipts.remove(p.getUUID());
            else{
                var stack=receipts.computeIfAbsent(p.getUUID(),k->new ArrayDeque<>());
                stack.addFirst(new Undo(before,s.capture(PortKit.Bag.read(p)),q.name(),q.cost()));
                if(stack.size()>32)stack.removeLast();
            }
        }catch(RuntimeException error){
            s.restore(before);before.bag().apply(p);throw issue(error);
        }
        c.stats.purchase(p,id.equals("swap")?"swap_"+gun:id,q.cost());
        return q.name()+"成功 · "+(q.cost()==0?"免费":"−"+q.cost()+" 分");
    }
    private String undo(ServerPlayer p){
        var last=previous(p);
        if(last==null)throw new IllegalStateException("没有可完整还原的未使用交易。");
        last.before.bag().apply(p);c.seat(p).restore(last.before);receipts.get(p.getUUID()).removeFirst();
        c.stats.purchase(p,"undo",-last.paid);
        return "已撤销"+last.title+" · 退还 "+last.paid+" 分";
    }
    private static IllegalStateException issue(RuntimeException e){
        com.mojang.logging.LogUtils.getLogger().warn("Rainport delivery rolled back",e);
        return new IllegalStateException("发放失败，已恢复原配装与余额，未扣分。");
    }
}
