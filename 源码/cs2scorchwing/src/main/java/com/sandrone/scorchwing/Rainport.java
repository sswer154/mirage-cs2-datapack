package com.sandrone.scorchwing;

import java.util.*;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

/** The campaign is opt-in, transient and only available on a marked Rainport world. */
final class Rainport {
    private static final Map<ServerLevel,Campaign> ACTIVE=new IdentityHashMap<>();
    private static final Map<ServerLevel,Set<UUID>> LOBBY=new IdentityHashMap<>();
    private static final Set<ServerLevel> CHECKED=Collections.newSetFromMap(new IdentityHashMap<>());
    private static final List<String> DIFFICULTIES=List.of("normal","hard","hell");
    static void register(){
        var bus=NeoForge.EVENT_BUS;
        bus.addListener(Rainport::commands);
        PortActions.register();
        bus.addListener(Rainport::tick);
        bus.addListener(Rainport::damage);
        bus.addListener(Rainport::death);
        bus.addListener(Rainport::taken);
        bus.addListener(Rainport::unload);
        bus.addListener(Rainport::login);
        bus.addListener(Rainport::logout);
    }
    static Campaign current(ServerLevel l){return ACTIVE.get(l);}
    static boolean eligible(ServerPlayer p){
        Campaign c=current(p.serverLevel());
        return c==null || c.active(p);
    }
    private static int say(CommandSourceStack s,String msg){
        s.sendSuccess(()->Component.literal("§b[雨港] §f"+msg),false);return 1;
    }
    private static int fail(CommandSourceStack s,String msg){
        s.sendFailure(Component.literal(msg));return 0;
    }
    private static void commands(RegisterCommandsEvent e){
        var root=Commands.literal("rainport");
        root.executes(c->say(c.getSource(),"join 入队 · leave 离队 · start [normal|hard|hell] 开战 · status 进度 · support 吊机 · vote 投票 · result 战报 · balance 平衡 · stop 清场"));
        root.then(Commands.literal("join").executes(ctx->{
            var s=ctx.getSource();var p=s.getPlayerOrException();var l=s.getLevel();
            if(!valid(l)||p.isSpectator()||!p.isAlive())return fail(s,"请在 独立港区地图内以非观战状态加入。");
            if(current(l)!=null)return fail(s,"队伍已锁定，请等待本局结束。");
            var queue=LOBBY.computeIfAbsent(l,k->new LinkedHashSet<>());
            if(!queue.contains(p.getUUID())&&queue.size()>=4)return fail(s,"队伍已满。");
            queue.add(p.getUUID());
            return say(s,"已加入准备队伍 "+queue.size()+"/4，管理员使用 /rainport start 开战。");
        }));
        root.then(Commands.literal("leave").executes(ctx->{
            var s=ctx.getSource();var p=s.getPlayerOrException();var l=s.getLevel();
            var queue=LOBBY.get(l);if(queue!=null)queue.remove(p.getUUID());
            var c=current(l);
            if(c!=null && c.leave(p))say(s,"已退出本局，队伍人数档位保持不变。");
            else say(s,"已退出准备队伍。");
            return 1;
        }));
        root.then(Commands.literal("start").requires(s->s.hasPermission(2))
            .executes(ctx->start(ctx.getSource(),"normal"))
            .then(Commands.argument("difficulty",StringArgumentType.word())
                .suggests((ctx,b)->SharedSuggestionProvider.suggest(DIFFICULTIES,b))
                .executes(ctx->start(ctx.getSource(),StringArgumentType.getString(ctx,"difficulty")))));
        root.then(Commands.literal("status").executes(ctx->{
            var s=ctx.getSource();var l=s.getLevel();var c=current(l);
            return say(s,c==null?"待命 · 准备人数 "+LOBBY.getOrDefault(l,Set.of()).size()+"/4":c.report());
        }));
        PortActions.commands(root);
        CampaignVote.commands(root);
        root.then(Commands.literal("result").executes(ctx->{
            var s=ctx.getSource();var p=s.getPlayerOrException();var c=current(p.serverLevel());
            if(c!=null && c.member(p))return fail(s,"请在本局结束后查看战报。");
            return PortArchive.view(p);
        }));
        root.then(Commands.literal("balance").executes(ctx->{
            var s=ctx.getSource();var l=s.getLevel();var c=current(l);
            if(c!=null)return say(s,c.balance.describe(c.players,c.difficulty));
            if(!valid(l))return fail(s,"请在港区战役地图内使用。");
            try{return say(s,"下局预览 · "+PortBalance.read(l).describe(Math.max(1,LOBBY.getOrDefault(l,Set.of()).size()),0));}
            catch(IllegalArgumentException error){return fail(s,error.getMessage());}
        }));
        root.then(Commands.literal("support").executes(ctx->{
            var s=ctx.getSource();var c=current(s.getLevel());
            if(c==null||!c.support(s.getPlayerOrException()))return fail(s,"需要已保全吊机，且灼翼处于可牵制阶段。每次终战可用一次。");
            return say(s,"吊机牵制成功。");
        }));
        root.then(Commands.literal("stop").requires(s->s.hasPermission(2)).executes(ctx->{
            var s=ctx.getSource();var l=s.getLevel();var c=current(l);
            if(c!=null)c.close("已中止战役");
            else if(valid(l))PortMap.gates(l,-1);
            LOBBY.remove(l);
            return say(s,"战役与准备队伍已清空。");
        }));
        e.getDispatcher().register(root);
    }
    private static boolean valid(ServerLevel l){return l.dimension()==Level.OVERWORLD && PortMap.ready(l);}
    private static int start(CommandSourceStack s,String mode){
        var l=s.getLevel();
        if(!valid(l))return fail(s,"找不到 港区地图标记。请使用独立战役存档。");
        if(current(l)!=null || ArenaCommands.current(l)!=null || PortCommands.active(l))
            return fail(s,"已有战役或天台演示，请先结束当前测试。");
        int diff=DIFFICULTIES.indexOf(mode);
        if(diff<0)return fail(s,"难度可选 normal、hard、hell。");
        var queue=LOBBY.getOrDefault(l,Set.of());
        var team=l.players().stream().filter(p->p.isAlive()&&!p.isSpectator()&&
            (queue.isEmpty()?p==s.getEntity():queue.contains(p.getUUID()))).toList();
        if(team.isEmpty()||team.size()>4)return fail(s,"请先让 1 至 4 名玩家使用 /rainport join。");
        PortBalance balance;
        try{balance=PortBalance.read(l);}
        catch(IllegalArgumentException error){return fail(s,error.getMessage());}
        var c=new Campaign(l,team,diff,balance);
        var entries=new LinkedHashMap<ServerPlayer,PortKit.Bag>();
        try{
            for(var p:team)entries.put(p,PortKit.prepare(p));
            for(var e:entries.entrySet())PortKit.enter(e.getKey(),e.getValue());
            ACTIVE.put(l,c);c.start();LOBBY.remove(l);
        }catch(RuntimeException failure){
            ACTIVE.remove(l);
            for(var p:entries.keySet())if(PortKit.isolated(p))CampaignTeam.restoreMode(p);
            PortMap.gates(l,-1);
            com.mojang.logging.LogUtils.getLogger().warn("Campaign entry aborted",failure);
            return fail(s,"未能初始化配装。请检查背包、合成栏和枪包，关闭容器后再试。");
        }
        return say(s,c.report());
    }
    static void end(ServerLevel l){ACTIVE.remove(l);}
    private static void tick(LevelTickEvent.Post event){
        if(event.getLevel() instanceof ServerLevel l){
            var c=current(l);if(c!=null)c.tick();
        }
    }
    private static void unload(LevelEvent.Unload event){
        if(event.getLevel() instanceof ServerLevel l){LOBBY.remove(l);ACTIVE.remove(l);CHECKED.remove(l);}
    }
    private static void damage(LivingIncomingDamageEvent event){
        if(!(event.getEntity().level() instanceof ServerLevel l))return;
        Campaign c=current(l);
        if(c==null)return;
        var source=event.getSource().getEntity();
        if(event.getEntity() instanceof ServerPlayer p){
            if(c.member(p)){
                if(c.state==Campaign.Step.LOADOUT||!c.active(p)||c.protectedNow(p)||source instanceof ServerPlayer)
                    event.setCanceled(true);
            }else if(source instanceof PortMob||source instanceof WaveSoldier||source instanceof ScorchwingEntity)
                event.setCanceled(true);
        }else if(event.getEntity().getTags().contains("rainport_unit") && source instanceof ServerPlayer p&&!c.active(p))
            event.setCanceled(true);
    }
    private static void taken(LivingDamageEvent.Post e){
        if(e.getEntity() instanceof ServerPlayer p && e.getNewDamage()>0){
            var c=current(p.serverLevel());
            if(c!=null&&c.member(p))c.stats.taken(p,e.getNewDamage());
        }
    }
    private static void death(LivingDeathEvent e){
        if(e.getEntity() instanceof ServerPlayer p){
            Campaign c=current(p.serverLevel());
            if(c!=null && c.member(p)){
                e.setCanceled(true);p.setHealth(1);c.down(p);
            }
        }
    }
    private static void logout(PlayerEvent.PlayerLoggedOutEvent event){
        if(event.getEntity() instanceof ServerPlayer p){
            var l=p.serverLevel();var queue=LOBBY.get(l);
            if(queue!=null)queue.remove(p.getUUID());
            var c=current(l);
            if(c!=null)c.disconnected(p);
        }
    }
    private static void login(PlayerEvent.PlayerLoggedInEvent event){
        if(event.getEntity() instanceof ServerPlayer p){
            var level=p.serverLevel();
            var c=current(level);
            // Reset transient gates once after a save/reopen. An ordinary world
            // must not load distant port chunks just because this mod is installed.
            if(c==null && CHECKED.add(level) && level.dimension()==Level.OVERWORLD &&
                    level.getSharedSpawnPos().distSqr(net.minecraft.core.BlockPos.containing(PortMap.SPAWN))<16 && valid(level))
                PortMap.gates(level,-1);
            if(c!=null&&c.member(p))c.rejoin(p);
            else{
                if(PortKit.isolated(p)&&valid(level))CampaignTeam.move(p,PortMap.SPAWN);
                CampaignTeam.restoreMode(p);
            }
        }
    }
    private Rainport(){}
}
