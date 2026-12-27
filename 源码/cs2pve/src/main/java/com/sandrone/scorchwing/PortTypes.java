package com.sandrone.scorchwing;

import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

public final class PortTypes {
    static final Map<String, PortKind> TYPES = Arrays.stream(PortKind.values())
            .collect(Collectors.toUnmodifiableMap(k -> k.id, k -> k));

    public static Set<String> modelIds() { return TYPES.keySet(); }

    static void tick(LevelTickEvent.Post event) {
        if (event.getLevel() instanceof ServerLevel l && l.dimension()==Level.OVERWORLD) PortHazards.tick(l);
    }
    static void unload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel l) PortHazards.clear(l);
    }
    private PortTypes(){}
}
