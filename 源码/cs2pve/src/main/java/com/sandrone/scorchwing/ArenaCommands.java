package com.sandrone.scorchwing;

import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import java.util.function.Consumer;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

final class ArenaCommands {
    static void register(RegisterCommandsEvent event){
        var root=Commands.literal("scorchwing").requires(s->s.hasPermission(2) && Rainport.current(s.getLevel())==null);
        root.executes(ctx->ok(ctx.getSource(),"enter | spawn | start | status | cast | phase | debug | safe | animation | land | reset | remove"));
        root.then(Commands.literal("land").executes(ctx->use(ctx,b->b.encounter.land())));
        root.then(Commands.literal("spawn").executes(ctx->spawn(ctx.getSource())));
        root.then(Commands.literal("enter").executes(ctx->{
            var src=ctx.getSource();
            var player=src.getPlayerOrException();
            String problem=PortAdmission.clientProblem(player);
            if(problem!=null)return fail(src,problem);
            var l=src.getLevel();
            var map=PortLocation.get(l);
            if(!map.arena.ready(l))return fail(src,"未检测到雨夜临港天台，请核对部署坐标。");
            var at=map.ENTRY;
            var feet=BlockPos.containing(at);
            if(!l.isEmptyBlock(feet) || !l.isEmptyBlock(feet.above()))return fail(src,"天台入口被阻挡");
            player.teleportTo(l,at.x,at.y,at.z,180,0);
            return ok(src,"已进入天台。使用 spawn 召唤，再用 start 开始。");
        }));
        root.then(Commands.literal("cast").then(Commands.argument("skill",StringArgumentType.word())
            .suggests((ctx,b)->SharedSuggestionProvider.suggest(Encounter.CASTS,b))
            .executes(ctx->{
                var src=ctx.getSource();var boss=current(src.getLevel());
                if(boss==null)return fail(src,"请先召唤灼翼");
                String skill=StringArgumentType.getString(ctx,"skill");
                if(!boss.encounter.cast(skill,true))return fail(src,"技能名无效或处于黑闪保护、处决或死亡阶段");
                return ok(src,boss.report());
            })));
        root.then(Commands.literal("phase").then(Commands.argument("n",IntegerArgumentType.integer(1,3))
            .executes(ctx->use(ctx,b->b.encounter.forcePhase(IntegerArgumentType.getInteger(ctx,"n"))))));
        root.then(Commands.literal("start").executes(ctx->use(ctx,b->b.encounter.start(ctx.getSource().getLevel()))));
        root.then(Commands.literal("reset").executes(ctx->use(ctx,b->b.encounter.reset(ctx.getSource().getLevel()))));
        for(boolean on:new boolean[]{true,false}){
            root.then(Commands.literal("debug").then(Commands.literal(on?"on":"off")
                .executes(ctx->use(ctx,b->b.encounter.debug=on))));
            root.then(Commands.literal("safe").then(Commands.literal(on?"on":"off")
                .executes(ctx->use(ctx,b->b.encounter.safe=on))));
        }
        root.then(Commands.literal("remove").executes(ctx->use(ctx,b->{b.discard();})));
        root.then(Commands.literal("status").executes(ctx->use(ctx,b->{})));
        root.then(Commands.literal("animation")
            .then(Commands.argument("clip",StringArgumentType.word())
                .suggests((ctx,b)->SharedSuggestionProvider.suggest(ScorchwingEntity.CLIPS,b))
                .executes(ctx->{
                    String clip=StringArgumentType.getString(ctx,"clip");
                    if(!ScorchwingEntity.CLIPS.contains(clip))return fail(ctx.getSource(),"未知动作");
                    return use(ctx,b->b.encounter.preview(clip));
                })));
        event.getDispatcher().register(root);
    }
    static ScorchwingEntity current(ServerLevel level){
        return level.getEntitiesOfClass(ScorchwingEntity.class,Arena.of(level).SEARCH,b->!b.isRemoved()).stream().findFirst().orElse(null);
    }
    static int spawn(CommandSourceStack src){
        ServerLevel l=src.getLevel();
        if(!Arena.of(l).ready(l))return fail(src,"未检测到雨夜临港天台，请核对主世界部署坐标。");
        if(current(l)!=null)return fail(src,"天台已有灼翼，使用 /scorchwing status 查看。");
        if(PortCommands.active(l))return fail(src,"先用 /portmob clear 清场，再召唤灼翼。");
        var boss=new ScorchwingEntity(l);
        boss.encounter.reset(l);
        if(!l.addFreshEntity(boss))return fail(src,"实体加入世界失败");
        return ok(src,boss.report());
    }
    static int use(CommandContext<CommandSourceStack> ctx,Consumer<ScorchwingEntity> action){
        var s=ctx.getSource();var b=current(s.getLevel());
        if(b==null)return fail(s,"没有已加载的灼翼，先执行 /scorchwing spawn。");
        action.accept(b);
        return ok(s,b.isRemoved()?"已移除灼翼":b.report());
    }
    static int ok(CommandSourceStack src,String m){
        src.sendSuccess(()->Component.literal("[灼翼] "+m),false);return 1;
    }
    static int fail(CommandSourceStack src,String m){src.sendFailure(Component.literal("[灼翼] "+m));return 0;}
}
