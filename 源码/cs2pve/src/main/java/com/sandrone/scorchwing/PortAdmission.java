package com.sandrone.scorchwing;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.CommandEvent;

/** Optional integration with the existing mode queues. No dependency on another mod's classes. */
final class PortAdmission {
    static CommandSyntaxException denied(String reason){
        return new SimpleCommandExceptionType(Component.literal(reason)).create();
    }

    // Check the client before the lobby changes any existing team assignment.
    static String clientProblem(ServerPlayer p){
        if(p.isFakePlayer()||p.connection==null||p.hasDisconnected()||p.isRemoved()||p.server.getPlayerList().getPlayer(p.getUUID())!=p)
            return "玩家不在线，请重新核对队伍。";
        return ShopWire.supported(p)?null:"请用更新器安装或更新雨夜临港模组，移除旧版独立灼翼后重启游戏。";
    }

    // Read-only. The lobby still has its own menu open while the player readies.
    static String lobbyProblem(ServerPlayer p){
        String problem=clientProblem(p);
        if(problem!=null)return problem;
        if(p.serverLevel()!=p.server.overworld())return "请先返回主世界，再准备雨港战役。";
        if(!p.isAlive())return "请先复活，再准备雨港战役。";
        if(p.isSpectator())return "请先退出观战模式，再准备雨港战役。";
        if(Rainport.current(p.serverLevel())!=null)return "雨港战役进行中，请等待本局结束。";
        if(PortKit.isolated(p))return "上次雨港背包尚未返还，请先重新登录。";
        if(busy(p))return "请先退出其他对局并完成物品返还，再准备雨港战役。";
        return null;
    }

    // Both callbacks are mandatory and only valid inside cs2shop's synchronous
    // launch window. Check every online UUID before accepting the exact roster.
    static List<ServerPlayer> lobbyTeam(ServerLevel level,String difficulty) throws CommandSyntaxException {
        var server=level.getServer();
        var dispatcher=server.getCommands().getDispatcher();
        if(dispatcher.findNode(List.of("cs2lobby","rainport_size"))==null
                ||dispatcher.findNode(List.of("cs2lobby","rainport_member"))==null)
            throw denied("大厅缺少雨港名单接口，请同步更新 cs2shop。");
        var console=server.createCommandSourceStack().withPermission(2).withSuppressedOutput();
        int expected=dispatcher.execute("cs2lobby rainport_size "+difficulty,console);
        if(expected<1||expected>4)throw denied("请在大厅选择雨夜临港，确认难度并由 1 至 4 人准备后开赛。");
        var team=new ArrayList<ServerPlayer>(expected);
        for(var p:server.getPlayerList().getPlayers()){
            var source=p.createCommandSourceStack().withPermission(2).withSuppressedOutput();
            int member=dispatcher.execute("cs2lobby rainport_member",source);
            if(member==0)continue;
            if(member!=1)throw denied("大厅未能确认雨港队员，请重新准备。");
            String problem=lobbyProblem(p);
            if(problem!=null)throw denied(p.getScoreboardName()+" · "+problem);
            if(!PortKit.clearHands(p))
                throw denied(p.getScoreboardName()+" · 请先关闭容器、清空合成栏和鼠标物品并停止使用物品。");
            team.add(p);
        }
        if(team.size()!=expected)throw denied("雨港名单已变化，请核对在线队员并重新准备。");
        return List.copyOf(team);
    }

    static boolean busy(ServerPlayer p){
        var tags=p.getTags();
        if(tags.contains("cs2_raid_member")||tags.contains("cs2_icebreaker")
                ||tags.contains("cs2_terminal_member")||tags.contains("cs2_terminal")
                ||tags.contains("cs2_hunt_member")||p.getPersistentData().contains("cs2hunt:entry_inventory"))return true;
        var team=p.getTeam();
        if(team!=null&&(team.getName().startsWith("cs2dm_")
                ||List.of("cs2_t","cs2_ct","cs2_cast").contains(team.getName())))return true;
        var board=p.server.getScoreboard();
        for(String key:List.of("cs2_pve","cs2_dm","cs2_inmatch")){
            var objective=board.getObjective(key);
            var score=objective==null?null:board.getPlayerScoreInfo(p,objective);
            if(score!=null&&score.value()>0)return true;
        }
        return !optional(p,"cs2inventory","can_raid");
    }

    static void releaseQueues(ServerPlayer p){
        // Entry is already committed. A stale third-party queue must not roll back
        // the active squad or prevent other queues from being cleared.
        boolean released=optional(p,"cs2lobby","clear_seat");
        released&=optional(p,"cs2challenge","release_queue");
        released&=optional(p,"cs2dm","release_queue");
        if(!released)com.mojang.logging.LogUtils.getLogger().warn("Rainport could not release every prior queue for {}",p.getUUID());
    }
    private static boolean optional(ServerPlayer p,String root,String action){
        var dispatcher=p.server.getCommands().getDispatcher();
        if(dispatcher.findNode(List.of(root,action))==null)return true;
        try{
            var source=p.createCommandSourceStack().withPermission(2).withSuppressedOutput();
            return dispatcher.execute(root+" "+action,source)==1;
        }catch(CommandSyntaxException|RuntimeException error){
            com.mojang.logging.LogUtils.getLogger().warn("Rainport queue check failed for {}",root,error);
            return false;
        }
    }

    // Only intercept direct entry attempts from a player already using a campaign inventory.
    static void command(CommandEvent event){
        var context=event.getParseResults().getContext();
        if(!(context.getSource().getEntity() instanceof ServerPlayer p)||!PortKit.isolated(p))return;
        var nodes=context.getNodes();
        if(nodes.size()<2)return;
        String root=nodes.get(0).getNode().getName(), action=nodes.get(1).getNode().getName();
        if((root.equals("cs2raid")&&(action.equals("join")||action.equals("shop")))
                ||((root.equals("cs2challenge")||root.equals("cs2dm"))&&action.equals("join"))
                ||(root.equals("cs2lobby")&&action.equals("click")&&nodes.size()>2
                    && nodes.get(2).getRange().get(event.getParseResults().getReader()).strip().matches("(ready|team)(\\s.*)?"))){
            event.setCanceled(true);
            p.sendSystemMessage(Component.literal("请先用 /rainport leave 退出雨港战役。"));
        }
    }
    private PortAdmission(){}
}
