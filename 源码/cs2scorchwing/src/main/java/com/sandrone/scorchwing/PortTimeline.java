package com.sandrone.scorchwing;

import java.util.*;
import net.minecraft.server.level.ServerPlayer;

/** Runs retain raw attempt timings; only accepted wave ledgers count toward final progress. */
final class PortTimeline {
    private final Campaign c;
    private final List<Wave> waves=new ArrayList<>();
    private final List<Purchase> purchases=new ArrayList<>();
    private final long[] acts=new long[4],phases=new long[3];
    private final Map<Campaign.Step,Long> times=new EnumMap<>(Campaign.Step.class);
    private final int[] attempts=new int[16];
    private long start,last;
    private int checkpoint,cleared,saved;
    private Wave current;

    private record Budget(int slot,int floor,int subsidy,double killShare,int income,int spent,int balance){}
    private record Purchase(int slot,int wave,int attempt,String item,int price,int balance,double elapsed){}
    static final class Wave {
        final int wave,attempt;
        private final transient long begin;
        double seconds,tailSeconds;
        int peakActive;
        private transient long tail=-1,allSpawned=-1,allDead=-1;
        // Absent on interrupted attempts. A real zero-length segment is a valid sample.
        Double tailSpawnSeconds,tailCombatSeconds,tailCleanupSeconds;
        boolean cleared,rolledBack;
        List<Budget> budgets=List.of();
        Wave(int wave,int attempt,long tick){this.wave=wave;this.attempt=attempt;begin=tick;}
        void observe(long tick,int remaining,int live){
            peakActive=Math.max(peakActive,live);
            if(remaining>2)return;
            if(tail<0)tail=tick;
            // A discarded enemy can return to the spawn queue. Wait for the replacement too.
            if(live<remaining)allSpawned=-1;
            else if(allSpawned<0)allSpawned=tick;
            if(remaining==0&&allDead<0)allDead=tick;
        }
        void end(long tick,boolean success){
            cleared=success;seconds=(tick-begin)/20d;
            if(tail>=0)tailSeconds=(tick-tail)/20d;
            if(success && tail>=0 && allSpawned>=tail && allDead>=allSpawned){
                tailSpawnSeconds=(allSpawned-tail)/20d;
                tailCombatSeconds=(allDead-allSpawned)/20d;
                tailCleanupSeconds=(tick-allDead)/20d;
            }
        }
    }
    PortTimeline(Campaign c){this.c=c;}
    void start(){start=last=c.now();}
    int secondsElapsed(){return (int)((c.now()-start)/20);}
    private static List<Integer> seconds(long[] ticks){
        return Arrays.stream(ticks).mapToObj(n->(int)(n/20)).toList();
    }
    void tick(int phase){
        long n=c.now(),elapsed=Math.max(0,n-last);last=n;
        acts[WavePlan.act(c.wave)-1]+=elapsed;
        times.merge(c.state,elapsed,Long::sum);
        if(phase>=1&&phase<=3)phases[phase-1]+=elapsed;
    }
    void observeWave(int remaining,int live){
        if(current!=null)current.observe(c.now(),remaining,live);
    }
    void begin(int wave){
        current=new Wave(wave,++attempts[wave],c.now());waves.add(current);
    }
    void clear(int wave,Map<UUID,PortLedger.Payout> payouts){
        cleared=wave;
        if(current==null)return;
        current.end(c.now(),true);
        var budgets=new ArrayList<Budget>();
        int slot=0;
        for(var entry:c.seats.entrySet()){
            var m=entry.getValue();
            var payout=payouts.get(entry.getKey());
            budgets.add(new Budget(++slot,payout.floor(),payout.subsidy(),payout.kills(),
                    m.balance()+m.spent,m.spent,m.balance()));
        }
        current.budgets=budgets;current=null;
    }
    void purchase(ServerPlayer p,String item,int price){
        if(purchases.size()>=1024)return;
        int slot=List.copyOf(c.seats.keySet()).indexOf(p.getUUID())+1;
        purchases.add(new Purchase(slot,c.wave,1+2-c.difficulty-c.retries,item,price,
                c.seat(p).balance(),(c.now()-start)/20d));
    }
    void save(){checkpoint=waves.size();saved=cleared;}
    void rollback(){
        if(current!=null)current.end(c.now(),false);
        for(int i=checkpoint;i<waves.size();i++)waves.get(i).rolledBack=true;
        current=null;cleared=saved;
    }
    int clears(){return cleared;}
    boolean completeRun(){
        return cleared==WavePlan.WAVES&&secondsElapsed()>0&&Arrays.stream(phases).sum()>=20&&orderedClears(waves);
    }
    static boolean orderedClears(List<Wave> waves){
        int next=1;
        for(var w:waves){
            if(w.rolledBack)continue;
            if(!w.cleared||w.wave!=next)return false;
            next++;
        }
        return next==WavePlan.WAVES+1;
    }
    PortResult summary(String title,String grade,int score,int retries,int flags,List<PortResult.Member> rows){
        if(current!=null)current.end(c.now(),false);
        if(last<c.now())tick(c.bossPhase());
        return new PortResult(title,PortBalance.NAMES.get(c.difficulty),grade,score,c.players,retries,
                flags,cleared,secondsElapsed(),seconds(acts),seconds(phases),
                (int)(Arrays.stream(phases).sum()/20),List.copyOf(rows),0,List.of());
    }
    Map<String,Object> metrics(String run,PortResult r,String outcome,boolean training,boolean simulated,List<?> samples){
        Map<String,Object> out=new LinkedHashMap<>();
        out.put("completeRun",outcome.equals("win")&&completeRun());
        out.put("schema",9);out.put("runId",run);out.put("party",c.players);
        out.put("difficulty",r.difficulty());out.put("outcome",outcome);out.put("tuning",c.balance);
        out.put("simulated",simulated);out.put("training",training);out.put("retries",r.retries());out.put("totalSeconds",r.totalSeconds());
        out.put("actSeconds",r.actSeconds());out.put("phaseSeconds",r.phaseSeconds());out.put("bossSeconds",r.bossSeconds());
        out.put("cleared",cleared);out.put("flags",r.flags());out.put("grade",r.grade());out.put("score",r.score());
        out.put("members",samples);out.put("waves",waves);out.put("stateTicks",times);out.put("transactions",purchases);
        return out;
    }
}
