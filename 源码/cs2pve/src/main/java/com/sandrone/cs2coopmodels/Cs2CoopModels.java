package com.sandrone.cs2coopmodels;

import com.mojang.logging.LogUtils;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.common.NeoForge;
import org.slf4j.Logger;

/**
 * CS2 Coop Models — optional dual-side model, glow, animation, and TaCZ hitbox framework.
 * Zero custom registries + optional network payloads ensure non-installing players can join freely.
 */
@Mod(Cs2CoopModels.MOD_ID)
public final class Cs2CoopModels {
    public static final String MOD_ID = "cs2coopmodels";
    public static final Logger LOGGER = LogUtils.getLogger();

    public Cs2CoopModels(IEventBus modBus) {
        modBus.addListener(CoopSyncWire::register);
        CoopEnemyTracker.register(NeoForge.EVENT_BUS);
        NeoForge.EVENT_BUS.addListener(CoopCommands::register);
        com.sandrone.cs2pve.hunt.HuntBootstrap.register(modBus);
        if (FMLEnvironment.dist == Dist.CLIENT) {
            com.sandrone.cs2coopmodels.client.CoopClientInit.register(modBus);
            com.sandrone.cs2pve.hunt.client.HuntClientInit.register(modBus);
        }
    }
}
