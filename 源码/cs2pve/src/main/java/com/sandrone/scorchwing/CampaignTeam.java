package com.sandrone.scorchwing;

import static com.sandrone.scorchwing.PortReturn.ORIGINAL;
import java.util.*;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;

/** Seats, downed players and checkpoint wallets belong to one run, never to a scoreboard team. */
abstract class CampaignTeam {
    static final String MEMBER_TAG="cs2_rainport_member";
    static final String DOWN_TAG="cs2_rainport_down";

    static void applyDownedPose(ServerPlayer p,Pose pose){
        p.setForcedPose(pose);
        if(pose!=null)p.setPose(pose);
        else if(!p.isInWater())p.setPose(Pose.STANDING);
    }
    static final class Seat {
        boolean quit,down,out,ticket,ready,freeUsed,rescueGrace;
        int ticketsUsed;
        boolean deferredService,deferredRevive;
        long busyUntil;
        UUID pausedPatient;
        int patientFall;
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
    final PortMap map;
    final PortScenery scenery=new PortScenery();
    final int difficulty,players;
    final Map<UUID,Seat> seats=new LinkedHashMap<>();
    int retries;
    CampaignTeam(ServerLevel level,List<ServerPlayer> team,int difficulty){
        this.level=level;this.map=PortLocation.get(level);this.difficulty=difficulty;this.players=team.size();retries=2-difficulty;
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
    // A cancelled teleport (or an inert simulated connection) may return normally.
    // Only report a move when the server actually sees the requested landing.
    static boolean moveConfirmed(ServerPlayer p,Vec3 at){
        var world=p.serverLevel();
        move(p,at);
        return !p.isRemoved()&&p.serverLevel()==world&&p.distanceToSqr(at)<=.25;
    }
    static void returnToPort(ServerPlayer p){
        if(!PortKit.isolated(p)||!p.isAlive())return;
        var at=PortKit.entryPoint(p);
        if(at==null){
            // Missing legacy entry point, airborne start or a blocked return location.
            var level=p.serverLevel();
            if(!PortLocation.valid(level)||!PortLocation.get(level).ready(level))return;
            at=PortLocation.get(level).SPAWN;
            p.sendSystemMessage(Component.literal("§e原入场点不可用，改为返回港区泊位。"));
        }
        if(!moveConfirmed(p,at))
            p.sendSystemMessage(Component.literal("§e尚未确认返回入场地点，请检查当前位置。"));
    }
    static void restoreMode(ServerPlayer p){
        if(p.getCamera()!=p)p.setCamera(null);
        p.removeTag(DOWN_TAG);
        p.removeTag(MEMBER_TAG);
        applyDownedPose(p,null);
        var n=p.getPersistentData();
        // A forced death can race the last teammate leaving. Vanilla need not
        // copy a dead player's inventory, so consume this record on the new entity.
        if(PortKit.isolated(p)&&!p.isAlive()){
            n.putBoolean(PortReturn.DEFERRED,true);
            return;
        }
        if(!PortKit.leave(p)||!n.contains(ORIGINAL))return;
        var mode=GameType.byId(n.getInt(ORIGINAL));
        if(p.gameMode.getGameModeForPlayer()!=mode)p.setGameMode(mode);
        n.remove(ORIGINAL);
        p.setHealth(p.getMaxHealth());p.clearFire();
        p.removeEffect(MobEffects.MOVEMENT_SLOWDOWN);p.removeEffect(MobEffects.BLINDNESS);
        n.remove("cs2scorchwing:winch_release");
    }
    void deploy(ServerPlayer p,Vec3 at){
        var tag=p.getPersistentData();
        if(!tag.contains(ORIGINAL))tag.putInt(ORIGINAL,p.gameMode.getGameModeForPlayer().getId());
        p.addTag(MEMBER_TAG);
        move(p,at);revive(p,p.getMaxHealth());
    }
    static void stopRescue(Seat s){
        s.helping=s.pausedPatient=null;s.hold=0;
    }
    void revive(ServerPlayer p,float hp){
        var s=seat(p);s.down=s.out=false;s.immune=now()+60;s.healAt=0;stopRescue(s);
        if(p.getCamera()!=p)p.setCamera(null);
        p.removeTag(DOWN_TAG);applyDownedPose(p,null);
        p.setGameMode(GameType.ADVENTURE);p.setHealth(hp);p.setAirSupply(p.getMaxAirSupply());
        p.clearFire();p.removeEffect(MobEffects.MOVEMENT_SLOWDOWN);p.removeEffect(MobEffects.BLINDNESS);
        p.removeEffect(MobEffects.HUNGER);p.getFoodData().setFoodLevel(20);
        p.getPersistentData().putLong("cs2scorchwing:winch_release",now()+100);
    }
    void down(ServerPlayer p){
        var s=seat(p);
        if(s.down||s.out)return;
        stopRescue(s);s.rescueGrace=false;
        s.down=true;s.downs++;s.healAt=0;s.downSince=now();s.bleed=now()+600-difficulty*100;
        s.fallen=p.position();p.clearFire();p.stopRiding();p.setSprinting(false);p.stopUsingItem();
        p.addTag(DOWN_TAG);applyDownedPose(p,Pose.SWIMMING);
        tell(p.getScoreboardName()+" 倒地，靠近后连续潜行 4 秒救援。"+(s.ticket?"持券可用 /rainport revive":""));
    }
    boolean reviveSelf(ServerPlayer p){
        if(!member(p))return false;
        var s=seat(p);if(!s.down||!s.ticket)return false;
        boolean alone=fighters().isEmpty();
        s.ticket=false;s.ticketsUsed++;PortKit.consumables(p,s);
        revive(p,p.getMaxHealth()*.5f);
        if(alone)for(var mate:online()){
            var waiting=seat(mate);
            if(waiting.down && !waiting.out && !waiting.rescueGrace){
                waiting.bleed=Math.max(waiting.bleed,now()+160);
                waiting.rescueGrace=true;
            }
        }
        tell(p.getScoreboardName()+" 已使用个人复活券");return true;
    }
    boolean heal(ServerPlayer p){
        if(!active(p))return false;
        var s=seat(p);
        if(s.packs==0||s.medReady>now()||p.getHealth()>=p.getMaxHealth())return false;
        s.packs--;s.healAt=now()+12;s.medReady=now()+160;PortKit.consumables(p,s);
        return true;
    }
    // A short interruption preserves up to 75% once, then drains twice as fast
    // as active aid. Changing patients or a new fall always starts at zero.
    private void aid(ServerPlayer p,List<ServerPlayer> team){
        var s=seat(p);
        ServerPlayer patient=null;
        if(p.isShiftKeyDown())for(var q:team){
            if(seat(q).down && p.distanceToSqr(q)<9 && p.hasLineOfSight(q)){
                patient=q;
                if(q.getUUID().equals(s.helping)||q.getUUID().equals(s.pausedPatient))break;
            }
        }
        if(patient==null){
            if(s.helping!=null){
                s.pausedPatient=s.helping;s.helping=null;s.hold=s.hold*3/4;
            }else s.hold=Math.max(0,s.hold-2);
            if(s.hold==0)s.pausedPatient=null;
            return;
        }
        var id=patient.getUUID();
        if((!id.equals(s.helping)&&!id.equals(s.pausedPatient))||s.patientFall!=seat(patient).downs)s.hold=0;
        s.helping=id;s.pausedPatient=null;s.patientFall=seat(patient).downs;
        if(++s.hold>=80){
            revive(patient,8);s.rescues++;stopRescue(s);
            tell(patient.getScoreboardName()+" 已获救。");
        }else if(s.hold%5==0)hint(p,"§a救援 "+(s.hold*100/80)+"%");
    }

    static boolean lockBleedIfRescued(Seat patient, boolean beingRescued){
        if(!patient.down || !beingRescued)return false;
        patient.bleed++;
        return true;
    }

    // One tick is a batch: finish already-held rescues, process valid tickets,
    // then expire the remaining casualties. Never expire in player iteration order.
    boolean partyTick(List<ServerPlayer> team){
        for(var p:team){
            var s=seat(p);
            if(s.out)continue;
            if(s.down){
                if(!p.getTags().contains(DOWN_TAG))p.addTag(DOWN_TAG);
                if(p.getForcedPose()!=Pose.SWIMMING||p.getPose()!=Pose.SWIMMING)applyDownedPose(p,Pose.SWIMMING);
                if(p.distanceToSqr(s.fallen)>.12)move(p,s.fallen);
                continue;
            }
            if(!active(p))continue;
            if(s.healAt!=0&&now()>=s.healAt){s.healAt=0;p.heal(8);}
            if(now()%40==0)p.getFoodData().setFoodLevel(20);
            aid(p,team);
        }
        Set<UUID> rescued=new HashSet<>();
        for(var s:seats.values())if(s.helping!=null)rescued.add(s.helping);
        for(var p:team){
            var s=seat(p);
            if(s.down && !rescued.contains(p.getUUID()) && s.ticket && (players==1?now()-s.downSince>=100:now()>=s.bleed))reviveSelf(p);
        }
        boolean canRecover=false;
        for(var p:team){
            var s=seat(p);
            if(!s.down)continue;
            boolean beingRescued=lockBleedIfRescued(s,rescued.contains(p.getUUID()));
            if(now()>=s.bleed){
                s.down=false;s.out=true;p.removeTag(DOWN_TAG);applyDownedPose(p,null);
                p.setGameMode(GameType.SPECTATOR);tell(p.getScoreboardName()+" 阵亡，过幕后归队。");
            }else{
                canRecover|=s.ticket;
                if(now()%10==0)hint(p,beingRescued
                        ?"§a正在被救援 · 倒计时已锁定（"+((s.bleed-now()+19)/20)+" 秒）"
                        :"§c等待救援 "+((s.bleed-now()+19)/20)+" 秒"+(s.ticket?" · /rainport revive":""));
            }
        }
        return canRecover||!fighters().isEmpty();
    }
    Map<UUID,PortLedger.Payout> reward(int wave,Map<UUID,Integer> earned){
        var payouts=PortLedger.detail(List.copyOf(seats.keySet()),difficulty,wave,earned);
        payouts.forEach((id,amount)->seats.get(id).credit+=amount.total());
        return payouts;
    }
}
