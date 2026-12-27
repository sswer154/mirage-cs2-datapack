package com.sandrone.scorchwing;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/** One roll per campaign. Site order follows the one-way gates, including the three plaza sites. */
final class PortArsenal {
    record Site(int x,int y,int z) {}
    static final List<Site> SITES=List.of(
            new Site(149,65,255),new Site(240,65,250),new Site(308,67,185),new Site(181,67,188),
            new Site(151,67,170),new Site(206,71,128),new Site(216,73,140),new Site(245,73,125));

    enum Weapon {
        M95("m95","50bmg",5,0), M107("m107","50bmg",10,0),
        RPG("rpg7","rpg_rocket",1,1), M320("m320","40mm",1,3);

        final String key,ammo;
        final int loaded,spare;
        Weapon(String key,String ammo,int loaded,int spare){
            this.key=key;this.ammo="tacz:"+ammo;this.loaded=loaded;this.spare=spare;
        }
        boolean launcher(){return this==RPG||this==M320;}
        float damage(double distance){
            if(!launcher())throw new IllegalStateException();
            return (float)((this==RPG?220:110)*Math.clamp(1-distance/(this==RPG?4:6),0,1));
        }
    }
    record Pick(Weapon gun,int site,int reserveSite,int reserve) {}
    static List<Pick> roll(int players,Random random){
        if(random.nextInt(8)==0)return List.of();
        var guns=new ArrayList<>(List.of(Weapon.values()));
        Collections.shuffle(guns,random);
        var sites=new ArrayList<Integer>();
        for(int i=0;i<SITES.size();i++)sites.add(i);
        Collections.shuffle(sites,random);
        int limit=players>=3&&random.nextBoolean()?2:1;
        var result=new ArrayList<Pick>();
        boolean rifle=false;
        for(var gun:guns){
            if(result.size()==limit)break;
            if(!gun.launcher()&&rifle)continue;
            rifle|=!gun.launcher();
            int reserve=switch(gun){
                case M95 -> random.nextInt(6);
                case M107 -> players==1?5:10;
                default -> 0;
            };
            int at=sites.removeLast(),extra=reserve==0?-1:sites.removeLast();
            // Never strand the only reserve behind an earlier gate. Same-sector caches work in either order.
            if(extra>=0&&extra<at){int tmp=extra;extra=at;at=tmp;}
            result.add(new Pick(gun,at,extra,reserve));
        }
        return List.copyOf(result);
    }
    static float awm(int players){return switch(players){case 3->2.2f;case 4->2.4f;default->2f;};}
    static float blastLimit(float capacity,float spent,boolean directRocket){
        return Math.max(0,Math.min(capacity*(directRocket?.02f:.005f),capacity*.02f-spent));
    }
    private PortArsenal(){}
}
