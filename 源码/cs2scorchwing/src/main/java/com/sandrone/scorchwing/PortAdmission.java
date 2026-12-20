package com.sandrone.scorchwing;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.CommandEvent;

/** Optional integration with the existing mode queues. No dependency on another mod's classes. */
final class PortAdmission {
    static boolean busy(ServerPlayer p){
        var tags=p.getTags();
        if(tags.contains("cs2_raid_member")||tags.contains("cs2_icebreaker"))return true;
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
        if(!optional(p,"cs2lobby","clear_seat") || !optional(p,"cs2challenge","release_queue")
                || !optional(p,"cs2dm","release_queue"))
            throw new IllegalStateException("无法释放其他玩法的准备席位");
    }
    private static boolean optional(ServerPlayer p,String root,String action){
        var dispatcher=p.server.getCommands().getDispatcher();
        if(dispatcher.findNode(List.of(root,action))==null)return true;
        try{
            var source=p.createCommandSourceStack().withPermission(2).withSuppressedOutput();
            return dispatcher.execute(root+" "+action,source)==1;
        }catch(CommandSyntaxException error){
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
