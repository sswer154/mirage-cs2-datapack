package com.sandrone.cs2fairplay;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Locale;

/** Challenge difficulty and per-wave event presets. */
enum ChallengeDifficulty {
    NORMAL("normal", "普通", "", "", 10, 1.0, 1.0, 1.0, 0, 0, 0, 1.0, 0, 0, 0, 600, 1.0,
            60, false, 0, 0, 0, 0, 0, 0.0, 0f, 0, 0.0, 0),
    HARD("hard", "困难", "§6[困难]", ":H", 10, 1.25, 1.35, 1.05, 0, 2, 1, 1.10, 0, 200, 100, 500, 0.80,
            200, true, 40, 2, 1, 55, 80, 2.5, 0.5f, 200, 4.0, 80),
    HELL("hell", "地狱", "§c[地狱]", ":X", 15, 1.25, 1.75, 1.08, 1, 4, 2, 1.20, 100, 200, 100, 400, 0.75,
            400, true, 22, 4, 2, 28, 120, 3.0, 1.0f, 140, 5.0, 100);

    private final String id;
    private final String label;
    private final String badge;
    private final String hudSuffix;
    private final int targetWaves;
    private final double healthScale;
    private final double damageScale;
    private final double speedScale;
    private final int resistanceBonus;
    private final int extraLimit;
    private final int spawnIntervalDelta;
    private final double rewardMultiplier;
    private final int startCreditsReduction;
    private final int firstRestReductionTicks;
    private final int restReductionTicks;
    private final int downedTicks;
    private final double bossCooldownScale;
    private final int relayTicks;
    private final boolean relayPersistsOnLeave;
    private final int relaySpawnIntervalTicks;
    private final int evacAmbushBase;
    private final int evacAmbushPerPlayer;
    private final int evacSpawnIntervalTicks;
    private final int sporeZoneTicks;
    private final double sporeZoneRadius;
    private final float sporeZoneDamagePerHalfSec;
    private final int shadeAuraIntervalTicks;
    private final double shadeAuraRadius;
    private final int shadeAuraDurationTicks;

    ChallengeDifficulty(String id, String label, String badge, String hudSuffix, int targetWaves,
                        double healthScale, double damageScale, double speedScale, int resistanceBonus,
                        int extraLimit, int spawnIntervalDelta, double rewardMultiplier,
                        int startCreditsReduction, int firstRestReductionTicks, int restReductionTicks,
                        int downedTicks, double bossCooldownScale, int relayTicks, boolean relayPersistsOnLeave,
                        int relaySpawnIntervalTicks, int evacAmbushBase, int evacAmbushPerPlayer,
                        int evacSpawnIntervalTicks, int sporeZoneTicks, double sporeZoneRadius,
                        float sporeZoneDamagePerHalfSec, int shadeAuraIntervalTicks, double shadeAuraRadius,
                        int shadeAuraDurationTicks) {
        this.id = id;
        this.label = label;
        this.badge = badge;
        this.hudSuffix = hudSuffix;
        this.targetWaves = targetWaves;
        this.healthScale = healthScale;
        this.damageScale = damageScale;
        this.speedScale = speedScale;
        this.resistanceBonus = resistanceBonus;
        this.extraLimit = extraLimit;
        this.spawnIntervalDelta = spawnIntervalDelta;
        this.rewardMultiplier = rewardMultiplier;
        this.startCreditsReduction = startCreditsReduction;
        this.firstRestReductionTicks = firstRestReductionTicks;
        this.restReductionTicks = restReductionTicks;
        this.downedTicks = downedTicks;
        this.bossCooldownScale = bossCooldownScale;
        this.relayTicks = relayTicks;
        this.relayPersistsOnLeave = relayPersistsOnLeave;
        this.relaySpawnIntervalTicks = relaySpawnIntervalTicks;
        this.evacAmbushBase = evacAmbushBase;
        this.evacAmbushPerPlayer = evacAmbushPerPlayer;
        this.evacSpawnIntervalTicks = evacSpawnIntervalTicks;
        this.sporeZoneTicks = sporeZoneTicks;
        this.sporeZoneRadius = sporeZoneRadius;
        this.sporeZoneDamagePerHalfSec = sporeZoneDamagePerHalfSec;
        this.shadeAuraIntervalTicks = shadeAuraIntervalTicks;
        this.shadeAuraRadius = shadeAuraRadius;
        this.shadeAuraDurationTicks = shadeAuraDurationTicks;
    }

    String id() { return id; }
    String label() { return label; }
    String badge() { return badge; }
    String hudSuffix() { return hudSuffix; }
    int targetWaves() { return targetWaves; }
    double healthScale() { return healthScale; }
    double damageScale() { return damageScale; }
    double speedScale() { return speedScale; }
    int resistanceBonus() { return resistanceBonus; }
    int extraLimit() { return extraLimit; }
    int spawnIntervalDelta() { return spawnIntervalDelta; }
    double rewardMultiplier() { return rewardMultiplier; }
    int downedTicks() { return downedTicks; }
    double bossCooldownScale() { return bossCooldownScale; }
    int relayTicks() { return relayTicks; }
    boolean relayPersistsOnLeave() { return relayPersistsOnLeave; }
    int relaySpawnIntervalTicks() { return relaySpawnIntervalTicks; }
    int evacSpawnIntervalTicks() { return evacSpawnIntervalTicks; }
    int sporeZoneTicks() { return sporeZoneTicks; }
    double sporeZoneRadius() { return sporeZoneRadius; }
    float sporeZoneDamagePerHalfSec() { return sporeZoneDamagePerHalfSec; }
    int shadeAuraIntervalTicks() { return shadeAuraIntervalTicks; }
    double shadeAuraRadius() { return shadeAuraRadius; }
    int shadeAuraDurationTicks() { return shadeAuraDurationTicks; }

    int evacAmbushCount(int teamSize) {
        if (evacAmbushBase <= 0 && evacAmbushPerPlayer <= 0) return 0;
        return evacAmbushBase + evacAmbushPerPlayer * Math.clamp(teamSize, 1, 4);
    }

    int startCredits(int baseCredits) {
        return Math.max(0, baseCredits - startCreditsReduction);
    }

    int firstRestTicks(int baseTicks) {
        return this == NORMAL ? baseTicks : Math.max(200, baseTicks - firstRestReductionTicks);
    }

    int firstRestSeconds(int baseSeconds) {
        return firstRestTicks(baseSeconds * 20) / 20;
    }

    int restTicks(int baseTicks) {
        return this == NORMAL ? baseTicks : Math.max(200, baseTicks - restReductionTicks);
    }

    int perkRestTicks(int baseTicks) {
        return this == NORMAL ? baseTicks : Math.max(200, baseTicks - restReductionTicks);
    }

    int scaledBossCooldown(int baseTicks) {
        return Math.max(20, (int) Math.round(baseTicks * bossCooldownScale));
    }

    static ChallengeDifficulty parse(String raw) {
        if (raw == null || raw.isBlank()) return NORMAL;
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "hard" -> HARD;
            case "hell" -> HELL;
            default -> NORMAL;
        };
    }

    static ChallengeDifficulty fromHudMode(String mode) {
        if (mode == null) return NORMAL;
        if (mode.endsWith(HELL.hudSuffix)) return HELL;
        if (mode.endsWith(HARD.hudSuffix)) return HARD;
        return NORMAL;
    }

    static String stripHudSuffix(String mode) {
        if (mode == null) return "";
        if (mode.endsWith(HELL.hudSuffix)) return mode.substring(0, mode.length() - HELL.hudSuffix.length());
        if (mode.endsWith(HARD.hudSuffix)) return mode.substring(0, mode.length() - HARD.hudSuffix.length());
        return mode;
    }

    ChallengeDifficulty effectiveForMode(boolean weekly) {
        return weekly ? HARD : this;
    }

    static boolean isSpecial(String kind) {
        return switch (kind) {
            case "splitter", "spore", "shade", "screamer", "healer" -> true;
            default -> false;
        };
    }

    static boolean isRegular(String kind) {
        return switch (kind) {
            case "normal", "quick", "heavy" -> true;
            default -> false;
        };
    }

    /**
     * Resistance effect level (0 = absent, 1..4 = Resistance I..IV).
     * Never returns 5 (100% immunity in vanilla Minecraft).
     */
    int effectiveResistance(String kind, int baseResistance, boolean hardenedSkin) {
        int res = Math.max(0, baseResistance) + resistanceBonus;
        if (hardenedSkin) {
            if (isSpecial(kind)) {
                res += 1;
            } else if (isRegular(kind)) {
                res = res == 0 ? 1 : res + 1;
            }
        }
        int cap = isRegular(kind) ? 3 : 4;
        return Math.min(cap, res);
    }

    int maxSporePerWave(int wave) {
        return this == HELL && wave >= 10 ? 2 : 1;
    }

    static final String WORLD = "The World！";
    static final List<String> POSITIVE_EVENTS = List.of(
            "赏金令", "双倍积分", "护盾充能", "无限火力",
            "战地医疗", "强心剂", "火力激励", "灵感迸发");
    static final List<String> HIGH_NEGATIVE_EVENTS = List.of("感染爆发", "迷雾", "皮肤硬化");
    static final List<String> NORMAL_NEGATIVE_EVENTS = List.of("急行潮", "血怒", "疲劳", "特感渗透");

    /** One wave's independent event draw: at most one positive and one negative event. */
    record EventRoll(String positive, String negative) {
        EventRoll {
            positive = positive == null ? "" : positive;
            negative = negative == null ? "" : negative;
        }

        boolean hasPositive() { return !positive.isEmpty(); }

        boolean hasNegative() { return !negative.isEmpty(); }

        boolean worldActive() { return WORLD.equals(positive); }

        boolean highNegative() { return HIGH_NEGATIVE_EVENTS.contains(negative); }

        static EventRoll none() { return new EventRoll("", ""); }
    }

    static boolean isPositiveEvent(String event) {
        return POSITIVE_EVENTS.contains(event) || WORLD.equals(event);
    }

    private static double progress(int wave) {
        return Math.max(0.0, Math.min(1.0, (wave - 2) / 10.0));
    }

    double positiveChance(int wave) {
        double from = switch (this) {
            case NORMAL -> 0.35;
            case HARD -> 0.30;
            case HELL -> 0.18;
        };
        double to = switch (this) {
            case NORMAL -> 0.70;
            case HARD -> 0.60;
            case HELL -> 0.45;
        };
        return from + (to - from) * progress(wave);
    }

    double negativeChance(int wave) {
        double from = switch (this) {
            case NORMAL -> 0.12;
            case HARD -> 0.22;
            case HELL -> 0.40;
        };
        double to = switch (this) {
            case NORMAL -> 0.40;
            case HARD -> 0.55;
            case HELL -> 0.75;
        };
        return from + (to - from) * progress(wave);
    }

    /** The World is rolled independently of the ordinary positive roll. */
    double worldChance(int wave) {
        return 0.02 + 0.04 * progress(wave);
    }

    private static final List<String> INTRUDER_KINDS = List.of("splitter", "spore", "shade", "screamer", "healer");

    String intruderKind(ChallengeRules rules, int wave, int originalSpores, Random random) {
        var rotation = rules.waveFor(wave, this).rotation();
        var available = INTRUDER_KINDS.stream()
                .filter(k -> rules.enemies().containsKey(k))
                .filter(k -> !k.equals("spore") || originalSpores < maxSporePerWave(wave))
                .toList();
        var preferred = available.stream().filter(rotation::contains).toList();
        var choices = preferred.isEmpty() ? available : preferred;
        return choices.isEmpty() ? "normal" : choices.get(random.nextInt(choices.size()));
    }

    static boolean isIntruderSlot(int remaining, int pendingSpecial) {
        return pendingSpecial > 0 && remaining <= pendingSpecial;
    }

    static boolean stopWindow(int elapsedTicks) {
        return elapsedTicks >= 100 && elapsedTicks % 100 < 20;
    }

    private static String pickNegative(Random rng, boolean mistAvailable, boolean forceHigh) {
        // 迷雾 is deliberately less common than the other severe events.
        List<String> high = new ArrayList<>(HIGH_NEGATIVE_EVENTS);
        if (!mistAvailable) {
            high.remove("迷雾");
        }
        if (forceHigh && !high.isEmpty()) {
            return high.get(rng.nextInt(high.size()));
        }
        // Build the urn: each normal event weighs 1.0, 感染爆发/皮肤硬化 weigh 1.0,
        // and 迷雾 weighs 0.35 (one extra branch below).
        List<String> unit = new ArrayList<>(NORMAL_NEGATIVE_EVENTS);
        unit.add("感染爆发");
        unit.add("皮肤硬化");
        if (mistAvailable) {
            unit.add("迷雾");
        }
        // 迷雾 occupies one slot in the urn but contributes only 0.35 weight.
        double total = unit.size() - (mistAvailable ? 0.65 : 0.0);
        double roll = rng.nextDouble() * total;
        for (String event : unit) {
            if ("迷雾".equals(event)) {
                roll -= 0.35;
                if (roll < 0) {
                    return event;
                }
            } else {
                roll -= 1.0;
                if (roll < 0) {
                    return event;
                }
            }
        }
        return unit.get(unit.size() - 1);
    }

    /**
     * Rolls this wave's events. Waves before 2 have none. If a severe negative event
     * lands without a positive event, one bonus positive draw is granted (which can
     * itself be The World, binding to the severe negative already drawn).
     */
    EventRoll rollEvents(Random rng, int wave, boolean mistAvailable) {
        if (wave < 2) {
            return EventRoll.none();
        }
        if (rng.nextDouble() < worldChance(wave)) {
            return new EventRoll(WORLD, pickNegative(rng, mistAvailable, true));
        }
        String positive = rng.nextDouble() < positiveChance(wave)
                ? POSITIVE_EVENTS.get(rng.nextInt(POSITIVE_EVENTS.size())) : "";
        String negative = rng.nextDouble() < negativeChance(wave)
                ? pickNegative(rng, mistAvailable, false) : "";
        if (HIGH_NEGATIVE_EVENTS.contains(negative) && positive.isEmpty()) {
            if (rng.nextDouble() < worldChance(wave)) {
                positive = WORLD;
            } else {
                positive = POSITIVE_EVENTS.get(rng.nextInt(POSITIVE_EVENTS.size()));
            }
        }
        return new EventRoll(positive, negative);
    }
    String relayReinforcementKind(int index) {
        if (this == HELL) {
            return switch (Math.floorMod(index, 7)) {
                case 1 -> "quick";
                case 2 -> "heavy";
                case 4 -> "shade";
                case 5 -> "splitter";
                default -> "normal";
            };
        }
        return index % 3 == 1 ? "quick" : "normal";
    }

    String evacAmbushKind(int index) {
        if (this == HELL) {
            return switch (Math.floorMod(index, 8)) {
                case 0 -> "heavy";
                case 1 -> "quick";
                case 2 -> "shade";
                case 3 -> "splitter";
                case 4 -> "spore";
                case 5 -> "screamer";
                case 6 -> "healer";
                default -> "heavy";
            };
        }
        return switch (Math.floorMod(index, 4)) {
            case 0 -> "heavy";
            case 1 -> "quick";
            case 2 -> "shade";
            default -> "normal";
        };
    }

    String evacReinforcementKind(int index) {
        if (this == HELL) {
            return switch (Math.floorMod(index, 6)) {
                case 0 -> "quick";
                case 1 -> "heavy";
                case 2 -> "shade";
                case 3 -> "splitter";
                case 4 -> "screamer";
                default -> "normal";
            };
        }
        return switch (Math.floorMod(index, 4)) {
            case 1 -> "quick";
            case 2 -> "heavy";
            default -> "normal";
        };
    }
}
