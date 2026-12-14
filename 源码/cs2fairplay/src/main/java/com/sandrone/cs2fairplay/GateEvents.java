package com.sandrone.cs2fairplay;

import net.minecraft.server.level.ServerLevel;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;
import net.neoforged.neoforge.event.server.ServerStartingEvent;

@EventBusSubscriber(modid = Cs2FairPlay.MOD_ID)
public final class GateEvents {
    private GateEvents() {}

    @SubscribeEvent
    public static void onBreak(BlockEvent.BreakEvent event) {
        if (event.getLevel() instanceof ServerLevel level && ChallengeGates.protectedBlock(level, event.getPos())) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onDetonate(ExplosionEvent.Detonate event) {
        if (event.getLevel() instanceof ServerLevel level) {
            event.getAffectedBlocks().removeIf(pos -> ChallengeGates.protectedBlock(level, pos));
        }
    }

    @SubscribeEvent
    public static void onStarting(ServerStartingEvent event) {
        GateSnapshots.restoreAll(event.getServer());
    }
}
