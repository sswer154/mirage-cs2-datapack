package com.sandrone.scorchwing;

import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;

@Mod(ScorchwingMod.MOD_ID)
public final class ScorchwingMod {
    public static final String MOD_ID = "cs2scorchwing";

    public ScorchwingMod(IEventBus bus) {
        bus.addListener(PortVisuals::register);
        bus.addListener(ShopWire::register);
        NeoForge.EVENT_BUS.addListener(ArenaCommands::register);
        NeoForge.EVENT_BUS.addListener(PortCommands::register);
        Rainport.register();
        NeoForge.EVENT_BUS.addListener(PortTypes::tick);
        NeoForge.EVENT_BUS.addListener(PortTypes::unload);
    }
}
