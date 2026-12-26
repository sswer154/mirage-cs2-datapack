package com.sandrone.scorchwing;

import java.util.List;

/** Server quotation. The client only sends a session token and catalogue keys. */
public record ShopView(long token,String page,String message,String primary,String secondary,
        int balance,int attack,int armor,int ammo,int kits,int grenades,boolean ticket,
        boolean rooftop,boolean free,boolean shopping,boolean fallback,int wave,int earned,int spent,
        String support,List<Gun> guns,List<Mate> team,List<Offer> offers) {
    public record Gun(String id,String name,String category,String role,String caliber,
            int magazine,int reserve,String stars,String target,String tip,boolean available){}
    public record Mate(String name,String weapon){}
    public record Offer(String id,String name,String current,String next,int cost,boolean enabled,String reason){}
}
