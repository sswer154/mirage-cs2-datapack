package com.sandrone.cs2coopmodels;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Canonical Co-op Challenge enemy variant IDs and synced animation state bit flags. */
public final class CoopVariant {
    public static final String NORMAL = "normal";
    public static final String QUICK = "quick";
    public static final String HEAVY = "heavy";
    public static final String ELITE = "elite";
    public static final String BOSS = "boss";
    public static final String SHADE = "shade";
    public static final String SCREAMER = "screamer";
    public static final String HEALER = "healer";
    public static final String SPLITTER = "splitter";
    public static final String SPORE = "spore";
    public static final String HUNT_WALKER = "hunt_walker";
    public static final String HUNT_RUNNER = "hunt_runner";
    public static final String HUNT_BRUTE = "hunt_brute";
    public static final String HUNT_SPITTER = "hunt_spitter";
    public static final String HUNT_BOOMER = "hunt_boomer";
    public static final String HUNT_ELITE = "hunt_elite";

    public static final List<String> BUILT_IN = List.of(
            NORMAL, QUICK, HEAVY, ELITE, BOSS, SHADE, SCREAMER, HEALER, SPLITTER, SPORE);
    public static final List<String> HUNT_VARIANTS = List.of(
            HUNT_WALKER, HUNT_RUNNER, HUNT_BRUTE, HUNT_SPITTER, HUNT_BOOMER, HUNT_ELITE);

    public static final byte FLAG_CASTING = 1 << 0;
    public static final byte FLAG_CHARGING = 1 << 1;
    private static final int LEGACY_PHASE2 = 1 << 2;
    public static final byte FLAG_FROZEN = 1 << 3;
    public static final byte FLAG_INVISIBLE = 1 << 4;
    public static final byte FLAG_DUMMY = 1 << 5;

    public static final int FLAG_SHIELD = 1 << 6;
    public static final int FLAG_PULSE = 1 << 7;
    private static final int PHASE_SHIFT = 8;
    private static final int RESISTANCE_SHIFT = 10;
    public static final int STATE_MASK = 0xfff;

    public static int bossPhase(float hp, float max) {
        if (max <= 0 || !Float.isFinite(max)) return 0;
        return hp <= max * 0.15f ? 3 : hp <= max * 0.40f ? 2 : hp <= max * 0.70f ? 1 : 0;
    }

    public static int withPhase(int flags, int phase) {
        return (flags & ~(3 << PHASE_SHIFT | LEGACY_PHASE2)) | Math.clamp(phase, 0, 3) << PHASE_SHIFT;
    }

    public static int phase(int flags) {
        return (flags & LEGACY_PHASE2) != 0 ? 2 : (flags >>> PHASE_SHIFT) & 3;
    }

    public static int withResistance(int flags, int tier) {
        return (flags & ~(3 << RESISTANCE_SHIFT)) | Math.clamp(tier, 0, 3) << RESISTANCE_SHIFT;
    }

    public static int resistance(int flags) {
        return (flags >>> RESISTANCE_SHIFT) & 3;
    }

    /** Persistent NBT tag written by cs2fairplay ChallengeMode on every challenge enemy. */
    public static final String CHALLENGE_SESSION_TAG = "Cs2ChallengeSession";
    /** Optional explicit persistent NBT tag for custom scripts, dummies, or future server producers. */
    public static final String EXPLICIT_VARIANT_TAG = "Cs2CoopVariant";
    /** Optional explicit animation flags for preview dummies or scripted animations. */
    public static final String EXPLICIT_ANIM_TAG = "Cs2CoopAnimFlags";

    private static final Pattern COLOR_CODE = Pattern.compile("§.");

    private CoopVariant() {}

    public static String normalize(String raw) {
        if (raw == null) return "";
        String cleaned = raw.trim().toLowerCase(Locale.ROOT);
        return cleaned.matches("[a-z0-9_]{1,32}") ? cleaned : "";
    }

    public static String stripFormatting(String text) {
        return text == null ? "" : COLOR_CODE.matcher(text).replaceAll("").trim();
    }

    /**
     * Infers the Co-op enemy variant ID from existing ChallengeMode entity properties
     * without requiring any compile dependency on cs2fairplay.
     */
    public static String inferFromChallengeProperties(String customName, boolean isHusk,
                                                      boolean hasIronChest, double baseSpeed) {
        String plain = stripFormatting(customName);
        return switch (plain) {
            case "封锁区守卫" -> BOSS;
            case "精英重装感染体" -> ELITE;
            case "尖啸者" -> SCREAMER;
            case "医疗感染体" -> HEALER;
            case "分裂者" -> SPLITTER;
            case "隐匿者" -> SHADE;
            case "荧光孢子体" -> SPORE;
            default -> {
                if (isHusk && hasIronChest) yield HEAVY;
                if (baseSpeed >= 0.38) yield QUICK;
                yield NORMAL;
            }
        };
    }
}
