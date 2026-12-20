package com.sandrone.scorchwing;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.storage.LevelResource;

/** One private, bounded recap per player. Diagnostic files never contain names, player IDs or items. */
final class PortArchive {
    private static final String KEY="cs2scorchwing:rainport_result_9";
    private static final Gson JSON=new GsonBuilder().disableHtmlEscaping().create();
    private record Entry(String run,PortResult result){}
    private static Entry read(ServerPlayer p){
        String raw=p.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG).getString(KEY);
        if(raw.isEmpty())return null;
        try{
            Entry entry=JSON.fromJson(raw,Entry.class);
            if(entry!=null && entry.result()!=null && entry.result.records().size()==3 &&
                    entry.result.members().size()<=4 && entry.result.self()>=0 &&
                    entry.result.self()<entry.result.members().size())return entry;
        }catch(RuntimeException error){
            com.mojang.logging.LogUtils.getLogger().warn("Invalid Rainport recap",error);
        }
        return null;
    }
    static int view(ServerPlayer p){
        var entry=read(p);
        if(entry==null){
            p.sendSystemMessage(Component.literal("§e还没有战报。完成一场战役后再查看。"));return 0;
        }
        // A former participant can still read the saved recap after uninstalling the client.
        var result=entry.result();
        if(!ShopWire.results(p,result)){
            String rating="—".equals(result.grade())?"不计分":result.grade()+" · "+result.score()+" 分";
            p.sendSystemMessage(Component.literal("§b[雨港] §f"+result.difficulty()+" · "+result.result()
                    +" · "+rating+" · 完成 "+result.cleared()+"/15 波 · "+result.totalSeconds()+" 秒"));
        }
        return 1;
    }
    static void store(ServerPlayer p,String run,PortResult team,int self,int difficulty,
                      boolean rankedWin,boolean noDown,boolean noTicket){
        var old=read(p);
        if(old!=null&&run.equals(old.run))return;
        var records=new ArrayList<PortResult.Best>(3);
        for(int i=0;i<3;i++){
            var best=old==null?new PortResult.Best(PortBalance.NAMES.get(i),0,0,"—",false,false,false)
                              :old.result.records().get(i);
            if(i==difficulty&&rankedWin){
                var bestGrade=best.wins()==0||CampaignStats.rank(team.grade())>CampaignStats.rank(best.grade())
                        ?team.grade():best.grade();
                // A pre-0.9.1 diagnostic finish could leave an unbeatable zero time.
                int fastest=best.seconds()<=0?team.totalSeconds():Math.min(team.totalSeconds(),best.seconds());
                best=new PortResult.Best(best.difficulty(),best.wins()+1,fastest,bestGrade,
                        best.noDown()||noDown,best.noTicket()||noTicket,best.noRetry()||team.retries()==0);
            }
            records.add(best);
        }
        var summary=new PortResult(team.result(),team.difficulty(),team.grade(),team.score(),team.party(),
                team.retries(),team.flags(),team.cleared(),team.totalSeconds(),team.actSeconds(),team.phaseSeconds(),
                team.bossSeconds(),team.members(),self,records);
        var tag=p.getPersistentData();
        CompoundTag saved=tag.getCompound(Player.PERSISTED_NBT_TAG);
        saved.putString(KEY,JSON.toJson(new Entry(run,summary)));
        tag.put(Player.PERSISTED_NBT_TAG,saved);
        ShopWire.results(p,summary);
    }
    static boolean export(ServerLevel level,String run,Object metrics){
        var dir=level.getServer().getWorldPath(LevelResource.ROOT).resolve("rainport/runs");
        try{
            Files.createDirectories(dir);
            Files.writeString(dir.resolve(run+".json"),JSON.toJson(metrics)+"\n",StandardOpenOption.CREATE_NEW);
            return true;
        }catch(IOException|RuntimeException bad){
            com.mojang.logging.LogUtils.getLogger().warn("Could not save Rainport run {}",run,bad);return false;
        }
    }
    private PortArchive(){}
}
