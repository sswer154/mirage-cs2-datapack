package com.sandrone.cs2footsteps;

import com.mojang.logging.LogUtils;
import com.sandrone.cs2footsteps.audio.Pipeline;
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
        modBus.addListener(C4WavePayload::register);
        modBus.addListener(SmokeVolumePayload::register);
        modBus.addListener(GrenadeThrowPayload::register);
        if (FMLEnvironment.dist.isClient()) {
            NeoForge.EVENT_BUS.addListener(Cs2Footsteps::tick);
            C4Effects.register();
            SmokeEffects.register();
            GrenadeThrowClient.register();
            NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent.LoggingOut event) -> {
                Pipeline.get().stop(null, null);
                com.sandrone.cs2footsteps.audio.Acoustics.clear();
            });
            NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.GameShuttingDownEvent event) -> Pipeline.get().shutdown());
        }
    }

    private static void tick(ClientTickEvent.Post event) {
        Pipeline.get().tick();
        ClientFootsteps.tick();
    }
}
