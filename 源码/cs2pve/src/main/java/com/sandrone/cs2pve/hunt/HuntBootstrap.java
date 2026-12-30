package com.sandrone.cs2pve.hunt;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.core.registries.BuiltInRegistries;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.TriState;
import net.neoforged.neoforge.event.AddReloadListenerEvent;
import net.neoforged.neoforge.event.entity.item.ItemTossEvent;
import net.neoforged.neoforge.event.entity.living.LivingChangeTargetEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingDropsEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.ItemEntityPickupEvent;
import net.neoforged.neoforge.event.entity.player.PlayerContainerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Common hooks, scoped to the current squad and its own actors. */
public final class HuntBootstrap {
    public static void register(IEventBus modBus) {
        modBus.addListener(HuntWire::register);
        HuntWire.setServerActivateHandler(player -> {
            HuntSession s = HuntCommands.active();
            if (s != null && s.isCombatant(player)) s.activateFrenzy(player);
        });
        var bus = NeoForge.EVENT_BUS;
        bus.addListener((AddReloadListenerEvent e) -> e.addListener(new HuntLoader()));
        bus.addListener(HuntCommands::register);
        bus.addListener((ServerStartedEvent e) -> {
            HuntGates.recover(e.getServer());
            HuntRecords.recover();
        });
        if (HuntTaCZBridge.available()) HuntGunHits.TaCZ.register(bus);
        bus.addListener(EventPriority.HIGHEST, HuntBootstrap::onDamage);
        bus.addListener(EventPriority.LOWEST, (LivingDamageEvent.Pre e) -> {
            var s = HuntCommands.active();
            if (s != null) s.trackHordeHit(e.getEntity(), e.getSource());
        });
        bus.addListener(EventPriority.HIGHEST, (LivingDamageEvent.Post e) -> {
            var s = HuntCommands.active();
            if (s != null) s.confirmHordeHit(e.getEntity(), e.getSource(), e.getNewDamage());
        });
        bus.addListener(EventPriority.HIGHEST, HuntBootstrap::onDeath);
        bus.addListener(EventPriority.HIGHEST, (LivingDropsEvent e) -> {
            HuntSession s = HuntCommands.active();
            if (s != null && s.level == e.getEntity().level()
                    && !(e.getEntity() instanceof ServerPlayer) && actor(s, e.getEntity())) {
                e.getDrops().clear();
                e.setCanceled(true);
            }
        });
        bus.addListener(HuntBootstrap::onTarget);
        bus.addListener((ServerTickEvent.Post e) -> {
            HuntRecords.retry(e.getServer().getTickCount());
            HuntGates.compact(e.getServer());
            HuntSession s = HuntCommands.active();
            if (s != null) {
                s.clearUnconfirmedHits();
                s.gunHits.clear();
                s.tick();
            }
        });
        bus.addListener((ServerStoppingEvent e) -> HuntCommands.onServerStopping());
        bus.addListener((PlayerEvent.PlayerLoggedInEvent e) -> {
            if (e.getEntity() instanceof ServerPlayer p) HuntCommands.onLogin(p);
        });
        bus.addListener((PlayerEvent.PlayerLoggedOutEvent e) -> {
            if (e.getEntity() instanceof ServerPlayer p) HuntCommands.onLogout(p);
        });
        bus.addListener((PlayerEvent.Clone e) -> {
            if (e.getOriginal() instanceof ServerPlayer original && HuntReturn.pending(original)) {
                String key = HuntSession.ENTRY_INV_KEY;
                e.getEntity().getPersistentData().put(key, original.getPersistentData().get(key).copy());
            }
        });
        bus.addListener((PlayerEvent.PlayerRespawnEvent e) -> {
            if (e.getEntity() instanceof ServerPlayer p) HuntCommands.onLogin(p);
        });
        bus.addListener(EventPriority.HIGHEST, HuntBootstrap::onToss);
        bus.addListener((ItemEntityPickupEvent.Pre e) -> {
            if (member(e.getPlayer())) e.setCanPickup(TriState.FALSE);
        });
        bus.addListener((PlayerContainerEvent.Open e) -> {
            if (e.getEntity() instanceof ServerPlayer p && member(p)
                    && e.getContainer() != p.inventoryMenu && !HuntShop.isShop(e.getContainer())) p.closeContainer();
        });
        bus.addListener(HuntBootstrap::interact);
        bus.addListener((PlayerInteractEvent.RightClickItem e) -> {
            if (!(e.getEntity() instanceof ServerPlayer p) || !member(p)) return;
            var s = HuntCommands.active();
            if (s == null || !s.isCombatant(p)) return;
            var stack = p.getItemInHand(e.getHand());
            if (!HuntShop.isMedkit(stack)) return;
            HuntShop.useMedkit(p, stack, s);
            e.setCancellationResult(InteractionResult.SUCCESS);
            e.setCanceled(true);
        });
        bus.addListener((PlayerInteractEvent.EntityInteract e) -> {
            if (member(e.getEntity())) e.setCanceled(true);
        });
        bus.addListener((PlayerInteractEvent.EntityInteractSpecific e) -> {
            if (member(e.getEntity())) e.setCanceled(true);
        });
    }

    private static boolean member(Entity entity) {
        return entity instanceof ServerPlayer p && HuntReturn.pending(p);
    }

    private static void onToss(ItemTossEvent event) {
        if (!(event.getPlayer() instanceof ServerPlayer p) || !member(p)) return;
        // NeoForge has already taken this stack out of the source slot on a normal Q drop.
        event.setCanceled(true);
        var stack = event.getEntity().getItem().copy();
        if (!p.getInventory().add(stack) && !stack.isEmpty() && p.containerMenu.getCarried().isEmpty()) {
            p.containerMenu.setCarried(stack);
        }
        HuntLoadout.sync(p);
    }

    private static void interact(PlayerInteractEvent.RightClickBlock e) {
        if (!(e.getEntity() instanceof ServerPlayer p) || !member(p)) return;
        e.setUseBlock(TriState.FALSE);
        var s = HuntCommands.active();
        if (s == null || !s.isCombatant(p) || e.getHand() != InteractionHand.MAIN_HAND) return;
        var held = p.getItemInHand(e.getHand());
        if (HuntShop.isMedkit(held)) {
            HuntShop.useMedkit(p, held, s);
            e.setCancellationResult(InteractionResult.SUCCESS);
            e.setCanceled(true);
            return;
        }
        // Leave gun use to TaCZ, including ADS aimed at the station, its floor or a nearby locker.
        if (p.level() != s.level || s.currentStage() == null || HuntTaCZBridge.isGun(p.getMainHandItem())) return;
        var pos = e.getPos();
        var local = new HuntMapDef.Vec3i(pos.getX(), pos.getY(), pos.getZ()).sub(s.anchor).add(s.map.anchorOrigin());
        String block = BuiltInRegistries.BLOCK.getKey(s.level.getBlockState(pos).getBlock()).toString();
        var point = s.map.interactionAt(local, block, s.currentStage().id());
        if (point != null) {
            switch (point.action()) {
                case READY -> s.ready(p);
                case TRAP -> {
                    if (point.safeOnly() && !s.isInSafehouse(p)) return;
                    s.traps.activate(s.level, p, s.stateOf(p.getUUID()), point.trapId(), s);
                }
                case SHOP -> {
                    if (!s.isInSafehouse(p)) return;
                    HuntShop.open(p, s.stateOf(p.getUUID()), s, p.isShiftKeyDown());
                }
            }
        } else {
            String station = s.traps.nearestAmmoStation(p, pos, 3.5);
            if (station == null) return;
            s.traps.activate(s.level, p, s.stateOf(p.getUUID()), station, s);
        }
        e.setCancellationResult(InteractionResult.SUCCESS);
        e.setCanceled(true);
    }

    private static boolean actor(HuntSession s, Entity e) {
        if (e instanceof ServerPlayer p) return s.hasMember(p.getUUID());
        return e instanceof LivingEntity le && (s.horde.owns(le) || s.bossByEntity(le) != null
                || s.destructibles.byEntity(le) != null);
    }

    private static void onTarget(LivingChangeTargetEvent e) {
        HuntSession s = HuntCommands.active();
        var target = e.getNewAboutToBeSetTarget();
        if (s == null || target == null || e.getEntity().level() != s.level) return;
        if (s.horde.owns(e.getEntity())) {
            if (!(target instanceof ServerPlayer p) || !s.isCombatant(p)) e.setCanceled(true);
        } else if (actor(s, target)) e.setCanceled(true);
    }

    private static void onDamage(LivingIncomingDamageEvent event) {
        HuntSession s = HuntCommands.active();
        if (s == null || !(event.getEntity().level() instanceof ServerLevel sl) || sl != s.level) return;
        LivingEntity victim = event.getEntity();
        var source = event.getSource();
        Entity owner = source.getEntity();
        if (!(owner instanceof LivingEntity) && source.getDirectEntity() instanceof Projectile shot) owner = shot.getOwner();
        // Keep environmental damage and scripted traps. No cross-match hits or friendly fire.
        if (owner instanceof LivingEntity && actor(s, owner) != actor(s, victim)) {
            event.setCanceled(true);
            return;
        }
        if (s.handleIncomingDamage(victim, source, event.getAmount())) event.setCanceled(true);
    }

    private static void onDeath(LivingDeathEvent event) {
        HuntSession s = HuntCommands.active();
        if (s == null || s.level != event.getEntity().level()) return;
        if (event.getEntity() instanceof ServerPlayer p && s.hasMember(p.getUUID())) {
            // After armour, absorption and damage modifiers. A lethal-looking raw hit need not be fatal.
            event.setCanceled(true);
            s.handlePlayerLethalDamage(p);
            if (p.getHealth() <= 0) p.setHealth(1.0f);
        } else if (s.horde.owns(event.getEntity())) {
            if (event.getSource().getEntity() instanceof ServerPlayer killer && s.isCombatant(killer)) {
                boolean headshot = s.gunHits.consume(event.getEntity(), killer, event.getSource());
                s.handleMobKill(killer, event.getEntity(), headshot);
            } else {
                s.horde.onMobDeath(event.getEntity().getUUID());
            }
        }
    }

    private HuntBootstrap() {}
}
