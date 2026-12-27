package com.sandrone.cs2taczcompat;

import net.minecraft.resources.ResourceLocation;

/** One stripped log, measured along the actual ray in blocks, not along a world axis. */
public enum WoodProfile {
    SNIPER(.75f, 1.50), DEAGLE(.65f, 1.40), RIFLE(.55f, 1.25), LIGHT(.35f, 1.10), STOP(0, 0);

    public final float retained;
    public final double depth;

    WoodProfile(float retained, double depth) {
        this.retained = retained;
        this.depth = depth;
    }

    public static WoodProfile forGun(ResourceLocation gun, String type) {
        if (gun == null || type == null) return STOP;
        return switch (type) {
            case "sniper" -> SNIPER;
            case "rifle", "mg", "machine_gun", "dmr" -> RIFLE;
            case "smg" -> LIGHT;
            case "pistol" -> gun.getNamespace().equals("tacz")
                    && (gun.getPath().equals("deagle") || gun.getPath().equals("deagle_golden")) ? DEAGLE : LIGHT;
            default -> STOP;
        };
    }
}
