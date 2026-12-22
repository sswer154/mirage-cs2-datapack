package com.sandrone.scorchwing;

import java.util.*;

final class EconomyRegression {
    private static void eq(double a,double b){
        if(!Double.isFinite(a)||Math.abs(a-b)>.0001)throw new AssertionError(a+" != "+b);
    }
    static void run(){
        eq(PortCatalog.keys(false).size(),14);eq(PortCatalog.keys(true).size(),3);
        arsenal();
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
        System.out.println("Economy regression OK: 12 income profiles, 17 presets, price trees, grenade falloff");
    }

    private static void arsenal(){
        var primary=PortCatalog.keys(false);
        if(primary.contains("sks")||!primary.containsAll(List.of("mk14","rsc1917","spas12")))
            throw new AssertionError("campaign pool");
        var rng=new Random(12191220L);
        for(int players=1;players<=4;players++){
            eq(PortArsenal.awm(players),new double[]{0,2,2,2.2,2.4}[players]);
            var m95=new HashSet<Integer>();
            var counts=new HashSet<Integer>();
            var kinds=EnumSet.noneOf(PortArsenal.Weapon.class);
            for(int i=0;i<4096;i++){
                var picks=PortArsenal.roll(players,rng);
                counts.add(picks.size());
                var sites=new HashSet<Integer>();
                var ammo=new HashSet<String>();
                for(var pick:picks){
                    var gun=pick.gun();
                    kinds.add(gun);
                    if(!sites.add(pick.site())||!ammo.add(gun.ammo)||primary.contains(gun.key))
                        throw new AssertionError(picks);
                    if(pick.reserve()>0){
                        if(pick.reserveSite()<=pick.site()||!sites.add(pick.reserveSite()))throw new AssertionError(picks);
                    }else eq(pick.reserveSite(),-1);
                    int total=gun.loaded+gun.spare+pick.reserve();
                    switch(gun){
                        case M95 -> {eq(gun.loaded,5);eq(gun.spare,0);m95.add(pick.reserve());}
                        case M107 -> {eq(gun.loaded,10);eq(gun.spare,0);eq(total,players==1?15:20);}
                        case RPG -> {eq(gun.loaded,1);eq(total,2);}
                        case M320 -> {eq(gun.loaded,1);eq(total,4);}
                    }
                }
            }
            eq(kinds.size(),4);
            if(!counts.equals(players<3?Set.of(0,1):Set.of(0,1,2))||!m95.equals(Set.of(0,1,2,3,4,5)))
                throw new AssertionError("roll coverage");
        }
        eq(PortArsenal.Weapon.RPG.damage(0),220);eq(PortArsenal.Weapon.RPG.damage(4),0);
        eq(PortArsenal.Weapon.M320.damage(3),55);eq(PortArsenal.Weapon.M320.damage(6),0);
        eq(PortArsenal.blastLimit(10000,0,false),50);eq(PortArsenal.blastLimit(10000,0,true),200);
        eq(PortArsenal.blastLimit(10000,170,true),30);eq(PortArsenal.blastLimit(10000,200,false),0);
        System.out.println("Arsenal regression OK: 16384 rolls, AWM tiers, blast limits");
    }
}
