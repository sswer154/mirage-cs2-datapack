package com.sandrone.cs2pve;

import com.sandrone.cs2pve.fx.PveEffects;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Unified dual-side CS2 PvE container (cs2coopmodels + Hunt foundation + cs2scorchwing). */
@Mod("cs2pve")
public final class Cs2Pve {
    public Cs2Pve(IEventBus modBus) {
        modBus.addListener(PveEffects::register);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST,
                (ServerTickEvent.Post event) -> PveEffects.flush(event.getServer(), false));
        NeoForge.EVENT_BUS.addListener((ServerStoppedEvent event) -> PveEffects.flush(event.getServer(), true));
    }
}
