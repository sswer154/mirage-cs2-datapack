package com.sandrone.scorchwing;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;

import static com.sandrone.scorchwing.WavePlan.Unit;

/** Exercises production scheduling and wave stats without Minecraft registries or a game clock. */
final class WaveRegression {
    private static final int[][] ACT_TOTALS={
        {36,44,100,46},{50,61,125,56},{62,76,150,66},{76,93,175,76}
    };
    private static final int[] QUOTA={12,16,21,27,16,21,27,29,31,33,35,37,39,37,39};
    private static final int[] CAP={12,16,21,23,16,21,23,23,24,25,25,26,27,26,27};
    private static final int[] SPECIAL={0,0,0,2,2,4,6,8,8,9,9,10,12,9,11};
    private static final int[] ELITE={0,0,0,0,0,0,2,3,2,3,3,4,4,4,4};
    private static void check(boolean condition,String detail){
        if(!condition)throw new AssertionError("Rainport wave: "+detail);
    }
    static void run(){
        for(int team=1;team<=4;team++)for(int difficulty=0;difficulty<3;difficulty++){
            var plan=new WavePlan(team,difficulty);
            var unique=EnumSet.noneOf(PortKind.class);
            int[] totals=new int[4];
            int rewards=0,credits=0;
            for(int w=1;w<=15;w++){
                var units=plan.roster(w);
                check(units.size()==plan.count(w),"bad quota "+w);
                check(plan.cap(w)<=plan.count(w) && plan.cap(w)<=CAP[w-1],"cap "+w);
                if(team==4){
                    check(units.size()==QUOTA[w-1] && plan.cap(w)==CAP[w-1],"four-player W"+w);
                    check(units.stream().filter(Unit::elite).count()==ELITE[w-1],"elite W"+w);
                    check(units.stream().filter(Unit::special).count()==SPECIAL[w-1],"special W"+w);
                }
                if(w==1)check(units.subList(0,plan.batch(w,true)).stream().allMatch(u->u==Unit.WALKER),"tutorial");
                totals[WavePlan.act(w)-1]+=plan.count(w);
                rewards+=WavePlan.floor(w);
                for(Unit u:units){
                    if(u.kind!=null)unique.add(u.kind);
                    check(u.hp(WavePlan.act(w))*plan.hpScale()>0,"health scale");
                    credits+=u.value();
                }
                simulate(plan,w);
            }
            check(rewards==2620 && (team<4 || credits==5520),"base rewards");
            check(Arrays.equals(totals,ACT_TOTALS[team-1]),"team totals");
            check(unique.equals(EnumSet.allOf(PortKind.class)),"missing role in "+team+" player team");
            check(Math.abs(plan.attackScale()-(1+.15*difficulty))<.001,"attack multiplier");
            check(plan.interval(15)==100-5*difficulty,"spawn multiplier");
            reserves(plan,team);
        }
        System.out.println("Wave regressions OK: 180 scheduled waves, 12 difficulty/party combinations, reinforcement stops");
    }
    private static void simulate(WavePlan plan,int w){
        var queue=new WaveQueue(plan);
        queue.reset(w);
        var live=new ArrayList<Unit>();
        var expected=new ArrayList<>(plan.roster(w));
        int last=-100,failedAt=-1;
        for(int tick=0;tick<10000&&!queue.empty();tick++){
            if(tick%43==0&&!live.isEmpty())live.removeFirst();
            int controls=(int)live.stream().filter(Unit::control).count();
            Unit next=queue.next(live.size(),controls,live.contains(Unit.WINCH));
            if(next==null)continue;
            check(tick-last>=6,"spawn pacing");
            // Simulate a blocked pad. The scheduler must retry exactly the same quota.
            if(failedAt<0){failedAt=tick;continue;}
            if(queue.spawned()==0)check(tick==failedAt+1,"failed spawn lost");
            queue.sent(next);
            last=tick;
            check(expected.remove(next),"duplicate unit");
            live.add(next);
            check(live.size()<=queue.cap(),"cap exceeded");
            check(live.stream().filter(Unit::control).count()<=plan.controlCap(),"control stacking");
            check(live.stream().filter(u->u==Unit.WINCH).count()<=1,"winch stacking");
        }
        check(expected.isEmpty() && queue.spawned()==plan.count(w),"stalled W"+w);
        check(queue.next(0,0,false)==null,"post wave leak");
        queue.returnSlot(live.removeFirst());
        check(queue.total()==plan.count(w) && !queue.empty(),"unload recovery");
        queue.reset(0);
        check(queue.next(0,0,false)==null&&queue.total()==0,"clear");
    }
    private static void reserves(WavePlan plan,int team){
        var q=new WaveQueue(plan);q.reset(16);
        q.updateBoss(1,.7,true);
        check(q.empty()&&q.cap()==2*team,"phase 1 adds");
        q.sentBonus();
        q.sentBonus();
        check(q.empty()&&q.spawned()==2&&q.total()==2,"boss rally bonus spawn on empty queue");
        q.updateBoss(2,.5,true);
        check(!q.empty()&&q.total()>2,"boss rally does not break threshold reserves");
        q.reset(16);
        q.updateBoss(1,.7,true);
        q.updateBoss(2,.50,false);
        for(int i=0;i<100;i++)check(q.next(0,0,false)==null,"spawn during stun");
        q.updateBoss(2,.5,true);
        check(q.alarm(),"missing hatch alarm");
        for(int i=0;i<60;i++)check(q.next(0,0,false)==null,"door tell");
        check(!q.alarm()&&!q.signal(),"expired hatch tell");
        check(q.next(q.cap(),0,false)==null,"support cap");
        check(q.next(0,0,false)==Unit.BULWARK,"first batch");
        for(int phase=2;phase<=3;phase++){
            for(int i=0;i<400;i++){
                q.updateBoss(phase,phase==2?.5:.3,true);
                Unit unit=q.next(0,0,false);
                if(unit==null)continue;
                check(unit!=Unit.SPOTTER&&unit!=Unit.WINCH&&unit!=Unit.CINDER,"boss exclusion");
                q.sent(unit);
            }
        }
        check(q.empty() && q.spawned()==new int[]{0,5,9,14,18}[team],"boss budget");
        q.reset(16);q.updateBoss(2,.49,true);q.updateBoss(3,.29,true);
        check(q.total()==team,"stale P2 queue");
        q.updateBoss(3,.15,true);q.updateBoss(3,.25,true);
        check(q.empty() && q.next(0,0,false)==null,"enrage stop");
    }
    private WaveRegression(){}
}
