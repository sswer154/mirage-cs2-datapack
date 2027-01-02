package com.sandrone.scorchwing;

import java.util.*;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.EventPriority;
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
    private static final List<String> DIFFICULTIES=List.of("normal","hard","hell");
    static void register(){
        var bus=NeoForge.EVENT_BUS;
        bus.addListener(Rainport::commands);
        PortActions.register();
        PortBallistics.register(bus);
        bus.addListener(Rainport::tick);
        bus.addListener(Rainport::damage);
        bus.addListener(Rainport::death);
        bus.addListener(Rainport::taken);
        bus.addListener(Rainport::unload);
        bus.addListener(Rainport::login);
        bus.addListener(Rainport::logout);
        bus.addListener(EventPriority.LOWEST,Rainport::respawn);
        bus.addListener((PlayerEvent.Clone event)->{
            if(!(event.getOriginal() instanceof ServerPlayer original)
                    ||!(event.getEntity() instanceof ServerPlayer replacement)
                    ||!original.getUUID().equals(replacement.getUUID()))return;
            PortReturn.copy(original.getPersistentData(),replacement.getPersistentData());
            if(!PortKit.isolated(replacement))return;
            for(String tag:List.of(CampaignTeam.MEMBER_TAG,CampaignTeam.DOWN_TAG))
                if(original.getTags().contains(tag))replacement.addTag(tag);
        });
        bus.addListener(PortAdmission::command);
        bus.addListener((PlayerEvent.PlayerChangedDimensionEvent e)->{
            var id=e.getEntity().getUUID();
            unqueue(id);
            PortAtmosphere.cancelHold(id);
        });
        bus.addListener((net.neoforged.neoforge.event.server.ServerStartedEvent e)->PortLocation.get(e.getServer().overworld()));
        bus.addListener((net.neoforged.neoforge.event.server.ServerStoppingEvent e)->{
            var l=e.getServer().overworld();
            var c=current(l);
            if(c!=null)c.close("停服，已中止战役");
            PortAtmosphere.clearLevel(l);
        });
    }
    static Campaign current(ServerLevel l){return ACTIVE.get(l);}
    static boolean eligible(ServerPlayer p){
        Campaign c=current(p.serverLevel());
        return c==null || c.active(p);
    }
    private static void unqueue(UUID id){
        LOBBY.values().forEach(queue->queue.remove(id));
    }
    private static int say(CommandSourceStack s,String msg){
        s.sendSuccess(()->Component.literal("§b[雨港] §f"+msg),false);return 1;
    }
    private static int fail(CommandSourceStack s,String msg){
        s.sendFailure(Component.literal(msg));return 0;
    }
    private static void commands(RegisterCommandsEvent e){
        var root=Commands.literal("rainport");
        root.executes(c->say(c.getSource(),"join 入队 · leave 离队 · status 进度 · support 吊机 · vote 投票 · result 战报"));
        root.then(Commands.literal("anchor").requires(src->src.hasPermission(2)).executes(ctx->{
            var s=ctx.getSource();var l=s.getLevel();
            var error=PortLocation.problem(l);
            if(error!=null)return fail(s,error);
            var description=PortLocation.describe(l);
            if(!PortLocation.get(l).ready(l))return fail(s,description+" · 未找到全部港区标记，请核对平移包和粘贴点。");
            return say(s,description+" · 泊位、信标与天台标记通过。");
        }));
        root.then(Commands.literal("check_client").requires(s->s.hasPermission(2)).executes(ctx->{
            var problem=PortAdmission.clientProblem(ctx.getSource().getPlayerOrException());
            if(problem!=null)throw PortAdmission.denied(problem);
            return 1;
        }));
        root.then(Commands.literal("check_join").requires(s->s.hasPermission(2)).executes(ctx->{
            var problem=PortAdmission.lobbyProblem(ctx.getSource().getPlayerOrException());
            if(problem!=null)throw PortAdmission.denied(problem);
            return 1;
        }));
        root.then(Commands.literal("lobby_ready").requires(s->s.hasPermission(2)).executes(ctx->{
            requireReady(ctx.getSource().getServer().overworld());
            return 1;
        }));
        root.then(Commands.literal("lobby_active").requires(s->s.hasPermission(2))
            .executes(ctx->current(ctx.getSource().getServer().overworld())==null?0:1));
        root.then(Commands.literal("lobby_member").requires(s->s.hasPermission(2)).executes(ctx->{
            var p=ctx.getSource().getPlayerOrException();
            var c=current(ctx.getSource().getServer().overworld());
            return c!=null && c.member(p) ? 1 : 0;
        }));
        root.then(Commands.literal("lobby_start").requires(s->s.hasPermission(2))
            .then(Commands.argument("difficulty",StringArgumentType.word())
                .suggests((ctx,b)->SharedSuggestionProvider.suggest(DIFFICULTIES,b))
                .executes(ctx->start(ctx.getSource(),StringArgumentType.getString(ctx,"difficulty"),true))));
        root.then(Commands.literal("join").executes(ctx->{
            var s=ctx.getSource();var p=s.getPlayerOrException();var l=s.getLevel();
            if(p.serverLevel()!=l)return fail(s,"请在主世界加入雨港战役。");
            String problem=PortAdmission.lobbyProblem(p);
            if(problem!=null)return fail(s,problem);
            if(!valid(l))return fail(s,"雨夜临港尚未就绪，请联系管理员。");
            var queue=LOBBY.computeIfAbsent(l,k->new LinkedHashSet<>());
            if(!queue.contains(p.getUUID())&&queue.size()>=4)return fail(s,"队伍已满。");
            queue.add(p.getUUID());
            return say(s,"已加入准备队伍 "+queue.size()+"/4，管理员使用 /rainport start 开战。");
        }));
        root.then(Commands.literal("leave").executes(ctx->{
            var s=ctx.getSource();var p=s.getPlayerOrException();
            unqueue(p.getUUID());
            // The campaign is owned by the overworld even if a respawn placed the player elsewhere.
            var c=current(p.server.overworld());
            if(c!=null && c.leave(p)){
                PortScenery.hide(c,p);
                say(s,"已退出本局，队伍人数档位保持不变。");
            }
            else if(PortKit.isolated(p)){
                CampaignTeam.returnToPort(p);
                CampaignTeam.restoreMode(p);
            }
            else say(s,"已退出准备队伍。");
            return 1;
        }));
        root.then(Commands.literal("start").requires(s->s.hasPermission(2))
            .executes(ctx->start(ctx.getSource(),"normal",false))
            .then(Commands.argument("difficulty",StringArgumentType.word())
                .suggests((ctx,b)->SharedSuggestionProvider.suggest(DIFFICULTIES,b))
                .executes(ctx->start(ctx.getSource(),StringArgumentType.getString(ctx,"difficulty"),false))));
        root.then(Commands.literal("status").executes(ctx->{
            var s=ctx.getSource();var l=s.getLevel();var c=current(l);
            return say(s,c==null?"待命 · 准备人数 "+LOBBY.getOrDefault(l,Set.of()).size()+"/4":c.report());
        }));
        root.then(Commands.literal("diagnostics").requires(src->src.hasPermission(2)).executes(ctx->{
            var c=current(ctx.getSource().getLevel());
            return say(ctx.getSource(),c==null?"暂无战役":c.diagnostics());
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
            catch(IllegalArgumentException error){
                com.mojang.logging.LogUtils.getLogger().warn("Invalid Rainport balance",error);
                return fail(s,"战役参数暂不可用，请联系管理员。");
            }
        }));
        root.then(Commands.literal("support").executes(ctx->{
            var s=ctx.getSource();var c=current(s.getLevel());
            if(c==null||!c.support(s.getPlayerOrException()))return fail(s,"需保全吊机并等待灼翼可被牵制，终战限一次。");
            return say(s,"吊机牵制成功。");
        }));
        root.then(Commands.literal("stop").requires(s->s.hasPermission(2)).executes(ctx->{
            var s=ctx.getSource();var l=s.getLevel();var c=current(l);
            if(c!=null){
                c.close("已中止战役");
                int waiting=LOBBY.getOrDefault(l,Set.of()).size();
                return say(s,waiting==0?"战役已中止。":"战役已中止，保留独立候场队员 "+waiting+"/4。");
            }
            if(valid(l))PortLocation.get(l).gates(l,-1);
            LOBBY.remove(l);
            return say(s,"独立准备队伍已清空。");
        }));
        e.getDispatcher().register(root);
    }
    private static boolean valid(ServerLevel l){return PortLocation.get(l).ready(l);}
    private static PortBalance requireReady(ServerLevel l) throws CommandSyntaxException {
        if(current(l)!=null)throw PortAdmission.denied("雨港战役进行中，请等待本局结束。");
        String problem=PortLocation.problem(l);
        if(problem!=null){
            com.mojang.logging.LogUtils.getLogger().warn("Rainport location: {}",problem);
            throw PortAdmission.denied("雨夜临港地图暂不可用，请联系管理员。");
        }
        if(!valid(l))throw PortAdmission.denied("雨夜临港尚未就绪，请联系管理员。");
        if(ArenaCommands.current(l)!=null||PortCommands.active(l))
            throw PortAdmission.denied("天台演示进行中，请先结束演示。");
        try{return PortBalance.read(l);}
        catch(IllegalArgumentException error){
            com.mojang.logging.LogUtils.getLogger().warn("Invalid Rainport balance",error);
            throw PortAdmission.denied("战役参数暂不可用，请联系管理员。");
        }
    }
    private static int start(CommandSourceStack s,String mode,boolean fromLobby){
        int diff=DIFFICULTIES.indexOf(mode);
        if(diff<0)return fail(s,"难度可选 normal、hard、hell。");
        var l=fromLobby?s.getServer().overworld():s.getLevel();
        List<ServerPlayer> team;
        PortBalance balance;
        try{
            if(fromLobby){
                // Never fall back to the operator or merge the standalone queue into the lobby.
                team=PortAdmission.lobbyTeam(l,DIFFICULTIES.get(diff));
            }else{
                var queue=LOBBY.getOrDefault(l,Set.of());
                team=l.players().stream().filter(p->p.isAlive()&&!p.isSpectator()&&
                    (queue.isEmpty()?p==s.getEntity():queue.contains(p.getUUID()))).toList();
                if(team.isEmpty()||team.size()>4)return fail(s,"请先让 1 至 4 名玩家使用 /rainport join。");
                // An operator starting a queued team can stay outside the campaign.
                for(var p:team){
                    String problem=PortAdmission.lobbyProblem(p);
                    if(problem!=null)return fail(s,p.getScoreboardName()+" · "+problem);
                }
            }
            balance=requireReady(l);
        }catch(CommandSyntaxException error){
            return fail(s,error.getRawMessage().getString());
        }
        var c=new Campaign(l,team,diff,balance);
        var entries=new LinkedHashMap<ServerPlayer,PortKit.Admission>();
        try{
            for(var p:team)entries.put(p,PortKit.prepare(p));
            for(var e:entries.entrySet())PortKit.enter(e.getKey(),e.getValue());
            ACTIVE.put(l,c);c.start();
            if(team.stream().anyMatch(p->!ShopWire.supported(p)||!c.active(p)||!c.exchange.browsing(p)
                    ||p.distanceToSqr(c.map.SPAWN)>.25))
                throw new IllegalStateException("雨港队员未能全部到达泊位并打开配装。");
        }catch(RuntimeException failure){
            boolean deployed=current(l)==c;
            if(deployed){
                end(l);
                try{c.exchange.sealAll();}
                catch(RuntimeException error){failure.addSuppressed(error);}
            }
            for(var p:entries.keySet())if(PortKit.isolated(p)){
                try{if(deployed)CampaignTeam.returnToPort(p);}
                catch(RuntimeException error){failure.addSuppressed(error);}
                try{CampaignTeam.restoreMode(p);}
                catch(RuntimeException error){failure.addSuppressed(error);}
            }
            if(deployed)try{c.map.gates(l,-1);}
            catch(RuntimeException error){failure.addSuppressed(error);}
            com.mojang.logging.LogUtils.getLogger().warn("Campaign entry aborted",failure);
            return fail(s,"未能完成雨港入场。请检查传送、背包、合成栏和枪包，关闭容器后再试。");
        }
        for(var p:team){
            PortAdmission.releaseQueues(p);
            unqueue(p.getUUID());
        }
        if(!fromLobby)LOBBY.remove(l);
        return say(s,c.report());
    }
    static void end(ServerLevel l){
        var c=ACTIVE.remove(l);
        if(c!=null)PortScenery.clear(c);
    }
    private static void tick(LevelTickEvent.Post event){
        if(event.getLevel() instanceof ServerLevel l){
            PortAtmosphere.tickPending(l);
            var c=current(l);
            if(c!=null){c.tick();PortScenery.tick(c);}
        }
    }
    private static void unload(LevelEvent.Unload event){
        if(event.getLevel() instanceof ServerLevel l){LOBBY.remove(l);end(l);PortAtmosphere.clearLevel(l);PortLocation.unload(l);}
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
            }else if(source instanceof PortMob||source instanceof WaveSoldier||source instanceof ScorchwingEntity
                    ||source instanceof ServerPlayer shooter && c.member(shooter))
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
            unqueue(p.getUUID());
            PortAtmosphere.cancelHold(p.getUUID());
            var c=current(p.server.overworld());
            if(c!=null){PortScenery.hide(c,p);c.disconnected(p);}
        }
    }
    private static void respawn(PlayerEvent.PlayerRespawnEvent event){
        if(!(event.getEntity() instanceof ServerPlayer p)||!PortKit.isolated(p))return;
        if(p.getPersistentData().getBoolean(PortReturn.DEFERRED)){
            CampaignTeam.returnToPort(p);
            CampaignTeam.restoreMode(p);
            return;
        }
        // InventoryFree can reduce the unlocked count on death. This listener
        // runs after its respawn handling and changes only the campaign slots.
        var c=current(p.server.overworld());
        if(c!=null&&c.member(p)&&!PortKit.ensureLoadoutSlots(p)){
            c.leave(p);
            PortScenery.hide(c,p);
        }
    }
    private static void login(PlayerEvent.PlayerLoggedInEvent event){
        if(event.getEntity() instanceof ServerPlayer p){
            // A respawn can put this connection outside the world owning its seat.
            // Release that seat before returning gear or the next retry can overwrite it.
            var c=current(p.server.overworld());
            if(c!=null&&c.member(p)){
                boolean present=p.serverLevel()==c.level&&PortKit.isolated(p);
                boolean supported=present&&ShopWire.supported(p);
                if(supported&&PortKit.ensureLoadoutSlots(p))c.rejoin(p);
                else{
                    c.leave(p);
                    PortScenery.hide(c,p);
                    p.sendSystemMessage(Component.literal(present&&!supported
                            ?"§e当前客户端不支持雨夜临港，已退出本局。"
                            :"§e无法恢复雨夜临港入场状态，已退出本局。"));
                }
            }else if(PortKit.isolated(p)){
                CampaignTeam.returnToPort(p);
                CampaignTeam.restoreMode(p);
            }
        }
    }
    private Rainport(){}
}
