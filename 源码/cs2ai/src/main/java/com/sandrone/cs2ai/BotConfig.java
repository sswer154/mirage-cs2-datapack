package com.sandrone.cs2ai;

import java.util.EnumMap;
import java.util.Map;
import java.util.Locale;
import net.neoforged.neoforge.common.ModConfigSpec;

public final class BotConfig {
    static final ModConfigSpec SPEC;
    private static final ModConfigSpec.BooleanValue DEBUG;
    private static final ModConfigSpec.BooleanValue VANILLA_VOICES;
    static final ModConfigSpec.IntValue PVE_RANGE, PVE_TTL, PVP_RANGE, PVP_TTL;
    private static final Map<BotProfile, Tuning> PROFILES = new EnumMap<>(BotProfile.class);

    static {
        var config = new ModConfigSpec.Builder();
        VANILLA_VOICES = config.comment("Play vanilla ambient, hurt and death calls for CS2 Bots and challenge enemies.",
                "Does not affect custom role voices, footsteps or equipment sounds.").define("vanillaVoices", false);
        PVE_RANGE = config.defineInRange("pveDangerRange", 36, 0, 128);
        PVE_TTL = config.defineInRange("pveDangerTicks", 400, 1, 2400);
        PVP_RANGE = config.defineInRange("pvpDangerRange", 24, 0, 128);
        PVP_TTL = config.defineInRange("pvpDangerTicks", 160, 1, 2400);
        DEBUG = config.comment("Log CS2 AI diagnostics and named Bot deaths in the server console.")
                .define("debug", false);
        for (var profile : BotProfile.values()) {
            config.push(profile.name().toLowerCase(Locale.ROOT));
            PROFILES.put(profile, new Tuning(
                    config.defineInRange("sightRange", profile.sightRange, 6, 96),
                    config.defineInRange("reactionTicks", profile.reactionTicks, 1, 80),
                    config.defineInRange("turnPerTick", (double) profile.turnPerTick, 1, 36),
                    config.defineInRange("aimError", (double) profile.aimError, .25, 20),
                    config.defineInRange("shotInterval", profile.shotInterval, 3, 45),
                    config.defineInRange("recoveryTicks", profile.recoveryTicks, 3, 60),
                    config.define("weapon", switch (profile) {
                        case EASY -> "tacz:glock_17";
                        case NORMAL -> "tacz:mp5a5";
                        case HARD, BOSS -> "tacz:m4a1";
                    }), config.defineInRange("armor", Math.min(2, profile.ordinal()), 0, 2),
                    config.defineInRange("grenades", profile == BotProfile.EASY ? 0 : 1, 0, 1),
                    config.defineInRange("coverUnderPressure", switch (profile) {
                        case EASY -> .85; case NORMAL -> .35; case HARD -> .55; case BOSS -> .20;
                    }, 0, 1),
                    config.defineInRange("burstScale", switch (profile) {
                        case EASY -> .75; case NORMAL -> 1.45; case HARD -> 1.0; case BOSS -> 1.20;
                    }, .5, 2),
                    config.defineInRange("flankOnTeamContact", switch (profile) {
                        case EASY -> .05; case NORMAL -> .20; case HARD -> .80; case BOSS -> .10;
                    }, 0, 1),
                    config.defineInRange("holdPosition", switch (profile) {
                        case EASY -> .15; case NORMAL -> .25; case HARD -> .15; case BOSS -> .85;
                    }, 0, 1)));
            config.pop();
        }
        SPEC = config.build();
    }

    private BotConfig() {}

    public static boolean vanillaVoices() { return SPEC.isLoaded() && VANILLA_VOICES.get(); }

    public static boolean debugLogging() {
        return SPEC.isLoaded() && DEBUG.get();
    }

    static Tuning tuning(BotProfile profile) { return PROFILES.get(profile); }

    record Tuning(ModConfigSpec.IntValue sightRange, ModConfigSpec.IntValue reactionTicks,
                  ModConfigSpec.DoubleValue turn, ModConfigSpec.DoubleValue error,
                  ModConfigSpec.IntValue shotInterval, ModConfigSpec.IntValue recovery,
                  ModConfigSpec.ConfigValue<String> weapon, ModConfigSpec.IntValue armor,
                  ModConfigSpec.IntValue grenades, ModConfigSpec.DoubleValue coverUnderPressure,
                  ModConfigSpec.DoubleValue burstScale, ModConfigSpec.DoubleValue flankOnTeamContact,
                  ModConfigSpec.DoubleValue holdPosition) {}
}
