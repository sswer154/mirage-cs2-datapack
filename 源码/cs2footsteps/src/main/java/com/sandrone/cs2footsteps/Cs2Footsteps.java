package com.sandrone.cs2footsteps;

import com.mojang.logging.LogUtils;
import com.sandrone.cs2footsteps.audio.Pipeline;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;

import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;

@Mod(Cs2Footsteps.MODID)
public final class Cs2Footsteps {
    public static final String MODID = "cs2footsteps";
    public static final Logger LOGGER = LogUtils.getLogger();

    public Cs2Footsteps(net.neoforged.bus.api.IEventBus modBus) {
        modBus.addListener(GrenadeSoundPayload::register);
        if (FMLEnvironment.dist.isClient()) {
            NeoForge.EVENT_BUS.addListener(Cs2Footsteps::tick);
            NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent.LoggingOut event) -> {
                Pipeline.get().stop(null, null);
                com.sandrone.cs2footsteps.audio.Acoustics.clear();
            });
            NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.GameShuttingDownEvent event) -> Pipeline.get().shutdown());
            NeoForge.EVENT_BUS.addListener(BotFootsteps::suppressVanillaStep);
            com.sandrone.cs2footsteps.audio.Pipeline.get().start();
        }
    }

    private static void tick(ClientTickEvent.Post event) {
        if (Pipeline.enabled() && Pipeline.get().available()) {
            Pipeline.get().updateListener(Minecraft.getInstance().gameRenderer.getMainCamera());
        }
        ClientFootsteps.tick();
    }
}
