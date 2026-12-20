package com.sandrone.scorchwing;

import java.util.*;

/** Allocate in whole raw points before applying the team-size factor. Carry fractional credits. */
final class PortLedger {
    private static final int[][] EXTRA={{300,100,300,100},{100,100,150,50},{50,50,75,25},{0,0,0,0}};
    static Map<UUID,Double> split(List<UUID> seats,int difficulty,int wave,Map<UUID,Integer> earned){
        var result=new LinkedHashMap<UUID,Double>();
        detail(seats,difficulty,wave,earned).forEach((id,p)->result.put(id,p.total()));
        return result;
    }
    record Payout(int floor,int subsidy,double kills){
        double total(){return floor+subsidy+kills;}
    }
    static Map<UUID,Payout> detail(List<UUID> seats,int difficulty,int wave,Map<UUID,Integer> earned){
        int players=seats.size();
        int act=WavePlan.act(wave);
        int count=act==3?5:act==4?2:4;
        int index=wave-new int[]{0,0,4,8,13}[act];
        int budget=EXTRA[players-1][act-1];
        int base=WavePlan.floor(wave)*(10+difficulty)/10;
        int subsidy=budget*index/count-budget*(index-1)/count;
        int pool=0;
        var paid=new LinkedHashMap<UUID,Integer>();
        for(UUID id:seats){
            int k=earned.getOrDefault(id,0),own=Math.min(k,120)/2;
            paid.put(id,own);pool+=k-own;
        }
        List<UUID> order=new ArrayList<>(seats);
        order.sort(Comparator.comparingInt(id->earned.getOrDefault(id,0)));
        int value=new WavePlan(players,difficulty).roster(wave).stream().mapToInt(WavePlan.Unit::value).sum();
        int four=new WavePlan(4,difficulty).roster(wave).stream().mapToInt(WavePlan.Unit::value).sum();
        double scale=players*four/(4d*value);
        var result=new LinkedHashMap<UUID,Payout>();
        for(int i=0;i<players;i++){
            var id=order.get(i);
            result.put(id,new Payout(base,subsidy,scale*(paid.get(id)+pool/players+(i<pool%players?1:0))));
        }
        return result;
    }
    private PortLedger(){}
}
