package com.sandrone.scorchwing;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import java.util.*;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/** One campaign owns both ballots. Old chat buttons can never cast a vote in a later round. */
final class CampaignVote {
    private static final int POLL=30*20, COUNTDOWN=15*20;
    private final Campaign c;
    private Ballot rally,abandon;
    private long nextRally,nextAbandon;
    private Route offered;
    private String invitation="";

    CampaignVote(Campaign c){this.c=c;}

    private record Route(Vec3 destination,int radius,List<Vec3> previous){
        Route(Vec3 destination,int radius,Vec3... previous){this(destination,radius,List.of(previous));}
        boolean arrived(ServerPlayer p){return p.distanceToSqr(destination)<=radius*radius;}
        boolean majority(List<ServerPlayer> team){return team.stream().filter(this::arrived).count()>team.size()/2;}
    }

    private static final class Ballot {
        final String token=UUID.randomUUID().toString();
        final String proposer;
        final Route route; // null for abandonment
        final Set<UUID> voters=new HashSet<>(),yes=new HashSet<>(),no=new HashSet<>();
        final Map<UUID,Vec3> waiting=new HashMap<>();
        long deadline;
        boolean counting;
        Ballot(ServerPlayer p,Route route,List<ServerPlayer> team,long now){
            proposer=p.getScoreboardName();this.route=route;deadline=now+POLL;
            for(var q:team)voters.add(q.getUUID());
            if(route!=null)yes.add(p.getUUID());
        }
        int required(){return route==null?voters.size():voters.size()/2+1;}
        String name(){return route==null?"全队放弃":"集合";}
        String tally(){return name()+" · 同意 "+yes.size()+"/"+required()+" · 反对 "+no.size();}
    }

    static void commands(LiteralArgumentBuilder<CommandSourceStack> root){
        for(String name:List.of("rally","abandon","vote")){
            var command=Commands.literal(name).executes(ctx->run(ctx.getSource(),name,"",false));
            if(name.equals("rally")){
                command.then(Commands.argument("invitation",StringArgumentType.word())
                    .executes(ctx->run(ctx.getSource(),name,StringArgumentType.getString(ctx,"invitation"),false)));
            }else if(name.equals("vote")){
                var id=Commands.argument("id",StringArgumentType.word());
                for(String choice:List.of("yes","no")){
                    id.then(Commands.literal(choice).executes(ctx->run(ctx.getSource(),name,
                        StringArgumentType.getString(ctx,"id"),choice.equals("yes"))));
                }
                command.then(id);
            }
            root.then(command);
        }
    }
    private static int run(CommandSourceStack src,String action,String token,boolean yes)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        var p=src.getPlayerOrException();
        var campaign=Rainport.current(p.serverLevel());
        if(campaign==null || !campaign.member(p))return error(p,"请先加入本局。");
        var votes=campaign.votes;
        return switch(action){
            case "rally" -> token.isEmpty()||token.equals(votes.invitation)&&votes.offered.equals(votes.route())
                ?votes.start(p,false):error(p,"集合邀请已失效。");
            case "abandon" -> votes.start(p,true);
            default -> token.isEmpty()?votes.review(p):votes.cast(p,token,yes);
        };
    }
    private static int error(ServerPlayer p,String message){
        p.sendSystemMessage(Component.literal("§e[雨港] "+message));return 0;
    }
    private static Component button(String label,String command){
        return Component.literal(label).withStyle(s->s.withClickEvent(
            new ClickEvent(ClickEvent.Action.RUN_COMMAND,"/rainport "+command)));
    }
    private int prompt(ServerPlayer p,Ballot b){
        if(!b.voters.contains(p.getUUID()))return error(p,"你不在这次投票名单内。");
        if(b.counting){
            p.sendSystemMessage(Component.literal("§b集合已通过 · "+seconds(b.deadline)+" 秒后转移安全区内的空闲队员。"));
            return 1;
        }
        String cmd="vote "+b.token+" ";
        String detail=b.route==null?"全员确认后结束本局，个人退出用 /rainport leave。":"过半通过后倒计时 15 秒，仅转移上一安全区的空闲队员。";
        String choice=b.yes.contains(p.getUUID())?"已同意":b.no.contains(p.getUUID())?"已反对":"未投票";
        p.sendSystemMessage(Component.literal("§6"+b.proposer+" 发起"+b.tally()+" · "+seconds(b.deadline)+" 秒\n§f"+detail+"\n§7"+choice)
            .append(button("  §a[同意]",cmd+"yes")).append(button("  §c[反对]",cmd+"no")));
        return 1;
    }
    private long seconds(long until){return Math.max(0,Math.ceilDiv(until-c.now(),20));}
    private int review(ServerPlayer p){
        if(rally==null&&abandon==null)return error(p,"暂无投票。/rainport rally 集合 · /rainport abandon 全队放弃");
        if(rally!=null)prompt(p,rally);
        if(abandon!=null)prompt(p,abandon);
        return 1;
    }

    // The previous safe areas are explicit. A player far behind, en route or beyond a gate
    // cannot use a majority vote as a general-purpose teleport.
    private Route route(){
        return switch(c.state){
            case APPROACH -> c.cleared!=c.wave-1?null:switch(c.wave){
                case 1 -> new Route(c.map.PIER,6,c.map.SPAWN);
                case 2 -> new Route(c.map.YARD,6,c.map.PIER,c.map.SHOP1);
                case 5 -> new Route(c.map.OUTPOST,6,c.map.VALVE,c.map.DOCK,c.map.SHOP1);
                case 6 -> new Route(c.map.GANTRY,6,c.map.OUTPOST);
                case 8 -> new Route(c.map.LOADING,6,c.map.CRANE,c.map.SHOP2);
                case 9 -> new Route(c.map.DEPOT,6,c.map.LOADING,c.map.BEND,c.map.SHOP2);
                case 10 -> new Route(c.map.TANKS,6,c.map.DEPOT);
                case 11 -> new Route(c.map.SORTING,6,c.map.BEACON,c.map.SHOP3);
                case 13 -> new Route(c.map.TRAILER,6,c.map.SORTING,c.map.SHOP3);
                case 14 -> new Route(c.map.PLAZA,6,c.map.TRAILER,c.map.RAMP,c.map.SHOP3);
                default -> null;
            };
            case CRANE -> c.cleared==6?new Route(c.map.CRANE,28,c.map.GANTRY):null;
            case LIFT -> c.cleared==15?new Route(c.map.LIFT,4,c.map.PLAZA,c.map.AMMO):null;
            case STAGING -> c.cleared==16?new Route(c.map.ENTRY,5,c.map.PLATFORM):null;
            default -> null;
        };
    }
    private boolean canAbandon(){
        if(c.online().size()!=c.seats.values().stream().filter(s->!s.quit).count())return false;
        if(!c.onRoof())return true;
        var boss=ArenaCommands.current(c.level);
        return boss!=null && !boss.encounter.label().equals("death");
    }
    private int start(ServerPlayer p,boolean stop){
        var pending=stop?abandon:rally;
        if(pending!=null)return prompt(p,pending);
        long next=stop?nextAbandon:nextRally;
        if(c.now()<next)return error(p,"请在 "+seconds(next)+" 秒后再发起。");
        List<ServerPlayer> team=stop?c.online():c.fighters();
        Route r=stop?null:route();
        if(stop){
            if(!canAbandon())return error(p,"放弃需要参战队员全部在线且战役仍在进行。");
        }else{
            if(!c.active(p)||r==null||!r.arrived(p))return error(p,"请在当前集合目标处发起。");
            if(team.size()<2 || !r.majority(team))return error(p,"需要至少两名可行动队员，且过半已到达。");
        }
        Ballot b=new Ballot(p,r,team,c.now());
        if(stop){abandon=b;nextAbandon=c.now()+60*20;}
        else {rally=b;nextRally=c.now()+POLL;invitation="";}
        for(var q:team)prompt(q,b);
        return 1;
    }
    private void cancel(Ballot b,String reason){
        if(b==rally)rally=null;
        if(b==abandon)abandon=null;
        c.tell(b.name()+reason);
    }
    private boolean valid(Ballot b,List<ServerPlayer> team){
        if(!b.counting && c.now()>=b.deadline){
            cancel(b,"投票已过期。");return false;
        }
        if(b.voters.size()!=team.size() || team.stream().anyMatch(p->!b.voters.contains(p.getUUID()))){
            cancel(b,"投票已取消，参战名单变化。");return false;
        }
        if(b.route==null?!canAbandon():!b.route.equals(route())||!b.route.majority(team)){
            cancel(b,"投票条件已变化，已取消。");return false;
        }
        return true;
    }
    private int cast(ServerPlayer p,String token,boolean yes){
        Ballot b=rally!=null && rally.token.equals(token)?rally:abandon;
        if(b==null||!b.token.equals(token)||b.counting||!b.voters.contains(p.getUUID()))return error(p,"投票已结束或无权参加。");
        var team=b.route==null?c.online():c.fighters();
        if(!valid(b,team))return 0;
        if(!(yes?b.yes:b.no).add(p.getUUID()))return prompt(p,b);
        (yes?b.no:b.yes).remove(p.getUUID());
        if(b.no.size()>b.voters.size()-b.required()){
            cancel(b,"投票未通过。");
        }else if(b.yes.size()<b.required()){
            c.tell(b.tally()+" · /rainport vote 查看");
        }else if(b.route==null){
            reset();
            c.close("全队同意放弃战役");
        }else{
            b.counting=true;b.deadline=c.now()+COUNTDOWN;
            for(var q:team)if(eligible(q,b.route))b.waiting.put(q.getUUID(),q.position());
            c.tell("§b集合通过 · 15 秒后转移上一安全区的空闲队员。移动或操作可留在原地。");
        }
        return 1;
    }
    private boolean eligible(ServerPlayer p,Route r){
        boolean previous=r.previous.stream().anyMatch(pos->p.distanceToSqr(pos)<=64)
            || r.destination.equals(c.map.LOADING)&&c.map.shelter(p.position());
        return previous && !r.arrived(p)
            && p.onGround() && !p.isPassenger() && !p.isShiftKeyDown() && !p.isOnFire() && !p.swinging
            && c.map.allowed(p.position(),c.cleared) && !PortHazards.danger(c.level,p.position())
            && PortKit.clearHands(p) && !c.exchange.browsing(p) && !c.busy(p);
    }
    private Vec3 landing(ServerPlayer p,Route r){
        // Keep the party outside the boss trigger. The lift still requires a manual button hold.
        Vec3 center=r.destination.equals(c.map.ENTRY)?c.map.ENTRY.add(0,0,10):r.destination;
        for(int radius=0;radius<=3;radius++)for(int x=-radius;x<=radius;x++)for(int z=-radius;z<=radius;z++){
            if(Math.max(Math.abs(x),Math.abs(z))!=radius)continue;
            Vec3 at=center.add(x,0,z);
            double d=at.distanceToSqr(r.destination);
            if(r.destination.equals(c.map.LIFT) && (d<=6.25||d>16) || r.destination.equals(c.map.ENTRY) && d<=25)continue;
            var pos=BlockPos.containing(at);
            var level=c.level;
            if(!c.map.allowed(at,c.cleared)||!level.isPositionEntityTicking(pos)
                ||!level.getBlockState(pos.below()).isFaceSturdy(level,pos.below(),Direction.UP)
                || !level.getBlockState(pos).isAir() || !level.getBlockState(pos.above()).isAir()
                || PortHazards.danger(level,at) || level.players().stream().anyMatch(q->q.distanceToSqr(at)<1))continue;
            if(level.noCollision(p,p.getBoundingBox().move(at.subtract(p.position()))))return at;
        }
        return null;
    }
    private void countdown(Ballot b,List<ServerPlayer> team){
        for(var p:team){
            var from=b.waiting.get(p.getUUID());
            if(from!=null && (p.distanceToSqr(from)>.16||!eligible(p,b.route)))b.waiting.remove(p.getUUID());
        }
        if(b.waiting.isEmpty()){cancel(b,"结束，没有需要转移的空闲队员。");return;}
        long remaining=b.deadline-c.now();
        if(remaining>0){
            if(remaining==200||remaining==100||remaining==60||remaining==40||remaining==20)
                c.tell("§b集合倒计时 "+remaining/20+" 秒");
            return;
        }
        rally=null;
        int moved=0;
        for(var p:team)if(b.waiting.containsKey(p.getUUID())){
            var spot=landing(p,b.route);
            if(spot==null){error(p,"集合点暂无安全落脚处，请自行前往。");continue;}
            c.exchange.seal(p);
            if(CampaignTeam.moveConfirmed(p,spot))moved++;
            else error(p,"未能确认到达集合点，请自行前往。");
        }
        int missed=b.waiting.size()-moved;
        c.tell("集合结束 · 已转移 "+moved+" 人"+(missed==0?"。":"，未到达 "+missed+" 人。"));
    }
    void tick(){
        if(abandon!=null)valid(abandon,c.online());
        if(rally!=null){
            var team=c.fighters();
            if(valid(rally,team)&&rally.counting)countdown(rally,team);
        }else if(c.now()%20==0 && c.now()>=nextRally && c.players>=3){
            var r=route();
            if(r==null||r.equals(offered))return;
            var team=c.fighters();
            if(!r.majority(team)||team.stream().allMatch(r::arrived))return;
            offered=r;
            invitation=UUID.randomUUID().toString();
            for(var p:team)if(r.arrived(p))
                p.sendSystemMessage(Component.literal("§b过半队员已到达").append(button("  §a[发起集合]","rally "+invitation)));
        }
    }
    void reset(){rally=null;abandon=null;offered=null;invitation="";}
    void changed(){
        if(rally!=null||abandon!=null)c.tell("队员进出，投票已取消。");
        reset();
    }
}
