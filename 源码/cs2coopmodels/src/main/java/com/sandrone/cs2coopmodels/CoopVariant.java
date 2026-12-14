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

    public static final List<String> BUILT_IN = List.of(
            NORMAL, QUICK, HEAVY, ELITE, BOSS, SHADE, SCREAMER, HEALER, SPLITTER, SPORE);

    public static final byte FLAG_CASTING = 1 << 0;
    public static final byte FLAG_CHARGING = 1 << 1;
    public static final byte FLAG_BOSS_PHASE2 = 1 << 2;
    public static final byte FLAG_FROZEN = 1 << 3;
    public static final byte FLAG_INVISIBLE = 1 << 4;
    public static final byte FLAG_DUMMY = 1 << 5;

    /** Persistent NBT tag written by cs2fairplay ChallengeMode on every challenge enemy. */
    public static final String CHALLENGE_SESSION_TAG = "Cs2ChallengeSession";
    /** Optional explicit persistent NBT tag for custom scripts, dummies, or future server producers. */
    public static final String EXPLICIT_VARIANT_TAG = "Cs2CoopVariant";
    /** Optional explicit animation flags byte for preview dummies or scripted animations. */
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
