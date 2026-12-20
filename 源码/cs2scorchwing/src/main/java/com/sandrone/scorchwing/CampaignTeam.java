package com.sandrone.scorchwing;

import java.util.*;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;

/** Seats, downed players and checkpoint wallets belong to one run, never to a scoreboard team. */
abstract class CampaignTeam {
    private static final String ORIGINAL="cs2scorchwing:campaign_mode";
    static final class Seat {
        boolean quit,down,out,ticket,ready,freeUsed;
        String primary="",secondary="";
        int spent,attack,armor,ammo,grenades;
        long immune,bleed,medReady,healAt,downSince,throwReady;
        int rescues,downs,packs;
        double credit;
        PortKit.Bag offline;
        Receipt checkpoint;
        Vec3 fallen;
        UUID helping;
        int hold;
        int balance(){return (int)Math.floor(credit+1e-7);}
        Receipt capture(PortKit.Bag bag){
            return new Receipt(credit,spent,primary,secondary,attack,armor,ammo,packs,grenades,ticket,freeUsed,bag);
        }
        void restore(Receipt r){
            credit=r.credit;spent=r.spent;primary=r.primary;secondary=r.secondary;
            attack=r.attack;armor=r.armor;ammo=r.ammo;packs=r.packs;grenades=r.grenades;
            ticket=r.ticket;freeUsed=r.freeUsed;
        }
    }
    record Receipt(double credit,int spent,String primary,String secondary,int attack,int armor,int ammo,
            int packs,int grenades,boolean ticket,boolean freeUsed,PortKit.Bag bag) {
        boolean matches(Receipt other){
            return other!=null && bag!=null && other.bag!=null && bag.items().equals(other.bag.items())
                && credit==other.credit && spent==other.spent && packs==other.packs && grenades==other.grenades
                && ticket==other.ticket && attack==other.attack && ammo==other.ammo && armor==other.armor
                && freeUsed==other.freeUsed && primary.equals(other.primary) && secondary.equals(other.secondary);
        }
    }
    final ServerLevel level;
    final int difficulty,players;
    final Map<UUID,Seat> seats=new LinkedHashMap<>();
    int retries;
    CampaignTeam(ServerLevel level,List<ServerPlayer> team,int difficulty){
        this.level=level;this.difficulty=difficulty;this.players=team.size();retries=2-difficulty;
        team.forEach(p->seats.put(p.getUUID(),new Seat()));
    }
    long now(){return level.getGameTime();}
    Seat seat(ServerPlayer p){return seats.get(p.getUUID());}
    boolean member(ServerPlayer p){return seat(p)!=null && !seat(p).quit;}
    boolean active(ServerPlayer p){
        return p.serverLevel()==level && p.isAlive()&&!p.isRemoved() && member(p)
            && !p.isSpectator() && !seat(p).down && !seat(p).out;
    }
    boolean protectedNow(ServerPlayer p){return seat(p).immune>now();}
    List<ServerPlayer> online(){return level.players().stream().filter(this::member).toList();}
    List<ServerPlayer> fighters(){return level.players().stream().filter(this::active).toList();}
    void tell(String msg){for(var p:online())p.sendSystemMessage(Component.literal("§3[雨港] §f"+msg));}
    static void hint(ServerPlayer p,String msg){p.displayClientMessage(Component.literal(msg),true);}
    static void move(ServerPlayer p,Vec3 at){
        p.stopRiding();p.setDeltaMovement(Vec3.ZERO);p.teleportTo(at.x,at.y,at.z);p.fallDistance=0;
    }
    static void restoreMode(ServerPlayer p){
        var n=p.getPersistentData();
        if(!PortKit.leave(p)||!n.contains(ORIGINAL))return;
        p.setGameMode(GameType.byId(n.getInt(ORIGINAL)));n.remove(ORIGINAL);
        p.setHealth(p.getMaxHealth());p.clearFire();
    }
    void deploy(ServerPlayer p,Vec3 at){
        var tag=p.getPersistentData();
        if(!tag.contains(ORIGINAL))tag.putInt(ORIGINAL,p.gameMode.getGameModeForPlayer().getId());
        move(p,at);revive(p,p.getMaxHealth());
    }
    void revive(ServerPlayer p,float hp){
        var s=seat(p);s.down=s.out=false;s.immune=now()+60;s.healAt=0;
        p.setGameMode(GameType.ADVENTURE);p.setHealth(hp);p.setAirSupply(p.getMaxAirSupply());
        p.clearFire();p.removeEffect(MobEffects.MOVEMENT_SLOWDOWN);p.removeEffect(MobEffects.BLINDNESS);
        p.removeEffect(MobEffects.HUNGER);p.getFoodData().setFoodLevel(20);
        p.getPersistentData().putLong("cs2scorchwing:winch_release",now()+100);
    }
    void down(ServerPlayer p){
        var s=seat(p);
        if(s.down||s.out)return;
        s.down=true;s.downs++;s.healAt=0;s.downSince=now();s.bleed=now()+600-difficulty*100;
        s.fallen=p.position();p.clearFire();p.stopRiding();
        tell(p.getScoreboardName()+" 倒地，靠近后连续潜行 4 秒救援。"+(s.ticket?"持券可用 /rainport revive":""));
    }
    boolean reviveSelf(ServerPlayer p){
        if(!member(p))return false;
        var s=seat(p);if(!s.down||!s.ticket)return false;
        s.ticket=false;PortKit.consumables(p,s);
        revive(p,p.getMaxHealth()*.5f);tell(p.getScoreboardName()+" 已使用个人复活券");return true;
    }
    boolean heal(ServerPlayer p){
        if(!active(p))return false;
        var s=seat(p);
        if(s.packs==0||s.medReady>now()||p.getHealth()>=p.getMaxHealth())return false;
        s.packs--;s.healAt=now()+12;s.medReady=now()+160;PortKit.consumables(p,s);
        return true;
    }
    // If nobody can stand, a usable personal ticket has precedence over a team retry.
    boolean partyTick(List<ServerPlayer> team){
        boolean canRecover=false;
        for(var p:team){
            var s=seat(p);
            if(s.out)continue;
            if(s.down){
                if(p.distanceToSqr(s.fallen)>.12)move(p,s.fallen);
                if(s.ticket && now()-s.downSince>=(players==1?100:600-100*difficulty)){
                    reviveSelf(p);continue;
                }
                if(now()>=s.bleed){
                    s.down=false;s.out=true;p.setGameMode(GameType.SPECTATOR);tell(p.getScoreboardName()+" 阵亡，过幕后归队。");
                }else{
                    canRecover|=s.ticket;
                    if(now()%10==0)hint(p,"§c等待救援 "+((s.bleed-now()+19)/20)+" 秒"+(s.ticket?" · /rainport revive":""));
                }
                continue;
            }
            if(s.healAt!=0&&now()>=s.healAt){s.healAt=0;p.heal(8);}
            if(now()%40==0)p.getFoodData().setFoodLevel(20);
            ServerPlayer patient=null;
            if(p.isShiftKeyDown())for(var q:team)
                if(seat(q).down&&p.distanceToSqr(q)<9 && p.hasLineOfSight(q)){patient=q;break;}
            if(patient==null){s.helping=null;s.hold=0;continue;}
            if(!patient.getUUID().equals(s.helping)){s.helping=patient.getUUID();s.hold=0;}
            if(++s.hold>=80){
                revive(patient,8);s.rescues++;s.helping=null;s.hold=0;
                tell(patient.getScoreboardName()+" 已获救。");
            }else if(s.hold%5==0)hint(p,"§a救援 "+(s.hold*100/80)+"%");
        }
        return canRecover||!fighters().isEmpty();
    }
    void reward(int wave,Map<UUID,Integer> earned){
        var payouts=PortLedger.split(List.copyOf(seats.keySet()),difficulty,wave,earned);
        payouts.forEach((id,amount)->seats.get(id).credit+=amount);
    }
}
