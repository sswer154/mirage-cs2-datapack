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
        boolean quit,down,out,ticket,savedTicket;
        long immune,bleed,medReady,healAt,downSince;
        int rescues,downs,packs,savedPacks;
        double credit,savedCredit;
        Vec3 fallen;
        UUID helping;
        int hold;
        int balance(){return (int)Math.floor(credit+1e-7);}
        void save(){savedTicket=ticket;savedCredit=credit;savedPacks=packs;}
        void restore(){ticket=savedTicket;credit=savedCredit;packs=savedPacks;healAt=0;}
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
        if(!n.contains(ORIGINAL))return;
        p.setGameMode(GameType.byId(n.getInt(ORIGINAL)));n.remove(ORIGINAL);
        p.setHealth(p.getMaxHealth());p.clearFire();
    }
    void deploy(ServerPlayer p,Vec3 at){
        var tag=p.getPersistentData();
        if(!tag.contains(ORIGINAL))tag.putInt(ORIGINAL,p.gameMode.getGameModeForPlayer().getId());
        move(p,at);revive(p,p.getMaxHealth());CampaignSupplies.refill(p,true);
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
        s.ticket=false;revive(p,p.getMaxHealth()*.5f);tell(p.getScoreboardName()+" 已使用个人复活券");return true;
    }
    boolean medical(ServerPlayer p,String item,boolean atRest){
        if(!active(p))return false;
        var s=seat(p);
        switch(item){
            case "ticket" -> {if(!atRest||s.ticket||s.balance()<800)return false;s.credit-=800;s.ticket=true;}
            case "kit" -> {if(!atRest||s.packs>=2||s.balance()<80)return false;s.credit-=80;s.packs++;}
            case "heal" -> {
                if(s.packs==0||s.medReady>now()||p.getHealth()>=p.getMaxHealth())return false;
                s.packs--;s.healAt=now()+12;s.medReady=now()+160;
            }
            default -> {return false;}
        }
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
        int act=WavePlan.act(wave);
        int[][] extra={{300,100,300,100},{100,100,150,50},{50,50,75,25},{0,0,0,0}};
        int count=act==3?5:act==4?2:4;
        int index=wave-new int[]{0,0,4,8,13}[act];
        int budget=extra[players-1][act-1];
        int base=WavePlan.floor(wave)*(10+difficulty)/10+budget*index/count-budget*(index-1)/count;
        int pool=0;
        var paid=new LinkedHashMap<UUID,Integer>();
        for(UUID id:seats.keySet()){
            int k=earned.getOrDefault(id,0),own=Math.min(k,120)/2;
            paid.put(id,own);pool+=k-own;
        }
        List<UUID> order=new ArrayList<>(paid.keySet());order.sort(Comparator.comparingInt(paid::get));
        int value=new WavePlan(players,difficulty).roster(wave).stream().mapToInt(WavePlan.Unit::value).sum();
        int four=new WavePlan(4,difficulty).roster(wave).stream().mapToInt(WavePlan.Unit::value).sum();
        double scale=players*four/(4d*value);
        for(int i=0;i<players;i++){
            var id=order.get(i);
            seats.get(id).credit+=base+scale*(paid.get(id)+pool/players+(i<pool%players?1:0));
        }
    }
}
