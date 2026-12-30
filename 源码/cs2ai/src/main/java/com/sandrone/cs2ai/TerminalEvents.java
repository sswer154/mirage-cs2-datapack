package com.sandrone.cs2ai;

import com.tacz.guns.api.event.common.GunFireEvent;
import com.tacz.guns.api.item.IGun;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.Items;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.util.TriState;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.item.ItemTossEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingEntityUseItemEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.ItemEntityPickupEvent;
import net.neoforged.neoforge.event.entity.player.PlayerContainerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

/** No interaction outside the active server roster is redirected into the campaign. */
final class TerminalEvents {
    private static final String DROP = "cs2_terminal_drop";
    private TerminalEvents() {}

    private static TerminalCampaign.Seat seat(TerminalRun run, Entity actor) {
        return run != null && actor instanceof ServerPlayer p ? run.campaign.seat(p) : null;
    }

    static void register(IEventBus bus) {
        bus.addListener(EventPriority.HIGHEST, (LivingDeathEvent event) -> {
            var run = TerminalCampaign.match();
            var s = seat(run, event.getEntity());
            if (s == null) return;
            event.setCanceled(true);
            run.fallen(s);
        });
        bus.addListener(EventPriority.HIGHEST, (LivingIncomingDamageEvent event) -> {
            var run = TerminalCampaign.match();
            var s = seat(run, event.getEntity());
            if (s == null) return;
            var attacker = event.getSource().getEntity();
            if (s.fallen || attacker instanceof ServerPlayer player && player != s.player
                    || attacker instanceof TrainingBot bot && bot.raidMatch != run.encounters.zones) {
                event.setCanceled(true);
                return;
            }
            run.interrupt(s);
        });
        bus.addListener(EventPriority.HIGHEST, (GunFireEvent event) -> {
            var run = TerminalCampaign.match();
            var s = seat(run, event.getShooter());
            if (s != null && (s.fallen || run.repairing(s))) event.setCanceled(true);
        });
        bus.addListener(EventPriority.LOWEST, (GunFireEvent event) -> {
            if (event.isCanceled() || event.getLogicalSide() != net.neoforged.fml.LogicalSide.SERVER) return;
            var run = TerminalCampaign.match();
            var s = seat(run, event.getShooter());
            if (s != null && s.standing()) run.encounters.zones.guard.fired(s.id, s.player.server.getTickCount());
        });
        bus.addListener(EventPriority.HIGHEST, (PlayerInteractEvent.RightClickBlock event) -> {
            var run = TerminalCampaign.match();
            var s = seat(run, event.getEntity());
            if (s == null) return;
            event.setUseBlock(TriState.FALSE);
            // Only the main hand may operate a mission point. Let an off-hand
            // ration fall through to item use when the main hand passed.
            if (event.getHand() == InteractionHand.OFF_HAND && s.standing()
                    && TerminalRations.food(event.getItemStack())) return;
            if (s.fallen || event.getHand() != InteractionHand.MAIN_HAND
                    || run.mission.use(s, event.getPos())) {
                event.setCancellationResult(InteractionResult.SUCCESS);
                event.setCanceled(true);
            }
        });
        bus.addListener(EventPriority.HIGHEST, (PlayerInteractEvent.RightClickItem event) -> {
            var run = TerminalCampaign.match();
            var s = seat(run, event.getEntity());
            if (s == null) return;
            if (s.standing() && TerminalRations.food(event.getItemStack())) {
                if (!s.player.canEat(false)) {
                    event.setCancellationResult(InteractionResult.FAIL);
                    event.setCanceled(true);
                    if (run.ticks >= s.rations.nextFullNotice) {
                        s.rations.nextFullNotice = run.ticks + 30;
                        var food = s.player.getFoodData();
                        s.player.connection.send(new net.minecraft.network.protocol.game.ClientboundSetHealthPacket(
                                s.player.getHealth(), food.getFoodLevel(), food.getSaturationLevel()));
                    }
                }
                return;
            }
            if (s.fallen || event.getHand() != InteractionHand.MAIN_HAND || RaidKit.isRepairKit(event.getItemStack())) {
                if (!s.fallen && event.getHand() == InteractionHand.MAIN_HAND) run.repair(s, event.getItemStack());
                event.setCancellationResult(InteractionResult.SUCCESS);
                event.setCanceled(true);
            }
        });
        bus.addListener((LivingEntityUseItemEvent.Start event) -> {
            var run = TerminalCampaign.match();
            var s = seat(run, event.getEntity());
            if (s != null && run.repairing(s) && RaidKit.isRepairKit(event.getItem())) event.setDuration(RaidRules.REPAIR_TICKS + 2);
        });
        bus.addListener((LivingEntityUseItemEvent.Finish event) -> {
            var s = seat(TerminalCampaign.match(), event.getEntity());
            if (s != null && event.getItem().is(Items.POTION) && event.getResultStack().is(Items.GLASS_BOTTLE))
                event.setResultStack(net.minecraft.world.item.ItemStack.EMPTY);
        });
        bus.addListener((PlayerContainerEvent.Open event) -> {
            var s = seat(TerminalCampaign.match(), event.getEntity());
            if (s != null && s.player.inventoryMenu != event.getContainer()) s.player.closeContainer();
        });
        bus.addListener(EventPriority.HIGHEST, (PlayerInteractEvent.EntityInteract event) -> {
            if (seat(TerminalCampaign.match(), event.getEntity()) != null) event.setCanceled(true);
        });
        bus.addListener(EventPriority.HIGHEST, (ItemTossEvent event) -> {
            var run = TerminalCampaign.match();
            var s = seat(run, event.getPlayer());
            if (s == null) return;
            var stack = event.getEntity().getItem();
            if (TerminalItems.isAlpha1Case(stack)) {
                event.setCanceled(true);
                run.mission.keepCase(stack);
            } else if (!s.equipped || IGun.getIGunOrNull(stack) != null || RaidArmor.tier(stack) != 0 || s.fallen) {
                event.setCanceled(true);
                if (!s.fallen && !RaidKit.give(s.player, stack.copy()) && s.player.containerMenu.getCarried().isEmpty())
                    s.player.containerMenu.setCarried(stack.copy());
                s.player.inventoryMenu.sendAllDataToRemote();
            } else {
                event.getEntity().addTag(DROP);
                run.remember(event.getEntity());
            }
        });
        bus.addListener(EventPriority.HIGHEST, (EntityJoinLevelEvent event) -> {
            var e = event.getEntity();
            if (event.loadedFromDisk() && (e instanceof ItemEntity && e.getTags().contains(DROP)
                    || e instanceof Projectile && e.getTags().contains(TerminalCampaign.PLAYING))) {
                event.setCanceled(true);
                return;
            }
            var run = TerminalCampaign.match();
            if (run == null || !(e instanceof Projectile round)) return;
            var owner = round.getOwner();
            var s = seat(run, owner);
            if (s != null) {
                run.encounters.zones.guard.launched(s.id, round, s.player.server.getTickCount());
                run.remember(round);
            } else if (owner instanceof TrainingBot bot && bot.raidMatch == run.encounters.zones) {
                if (bot.raid != null && bot.raid.firingBlank()) event.setCanceled(true);
                else run.remember(round);
            }
        });
        bus.addListener((ItemEntityPickupEvent.Pre event) -> {
            var run = TerminalCampaign.match();
            var s = seat(run, event.getPlayer());
            var drop = event.getItemEntity().getTags().contains(DROP);
            if (drop && (s == null || !s.standing() || !s.equipped) || !drop && s != null)
                event.setCanPickup(TriState.FALSE);
        });
    }
}
