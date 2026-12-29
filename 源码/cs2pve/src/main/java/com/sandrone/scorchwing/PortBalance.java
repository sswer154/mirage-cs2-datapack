package com.sandrone.scorchwing;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.storage.LevelResource;

/** A single, bounded experimental variable. Loaded once before inventory isolation. */
record PortBalance(String parameter,int act,int percent) {
    static final PortBalance DEFAULT=new PortBalance("baseline",0,100);
    private static final List<String> PER_ACT=List.of("mobHealth","mobDamage","batchInterval");
    static final List<String> NAMES=List.of("普通","困难","地狱");

    PortBalance {
        if("baseline".equals(parameter)){
            if(act!=0||percent!=100)throw new IllegalArgumentException("基准应使用 act=0、percent=100");
        }else{
            if("bossHealth".equals(parameter)){
                if(act!=4)throw new IllegalArgumentException("灼翼生命只能指定第四幕");
            }else if(!PER_ACT.contains(parameter)||act<1||act>4){
                throw new IllegalArgumentException("请指定有效参数和幕次 1–4");
            }
            if(percent<80||percent>120)throw new IllegalArgumentException("percent 需在 80–120 之间");
        }
    }
    private static int number(JsonObject o,String key){
        var v=o.getAsJsonPrimitive(key);
        if(v==null||!v.isNumber())throw new IllegalArgumentException("缺少整数 "+key);
        String raw=v.getAsString();
        if(!raw.matches("[0-9]{1,3}"))throw new IllegalArgumentException("无效整数 "+key);
        return Integer.parseInt(raw);
    }
    static PortBalance read(ServerLevel l){
        Path path=l.getServer().getWorldPath(LevelResource.ROOT).resolve("serverconfig/rainport-balance.json");
        if(Files.notExists(path))return DEFAULT;
        try{
            if(Files.size(path)>4096)throw new IOException("oversize");
            var json=JsonParser.parseString(Files.readString(path)).getAsJsonObject();
            if(json.size()!=3||!json.has("parameter")||!json.getAsJsonPrimitive("parameter").isString())
                throw new IllegalArgumentException("字段不符");
            var result=new PortBalance(json.get("parameter").getAsString(),number(json,"act"),number(json,"percent"));
            return result.percent==100?DEFAULT:result;
        }catch(IOException|RuntimeException bad){
            throw new IllegalArgumentException("无法读取 serverconfig/rainport-balance.json，请检查参数、幕次和百分比或移走文件恢复基准。",bad);
        }
    }
    double factor(String key,int chapter){return parameter.equals(key)&&act==chapter?percent/100d:1;}
    int boss(int players,int difficulty){
        return (int)Math.round(players*new int[]{3000,3240,3450}[difficulty]*factor("bossHealth",4));
    }
    boolean standard(){return equals(DEFAULT);}
    String label(){return standard()?"标准基线":"试调 · 第 "+act+" 幕 "+parameter+" ×"+percent+"%";}
    String describe(int n,int d){
        var plan=new WavePlan(n,d,this);
        var rows=new java.util.StringJoiner("　");
        for(int w:new int[]{1,5,9,14}){
            int a=WavePlan.act(w);
            rows.add(Math.round(PortKind.base(a)*plan.hpScale(a))+" HP / "+String.format(Locale.ROOT,"%.2f",PortKind.melee(a)*plan.attackScale(a))+" 伤害 / "+plan.interval(w)+" 刻");
        }
        return (standard()?"标准规则":"自定义规则，本局不更新最佳纪录")+" · "+n+" 人"+NAMES.get(d)+" · 灼翼 "+boss(n,d)+" HP\n普通敌人生命 / 近战 / 批间隔\n"+rows;
    }
}
