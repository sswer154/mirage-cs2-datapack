package com.sandrone.scorchwing;

import java.util.*;

final class EconomyRegression {
    private static void eq(double a,double b){
        if(!Double.isFinite(a)||Math.abs(a-b)>.0001)throw new AssertionError(a+" != "+b);
    }
    static void run(){
        eq(PortCatalog.keys(false).size(),12);eq(PortCatalog.keys(true).size(),3);
        var unique=new HashSet<String>();
        for(var entry:PortCatalog.ALL)if(!entry.stars().matches("[1-5]{5}")||!unique.add(entry.id()))throw new AssertionError(entry.id());
        for(int n=1;n<=4;n++)for(int d=0;d<=2;d++){
            var team=new ArrayList<UUID>();
            for(int i=0;i<n;i++)team.add(new UUID(0,i+1));
            double mean=0,empty=0;
            for(int w=1;w<=15;w++){
                int value=new WavePlan(n,d).roster(w).stream().mapToInt(WavePlan.Unit::value).sum();
                mean+=PortLedger.split(team,d,w,Map.of(team.getFirst(),value)).values().stream().mapToDouble(x->x).average().orElseThrow();
                empty+=PortLedger.split(team,d,w,Map.of()).get(team.getFirst());
                if(n==1&&w==4&&d==0)eq(mean,912.5);
            }
            eq(mean,4000+262*d+new int[]{800,400,200,0}[n-1]);eq(mean-empty,1380);
        }
        int attack=0,armor=0,boxes=0;
        for(int i=0;i<4;i++){
            attack+=PortPrices.cost("attack",i,false);armor+=PortPrices.cost("armor",i,false);
            if(i<2)boxes+=PortPrices.cost("ammo",i,false);
        }
        eq(attack,1520);eq(armor,2560);eq(boxes,780);
        eq(attack+armor+boxes+2*PortPrices.cost("kit",0,false)+3*PortPrices.cost("grenade",0,false)
                +PortPrices.cost("ticket",0,false),6120);
        eq(PortPrices.cost("swap",0,true),0);eq(PortPrices.cost("swap",0,false),160);
        eq(PortPrices.frag(0),60);eq(PortPrices.frag(2),60);eq(PortPrices.frag(3.5),30);eq(PortPrices.frag(5),0);
        eq(PortPrices.bullet(100,4),120);eq(PortPrices.bullet(100,8),120);
        System.out.println("Economy regression OK: 12 income profiles, 15 presets, price trees, grenade falloff");
    }
}
