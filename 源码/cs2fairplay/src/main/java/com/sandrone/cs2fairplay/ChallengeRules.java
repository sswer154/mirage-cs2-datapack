package com.sandrone.cs2fairplay;

import com.google.gson.Gson;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;

record ChallengeRules(int restSeconds, int credits, int spawnInterval, int baseLimit, int limitPerPlayer,
                      int growthPerPlayer, List<Double> teamHealth, Map<String, Enemy> enemies, List<Wave> waves) {
    private static final List<Double> DEFAULT_TEAM_HEALTH = List.of(1.0, 1.5, 2.0, 2.4);

    ChallengeRules {
        teamHealth = teamHealth == null ? DEFAULT_TEAM_HEALTH : List.copyOf(teamHealth);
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

    // Use the absolute wave number even when endless mode wraps the spawn table.
    double hp(String kind, int wave, int team, boolean weeklyHealth, boolean endless) {
        var enemy = enemies.get(kind);
        double growth = switch (kind) {
            case "elite", "boss" -> (double) wave * wave;
            default -> wave - 1.0;
        };
        double base = enemy.health + enemy.perPlayer * team + enemy.perWave * growth;
        double bonus = endless ? 1 + 0.15 * ((wave - 1) / waves.size()) : weeklyHealth ? 1.2 : 1;
        int teamIdx = Math.clamp(team - 1, 0, teamHealth.size() - 1);
        return Math.min(1024, base * teamHealth.get(teamIdx) * bonus);
    }

    static double attack(int base, int wave) {
        return base + Math.sqrt(wave);
    }

    record Wave(int count, int reward, String leader, List<String> rotation) {
        String kind(int index) {
            if (index == 0 && !leader.isEmpty()) return leader;
            String kind = rotation.get(index % rotation.size());
            // Repeated rotations, added players and event bonuses never add a second caster.
            if (kind.equals("spore") && index != rotation.indexOf("spore")) return "normal";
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
        return new ChallengeRules(15, 1200, 12, 5, 3, 3, DEFAULT_TEAM_HEALTH, Map.of(
                "normal", new Enemy(19,3,0,0.35,3,new Armor(0,1,10)),
                "quick", new Enemy(15,2,0,0.40,3,new Armor(0,0.5,5)),
                "heavy", new Enemy(35,5,0,0.3,5,new Armor(8,2,20)),
                "elite", new Enemy(42,1,12,0.36,7,new Armor(10,2,20)),
                "boss", new Enemy(140,1,45,0.35,7,new Armor(20,0,20))), waves);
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
        range(credits, 0, 100000);
        range(spawnInterval, 2, 200);
        range(baseLimit, 1, 64);
        range(limitPerPlayer, 0, 16);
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
            range(wave.count, 1, 256);
            range(wave.reward, 0, 100000);
            range(wave.rotation.size(), 1, 256);
            if (!List.of("", "elite", "boss").contains(wave.leader)
                    || !wave.leader.isEmpty() && !enemies.containsKey(wave.leader)
                    || wave.rotation.stream().anyMatch(t -> !enemies.containsKey(t) || t.equals("boss") || t.equals("elite")))
                throw new IllegalArgumentException("invalid wave leader or rotation");
        }
        return this;
    }

    private static void range(int n, int min, int max) {
        if (n < min || n > max) throw new IllegalArgumentException("out of range: " + n);
    }

    Wave at(int wave) { return waves.get((wave - 1) % waves.size()); }
    int count(int wave, int team) { return at(wave).count + growthPerPlayer * (team - 1); }
    int limit(int team) { return Math.min(64, baseLimit + team * limitPerPlayer); }
    int restTicks() { return restSeconds * 20; }
    int perkRestTicks() { return (restSeconds + 7) * 20; }
    int perkRestSeconds() { return restSeconds + 7; }
}
