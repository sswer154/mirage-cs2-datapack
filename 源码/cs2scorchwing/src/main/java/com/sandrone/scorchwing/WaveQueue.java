package com.sandrone.scorchwing;

import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.List;
import static com.sandrone.scorchwing.WavePlan.Unit;

/** Spawn quota ledger. No walls, world clock, or Minecraft registries in this scheduler. */
final class WaveQueue {
    private final WavePlan plan;
    private final List<Unit> waiting=new ArrayList<>();
    private final ArrayDeque<List<Unit>> reserves=new ArrayDeque<>();
    private int wave, spawned;
    private int budget, spacing, cooldown;
    private int threshold, phase, warning;
    private boolean paused, closed, opening;
    private static final double[] THRESHOLDS={.65,.50,.30};
    WaveQueue(WavePlan plan){this.plan=plan;}

    void reset(int number){
        waiting.clear();
        reserves.clear();
        wave=number;
        if(wave>0 && wave<=WavePlan.WAVES)waiting.addAll(plan.roster(number));
        spawned=budget=spacing=cooldown=threshold=phase=warning=0;
        paused=closed=opening=false;
    }

    int wave(){return wave;}
    int spawned(){return spawned;}
    int total(){
        int result=spawned+waiting.size();
        for(List<Unit> batch:reserves)result+=batch.size();
        return result;
    }
    int cap(){return wave==16?plan.supportCap():plan.cap(wave);}
    boolean empty(){return waiting.isEmpty()&&reserves.isEmpty();}
    boolean signal(){return warning>0 && !paused && warning%10==0;}
    boolean alarm(){return !paused && warning==60;}
    boolean boss(){return wave==16;}

    void updateBoss(int nextPhase,double ratio,boolean allowed){
        if(!boss() || closed)return;
        if(nextPhase!=phase){
            // Never replay a crossed P2 call after the P3 lock. Existing troops remain.
            phase=nextPhase;
            waiting.clear();
            reserves.clear();
            threshold=Math.max(threshold,phase>=3?2:0);
            warning=spacing=0;
        }
        if(ratio<=.15){
            waiting.clear();
            reserves.clear();
            warning=0;
            closed=true;
            return;
        }
        int max=phase==1?0:phase==2?2:3;
        while(threshold<max && ratio<=THRESHOLDS[threshold])reserves.addLast(plan.support(threshold++));
        if(waiting.isEmpty()&&!reserves.isEmpty()){
            warning=60;
            waiting.addAll(reserves.removeFirst());
        }
        paused=!allowed;
        if(paused && !waiting.isEmpty())warning=60;
    }

    // Consumes only time. Occupied lanes or a failed addFreshEntity keep their quota.
    Unit next(int occupied,int controls,boolean hasWinch){
        if(wave==0 || waiting.isEmpty() || paused)return null;
        if(warning>0){warning--;return null;}
        if(cooldown>0)cooldown--;
        if(spacing>0)spacing--;
        if(occupied>=cap()||spacing>0)return null;
        if(!boss() && budget==0){
            if(cooldown>0)return null;
            budget=Math.min(waiting.size(),plan.batch(wave,spawned==0));
            opening=true;
        }
        for(Unit unit:waiting){
            if(unit.control() && controls>=plan.controlCap())continue;
            if(unit==Unit.WINCH && hasWinch)continue;
            return unit;
        }
        return null;
    }
    void sent(Unit unit){
        if(!waiting.remove(unit))throw new IllegalStateException("Missing spawn quota");
        spawned++;
        if(opening){cooldown=plan.interval(wave);opening=false;}
        if(!boss())budget--;
        spacing=6;
    }
    void sentBonus(){
        if(!boss())throw new IllegalStateException("Bonus spawn outside boss");
        spawned++;
    }
    void returnSlot(Unit unit){
        if(!boss()){
            waiting.add(0,unit);
            spawned--;
        }
    }
}
