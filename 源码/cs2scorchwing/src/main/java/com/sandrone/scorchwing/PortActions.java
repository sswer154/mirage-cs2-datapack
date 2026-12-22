package com.sandrone.scorchwing;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.util.List;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.TriState;
import net.neoforged.neoforge.event.entity.item.ItemTossEvent;
import net.neoforged.neoforge.event.entity.player.ItemEntityPickupEvent;
import net.neoforged.neoforge.event.entity.player.PlayerContainerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

final class PortActions {
    private static Campaign party(Player player){
        if(!(player instanceof ServerPlayer p))return null;
        var c=Rainport.current(p.serverLevel());
        return c!=null&&c.member(p)?c:null;
    }
    static void register(){
        var bus=NeoForge.EVENT_BUS;
        bus.addListener(PortActions::block);
        bus.addListener(PortActions::item);
        bus.addListener((net.neoforged.neoforge.event.entity.EntityTravelToDimensionEvent e)->{
            if(e.getEntity() instanceof ServerPlayer p && PortKit.isolated(p))e.setCanceled(true);
        });
        bus.addListener((net.neoforged.neoforge.event.ItemStackedOnOtherEvent e)->{
            if(e.getPlayer() instanceof ServerPlayer p && PortKit.isolated(p)
                    && e.getClickAction()==net.minecraft.world.inventory.ClickAction.SECONDARY
                    && (PortKit.role(e.getCarriedItem()).equals("ammo")||PortKit.role(e.getStackedOnItem()).equals("ammo")))
                e.setCanceled(true);
        });
        bus.addListener((ItemTossEvent e)->{
            if(!(e.getPlayer() instanceof ServerPlayer p)||!PortKit.isolated(p))return;
            e.setCanceled(true);
            var stack=e.getEntity().getItem().copy();
            // Do not call drop here: it would post the same event recursively.
            var c=Rainport.current(p.serverLevel());
            if(c==null||!c.caches.toss(p,stack))p.getInventory().add(stack);
            PortKit.sync(p);
        });
        bus.addListener((ItemEntityPickupEvent.Pre e)->{
            if(e.getPlayer() instanceof ServerPlayer p && PortKit.isolated(p))e.setCanPickup(TriState.FALSE);
        });
        bus.addListener((PlayerContainerEvent.Open e)->{
            if(e.getEntity() instanceof ServerPlayer p && PortKit.isolated(p) && e.getContainer()!=p.inventoryMenu)
                p.closeContainer();
        });
    }
    private static void block(PlayerInteractEvent.RightClickBlock e){
        if(!(e.getEntity() instanceof ServerPlayer p))return;
        var c=party(p);
        if(c==null)return;
        for(Vec3 terminal:List.of(c.map.SHOP1,c.map.SHOP2,c.map.SHOP3,c.map.SHOP4)){
            if(!e.getPos().equals(BlockPos.containing(terminal).below()))continue;
            e.setCanceled(true);e.setCancellationResult(InteractionResult.SUCCESS);
            if(e.getHand()==InteractionHand.MAIN_HAND && (!terminal.equals(c.terminal()) || !c.exchange.open(p)))
                CampaignTeam.hint(p,"§e终端暂不可用，整备时靠近海晶灯，确保无遮挡并停止使用物品。");
            return;
        }
        if(held(c,p,e.getHand())){
            e.setCanceled(true);e.setCancellationResult(InteractionResult.SUCCESS);
        }
    }
    private static void item(PlayerInteractEvent.RightClickItem e){
        if(!(e.getEntity() instanceof ServerPlayer p))return;
        var c=party(p);
        if(c!=null && held(c,p,e.getHand())){
            e.setCanceled(true);e.setCancellationResult(InteractionResult.SUCCESS);
        }
    }
    private static boolean held(Campaign c,ServerPlayer p,InteractionHand hand){
        String key=PortKit.role(p.getItemInHand(hand));
        String use=switch(key){case "ticket"->"revive";case "kit"->"heal";case "grenade"->"frag";default->"";};
        if(use.isEmpty())return false;
        use(c,p,use);return true;
    }
    private static boolean use(Campaign c,ServerPlayer p,String action){
        boolean success=switch(action){
            case "revive" -> c.reviveSelf(p);
            case "heal" -> c.heal(p);
            case "frag" -> c.fragments.toss(c,p);
            default -> false;
        };
        if(success)c.exchange.seal(p);
        CampaignTeam.hint(p,success?"§a"+c.wallet(p):"§e当前不能使用，请检查状态、库存或冷却。");
        return success;
    }
    static float damage(ServerLevel l,DamageSource source,float base){
        var c=Rainport.current(l);
        if(c!=null && source.getEntity() instanceof ServerPlayer p && c.active(p) && PortGuns.bullet(source)){
            return PortPrices.bullet(base,c.seat(p).attack);
        }
        return base;
    }
    static void commands(LiteralArgumentBuilder<CommandSourceStack> root){
        root.then(Commands.literal("loadout").executes(ctx->run(ctx,"open","",""))
                .then(Commands.argument("primary",StringArgumentType.word())
                .suggests((c,b)->SharedSuggestionProvider.suggest(PortCatalog.keys(false),b))
                .then(Commands.argument("secondary",StringArgumentType.word())
                .suggests((c,b)->SharedSuggestionProvider.suggest(PortCatalog.keys(true),b))
                .executes(ctx->run(ctx,"select",word(ctx,"primary"),word(ctx,"secondary"))))));
        root.then(Commands.literal("shop").executes(ctx->run(ctx,"open","","")));
        root.then(Commands.literal("bow").executes(ctx->run(ctx,"fallback","","")));
        root.then(Commands.literal("swap").then(Commands.argument("primary",StringArgumentType.word())
            .suggests((c,b)->SharedSuggestionProvider.suggest(PortCatalog.keys(false),b))
            .executes(ctx->run(ctx,"swap",word(ctx,"primary"),""))));
        root.then(Commands.literal("buy").then(Commands.argument("id",StringArgumentType.word())
            .suggests((c,b)->SharedSuggestionProvider.suggest(PortPrices.IDS.stream().filter(k->!k.equals("swap")),b))
            .executes(ctx->run(ctx,"buy",word(ctx,"id"),""))));
        for(String cmd:List.of("kit","ticket","grenade"))root.then(Commands.literal(cmd).executes(ctx->run(ctx,"buy",cmd,"")));
        for(String cmd:List.of("heal","frag","revive"))root.then(Commands.literal(cmd).executes(ctx->run(ctx,cmd,"","")));
    }
    private static String word(CommandContext<CommandSourceStack> ctx,String key){return StringArgumentType.getString(ctx,key);}
    private static int run(CommandContext<CommandSourceStack> ctx,String action,String a,String b) throws CommandSyntaxException {
        var p=ctx.getSource().getPlayerOrException();var c=party(p);
        if(c==null){ctx.getSource().sendFailure(Component.literal("请先加入战役。"));return 0;}
        if(action.equals("open")){
            if(c.exchange.open(p))return 1;
            var at=c.terminal();
            ctx.getSource().sendFailure(Component.literal(at==null?"当前无法交易。":"请靠近整备终端 "+PortMap.xz(at)+"，确保无遮挡并停止使用物品。"));
            return 0;
        }
        if(List.of("heal","revive","frag").contains(action))return use(c,p,action)?1:0;
        return c.exchange.transact(p,action,a,b)?1:0;
    }
    private PortActions(){}
}
