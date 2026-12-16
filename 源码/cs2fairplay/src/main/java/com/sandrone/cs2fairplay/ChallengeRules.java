package com.sandrone.cs2fairplay;

import com.google.gson.Gson;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;

record ChallengeRules(int restSeconds, Integer perkRestSeconds, Integer firstRestSeconds, int credits, int spawnInterval, int baseLimit, int limitPerPlayer,
                      int growthPerPlayer, List<Double> teamHealth, Map<String, Enemy> enemies, List<Wave> waves, Pacing pacing,
                      List<Wave> hellWaves) {
    private static final List<Double> DEFAULT_TEAM_HEALTH = List.of(1.0, 1.5, 2.0, 2.4);
    private static final List<Wave> DEFAULT_HELL_WAVES = List.of(
            new Wave(26, 1220, "", List.of("normal", "quick", "heavy", "splitter", "spore", "quick", "shade", "healer")),
            new Wave(28, 1290, "", List.of("normal", "quick", "heavy", "screamer", "spore", "shade", "splitter", "heavy")),
            new Wave(30, 1360, "elite", List.of("normal", "quick", "heavy", "healer", "spore", "shade", "screamer", "heavy")),
            new Wave(32, 1430, "", List.of("heavy", "quick", "splitter", "spore", "shade", "screamer", "healer", "heavy")),
            new Wave(34, 1500, "boss", List.of("heavy", "quick", "splitter", "spore", "shade", "screamer", "healer", "heavy"))
    );

    ChallengeRules(int restSeconds, Integer perkRestSeconds, Integer firstRestSeconds, int credits, int spawnInterval, int baseLimit, int limitPerPlayer,
                   int growthPerPlayer, List<Double> teamHealth, Map<String, Enemy> enemies, List<Wave> waves, Pacing pacing) {
        this(restSeconds, perkRestSeconds, firstRestSeconds, credits, spawnInterval, baseLimit, limitPerPlayer,
                growthPerPlayer, teamHealth, enemies, waves, pacing, null);
    }

    ChallengeRules {
        if (perkRestSeconds == null) perkRestSeconds = restSeconds + 10;
        if (firstRestSeconds == null) firstRestSeconds = 60;
        teamHealth = teamHealth == null ? DEFAULT_TEAM_HEALTH : List.copyOf(teamHealth);
        hellWaves = hellWaves == null ? null : List.copyOf(hellWaves);
    }
    // Older packs omit pacing and retain their original formulae.
    record Pacing(List<Double> earlyGrowth, List<Integer> reinforcementCaps, int endlessReinforcements,
                  int endlessExtraPerCycle, int endlessExtraCap, double endlessHealthStep,
                  double lateGrowth, int attackCapWave, List<Integer> spawnIntervals,
                  List<Resistance> resistance, SpawnRamp spawnRamp) {
        Pacing {
            earlyGrowth = List.copyOf(earlyGrowth);
            reinforcementCaps = List.copyOf(reinforcementCaps);
            // A pack with pacing but no team intervals or resistance keeps its old behavior.
            if (spawnIntervals != null) {
                spawnIntervals = List.copyOf(spawnIntervals);
                if (spawnIntervals.size() != 4) throw new IllegalArgumentException("spawnIntervals");
                for (int ticks : spawnIntervals) range(ticks, 2, 200);
            }
            resistance = resistance == null ? List.of() : List.copyOf(resistance);
            int last = 0;
            for (var band : resistance) {
                if (band.fromWave <= last) throw new IllegalArgumentException("unsorted resistance bands");
                last = band.fromWave;
            }
            if (earlyGrowth.size() != 3 || reinforcementCaps.size() != 4
                    || !(endlessHealthStep >= 0 && endlessHealthStep <= 1)
                    || !(lateGrowth >= 0 && lateGrowth <= 1)) throw new IllegalArgumentException("pacing");
            double previous = 0;
            for (double rate : earlyGrowth) {
                if (!(rate >= previous && rate <= 32)) throw new IllegalArgumentException("earlyGrowth");
                previous = rate;
            }
            for (int i = 0; i < 4; i++) range(reinforcementCaps.get(i), i + 2, 32);
            range(endlessReinforcements, 5, 32);
            range(endlessExtraPerCycle, 0, 40);
            range(endlessExtraCap, 0, 256);
            range(attackCapWave, 1, 1000);
        }
    }

    record SpawnRamp(int capWave, Integer extraLimit, List<Integer> intervalReduction) {
        SpawnRamp {
            if (capWave < 2) throw new IllegalArgumentException("spawnRamp.capWave must be at least 2");
            if (extraLimit == null || extraLimit < 0) throw new IllegalArgumentException("spawnRamp.extraLimit");
            if (intervalReduction == null || intervalReduction.size() != 4
                    || intervalReduction.stream().anyMatch(n -> n == null || n < 0))
                throw new IllegalArgumentException("spawnRamp.intervalReduction");
            intervalReduction = List.copyOf(intervalReduction);
        }

        // Use the actual wave even when the enemy roster cycles in endless mode.
        int at(int wave, int maximum) {
            long elapsed = Math.clamp(wave, 1, capWave) - 1;
            return (int) (elapsed * maximum / (capWave - 1));
        }
    }

    // Values are effect levels (0 = absent), never zero-based Minecraft amplifiers.
    record Resistance(int fromWave, List<Integer> regular, List<Integer> heavy,
                      List<Integer> elite, List<Integer> boss) {
        Resistance {
            regular = levels(regular);
            heavy = levels(heavy);
            elite = levels(elite);
            boss = levels(boss);
        }

        private static List<Integer> levels(List<Integer> values) {
            if (values == null || values.size() != 4) throw new IllegalArgumentException("resistance levels");
            for (int level : values) range(level, 0, 3);
            return List.copyOf(values);
        }

        int at(String kind, int team) {
            var group = switch (kind) {
                case "heavy" -> heavy;
                case "elite" -> elite;
                case "boss" -> boss;
                default -> regular;
            };
            return group.get(Math.clamp(team - 1, 0, 3));
        }
    }

    int resistance(String kind, int wave, int team) {
        if (pacing == null) return 0;
        for (int i = pacing.resistance.size() - 1; i >= 0; i--) {
            var band = pacing.resistance.get(i);
            if (wave >= band.fromWave) return band.at(kind, team);
        }
        return 0;
    }

    int spawnInterval(int team) {
        return pacing == null || pacing.spawnIntervals == null
                ? spawnInterval : pacing.spawnIntervals.get(Math.clamp(team - 1, 0, 3));
    }

    int spawnInterval(int team, int wave) {
        if (pacing == null || pacing.spawnRamp == null) return spawnInterval(team);
        var ramp = pacing.spawnRamp;
        int reduction = ramp.intervalReduction.get(Math.clamp(team - 1, 0, 3));
        return Math.max(2, spawnInterval(team) - ramp.at(wave, reduction));
    }

    private static final ResourceLocation FILE = ResourceLocation.fromNamespaceAndPath("cs2", "challenge/waves.json");
    private static final Gson JSON = new Gson();
    private static volatile ChallengeRules current = legacy();
    static ChallengeRules current() { return current; }

    record Armor(double initial, double perWave, double cap) {
        Armor {
            if (!(initial >= 0 && initial <= cap && cap <= 20 && perWave >= 0 && perWave <= 20))
                throw new IllegalArgumentException("invalid armor progression");
        }

        double at(int wave) {
            return Math.min(cap, initial + perWave * (wave - 1));
        }
    }

    record Enemy(int health, int perWave, int perPlayer, double speed, int damage, Armor armor) {}

    // Late waves soften linear growth and avoid multiplying a quadratic boss curve by another ramp.
    double hp(String kind, int wave, int team, boolean weeklyHealth, boolean endless) {
        return hp(kind, wave, team, weeklyHealth, endless, ChallengeDifficulty.NORMAL);
    }

    double hp(String kind, int wave, int team, boolean weeklyHealth, boolean endless, ChallengeDifficulty difficulty) {
        var enemy = enemies.get(kind);
        boolean leader = kind.equals("elite") || kind.equals("boss");
        int cycleLength = totalWaves(difficulty);
        int cycle = (wave - 1) / cycleLength;
        double level = wave;
        if (endless && pacing != null && cycle > 0)
            level = cycleLength + (leader ? 0 : (wave - cycleLength) * pacing.lateGrowth);
        double growth = leader ? level * level : level - 1;
        double base = enemy.health + enemy.perPlayer * team + enemy.perWave * growth;
        double bonus = endless ? 1 + (pacing == null ? .15 : pacing.endlessHealthStep) * cycle : weeklyHealth ? 1.2 : 1;
        int teamIdx = Math.clamp(team - 1, 0, teamHealth.size() - 1);
        return Math.min(1024, base * teamHealth.get(teamIdx) * bonus * difficulty.healthScale());
    }

    static double attack(int base, int wave) {
        return base + Math.sqrt(wave);
    }

    double attackAt(int base, int wave) {
        return attack(base, pacing == null ? wave : Math.min(wave, pacing.attackCapWave));
    }

    double attackAt(int base, int wave, ChallengeDifficulty difficulty) {
        return attackAt(base, wave) * difficulty.damageScale();
    }

    record Wave(int count, int reward, String leader, List<String> rotation) {
        String kind(int index) {
            return kind(index, 1);
        }

        String kind(int index, int maxSpores) {
            if (index == 0 && !leader.isEmpty()) return leader;
            String kind = rotation.get(index % rotation.size());
            // Repeated rotations, added players and event bonuses cap spore casters per wave.
            if (kind.equals("spore")) {
                int first = rotation.indexOf("spore");
                if (maxSpores <= 1) {
                    if (index != first) return "normal";
                } else {
                    int step = rotation.size();
                    if (index < first || (index - first) % step != 0 || (index - first) / step >= maxSpores)
                        return "normal";
                }
            }
            return kind;
        }
    }

    static ChallengeRules legacy() {
        var waves = new ArrayList<Wave>();
        for (int n = 1; n <= 10; n++) {
            var types = new ArrayList<String>();
            for (int i = 0; i < 20; i++)
                types.add(n >= 3 && i % 5 == 2 ? "heavy" : n >= 2 && i % 4 == 1 ? "quick" : "normal");
            waves.add(new Wave(4 + 2*n, 450 + n*70, n == 10 ? "boss" : n == 5 ? "elite" : "", types));
        }
        return new ChallengeRules(25, 35, 60, 1200, 12, 5, 3, 3, DEFAULT_TEAM_HEALTH, Map.of(
                "normal", new Enemy(19,3,0,0.3045,3,new Armor(0,1,10)),
                "quick", new Enemy(15,2,0,0.3465,3,new Armor(0,0.5,5)),
                "heavy", new Enemy(35,5,0,0.2625,5,new Armor(8,2,20)),
                "elite", new Enemy(42,1,12,0.315,7,new Armor(10,2,20)),
                "boss", new Enemy(140,1,45,0.3045,7,new Armor(20,0,20))), waves, null);
    }

    static void reload(ResourceManager resources) {
        try {
            var file = resources.getResource(FILE);
            if (file.isEmpty()) { current = legacy(); return; }
            try (var reader = file.get().openAsReader()) {
                current = JSON.fromJson(reader, ChallengeRules.class).checked();
            }
        } catch (Exception e) {
            Cs2FairPlay.LOGGER.error("Invalid {}. Keeping previous challenge rules.", FILE, e);
        }
    }

    ChallengeRules checked() {
        range(restSeconds, 5, 120);
        range(perkRestSeconds, 5, 130);
        range(firstRestSeconds, 5, 130);
        range(credits, 0, 100000);
        range(spawnInterval, 2, 200);
        range(baseLimit, 1, 64);
        range(limitPerPlayer, 0, 16);
        if (pacing != null && pacing.spawnRamp != null) {
            var ramp = pacing.spawnRamp;
            for (int team = 1; team <= 4; team++) {
                if (ramp.extraLimit > 64 - limit(team))
                    throw new IllegalArgumentException("spawnRamp.extraLimit exceeds concurrent limit of 64");
                if (ramp.intervalReduction.get(team - 1) > spawnInterval(team) - 2)
                    throw new IllegalArgumentException("spawnRamp.intervalReduction leaves fewer than 2 ticks");
            }
        }
        range(growthPerPlayer, 0, 32);
        if (teamHealth.size() != 4 || teamHealth.getFirst() != 1.0)
            throw new IllegalArgumentException("teamHealth must start with 1 and contain four multipliers");
        double previous = 1;
        for (double scale : teamHealth) {
            if (!(scale >= previous && scale <= 10)) throw new IllegalArgumentException("invalid teamHealth");
            previous = scale;
        }
        range(waves.size(), 1, 100);
        for (var entry : enemies.entrySet()) {
            var enemy = entry.getValue();
            if (!List.of("normal","quick","heavy","elite","boss","healer","screamer","splitter","shade","spore")
                    .contains(entry.getKey())) throw new IllegalArgumentException(entry.getKey());
            if (enemy.armor == null)
                throw new IllegalArgumentException("missing armor for " + entry.getKey() + "; update challenge/waves.json");
            range(enemy.health, 1, 1024);
            range(enemy.perWave, 0, 50);
            range(enemy.perPlayer, 0, 200);
            range(enemy.damage, 1, entry.getKey().equals("spore") ? 2 : 100);
            if (!(enemy.speed > 0 && enemy.speed <= 0.6)) throw new IllegalArgumentException("speed");
        }
        if (!enemies.containsKey("normal")) throw new IllegalArgumentException("normal");
        for (var wave : waves) {
            validateWave(wave);
        }
        if (hellWaves != null) {
            range(hellWaves.size(), 1, 50);
            for (var wave : hellWaves) validateWave(wave);
        }
        return this;
    }

    private void validateWave(Wave wave) {
        range(wave.count, 1, 256);
        range(wave.reward, 0, 100000);
        range(wave.rotation.size(), 1, 256);
        if (!List.of("", "elite", "boss").contains(wave.leader)
                || !wave.leader.isEmpty() && !enemies.containsKey(wave.leader)
                || wave.rotation.stream().anyMatch(t -> !enemies.containsKey(t) || t.equals("boss") || t.equals("elite")))
            throw new IllegalArgumentException("invalid wave leader or rotation");
    }

    private static void range(int n, int min, int max) {
        if (n < min || n > max) throw new IllegalArgumentException("out of range: " + n);
    }

    private List<Wave> resolvedHellWaves() {
        if (hellWaves != null && !hellWaves.isEmpty()) return hellWaves;
        return DEFAULT_HELL_WAVES.stream()
                .map(w -> new Wave(w.count, w.reward,
                        !w.leader.isEmpty() && enemies.containsKey(w.leader) ? w.leader : "",
                        w.rotation.stream().map(k -> enemies.containsKey(k) ? k : "normal").toList()))
                .toList();
    }

    int totalWaves(ChallengeDifficulty difficulty) {
        if (difficulty != ChallengeDifficulty.HELL) return waves.size();
        return waves.size() + resolvedHellWaves().size();
    }

    Wave at(int wave) { return waves.get((wave - 1) % waves.size()); }

    Wave waveFor(int wave, ChallengeDifficulty difficulty) {
        if (difficulty == ChallengeDifficulty.NORMAL) return at(wave);
        int baseSize = waves.size();
        if (difficulty == ChallengeDifficulty.HARD) {
            int slot = (wave - 1) % baseSize;
            Wave base = waves.get(slot);
            // Shift special-enemy rotations two waves earlier for Hard (waves 2..9).
            List<String> rot = slot >= 1 ? waves.get(Math.min(baseSize - 1, slot + 2)).rotation() : base.rotation();
            String leader = slot == 7 && enemies.containsKey("elite") && base.leader().isEmpty() ? "elite" : base.leader();
            return new Wave(base.count(), base.reward(), leader, rot);
        }
        // HELL: 15-wave schedule (1..baseSize, then hellWaves 11..15). Boss moves from wave 10 to final wave 15.
        List<Wave> extra = resolvedHellWaves();
        int total = baseSize + extra.size();
        int slot = (wave - 1) % total;
        if (slot < baseSize) {
            Wave base = waves.get(slot);
            List<String> rot = slot == 0
                    ? waves.get(Math.min(1, baseSize - 1)).rotation()
                    : waves.get(Math.min(baseSize - 1, slot + 3)).rotation();
            String leader = base.leader();
            if (slot == baseSize - 1 && "boss".equals(leader) && enemies.containsKey("elite")) {
                leader = "elite";
            } else if (slot == 7 && enemies.containsKey("elite") && leader.isEmpty()) {
                leader = "elite";
            }
            return new Wave(base.count() + 1, base.reward(), leader, rot);
        }
        return extra.get(slot - baseSize);
    }

    String enemyKindFor(int wave, int index, ChallengeDifficulty difficulty) {
        Wave planned = waveFor(wave, difficulty);
        if (difficulty == ChallengeDifficulty.NORMAL) return planned.kind(index);
        int cycleSlot = (wave - 1) % totalWaves(difficulty);
        if (difficulty == ChallengeDifficulty.HARD) {
            if (cycleSlot == 4 && index == 1 && enemies.containsKey("healer")) return "healer";
            return planned.kind(index, difficulty.maxSporePerWave(wave));
        }
        // HELL bonus escorts baked directly into the wave's initial roster so WaveReward counts stay exact.
        if (cycleSlot == 4 && index == 1 && enemies.containsKey("elite")) return "elite";
        if (cycleSlot == 9) {
            if (index == 1 && enemies.containsKey("elite")) return "elite";
            if (index == 2 && enemies.containsKey("healer")) return "healer";
        }
        return planned.kind(index, difficulty.maxSporePerWave(wave));
    }

    int count(int wave, int team) {
        return count(wave, team, ChallengeDifficulty.NORMAL);
    }

    int count(int wave, int team, ChallengeDifficulty difficulty) {
        double growth = pacing != null && wave <= 3 ? pacing.earlyGrowth.get(wave - 1) : growthPerPlayer;
        return waveFor(wave, difficulty).count() + (int) Math.round(growth * (team - 1));
    }

    int initialCount(int wave, int team, boolean weeklyCrowd, boolean endless) {
        return initialCount(wave, team, weeklyCrowd, endless, ChallengeDifficulty.NORMAL);
    }

    int initialCount(int wave, int team, boolean weeklyCrowd, boolean endless, ChallengeDifficulty difficulty) {
        int initial = count(wave, team, difficulty);
        if (weeklyCrowd) initial += Math.max(1, initial / 4);
        if (endless) {
            int step = pacing == null ? 4 : pacing.endlessExtraPerCycle;
            int cap = pacing == null ? 80 : pacing.endlessExtraCap;
            initial += (int) Math.min(cap, (long) step * ((wave - 1) / totalWaves(difficulty)));
        }
        return initial;
    }

    int waveReward(int wave, ChallengeDifficulty difficulty) {
        int base = waveFor(wave, difficulty).reward();
        return (int) Math.round(base * difficulty.rewardMultiplier());
    }

    int reinforcementRoom(int wave, int team, int used, boolean reserveBoss) {
        return reinforcementRoom(wave, team, used, reserveBoss, ChallengeDifficulty.NORMAL);
    }

    int reinforcementRoom(int wave, int team, int used, boolean reserveBoss, ChallengeDifficulty difficulty) {
        if (pacing == null) return Math.max(0, 12 - used);
        int cap = wave <= totalWaves(difficulty) ? pacing.reinforcementCaps.get(Math.clamp(team - 1, 0, 3)) : pacing.endlessReinforcements;
        if (difficulty == ChallengeDifficulty.HARD) cap += 2;
        else if (difficulty == ChallengeDifficulty.HELL) cap += 4;
        int reserved = reserveBoss && "boss".equals(waveFor(wave, difficulty).leader()) ? team + 1 : 0;
        return Math.max(0, cap - used - reserved);
    }
    int limit(int team) { return Math.min(64, baseLimit + team * limitPerPlayer); }

    int limit(int team, int wave) {
        return limit(team, wave, ChallengeDifficulty.NORMAL);
    }

    int limit(int team, int wave, ChallengeDifficulty difficulty) {
        int base = limit(team);
        if (pacing != null && pacing.spawnRamp != null) {
            var ramp = pacing.spawnRamp;
            base += ramp.at(wave, ramp.extraLimit);
        }
        return Math.min(64, base + difficulty.extraLimit());
    }

    int spawnInterval(int team, int wave, ChallengeDifficulty difficulty) {
        int base = spawnInterval(team, wave);
        return difficulty == ChallengeDifficulty.NORMAL
                ? base
                : Math.max(3, base - difficulty.spawnIntervalDelta());
    }

    int firstRestTicks() { return firstRestSeconds * 20; }
    int restTicks() { return restSeconds * 20; }
    int perkRestTicks() { return perkRestSeconds * 20; }
}
