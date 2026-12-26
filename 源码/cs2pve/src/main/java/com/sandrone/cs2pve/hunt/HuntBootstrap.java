package com.sandrone.cs2pve.hunt;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.AddReloadListenerEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Server & common bootstrap for the Hunt foundation inside cs2coopmodels. */
public final class HuntBootstrap {
    public static void register(IEventBus modBus) {
        modBus.addListener(HuntWire::register);
        HuntWire.setServerActivateHandler(player -> {
            HuntSession s = HuntCommands.active();
            if (s != null && s.hasMember(player.getUUID())) {
                s.activateFrenzy(player);
            }
        });
        var bus = NeoForge.EVENT_BUS;
        bus.addListener((AddReloadListenerEvent e) -> e.addListener(new HuntLoader()));
        bus.addListener(HuntCommands::register);
        bus.addListener(EventPriority.HIGHEST, HuntBootstrap::onDamage);
        bus.addListener(HuntBootstrap::onDeath);
        bus.addListener((ServerTickEvent.Post e) -> {
            HuntSession s = HuntCommands.active();
            if (s != null) s.tick();
        });
        bus.addListener((ServerStoppingEvent e) -> HuntCommands.clearAll("停服，猎场已安全结束并复原。"));
    }

    private static void onDamage(LivingIncomingDamageEvent event) {
        HuntSession s = HuntCommands.active();
        if (s == null || !(event.getEntity().level() instanceof ServerLevel sl) || sl != s.level) return;
        if (s.handleIncomingDamage(event.getEntity(), event.getSource(), event.getAmount())) {
            event.setCanceled(true);
        }
    }

    private static void onDeath(LivingDeathEvent event) {
        HuntSession s = HuntCommands.active();
        if (s == null) return;
        if (HuntHordeDirector.isHuntMob(event.getEntity())) {
            if (event.getSource().getEntity() instanceof ServerPlayer killer) {
                s.handleMobKill(killer, event.getEntity(), false);
            } else {
                s.horde.onMobDeath(event.getEntity().getUUID());
            }
        }
    }

    private HuntBootstrap() {}
}
