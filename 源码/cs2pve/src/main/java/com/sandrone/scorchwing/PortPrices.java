package com.sandrone.scorchwing;

import java.util.List;

/** Upgrade prices are incremental. Index zero is the arrival tier. */
final class PortPrices {
    static final List<String> IDS=List.of("attack","armor","ammo","swap","kit","grenade","ticket","refill","undo");
    static final String[] ARMOR={"皮革","锁链","铁甲","钻石","下界合金 · 保护 I"};
    static final String[] BOX={"铁盒","金盒","钻石盒"};
    private static final int[] ATTACK={160,280,440,640};
    private static final int[] PLATE={280,480,760,1040};
    private static final int[] RESERVE={260,520};
    static int cost(String id,int tier,boolean free){
        return switch(id){
            case "attack" -> ATTACK[tier];
            case "armor" -> PLATE[tier];
            case "ammo" -> RESERVE[tier];
            case "kit" -> 80;
            case "grenade" -> 100;
            case "ticket" -> 800;
            case "swap" -> free?0:160;
            case "refill" -> 0;
            default -> throw new IllegalArgumentException(id);
        };
    }
    static float bullet(float amount,int level){return amount*(1+Math.clamp(level,0,4)*.05f);}
    static float frag(double range){
        return (float)(60*Math.clamp((5-range)/3.0,0,1));
    }
    private PortPrices(){}
}
