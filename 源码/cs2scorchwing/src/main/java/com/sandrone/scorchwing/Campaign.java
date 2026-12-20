package com.sandrone.scorchwing;

import java.util.*;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.BossEvent;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;

import static com.sandrone.scorchwing.PortMap.*;

/** One uninterrupted four-act run. Geometry and spawn quotas use the same global wave number. */
final class Campaign extends CampaignTeam {
    enum Step { APPROACH, FIGHT, ALARM, VALVE, CRANE, BREATH, RELAYS, BEACON, BARRAGE, LIFT, STAGING, FINAL }
    private static final String[] ACT={"","雨夜泊位","箱城龙息","罐林火雨","天台终局","天台决战"};
    private static final int[] FIRST={0,1,5,9,14,15};
    static final int HOIST=1, CACHE=2, FLAK=4;
    private final ServerBossEvent bar=new ServerBossEvent(Component.literal("雨夜临港"),
            BossEvent.BossBarColor.BLUE,BossEvent.BossBarOverlay.PROGRESS);
    private final WaveDirector director;
    private final CampaignScene scene;
    private final Signals signals;
    private final Map<UUID,Integer> route=new HashMap<>();
    private final Map<UUID,Vec3> breadcrumbs=new HashMap<>();
    private final Map<UUID,Hold> holds=new HashMap<>();
    private final Map<UUID,Long> ammoWait=new HashMap<>();
    private record Hold(Vec3 station,Vec3 from,int ticks,long last){}
    private ScorchwingEntity boss;
    private final long began;
    private int checkpoint=1,age,quiet,flags,savedFlags,relays,volleys,completed,savedCount;
    private boolean valve,loaded,used,finalBlow,closed;
    int wave=1,cleared;
    Step state=Step.APPROACH;

    Campaign(ServerLevel level,List<ServerPlayer> team,int diff){
        super(level,team,diff);began=now();
        director=new WaveDirector(players,diff);scene=new CampaignScene(level);signals=new Signals(level);
    }
    int bossHealth(){return players*new int[]{3000,3240,3450}[difficulty];}
    boolean onRoof(){return state==Step.FINAL;}
    boolean atRest(){return state==Step.APPROACH||state==Step.STAGING||state==Step.VALVE||state==Step.LIFT;}
    String wallet(ServerPlayer p){
        var s=seat(p);
        return s.balance()+" 分 · 急救针 "+s.packs+" · 个人券 "+(s.ticket?1:0);
    }
    String report(){
        return "act="+WavePlan.act(wave)+" step="+state+" wave="+wave+" cleared="+cleared+
                " checkpoint="+checkpoint+" retries="+retries+" players="+fighters().size()+"/"+players+
                " flags="+flags+" relays="+relays+" age="+age+" completed="+completed+" "+director.report();
    }
    void start(){
        tell("四幕战役 · "+players+" 人 · "+new String[]{"普通","困难","地狱"}[difficulty]+" · 共享重试 "+retries+" 次");
        tell("跟随青色引导点。靠近机关持续潜行。整备时 /rainport kit 买针、ticket 买券，战斗时用 /rainport heal。");
        for(var p:online())deploy(p,SPAWN);
        save(1);setCleared(0);approach(1);
    }
    void rejoin(ServerPlayer p){
        var s=seat(p);
        if(s.out)p.setGameMode(GameType.SPECTATOR);
        else p.setGameMode(GameType.ADVENTURE);
        move(p,s.down?s.fallen:regroup());
        p.sendSystemMessage(Component.literal("已恢复战役 · "+ACT[checkpoint]+" · "+wallet(p)));
    }
    boolean leave(ServerPlayer p){
        if(!member(p))return false;
        seat(p).quit=true;bar.removePlayer(p);restoreMode(p);
        if(seats.values().stream().allMatch(s->s.quit))close("队员已全部退出");
        return true;
    }
    private Vec3 regroup(){
        if(onRoof())return ENTRY;
        if(state==Step.STAGING)return PLATFORM;
        if(state==Step.APPROACH)return wave==FIRST[checkpoint]?PortMap.checkpoint(checkpoint):PortMap.wave(wave-1);
        if(state==Step.LIFT)return PLAZA;
        if(state==Step.BREATH)return refuge(CRANE);
        return PortMap.wave(wave);
    }
    private void save(int index){
        checkpoint=index;savedFlags=flags;savedCount=completed;
        seats.values().forEach(Seat::save);
    }
    private void setCleared(int n){
        cleared=n;gates(level,n);
    }
    private void change(Step next){
        state=next;age=0;holds.clear();route.clear();
    }
    private void approach(int n){
        wave=n;change(Step.APPROACH);
        if(n==1||n==5||n==9||n==14)tell("§6第 "+WavePlan.act(n)+" 幕 · "+ACT[WavePlan.act(n)]+" §f全员前往青色信标");
    }
    private void begin(){
        director.start(wave);change(Step.FIGHT);
        tell("第 "+wave+"/15 波 · "+director.total()+" 名"+switch(wave){
            case 4 -> " · 防守并完成液压阀，橙衣敌人死后会爆炸！";
            case 6 -> " · 射盾卫腿部，警惕侧翼扑击";
            case 10 -> " · 激光引导时躲到实体掩体后";
            case 11 -> " · 射击牵引者的机械臂解救队友";
            case 14 -> " · 西侧可选防空炮，东侧补弹";
            default -> "";
        });
    }
    private void clean(){
        director.clear();scene.clear();PortHazards.clear(level);
        if(boss!=null){boss.discard();boss=null;}
        holds.clear();breadcrumbs.clear();route.clear();ammoWait.clear();
    }
    void close(String why){
        if(closed)return;
        closed=true;clean();gates(level,-1);bar.removeAllPlayers();
        tell(why+" · "+completed+" 名 · "+(now()-began)/20+" 秒 · 重试已用 "+(2-difficulty-retries)+" 次 · "+bonuses());
        for(var p:online()){
            var s=seat(p);
            p.sendSystemMessage(Component.literal(wallet(p)+" · 救援 "+s.rescues+" · 倒地 "+s.downs));
            restoreMode(p);
        }
        Rainport.end(level);
    }
    private void retry(){
        if(retries<=0){close("团灭，重试额度用尽");return;}
        retries--;clean();flags=savedFlags;completed=savedCount;used=loaded=valve=finalBlow=false;relays=volleys=0;
        seats.values().forEach(s->{s.restore();s.out=s.down=false;s.hold=0;s.helping=null;});
        wave=FIRST[checkpoint];setCleared(checkpoint==5?16:wave-1);
        for(var p:online())deploy(p,PortMap.checkpoint(checkpoint));
        tell("重整于"+ACT[checkpoint]+" · 共享重试剩余 "+retries+" 次");
        if(checkpoint==5)change(Step.STAGING);else approach(wave);
    }
    private void afterWave(){
        reward(wave,director.credits());completed+=director.total();
        PortHazards.clear(level);
        tell("第 "+wave+" 波清空 · 已消灭 "+completed+" 名");
        if(wave==7){
            change(Step.CRANE);tell("集合启动龙门吊 · 可先去南侧保全吊机辅助设备");return;
        }
        if(wave==10){
            change(Step.RELAYS);tell("导弹追猎 · 启动两处诱导设备。可选摧毁南侧导弹补给。");return;
        }
        setCleared(wave);
        if(wave==15){change(Step.LIFT);tell("全员前往货运电梯，任一人潜行 1 秒登顶。");return;}
        if(wave==2||wave==6||wave==11||wave==14){
            change(Step.ALARM);signals.sound(PortMap.wave(wave),SoundEvents.BELL_BLOCK,1.1f);return;
        }
        if(wave==3){change(Step.VALVE);tell("到阀门前持续潜行 1.5 秒，将触发防守波。");return;}
        if(wave==4||wave==8||wave==13){
            save(WavePlan.act(wave)+1);
            for(var p:online()){
                if(!active(p))move(p,PortMap.wave(wave));
                revive(p,p.getMaxHealth());CampaignSupplies.refill(p,true);
            }
            for(var s:seats.values()){s.out=false;s.down=false;}
        }
        approach(wave+1);
    }
    private void elevator(){
        setCleared(16);change(Step.STAGING);breadcrumbs.clear();
        for(var p:online()){
            var s=seat(p);move(p,PLATFORM);
            if(s.down)s.fallen=PLATFORM;
            else revive(p,p.getMaxHealth());
            CampaignSupplies.refill(p,true);
        }
        for(var s:seats.values()){s.out=false;if(s.down)s.fallen=PLATFORM;}
        save(5);
        tell("天台整备 · "+bonuses()+" · 全员起身后从南闸进入停机坪。");
    }
    private String bonuses(){
        return "吊机"+((flags&HOIST)!=0?"✓":"—")+" 断供"+((flags&CACHE)!=0?"✓":"—")+" 防空炮"+((flags&FLAK)!=0?"✓":"—");
    }
    private void launch(){
        if(!snapshot){save(5);snapshot=true;}
        change(Step.FINAL);director.beginBoss();scene.clear();bar.removeAllPlayers();
        for(var p:fighters()){revive(p,p.getMaxHealth());CampaignSupplies.refill(p,true);}
        boss=ScorchwingMod.TYPE.get().create(level);
        if(boss==null){close("无法创建灼翼");return;}
        boss.encounter.start(level);
        if(!level.addFreshEntity(boss)){close("灼翼入场失败");return;}
        if((flags&FLAK)!=0){pin();tell("防空炮击落灼翼 · 趁机攻击！");}
        if((flags&HOIST)!=0)tell("可使用一次 /rainport support 牵制灼翼。");
    }
    private boolean snapshot;
    private void pin(){
        boss.encounter.attacks.cancel();
        boss.place(Arena.CENTER,new Vec3(0,0,1));
        boss.encounter.enter("stun","stun",80,false);
        signals.sound(Arena.CENTER,SoundEvents.ANVIL_LAND,.85f);
    }
    boolean support(ServerPlayer p){
        if(!onRoof()||!active(p)||used||(flags&HOIST)==0||boss==null
                ||!Set.of("recover","orbit","charge","breath","dive").contains(boss.encounter.label()))return false;
        used=true;pin();tell("吊机牵制 4 秒 · 全队集火");return true;
    }
    boolean divertSalvo(){return (flags&CACHE)!=0 && ++volleys%2==0;}
    void defeated(ScorchwingEntity entity){if(entity==boss)finalBlow=true;}
    private void finale(List<ServerPlayer> alive){
        if(finalBlow){close(flags==7?"§6港区守护者 · 全部支援完成，灼翼已击败":"§a战役胜利 · 灼翼已击败");return;}
        if(boss==null||boss.isRemoved()){retry();return;}
        var fight=boss.encounter;
        boolean allowed=!fight.protectedNow() && (fight.phase!=2 || fight.attacks.volleys>0)
                && !Set.of("phase","blackflash","rush","salvo","execute","crash","death","stun","charge","overheat").contains(fight.label());
        director.boss(level,alive,fight.phase,(double)boss.remaining()/boss.capacity(),allowed);
    }
    Vec3 goal(ServerPlayer p){
        return switch(state){
            case APPROACH -> {
                List<Vec3> path=PortMap.approach(wave);
                yield path.get(Math.min(route.getOrDefault(p.getUUID(),0),path.size()-1));
            }
            case VALVE -> VALVE;
            case CRANE -> CRANE;
            case BREATH -> refuge(p.position());
            case RELAYS -> relays==1?RELAY_B:relays==2?RELAY_A:
                    p.distanceToSqr(RELAY_A)<p.distanceToSqr(RELAY_B)?RELAY_A:RELAY_B;
            case BEACON -> BEACON;
            case BARRAGE -> RELAY_A;
            case LIFT -> LIFT;
            case STAGING -> ENTRY;
            case FINAL -> ROOF;
            default -> wave==4&&!valve?VALVE:PortMap.wave(wave);
        };
    }
    private boolean hold(ServerPlayer p,Vec3 point,int ticks,String title,boolean interrupt){
        UUID id=p.getUUID();
        if(!p.isShiftKeyDown()||seat(p).helping!=null||p.distanceToSqr(point)>6.25||interrupt&&p.hurtTime>0){
            var old=holds.get(id);if(old!=null&&old.station.equals(point))holds.remove(id);
            return false;
        }
        var old=holds.get(id);
        boolean continuous=old!=null && old.station.equals(point) && old.last==now()-1 && p.distanceToSqr(old.from)<=.16;
        int count=continuous?old.ticks+1:1;
        if(count>=ticks){
            holds.remove(id);signals.sound(point,SoundEvents.LEVER_CLICK,1.1f);return true;
        }
        holds.put(id,new Hold(point,continuous?old.from:p.position(),count,now()));
        if(count%3==1)hint(p,"§e"+title+"  "+count*100/ticks+"%");
        return false;
    }
    private void optional(ServerPlayer p){
        if((state==Step.CRANE||wave==7&&state==Step.FIGHT)&&(flags&HOIST)==0){
            if(hold(p,AUX,40,"保全吊机",false)){flags|=HOIST;tell("保全成功，终战可手动牵制一次。");}
        }
        if((state==Step.RELAYS||state==Step.BEACON||wave==10&&state==Step.FIGHT)&&(flags&CACHE)==0){
            if(hold(p,SUPPLY,40,"破坏导弹补给",false)){flags|=CACHE;tell("补给已摧毁，终战每两次齐射减少一次。");}
        }
        if(wave>=14&&checkpoint==4){
            if((flags&FLAK)==0&&hold(p,AA,30,loaded?"启动防空炮":"装填防空炮",false)){
                if(loaded){flags|=FLAK;tell("防空炮就绪，登顶后自动击落灼翼一次。");}
                else {loaded=true;tell("已装填，继续潜行启动防空炮。");}
            }
        }
        Vec3 box=onRoof()?ROOF_AMMO:checkpoint==4?AMMO:null;
        if(box!=null && now()>=ammoWait.getOrDefault(p.getUUID(),0L) && hold(p,box,40,"补充弹药",true)){
            ammoWait.put(p.getUUID(),now()+20);CampaignSupplies.refill(p,false);hint(p,"§a已补充弹药");
        }
    }
    private boolean together(List<ServerPlayer> team,Vec3 p,double r){
        return !team.isEmpty()&&team.stream().allMatch(s->s.distanceToSqr(p)<=r*r);
    }
    private void approachTick(List<ServerPlayer> team){
        var path=PortMap.approach(wave);
        for(var p:team){
            int i=route.getOrDefault(p.getUUID(),0);
            for(int j=path.size()-2;j>=i;j--){
                if(p.distanceToSqr(path.get(j))<36){route.put(p.getUUID(),j+1);break;}
            }
        }
        if(together(team,PortMap.wave(wave),6))begin();
    }
    private void valveTick(List<ServerPlayer> team){
        for(var p:team){
            if(!p.isShiftKeyDown()||p.distanceToSqr(VALVE)>6.25||seat(p).helping!=null)continue;
            if(state==Step.VALVE){wave=4;begin();}
            if(hold(p,VALVE,30,"液压阀",false)){valve=true;tell("液压阀开启，消灭剩余敌人。");return;}
        }
    }
    private void scripted(List<ServerPlayer> team){
        switch(state){
            case CRANE -> {
                if(together(team,CRANE,28))for(var p:team)if(hold(p,CRANE,30,"移动集装箱",false)){
                    change(Step.BREATH);tell("§c灼翼来袭 · 7 秒后喷火，立即躲进青色避难龛。");return;
                }
            }
            case BREATH -> {
                scene.breath(age,team);
                if(age>=320){scene.clear();setCleared(7);approach(8);}
            }
            case RELAYS, BEACON -> {
                scene.hunt(age,team);
                for(var p:team){
                    if(state==Step.RELAYS){
                        if((relays&1)==0&&hold(p,RELAY_A,20,"北侧诱导器",false))relays|=1;
                        if((relays&2)==0&&hold(p,RELAY_B,20,"南侧诱导器",false))relays|=2;
                        if(relays==3){state=Step.BEACON;tell("诱导就绪，前往西侧信标。");return;}
                    }else if(hold(p,BEACON,16,"启动信标",false)){
                        scene.clear();change(Step.BARRAGE);tell("§c破障弹锁定 · 4 秒内离开 9 格红圈！");return;
                    }
                }
            }
            case BARRAGE -> {
                scene.barrage(age,team);
                if(age>=80){setCleared(10);approach(11);}
            }
            case LIFT -> {
                if(together(team,LIFT,4))for(var p:team)if(hold(p,LIFT,20,"货运电梯",false)){elevator();return;}
            }
            case STAGING -> {if(team.size()==online().size()&&together(team,ENTRY,5))launch();}
            default -> throw new IllegalStateException(state.name());
        }
    }
    private String objective(){
        return switch(state){
            case APPROACH -> "前往"+new String[]{"","泊位入口","主堆场","","阀门","箱巷前哨","龙门吊","","吊装区","一号仓","油罐区","二号仓","","槽车区","调度广场",""}[wave];
            case FIGHT -> wave==4&&!valve?"潜行开启液压阀":"清剿 "+director.kills()+"/"+director.total()+" · 已入场 "+director.spawned();
            case ALARM -> "下一波 "+Math.max(0,(99-age)/20)+" 秒";
            case VALVE -> "液压阀 · 潜行 1.5 秒";
            case CRANE -> "集合操作吊机 · 潜行 1.5 秒";
            case BREATH -> age<140?"龙息倒计时 "+(159-age)/20+" 秒 · 前往青色避难龛":"龙息扫场 · 留在避难龛";
            case RELAYS -> "启动南北诱导装置 "+Integer.bitCount(relays)+"/2";
            case BEACON -> "诱导破障 · 潜行启动信标";
            case BARRAGE -> "离开半径 9 格红圈！"+(99-age)/20+" 秒";
            case LIFT -> "集合登梯 · 潜行 1 秒";
            case STAGING -> "全员起身 · 前往南闸";
            case FINAL -> "灼翼终战";
        };
    }
    private void guide(List<ServerPlayer> team){
        if(onRoof())return;
        Vec3 end=switch(state){
            case LIFT -> LIFT;case STAGING -> ENTRY;case CRANE -> CRANE;
            default -> PortMap.wave(wave);
        };
        boolean gathering=state==Step.LIFT||state==Step.STAGING||state==Step.APPROACH||state==Step.CRANE;
        int arrived=(int)team.stream().filter(p->p.distanceToSqr(end)<=switch(state){
            case LIFT -> 16;case STAGING -> 25;case CRANE -> 784;default -> 36;
        }).count();
        String ready=gathering?" · 集合 "+arrived+"/"+team.size():"";
        bar.setName(Component.literal(ACT[checkpoint]+" · "+wave+"/15 · "+objective()+ready+" · 重试 "+retries));
        bar.setProgress(Math.clamp((state==Step.FIGHT?wave-1+director.kills()/(float)Math.max(1,director.total()):cleared)/15f,0,1));
        for(var p:new ArrayList<>(bar.getPlayers()))if(!member(p)||!online().contains(p))bar.removePlayer(p);
        for(var p:online())bar.addPlayer(p);
        if(state==Step.FIGHT && (wave!=4||valve)){
            if(checkpoint!=4)return;
        }
        if(state==Step.ALARM)return;
        for(var p:team){
            Vec3 g=goal(p);
            Vec3 diff=g.subtract(p.position());
            if(holds.containsKey(p.getUUID())||seat(p).helping!=null)continue;
            if(state==Step.FIGHT&&wave>=14){hint(p,"§6西侧 208 152 防空炮 · 东侧 267 139 弹药");continue;}
            if(state==Step.BREATH && PortMap.shelter(p.position())){hint(p,"§a已进入避难龛");continue;}
            double d=diff.horizontalDistance();
            Vec3 line=Arena.planar(diff);
            Vec3 from=p.position().add(0,.28,0);
            for(int n=1;n<=Math.min(9,d);n+=2)signals.point(from.add(line.scale(n)),Signals.CYAN);
            if(d<31)signals.ring(g.add(0,.18,0),1.4,Signals.CYAN,10,age*.03,false);
            String direction=(diff.z< -1?"北":diff.z>1?"南":"")+(diff.x< -1?"西":diff.x>1?"东":"");
            hint(p,"§b"+direction+" "+(int)Math.ceil(d)+" 格  X"+(int)g.x+" Z"+(int)g.z+"  §f"+
                    (atRest()?wallet(p):"靠近后潜行")+"  §6"+bonuses());
        }
    }
    private void enforce(ServerPlayer p){
        var id=p.getUUID();
        boolean ok=onRoof()?Arena.inside(p.position()):PortMap.allowed(p.position(),cleared);
        if(state==Step.BREATH && (p.getX()<170||p.getX()>=230))ok=false;
        if(!ok){
            var safe=breadcrumbs.get(id);
            if(safe==null||onRoof()&&!Arena.inside(safe)||state==Step.BREATH) safe=regroup();
            move(p,safe);hint(p,"§e该区域尚未开放");
        }else if(p.onGround()&&now()%8==0)breadcrumbs.put(id,p.position());
    }
    void tick(){
        if(closed)return;
        var online=online();
        if(online.isEmpty()){if(++quiet>=1200)close("无人在线，结束战役");return;}
        quiet=0;
        // A safe platform cannot strand an incapacitated player in spectator
        // mode while the gate waits for all seats. No ticket is charged here.
        if(state==Step.STAGING){
            for(var p:online){
                var s=seat(p);
                if(s.out || s.down && (age>=100||s.bleed<=now()+1))revive(p,8);
                else if(s.down){s.bleed++;s.downSince++;}
            }
        }
        if(!partyTick(online)){retry();return;}
        var team=fighters();
        if(team.isEmpty())return;
        age++;
        holds.entrySet().removeIf(e->e.getValue().last<now()-1);
        for(var p:team){enforce(p);optional(p);}
        switch(state){
            case APPROACH -> approachTick(team);
            case VALVE -> valveTick(team);
            case ALARM -> {if(age>=80){wave++;begin();}}
            case FIGHT -> {
                if(wave==1)scene.skim(age);
                if(wave==4&&!valve)valveTick(team);
                director.tick(level,team);
                if(director.done()&&(wave!=4||valve)){scene.clear();afterWave();}
            }
            case FINAL -> finale(team);
            default -> scripted(team);
        }
        if(!closed&&age%10==0)guide(team);
    }
}
