package cs2_inventory_package;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Real server ticks bound each absence. Game deadlines and rankings only count active ticks. */
final class ReconnectWindow {
    static final int PERSONAL = 120 * 20, TEAM = 60 * 20;
    private final Map<UUID, Integer> absent = new LinkedHashMap<>();
    private int pausedAt, skipped;
    private boolean paused;

    void disconnect(UUID id, int roster, int tick) {
        absent.putIfAbsent(id, tick);
        checkRoster(roster, tick);
    }

    /** Also called if the last online member explicitly leaves. Never extend an existing pause. */
    void checkRoster(int roster, int tick) {
        if (!paused && roster > 0 && absent.size() == roster) {
            paused = true;
            pausedAt = tick;
        }
    }

    boolean offline(UUID id) { return absent.containsKey(id); }
    boolean paused() { return paused; }
    int now(int tick) { return (paused ? pausedAt : tick) - skipped; }
    int serverDeadline(int gameTick) { return gameTick + skipped; }

    boolean teamExpired(int tick) { return paused && tick - pausedAt >= TEAM; }

    List<UUID> expired(int tick) {
        if (absent.isEmpty()) return List.of();
        return absent.entrySet().stream().filter(e -> tick - e.getValue() >= PERSONAL)
                .map(Map.Entry::getKey).toList();
    }

    boolean reconnect(UUID id, int tick) {
        var start = absent.get(id);
        if (start == null || tick - start >= PERSONAL || teamExpired(tick)) return false;
        absent.remove(id);
        if (paused) {
            skipped += tick - pausedAt;
            paused = false;
        }
        return true;
    }

    void remove(UUID id) { absent.remove(id); }

    void clear() {
        absent.clear();
        paused = false;
        skipped = pausedAt = 0;
    }
}
