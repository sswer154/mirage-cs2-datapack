package com.sandrone.cs2ai;

/** Client-side snow rendering state for Icebreaker engine room and later stages. */
public final class RaidAtmosphereClient {
    private static volatile boolean snowing;

    private RaidAtmosphereClient() {}

    public static boolean snowing() {
        return snowing;
    }

    static void setSnowing(boolean value) {
        snowing = value;
    }
}
