package com.sandrone.scorchwing;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.util.List;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.coordinates.Vec3Argument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

final class PortCommands {
    static void register(RegisterCommandsEvent event){
        var root=Commands.literal("portmob").requires(s->s.hasPermission(2) && Rainport.current(s.getLevel())==null);
        root.executes(ctx->say(ctx.getSource(),"spawn <id> <x y z> [1..4] | pose <id> <x y z> <clip> | lineup | clear | status"));
        for(boolean pose:new boolean[]{false,true}){
            var pos=Commands.argument("pos",Vec3Argument.vec3());
            if(pose){
                pos.then(Commands.argument("clip",StringArgumentType.word())
                        .suggests((c,b)->SharedSuggestionProvider.suggest(PortMob.CLIPS,b))
                        .executes(c->spawn(c,1,StringArgumentType.getString(c,"clip"))));
            }else{
                pos.executes(c->spawn(c,1,null)).then(Commands.argument("act",IntegerArgumentType.integer(1,4))
                        .executes(c->spawn(c,IntegerArgumentType.getInteger(c,"act"),null)));
            }
            root.then(Commands.literal(pose?"pose":"spawn").then(Commands.argument("id",StringArgumentType.word())
                    .suggests((c,b)->SharedSuggestionProvider.suggest(PortTypes.TYPES.keySet(),b)).then(pos)));
        }
        root.then(Commands.literal("clear").executes(c->{
            var src=c.getSource(); var l=src.getLevel();var mobs=roster(l);
            mobs.forEach(m->{m.combat.release();m.discard();});
            PortHazards.clear(l);
            return say(src,"清除 "+mobs.size()+" 名敌人及所有待结算危险。");
        }));
        root.then(Commands.literal("lineup").executes(c->{
            var src=c.getSource();var l=src.getLevel();
            if(active(l))return fail(src,"请先执行 /portmob clear");
            int i=0;
            for(var k:PortKind.values()){
                Vec3 p=PortLocation.get(l).at(229.5+3*i++,107,65.5);
                if(add(src,k.id,p,1,"idle")==0)return 0;
            }
            return say(src,"七种敌人正在演示待机动作。");
        }));
        root.then(Commands.literal("status").executes(c->{
            var src=c.getSource();var l=src.getLevel();var mobs=roster(l);
            mobs.forEach(m->say(src,m.status()));
            return say(src,"实体 "+mobs.size()+"  危险区 "+PortHazards.count(l));
        }));
        event.getDispatcher().register(root);
    }
    private static List<PortMob> roster(ServerLevel l){return l.getEntitiesOfClass(PortMob.class,Arena.of(l).SEARCH);}
    static boolean active(ServerLevel l){return !roster(l).isEmpty()||PortHazards.count(l)>0;}
    private static int spawn(CommandContext<CommandSourceStack> c,int act,String clip) throws CommandSyntaxException {
        return add(c.getSource(),StringArgumentType.getString(c,"id"),Vec3Argument.getVec3(c,"pos"),act,clip);
    }
    private static int add(CommandSourceStack src,String id,Vec3 at,int act,String clip){
        var l=src.getLevel();
        if(!PortTypes.TYPES.containsKey(id)||clip!=null&&!PortMob.CLIPS.contains(clip))return fail(src,"未知敌人或动作。");
        var arena=Arena.of(l);
        if(!arena.ready(l))return fail(src,"未检测到雨夜临港天台，请核对主世界部署坐标。");
        if(!arena.inside(at)||Math.abs(at.y-arena.Y)>.01)return fail(src,"请选择雨港天台内 Y="+arena.Y+" 的落脚点。");
        if(ArenaCommands.current(l)!=null)return fail(src,"请先用 /scorchwing remove 结束灼翼测试。");
        var all=roster(l);
        if(id.equals("winch")&&all.stream().anyMatch(m->m.kind==PortKind.WINCH))return fail(src,"同场只允许一名牵引者。");
        if(all.size()>=32)return fail(src,"试验场已满，请先清场。");
        var mob=PortTypes.TYPES.get(id).get().create(l);
        if(mob==null)return fail(src,"无法创建实体。");
        mob.moveTo(at.x,at.y,at.z,0,0);
        mob.setup(act,clip);
        if(!l.noCollision(mob) || l.noBlockCollision(mob,mob.getBoundingBox().move(0,-.12,0)))
            return fail(src,"该点无支撑或被障碍物占用。");
        if(!l.addFreshEntity(mob))return fail(src,"实体加入试验场失败。");
        return say(src,mob.status());
    }
    private static int say(CommandSourceStack src,String message){
        src.sendSuccess(()->Component.literal("[雨港] "+message),false);return 1;
    }
    private static int fail(CommandSourceStack src,String message){
        src.sendFailure(Component.literal("[雨港] "+message));return 0;
    }
    private PortCommands(){}
}
