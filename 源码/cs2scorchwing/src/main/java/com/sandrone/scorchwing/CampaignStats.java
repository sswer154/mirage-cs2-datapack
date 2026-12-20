package com.sandrone.scorchwing;

import java.util.*;
import java.util.function.ToDoubleFunction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

/** Separate checkpointed contributions from elapsed time and all-attempt challenge conditions. */
final class CampaignStats {
    private static final class Tally {
        double damage,boss,taken;
        int weak,kills,elite,special,disarms,lures,rescues;
        final Map<String,Integer> gunHits=new TreeMap<>();
        Tally copy(){
            var t=new Tally();
            t.damage=damage;t.boss=boss;t.taken=taken;t.weak=weak;t.kills=kills;t.elite=elite;
            t.special=special;t.disarms=disarms;t.lures=lures;t.rescues=rescues;
            t.gunHits.putAll(gunHits);return t;
        }
        int ordinary(){return kills-elite-special;}
        String weapon(){
            return gunHits.entrySet().stream().max(Map.Entry.comparingByValue())
                    .map(Map.Entry::getKey).orElse("");
        }
    }
    private static final class Participant {
        final UUID id;
        final String name;
        final CampaignTeam.Seat seat;
        Tally t=new Tally(),saved;
        int refills,shopTicks,downTicks,emptyEvents,emptySeconds;
        int firstEmpty=-1;
        boolean empty;
        boolean offline;
        Participant(ServerPlayer p,CampaignTeam.Seat seat){
            id=p.getUUID();name=p.getScoreboardName();this.seat=seat;
        }
    }
    private final Campaign c;
    private final Map<UUID,Participant> members=new LinkedHashMap<>();
    private final String run=UUID.randomUUID().toString();
    private final PortTimeline timeline;
    private boolean started,finished;
    private final boolean simulated;
    CampaignStats(Campaign c,List<ServerPlayer> team){
        this.c=c;timeline=new PortTimeline(c);
        simulated=team.stream().anyMatch(p->p instanceof net.neoforged.neoforge.common.util.FakePlayer);
        for(var p:team)members.put(p.getUUID(),new Participant(p,c.seat(p)));
    }
    void damage(ServerPlayer p,double actual,boolean boss,boolean weak,String gun){
        var m=members.get(p.getUUID());
        if(m==null||m.seat.quit||!started||finished||!Double.isFinite(actual)||actual<=0)return;
        m.t.damage+=actual;
        if(boss)m.t.boss+=actual;
        if(weak)m.t.weak++;
        if(gun!=null&&!gun.isEmpty())m.t.gunHits.merge(gun,1,Integer::sum);
        m.seat.busyUntil=c.now()+60;
    }
    void taken(ServerPlayer p,float actual){
        var m=members.get(p.getUUID());
        if(m==null||m.seat.quit||!started||finished||!Float.isFinite(actual)||actual<=0)return;
        m.t.taken+=actual;m.seat.busyUntil=c.now()+60;
    }
    void kill(ServerPlayer p,WavePlan.Unit u,boolean disarmed){
        var m=members.get(p.getUUID());
        if(m==null||m.seat.quit||!started||finished)return;
        m.t.kills++;
        if(u.elite())m.t.elite++;
        else if(u.special())m.t.special++;
        if(disarmed&&u==WavePlan.Unit.VOLATILE)m.t.disarms++;
    }
    void lure(ServerPlayer p){
        var m=members.get(p.getUUID());
        if(m!=null&&!m.seat.quit&&started&&!finished)m.t.lures++;
    }
    void purchase(ServerPlayer p,String item,int price){timeline.purchase(p,item,price);}
    void refill(ServerPlayer p){members.get(p.getUUID()).refills++;}
    void observeWave(int remaining,int live){timeline.observeWave(remaining,live);}
    void tick(List<ServerPlayer> online,int phase){
        if(!started||finished)return;
        timeline.tick(phase);
        for(var p:online){
            var m=members.get(p.getUUID());
            if(c.exchange.browsing(p))m.shopTicks++;
            if(m.seat.down)m.downTicks++;
            if(c.now()%20==0&&c.active(p)){
                int n=CampaignSupplies.emptyBoxes(p);
                if(n>=0){
                    if(n>0){
                        m.emptySeconds++;
                        if(!m.empty)m.emptyEvents++;
                        if(m.firstEmpty<0)m.firstEmpty=timeline.secondsElapsed();
                    }
                    m.empty=n>0;
                }
            }
        }
    }
    void save(){
        if(!started){started=true;timeline.start();}
        timeline.save();
        for(var m:members.values()){
            m.t.rescues=m.seat.rescues;
            m.saved=m.t.copy();
        }
    }
    void retry(){
        timeline.rollback();
        for(var m:members.values())if(m.saved!=null){
            m.t=m.saved.copy();m.seat.rescues=m.t.rescues;
        }
    }
    void begin(int wave){timeline.begin(wave);}
    void cleared(int wave,Map<UUID,PortLedger.Payout> payouts){timeline.clear(wave,payouts);}
    private boolean best(Participant m,ToDoubleFunction<Tally> metric){
        double n=metric.applyAsDouble(m.t);
        return n>0&&members.values().stream().filter(o->!o.seat.quit&&!o.offline)
                .noneMatch(o->metric.applyAsDouble(o.t)>n);
    }
    private List<String> honors(Participant m,int flags,boolean win){
        if(!win||m.seat.quit||m.offline)return List.of();
        var titles=new ArrayList<String>();
        if(best(m,t->t.boss))titles.add("屠龙者");
        if(best(m,t->t.rescues))titles.add("战地天使");
        if(best(m,Tally::ordinary))titles.add("清道夫");
        if(m.t.disarms>=2)titles.add("危险品处理员");
        if(best(m,t->t.lures))titles.add("驯龙师");
        if(m.seat.downs==0)titles.add("钢铁意志");
        if(flags==7)titles.add("港区守护者");
        return titles;
    }
    private static int points(double n){return (int)Math.round(n);}
    static int rank(String grade){return List.of("C","B","A","S","S+").indexOf(grade);}
    static String grade(int score){return score>=95?"S+":score>=85?"S":score>=75?"A":score>=60?"B":"C";}
    static boolean rankedWin(boolean win,boolean standard,boolean training,boolean simulated,boolean complete){
        return win&&standard&&!training&&!simulated&&complete;
    }
    static int score(boolean win,int waves,int flags,int retries,int downs,int party){
        if(!win)return Math.clamp(waves,0,15)*3;
        // Trial thresholds. Speed is deliberately excluded so shopping and rescues are safe.
        return 60+5*Integer.bitCount(flags&7)+Math.max(0,15-retries*8)
                +Math.max(0,10-Math.ceilDiv(2*downs,party));
    }
    private PortResult.Member row(Participant m,boolean win,int flags){
        var s=m.seat;var t=m.t;
        t.rescues=s.rescues;
        String key=t.weapon();
        String weapon=key.isEmpty()?(s.primary.equals("bow")?"训练弓":"—"):PortCatalog.name(key);
        return new PortResult.Member(m.name,s.quit?"已退出":m.offline?"离线":s.out?"阵亡":s.down?"倒地":"在队",
                points(t.damage),t.kills,t.elite,t.special,points(t.boss),t.weak,t.rescues,t.lures,
                points(t.taken),s.downs,t.disarms,s.balance()+s.spent,s.spent,weapon,honors(m,flags,win));
    }
    private record Sample(int slot,boolean quit,boolean offline,int damage,int kills,int bossDamage,int downs,
            int rescues,int tickets,int refills,int spent,int income,String weapon,int weakHits,int elite,int special,
            int lures,int disarms,int taken,double shopSeconds,double downSeconds,
            int emptyReserveEvents,int emptyReserveSeconds,int firstEmptyReserveSecond,Map<String,Integer> gunHits){}
    void finish(String outcome,int flags,List<ServerPlayer> online){
        if(!started||finished)return;
        finished=true;
        boolean win=outcome.equals("win"),aborted=outcome.equals("abort");
        boolean training=members.values().stream().anyMatch(m->m.seat.primary.equals("bow"));
        boolean complete=win&&timeline.completeRun();
        boolean diagnostic=simulated||win&&!complete;
        boolean ranked=rankedWin(win,c.balance.standard(),training,simulated,complete);
        var rows=new ArrayList<PortResult.Member>();
        var samples=new ArrayList<Sample>();
        for(var m:members.values()){
            var s=m.seat;
            m.offline=!s.quit&&online.stream().noneMatch(p->p.getUUID().equals(m.id));
            var row=row(m,win&&!diagnostic,flags);rows.add(row);
            samples.add(new Sample(rows.size(),s.quit,m.offline,row.damage(),row.kills(),row.bossDamage(),
                row.downs(),s.rescues,s.ticketsUsed,m.refills,s.spent,row.income(),m.t.weapon(),row.weakHits(),
                row.elites(),row.special(),row.lures(),row.disarms(),row.taken(),m.shopTicks/20d,
                m.downTicks/20d,m.emptyEvents,m.emptySeconds,m.firstEmpty,m.t.gunHits));
        }
        int retries=2-c.difficulty-c.retries;
        int score=diagnostic?0:score(win,timeline.clears(),flags,retries,rows.stream().mapToInt(PortResult.Member::downs).sum(),c.players);
        String title=win?"战役胜利":aborted?"战役中止":"战役失败";
        if(diagnostic)title+=simulated?" · 模拟":" · 流程不完整";
        else if(training||!c.balance.standard())title+=training?" · 训练":" · 试调";
        var result=timeline.summary(title,diagnostic?"—":grade(score),score,retries,flags,rows);
        if(!PortArchive.export(c.level,run,timeline.metrics(run,result,outcome,training,simulated,samples)))
            c.tell("§e未能保存本局联调数据，请检查服务端日志。");
        if(aborted)return;
        var slots=List.copyOf(members.keySet());
        String rating=diagnostic?"诊断场次 · 不计分":result.grade()+" · "+score+" 分";
        c.tell("§6"+rating+" · /rainport result 查看战报"+(ranked?"":" · 本局不更新最佳纪录"));
        for(var p:online){
            try{
                var s=c.seat(p);
                PortArchive.store(p,run,result,slots.indexOf(p.getUUID()),c.difficulty,
                        ranked&&s.ready,s.downs==0,s.ticketsUsed==0);
            }catch(RuntimeException error){
                com.mojang.logging.LogUtils.getLogger().warn("Could not send Rainport recap",error);
                p.sendSystemMessage(Component.literal("§e战报未正常打开，可尝试 /rainport result"));
            }
        }
    }
}
