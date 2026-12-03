package com.sandrone.cs2ai;

import java.util.EnumMap;
import java.util.Map;
import java.util.Locale;
import net.neoforged.neoforge.common.ModConfigSpec;

final class BotConfig {
    static final ModConfigSpec SPEC;
    private static final Map<BotProfile, Tuning> PROFILES = new EnumMap<>(BotProfile.class);

    static {
        var config = new ModConfigSpec.Builder();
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
                        case HARD -> "tacz:m4a1";
                    }), config.defineInRange("armor", profile.ordinal(), 0, 2),
                    config.defineInRange("grenades", profile == BotProfile.EASY ? 0 : 1, 0, 1)));
            config.pop();
        }
        SPEC = config.build();
    }

    private BotConfig() {}

    static Tuning tuning(BotProfile profile) { return PROFILES.get(profile); }

    record Tuning(ModConfigSpec.IntValue sightRange, ModConfigSpec.IntValue reactionTicks,
                  ModConfigSpec.DoubleValue turn, ModConfigSpec.DoubleValue error,
                  ModConfigSpec.IntValue shotInterval, ModConfigSpec.IntValue recovery,
                  ModConfigSpec.ConfigValue<String> weapon, ModConfigSpec.IntValue armor,
                  ModConfigSpec.IntValue grenades) {}
}
