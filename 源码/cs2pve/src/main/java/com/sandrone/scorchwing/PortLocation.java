package com.sandrone.scorchwing;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.util.IdentityHashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.level.Level;

/** The whole layout (including live entities) stays in one frame until a world restart. */
final class PortLocation {
    private static final ResourceLocation ANCHOR=ResourceLocation.fromNamespaceAndPath("rainport","placement.json");
    private static final ResourceLocation LEGACY=ResourceLocation.fromNamespaceAndPath("rainport","function/bounds/check.mcfunction");
    private static final Map<ServerLevel,Placement> WORLDS=new IdentityHashMap<>();
    private record Placement(ResourceManager source,PortMap map,boolean explicit,String error){}

    private static int number(JsonObject o,String key){
        var n=o.getAsJsonPrimitive(key);
        if(n==null||!n.isNumber()||!n.getAsString().matches("-?[0-9]{1,8}"))
            throw new IllegalArgumentException(key);
        return Integer.parseInt(n.getAsString());
    }
    private static Placement load(ResourceManager resources){
        var original=new PortMap(34,65,283);
        if(resources.getResource(LEGACY).isPresent())
            return new Placement(resources,original,false,"发现旧版全服越界函数！停服移走旧 rainport 目录和 ZIP，再安装新版平移包。");
        var configs=resources.getResourceStack(ANCHOR);
        if(configs.isEmpty())return new Placement(resources,original,false,null);
        if(configs.size()!=1)
            return new Placement(resources,original,false,"有多份雨港平移包，请只启用一份并重启。");
        try(var reader=configs.getFirst().openAsReader()){
            var o=JsonParser.parseReader(reader).getAsJsonObject();
            if(o.size()!=4 || number(o,"version")!=1)throw new IllegalArgumentException("version");
            int x=number(o,"x"),y=number(o,"y"),z=number(o,"z");
            if(Math.min(x-66,z-315)<-29999984||Math.max(x+365,z+52)>=29999984)
                throw new IllegalArgumentException("horizontal limits");
            return new Placement(resources,new PortMap(x,y,z),true,null);
        }catch(IOException|RuntimeException error){
            return new Placement(resources,original,false,"雨港 placement.json 无效，请用 relocate.py 重新生成并重启。");
        }
    }

    private static Placement placement(ServerLevel level){
        var resources=level.getServer().getResourceManager();
        var previous=WORLDS.get(level);
        if(previous!=null && previous.source==resources)return previous;
        var next=load(resources);
        // Never shift a running campaign, its cleanup, or a rooftop demo during /reload.
        if(previous!=null){
            String error=next.error;
            if(error==null && !previous.map.SPAWN.equals(next.map.SPAWN))
                error="检测到雨港锚点变更。请结束当前战役并重启服务器后再开局。";
            next=new Placement(resources,previous.map,next.explicit,error);
        }
        WORLDS.put(level,next);
        if(next.error!=null)LogUtils.getLogger().error("Rainport: {}",next.error);
        return next;
    }

    static PortMap get(ServerLevel level){return placement(level).map;}
    static void unload(ServerLevel level){WORLDS.remove(level);}
    static String problem(ServerLevel level){
        if(level.dimension()!=Level.OVERWORLD)return "雨港战役仅支持主世界。";
        var config=placement(level);
        if(config.error!=null)return config.error;
        var map=config.map;
        var min=map.block(-32,48,-32);
        var max=map.block(399,143,335); // Includes the flight corridor above the roof.
        if(min.getY()<level.getMinBuildHeight()||max.getY()>=level.getMaxBuildHeight())
            return "港区或天台净空超出世界高度。";
        var border=level.getWorldBorder();
        if(!border.isWithinBounds(min)||!border.isWithinBounds(max))
            return "港区范围超出当前世界边界。";
        return null;
    }
    static boolean valid(ServerLevel level){
        return Rainport.current(level)!=null || problem(level)==null;
    }
    static String describe(ServerLevel level){
        var config=placement(level);
        var m=config.map;
        return (config.explicit?"数据包":"默认原址")+" · 锚点 "+BlockPos.containing(m.SPAWN).toShortString()
            +" · 偏移 "+m.dx+" "+m.dy+" "+m.dz
            +" · 粘贴范围 "+m.block(-32,48,-32).toShortString()+" 至 "+m.block(399,116,335).toShortString()
            +" · 天台净空至 Y="+(143+m.dy);
    }
    private PortLocation(){}
}
