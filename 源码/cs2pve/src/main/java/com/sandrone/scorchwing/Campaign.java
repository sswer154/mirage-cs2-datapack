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

/** One uninterrupted four-act run. Geometry and spawn quotas use the same global wave number. */
final class Campaign extends CampaignTeam {
    enum Step { LOADOUT, APPROACH, FIGHT, ALARM, VALVE, CRANE, BREATH, RELAYS, BEACON, BARRAGE, LIFT, STAGING, FINAL }
    final CampaignExchange exchange=new CampaignExchange(this);
    final PortCaches caches=new PortCaches(this);
    final PortFrag fragments=new PortFrag();
    final PortAtmosphere atmosphere=new PortAtmosphere();
    final CampaignVote votes=new CampaignVote(this);
    final CampaignStats stats;
    final PortBalance balance;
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
    private final Map<UUID,Integer> lockedSector=new HashMap<>();
    private final Map<UUID,Integer> warnedSector=new HashMap<>();
    private final Map<UUID,Hold> holds=new HashMap<>();
    private final Map<UUID,Long> ammoWait=new HashMap<>();
    private record Hold(Vec3 station,Vec3 from,int ticks,long last){}
    private ScorchwingEntity boss;
    private long began;
    private int checkpoint=1,age,quiet,flags,savedFlags,relays,volleys,completed,savedCount;
    private boolean valve,loaded,used,finalBlow,closed;
    int wave=1,cleared;
    Step state=Step.APPROACH;

    Campaign(ServerLevel level,List<ServerPlayer> team,int diff,PortBalance balance){
        super(level,team,diff);began=now();
        this.balance=balance;
        stats=new CampaignStats(this,team);
        director=new WaveDirector(players,diff,balance,map);scene=new CampaignScene(level,map);signals=new Signals(level);
    }
    int bossHealth(){return balance.boss(players,difficulty);}
    int bossPhase(){return onRoof()&&boss!=null?boss.encounter.phase:0;}
    boolean busy(ServerPlayer p){
        var s=seat(p);
        return holds.containsKey(p.getUUID())||s.helping!=null||s.healAt!=0
                ||s.busyUntil>now()||s.throwReady>now()||p.hurtTime>0||p.swinging;
    }
    boolean onRoof(){return state==Step.FINAL;}
    Vec3 terminal(){
        if(state==Step.STAGING)return map.SHOP4;
        if(state==Step.VALVE)return map.SHOP1;
        if(state!=Step.APPROACH)return null;
        return switch(wave){
            case 2,5 -> map.SHOP1;
            case 8,9 -> map.SHOP2;
            case 11,13,14 -> map.SHOP3;
            default -> null;
        };
    }
    boolean atRest(){return terminal()!=null;}
    String wallet(ServerPlayer p){
        var s=seat(p);
        return s.balance()+" 分 · 针 "+s.packs+" · 雷 "+s.grenades+" · 券 "+(s.ticket?1:0);
    }
    String report(){
        return "第 "+WavePlan.act(wave)+" 幕 · "+ACT[checkpoint]+" · 第 "+wave+"/15 波 · "+objective()+" · 重试 "+retries+" 次";
    }
    String diagnostics(){
        return "act="+WavePlan.act(wave)+" step="+state+" wave="+wave+" cleared="+cleared+
                " checkpoint="+checkpoint+" retries="+retries+" players="+fighters().size()+"/"+players+
                " flags="+flags+" relays="+relays+" age="+age+" completed="+completed+" "+director.report();
    }
    void start(){
        tell("四幕战役 · "+players+" 人 · "+new String[]{"普通","困难","地狱"}[difficulty]+" · 共享重试 "+retries+" 次");
        if(!balance.standard())tell("§e自定义规则，本局不更新最佳纪录");
        tell("全员确认主副武器后出发。/rainport loadout 重选");
        caches.roll(online().getFirst());
        change(Step.LOADOUT);setCleared(0);
        for(var p:online()){
            PortAtmosphere.cancelHold(p.getUUID());
            deploy(p,map.SPAWN);
            exchange.open(p);
        }
    }
    void disconnected(ServerPlayer p){
        if(!member(p))return;
        if(p.getCamera()!=p)p.setCamera(null);
        p.removeTag(DOWN_TAG);p.removeTag(MEMBER_TAG);applyDownedPose(p,null);
        caches.hide(p);fragments.cancel(p);
        var s=seat(p);
        votes.changed();stopRescue(s);exchange.seal(p);
        s.offline=PortKit.Bag.read(p);
        bar.removePlayer(p);
        if(!s.ready)s.quit=true;
    }
    private void waiting(){
        long ready=online().stream().filter(p->seat(p).ready).count();
        if(ready==online().size()){
            began=now();save(1);atmosphere.startCombat(online());approach(1);return;
        }
        if(age++%20==0)for(var p:online()){
            if(p.distanceToSqr(map.SPAWN)>25)move(p,map.SPAWN);
            hint(p,"§b配装确认 "+ready+"/"+online().size()+" · /rainport loadout");
        }
    }
    void rejoin(ServerPlayer p){
        votes.changed();
        var s=seat(p);
        if(s.offline!=null){s.offline.apply(p);s.offline=null;}
        if(s.out)p.setGameMode(GameType.SPECTATOR);
        else p.setGameMode(GameType.ADVENTURE);
        Vec3 dest=s.down?s.fallen:regroup();
        if(difficulty==2&&!onRoof()&&state!=Step.LOADOUT&&state!=Step.STAGING){
            int minSec=lockedSector.getOrDefault(p.getUUID(),0);
            if(map.sector(dest)<minSec){
                var safe=breadcrumbs.get(p.getUUID());
                dest=safe!=null&&map.sector(safe)>=minSec?safe:map.sectorAnchor(minSec);
            }
        }
        move(p,dest);
        p.addTag(MEMBER_TAG);
        if(s.down&&!s.out){p.addTag(DOWN_TAG);applyDownedPose(p,net.minecraft.world.entity.Pose.SWIMMING);}
        else{p.removeTag(DOWN_TAG);applyDownedPose(p,null);}
        if(state!=Step.LOADOUT)atmosphere.syncPlayer(p);
        if(s.deferredRevive&&!s.down&&!s.out)revive(p,p.getMaxHealth());
        if(s.deferredService)PortKit.service(p,s.armor);
        s.deferredService=s.deferredRevive=false;
        p.sendSystemMessage(Component.literal("已恢复战役 · "+ACT[checkpoint]+" · "+wallet(p)));
    }
    boolean leave(ServerPlayer p){
        if(!member(p))return false;
        if(p.getCamera()!=p)p.setCamera(null);
        p.removeTag(DOWN_TAG);p.removeTag(MEMBER_TAG);applyDownedPose(p,null);
        caches.hide(p);fragments.cancel(p);
        votes.changed();exchange.seal(p);seat(p).quit=true;bar.removePlayer(p);
        lockedSector.remove(p.getUUID());warnedSector.remove(p.getUUID());
        PortAtmosphere.restore(p);
        returnToPort(p);restoreMode(p);
        if(seats.values().stream().allMatch(s->s.quit))close("队员已全部退出");
        return true;
    }
    private Vec3 regroup(){
        if(state==Step.LOADOUT)return map.SPAWN;
        if(onRoof())return map.ENTRY;
        if(state==Step.STAGING)return map.PLATFORM;
        if(state==Step.APPROACH)return wave==FIRST[checkpoint]?map.checkpoint(checkpoint):map.wave(wave-1);
        if(state==Step.LIFT)return map.PLAZA;
        if(state==Step.BREATH)return map.refuge(map.CRANE);
        return map.wave(wave);
    }
    private void cleanBlood() {
        if (level == null) return;
        try {
            Class.forName("com.sandrone.cs2fairplay.RoundBloodDecals")
                    .getMethod("boundary", net.minecraft.server.MinecraftServer.class, String.class, java.util.Collection.class)
                    .invoke(null, level.getServer(), "RAINPORT", online());
        } catch (ClassNotFoundException | NoSuchMethodException ignored) {
            // Optional older fairplay installations do not expose the boundary hook.
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            com.mojang.logging.LogUtils.getLogger().warn("Could not clean RAINPORT decals", failure);
        }
    }

    private void save(int index){
        cleanBlood();
        exchange.sealAll();
        checkpoint=index;savedFlags=flags;savedCount=completed;stats.save();caches.save();
        for(var p:online()){
            var s=seat(p);
            s.checkpoint=s.capture(PortKit.Bag.read(p));
        }
        for(var s:seats.values())if(!s.quit && s.offline!=null){
            s.checkpoint=s.capture(s.offline);
            if(index>1){
                s.deferredService=true;s.deferredRevive=!s.down;
            }
        }
    }
    private void setCleared(int n){
        cleared=n;map.gates(level,n);
    }
    private void change(Step next){
        exchange.sealAll();
        state=next;age=0;holds.clear();route.clear();
        Vec3 at=terminal();
        if(at!=null)tell("§a整备终端已开启 · "+PortMap.xz(at)+" · 右键海晶灯或 /rainport shop");
    }
    private void approach(int n){
        wave=n;change(Step.APPROACH);
        if(n==9 && atmosphere.beginRain(online()))tell("§7海雾压低，港区开始降雨。");
        if(n==1||n==5||n==9||n==14)tell("§6第 "+WavePlan.act(n)+" 幕 · "+ACT[WavePlan.act(n)]+" §f全员前往青色信标");
    }
    private void begin(){
        director.start(wave);change(Step.FIGHT);stats.begin(wave);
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
        votes.reset();exchange.sealAll();caches.clear();fragments.clear();director.clear();scene.clear();PortHazards.clear(level);
        if(boss!=null){boss.discard();boss=null;}
        holds.clear();breadcrumbs.clear();route.clear();ammoWait.clear();
        lockedSector.clear();warnedSector.clear();
    }
    void close(String why){finish("abort",why);}
    private void finish(String outcome,String why){
        if(closed)return;
        closed=true;
        var team=online();
        cleanBlood();
        clean();map.gates(level,-1);bar.removeAllPlayers();
        tell(why+" · "+completed+" 名 · "+(now()-began)/20+" 秒 · 重试已用 "+(2-difficulty-retries)+" 次 · "+bonuses());
        if("win".equals(outcome))PortAtmosphere.holdSunrise(level,team,atmosphere.sunriseStart(level));
        else for(var p:team)PortAtmosphere.restore(p);
        Rainport.end(level);
        // Normal portals are blocked, but a forced cross-dimension respawn can still
        // leave a connected player outside online(). Offline players restore at login.
        for(var p:level.getServer().getPlayerList().getPlayers()){
            if(p.serverLevel()==level||!member(p)||!PortKit.isolated(p))continue;
            PortAtmosphere.restore(p);
            PortScenery.hide(this,p);
            restoreMode(p);
        }
        for(var p:team){
            var s=seat(p);
            if(p.getCamera()!=p)p.setCamera(null);
            p.sendSystemMessage(Component.literal("个人收入 "+(s.spent+s.balance())+" · 消费 "+s.spent+" · 结余 "+s.balance()
                    +" · 救援 "+s.rescues+" · 倒地 "+s.downs));
            returnToPort(p);restoreMode(p);
        }
        if(com.sandrone.cs2pve.TerminalClearBridge.qualifiesRainportHardPlus(outcome,difficulty)){
            var cleared=seats.entrySet().stream().filter(e->!e.getValue().quit).map(Map.Entry::getKey).toList();
            if(cleared.isEmpty())cleared=team.stream().map(ServerPlayer::getUUID).toList();
            com.sandrone.cs2pve.TerminalClearBridge.recordClear(level.getServer(),cleared,"rainport");
        }
        try{stats.finish(outcome,flags,team);}
        catch(RuntimeException error){
            com.mojang.logging.LogUtils.getLogger().warn("Rainport debrief failed after exit",error);
            tell("§e战报生成失败，已正常退出。");
        }
    }
    private void retry(){
        if(retries<=0){finish("loss","团灭，重试额度用尽");return;}
        cleanBlood();
        retries--;stats.retry();clean();caches.restore();flags=savedFlags;completed=savedCount;used=loaded=valve=finalBlow=false;relays=volleys=0;
        for(var s:seats.values()){
            if(s.quit||s.checkpoint==null)continue;
            s.restore(s.checkpoint);s.offline=s.checkpoint.bag();s.out=s.down=false;
            s.deferredRevive=true;s.deferredService=checkpoint>1;
            stopRescue(s);s.healAt=s.medReady=s.throwReady=s.busyUntil=0;
        }
        wave=FIRST[checkpoint];setCleared(checkpoint==5?16:wave-1);
        atmosphere.syncForCheckpoint(checkpoint,online());
        for(var p:online()){
            var s=seat(p);
            if(s.offline!=null){s.offline.apply(p);s.offline=null;}
            s.deferredRevive=s.deferredService=false;
            deploy(p,map.checkpoint(checkpoint));
        }
        tell("重整于"+ACT[checkpoint]+" · 共享重试剩余 "+retries+" 次");
        if(checkpoint==5)change(Step.STAGING);else approach(wave);
    }
    private void afterWave(){
        cleanBlood();
        stats.cleared(wave,reward(wave,director.credits()));completed+=director.total();
        fragments.clear();PortHazards.clear(level);
        tell("第 "+wave+" 波清空 · 已消灭 "+completed+" 名");
        for(var p:online())p.sendSystemMessage(Component.literal("§6"+wallet(p)+" · 本局已消费 "+seat(p).spent+" 分"));
        if(wave==7){
            change(Step.CRANE);tell("集合启动龙门吊 · 可先去南侧保全吊机辅助设备");return;
        }
        if(wave==10){
            change(Step.RELAYS);tell("导弹追猎 · 启动两处诱导设备。可选摧毁南侧导弹补给。");return;
        }
        setCleared(wave);
        if(wave==15){change(Step.LIFT);tell("全员前往货运电梯，任一人潜行 1 秒登顶。");return;}
        if(wave==2||wave==6||wave==11||wave==14){
            change(Step.ALARM);signals.sound(map.wave(wave),SoundEvents.BELL_BLOCK,1.1f);return;
        }
        if(wave==3){change(Step.VALVE);tell("到阀门前持续潜行 1.5 秒，将触发防守波。");return;}
        if(wave==4||wave==8||wave==13){
            for(var p:online()){
                if(!active(p))move(p,map.wave(wave));
                revive(p,p.getMaxHealth());PortKit.service(p,seat(p).armor);
            }
            for(var s:seats.values()){s.out=false;s.down=false;}
            save(WavePlan.act(wave)+1);
        }
        approach(wave+1);
    }
    private void elevator(){
        setCleared(16);change(Step.STAGING);breadcrumbs.clear();lockedSector.clear();warnedSector.clear();
        for(var p:online()){
            var s=seat(p);move(p,map.PLATFORM);
            if(s.down)s.fallen=map.PLATFORM;
            else revive(p,p.getMaxHealth());
            PortKit.service(p,s.armor);
        }
        for(var s:seats.values()){s.out=false;if(s.down)s.fallen=map.PLATFORM;}
        save(5);
        tell("天台整备 · "+bonuses()+" · 全员起身后从南闸进入停机坪。");
    }
    String bonuses(){
        return "吊机"+((flags&HOIST)!=0?"✓":"—")+" 断供"+((flags&CACHE)!=0?"✓":"—")+" 防空炮"+((flags&FLAK)!=0?"✓":"—");
    }
    private void launch(){
        if(!snapshot){save(5);snapshot=true;}
        change(Step.FINAL);director.beginBoss();scene.clear();bar.removeAllPlayers();
        for(var p:fighters()){revive(p,p.getMaxHealth());PortKit.service(p,seat(p).armor);}
        for(var s:seats.values())if(!s.quit&&s.offline!=null){
            s.down=s.out=false;s.deferredRevive=s.deferredService=true;
        }
        boss=new ScorchwingEntity(level);
        boss.encounter.start(level);
        if(!level.addFreshEntity(boss)){close("灼翼入场失败");return;}
        if((flags&FLAK)!=0){pin();tell("防空炮击落灼翼 · 趁机攻击！");}
        if((flags&HOIST)!=0)tell("可使用一次 /rainport support 牵制灼翼。");
    }
    private boolean snapshot;
    private void pin(){
        boss.encounter.attacks.cancel();
        boss.place(map.arena.CENTER,new Vec3(0,0,1));
        boss.encounter.enter("stun","stun",80,false);
        signals.sound(map.arena.CENTER,SoundEvents.ANVIL_LAND,.85f);
    }
    boolean support(ServerPlayer p){
        if(!onRoof()||!active(p)||used||(flags&HOIST)==0||boss==null
                ||!Set.of("recover","orbit","charge","breath","dive","barrage","sonic","pillarburn","rally","strafe").contains(boss.encounter.label()))return false;
        used=true;seat(p).busyUntil=now()+60;pin();tell("吊机牵制 4 秒 · 全队集火");return true;
    }
    boolean cacheDestroyed(){return (flags&CACHE)!=0;}
    boolean divertSalvo(){return cacheDestroyed() && ++volleys%2==0;}
    int rallyReinforcements(){return onRoof()?director.rally(level,fighters()):0;}
    void onBossSlain(ScorchwingEntity entity){
        if(entity==boss)atmosphere.beginSunrise(level,online());
    }
    void defeated(ScorchwingEntity entity){if(entity==boss)finalBlow=true;}
    private void finale(List<ServerPlayer> alive){
        if(finalBlow){finish("win",flags==7?"§6港区守护者 · 全部支援完成，灼翼已击败":"§a战役胜利 · 灼翼已击败");return;}
        if(boss==null||boss.isRemoved()){retry();return;}
        var fight=boss.encounter;
        boolean allowed=!fight.protectedNow() && (fight.phase!=2 || fight.attacks.volleys>0)
                && !Set.of("phase","blackflash","rush","salvo","barrage","rally","pillarburn","strafe","execute","crash","death","stun","charge","overheat","impact","wall").contains(fight.label());
        director.boss(level,alive,fight.phase,(double)boss.remaining()/boss.capacity(),allowed);
    }
    Vec3 goal(ServerPlayer p){
        return switch(state){
            case APPROACH -> {
                List<Vec3> path=map.approach(wave);
                yield path.get(Math.min(route.getOrDefault(p.getUUID(),0),path.size()-1));
            }
            case VALVE -> map.VALVE;
            case CRANE -> map.CRANE;
            case BREATH -> map.refuge(p.position());
            case RELAYS -> relays==1?map.RELAY_B:relays==2?map.RELAY_A:
                    p.distanceToSqr(map.RELAY_A)<p.distanceToSqr(map.RELAY_B)?map.RELAY_A:map.RELAY_B;
            case BEACON -> map.BEACON;
            case BARRAGE -> map.RELAY_A;
            case LIFT -> map.LIFT;
            case STAGING -> map.ENTRY;
            case FINAL -> map.ROOF;
            default -> wave==4&&!valve?map.VALVE:map.wave(wave);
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
            if(hold(p,map.AUX,40,"保全吊机",false)){flags|=HOIST;tell("保全成功，终战可手动牵制一次。");}
        }
        if((state==Step.RELAYS||state==Step.BEACON||wave==10&&state==Step.FIGHT)&&(flags&CACHE)==0){
            if(hold(p,map.SUPPLY,40,"破坏导弹补给",false)){flags|=CACHE;tell("补给已摧毁，终战每两次齐射减少一次。");}
        }
        if(wave>=14&&checkpoint==4){
            if((flags&FLAK)==0&&hold(p,map.AA,30,loaded?"启动防空炮":"装填防空炮",false)){
                if(loaded){flags|=FLAK;tell("防空炮就绪，登顶后自动击落灼翼一次。");}
                else {loaded=true;tell("已装填，继续潜行启动防空炮。");}
            }
        }
        Vec3 box=onRoof()?map.ROOF_AMMO:checkpoint==4?map.AMMO:null;
        if(!onRoof()){
            for(Vec3 candidate:List.of(map.AMMO1,map.AMMO2,map.AMMO3)){
                if(p.distanceToSqr(candidate)<2.25 && map.allowed(candidate,cleared)){box=candidate;break;}
            }
        }
        if(box!=null && now()>=ammoWait.getOrDefault(p.getUUID(),0L) && hold(p,box,40,"补充弹药",true)){
            ammoWait.put(p.getUUID(),now()+20);stats.refill(p);CampaignSupplies.refill(p);hint(p,"§a已补充弹药");
        }
    }
    private boolean together(List<ServerPlayer> team,Vec3 p,double r){
        return !team.isEmpty()&&team.stream().allMatch(s->s.distanceToSqr(p)<=r*r);
    }
    private void approachTick(List<ServerPlayer> team){
        var path=map.approach(wave);
        for(var p:team){
            int i=route.getOrDefault(p.getUUID(),0);
            for(int j=path.size()-2;j>=i;j--){
                if(p.distanceToSqr(path.get(j))<36){route.put(p.getUUID(),j+1);break;}
            }
        }
        if(together(team,map.wave(wave),6) && team.stream().noneMatch(exchange::browsing))begin();
    }
    private void valveTick(List<ServerPlayer> team){
        for(var p:team){
            if(!p.isShiftKeyDown()||p.distanceToSqr(map.VALVE)>6.25||seat(p).helping!=null)continue;
            if(state==Step.VALVE){wave=4;begin();}
            if(hold(p,map.VALVE,30,"液压阀",false)){valve=true;tell("液压阀开启，消灭剩余敌人。");return;}
        }
    }
    private void scripted(List<ServerPlayer> team){
        switch(state){
            case CRANE -> {
                if(together(team,map.CRANE,28))for(var p:team)if(hold(p,map.CRANE,30,"移动集装箱",false)){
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
                        if((relays&1)==0&&hold(p,map.RELAY_A,20,"北侧诱导器",false))relays|=1;
                        if((relays&2)==0&&hold(p,map.RELAY_B,20,"南侧诱导器",false))relays|=2;
                        if(relays==3){state=Step.BEACON;tell("诱导就绪，前往西侧信标。");return;}
                    }else if(hold(p,map.BEACON,16,"启动信标",false)){
                        scene.clear();change(Step.BARRAGE);tell("§c破障弹锁定 · 4 秒内离开 9 格红圈！");return;
                    }
                }
            }
            case BARRAGE -> {
                scene.barrage(age,team);
                if(age>=80){setCleared(10);approach(11);}
            }
            case LIFT -> {
                if(together(team,map.LIFT,4))for(var p:team)if(hold(p,map.LIFT,20,"货运电梯",false)){elevator();return;}
            }
            case STAGING -> {if(team.size()==online().size()&&together(team,map.ENTRY,5) && team.stream().noneMatch(exchange::browsing))launch();}
            default -> throw new IllegalStateException(state.name());
        }
    }
    private String objective(){
        return switch(state){
            case APPROACH -> "前往"+new String[]{"","泊位入口","主堆场","","阀门","箱巷前哨","龙门吊","","吊装区","一号仓","油罐区","二号仓","","槽车区","调度广场",""}[wave];
            case FIGHT -> wave==4&&!valve?"潜行开启液压阀":"清剿 "+director.kills()+"/"+director.total();
            case ALARM -> "下一波 "+Math.max(0,(99-age)/20)+" 秒";
            case LOADOUT -> "等待全员确认主副武器";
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
    Set<ServerPlayer> observers(){
        var viewers=new HashSet<>(online());
        for(var p:level.players()){
            if(!p.isSpectator() || p.hasDisconnected())continue;
            // In a shared overworld require a follow, or an explicitly assigned Rainport caster.
            boolean watchingMember=p.getCamera() instanceof ServerPlayer w && member(w);
            boolean caster=p.getCamera()==p && p.getTeam()!=null && "cs2_cast".equals(p.getTeam().getName())
                    && p.getTags().contains("cs2_rainport_casting");
            if(watchingMember || caster)viewers.add(p);
        }
        return viewers;
    }
    private void guide(List<ServerPlayer> team){
        if(onRoof())return;
        Vec3 end=switch(state){
            case LIFT -> map.LIFT;case STAGING -> map.ENTRY;case CRANE -> map.CRANE;
            default -> map.wave(wave);
        };
        boolean gathering=state==Step.LIFT||state==Step.STAGING||state==Step.APPROACH||state==Step.CRANE;
        int arrived=(int)team.stream().filter(p->p.distanceToSqr(end)<=switch(state){
            case LIFT -> 16;case STAGING -> 25;case CRANE -> 784;default -> 36;
        }).count();
        String ready=gathering?" · 集合 "+arrived+"/"+team.size():"";
        bar.setName(Component.literal(ACT[checkpoint]+" · "+wave+"/15 · "+objective()+ready+" · 重试 "+retries));
        bar.setProgress(Math.clamp((state==Step.FIGHT?wave-1+director.kills()/(float)Math.max(1,director.total()):cleared)/15f,0,1));
        var viewers=observers();
        for(var p:new ArrayList<>(bar.getPlayers()))if(!viewers.contains(p))bar.removePlayer(p);
        for(var p:viewers)bar.addPlayer(p);
        if(state==Step.FIGHT && (wave!=4||valve)){
            if(checkpoint!=4)return;
        }
        if(state==Step.ALARM)return;
        for(var p:team){
            Vec3 g=goal(p);
            Vec3 diff=g.subtract(p.position());
            if(holds.containsKey(p.getUUID())||seat(p).helping!=null||exchange.browsing(p))continue;
            if(exchange.inStore(p)){
                hint(p,"§b右键海晶灯 · /rainport shop  §6"+wallet(p));continue;
            }
            if(state==Step.FIGHT&&wave>=14){hint(p,"§6西侧 "+PortMap.xz(map.AA)+" 防空炮 · 东侧 "+PortMap.xz(map.AMMO)+" 弹药");continue;}
            if(state==Step.BREATH && map.shelter(p.position())){hint(p,"§a已进入避难龛");continue;}
            double d=diff.horizontalDistance();
            Vec3 line=Arena.planar(diff);
            Vec3 from=p.position().add(0,.28,0);
            int last=Math.min(9,(int)d);
            if(last>=3)signals.line(from.add(line),from.add(line.scale((last-1)/2*2+1)),Signals.CYAN,2.01);
            else if(last>=1)signals.point(from.add(line),Signals.CYAN);
            if(d<31)signals.ring(g.add(0,.18,0),1.4,Signals.CYAN,10,age*.03,false);
            String direction=(diff.z< -1?"北":diff.z>1?"南":"")+(diff.x< -1?"西":diff.x>1?"东":"");
            hint(p,"§b"+direction+" "+(int)Math.ceil(d)+" 格  "+PortMap.xz(g)+"  §f"+
                    (atRest()?wallet(p):"靠近后潜行")+"  §6"+bonuses());
        }
    }
    private void enforce(ServerPlayer p){
        var id=p.getUUID();
        boolean ok=onRoof()?map.arena.inside(p.position()):map.allowed(p.position(),cleared);
        if(state==Step.BREATH && (p.getX()<170+map.dx||p.getX()>=230+map.dx))ok=false;
        if(!ok){
            var safe=breadcrumbs.get(id);
            if(safe==null||onRoof()&&!map.arena.inside(safe)||state==Step.BREATH) safe=regroup();
            if(difficulty==2&&!onRoof()&&state!=Step.LOADOUT&&state!=Step.STAGING){
                int minSec=lockedSector.getOrDefault(id,0);
                if(map.sector(safe)<minSec)safe=map.sectorAnchor(minSec);
            }
            move(p,safe);hint(p,"§e该区域尚未开放");
            return;
        }
        if(difficulty==2&&!onRoof()&&state!=Step.LOADOUT&&state!=Step.STAGING){
            int sec=map.sector(p.position());
            int minSec=lockedSector.getOrDefault(id,0);
            if(sec>=0&&sec<minSec){
                var safe=breadcrumbs.get(id);
                if(safe==null||map.sector(safe)<minSec){
                    var fall=regroup();
                    safe=map.sector(fall)>=minSec?fall:map.sectorAnchor(minSec);
                }
                move(p,safe);hint(p,"§c地狱难度已封锁已通过区域，无法返回");
                return;
            }
            if(sec>minSec){
                lockedSector.put(id,sec);
                breadcrumbs.put(id,p.position());
            }
            int warnSec=map.approachingOneWay(p.position(),Math.max(sec,minSec),cleared);
            if(warnSec>=0&&warnedSector.getOrDefault(id,-1)<warnSec){
                warnedSector.put(id,warnSec);
                String msg="§c前方单向通行，进入后无法返回。请先补给！";
                p.sendSystemMessage(Component.literal("§c[地狱单向入口] "+msg));
                hint(p,msg);
                signals.sound(p.position(),SoundEvents.NOTE_BLOCK_BASS.value(),.9f);
            }
        }
        if(p.onGround()&&now()%8==0)breadcrumbs.put(id,p.position());
    }
    void tick(){
        if(closed)return;
        var online=online();
        stats.tick(online,bossPhase());
        if(finalBlow){finale(fighters());return;}
        if(online.isEmpty()){if(++quiet>=1200)close("无人在线，结束战役");return;}
        quiet=0;
        votes.tick();
        if(closed)return;
        if(state==Step.LOADOUT){waiting();return;}
        atmosphere.tick(online);
        exchange.tick();
        if(onRoof()&&boss!=null&&boss.remaining()<=1){
            if(director.wave()!=0)director.clear();
            fragments.clear();PortHazards.clear(level);
        }else fragments.tick(this);
        // A safe platform cannot strand an incapacitated player in spectator
        // mode while the gate waits for all seats. No ticket is charged here.
        if(state==Step.STAGING){
            for(var p:online){
                var s=seat(p);
                if(s.out || s.down && (age>=100||s.bleed<=now()+1))revive(p,8);
                else if(s.down){s.bleed++;s.downSince++;}
            }
        }
        // The final point has already been taken. Let the victory animation
        // finish even if the finisher disconnects before its last frame.
        if(onRoof()&&boss!=null&&boss.encounter.label().equals("death")&&!boss.isRemoved())return;
        if(!partyTick(online)){retry();return;}
        var team=fighters();
        if(team.isEmpty()){caches.tick(team);return;}
        age++;
        holds.entrySet().removeIf(e->e.getValue().last<now()-1);
        for(var p:team){enforce(p);if(!exchange.browsing(p))optional(p);}
        caches.tick(team);
        switch(state){
            case APPROACH -> approachTick(team);
            case VALVE -> valveTick(team);
            case ALARM -> {if(age>=80){wave++;begin();}}
            case FIGHT -> {
                if(wave==1)scene.skim(age);
                if(wave==4&&!valve)valveTick(team);
                director.tick(level,team);
                stats.observeWave(director.remaining(),director.alive());
                if(director.done()&&(wave!=4||valve)){scene.clear();afterWave();}
            }
            case FINAL -> finale(team);
            default -> scripted(team);
        }
        if(!closed&&age%10==0)guide(team);
    }
}
