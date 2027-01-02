package cs2_inventory_package;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** The team timeout uses real ticks. Personal absences and game deadlines use active ticks. */
final class ReconnectWindow {
    static final int PERSONAL = 120 * 20, TEAM = 60 * 20;
    private final Map<UUID, Integer> absent = new LinkedHashMap<>();
    private int pausedAt, skipped;
    private boolean paused;

    void disconnect(UUID id, int roster, int tick) {
        absent.putIfAbsent(id, now(tick));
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
    int serverDeadline(int gameTick, int tick) { return gameTick + (tick - now(tick)); }

    boolean teamExpired(int tick) { return paused && tick - pausedAt >= TEAM; }

    List<UUID> expired(int tick) {
        if (absent.isEmpty()) return List.of();
        int current = now(tick);
        return absent.entrySet().stream().filter(e -> current - e.getValue() >= PERSONAL)
                .map(Map.Entry::getKey).toList();
    }

    boolean reconnect(UUID id, int tick) {
        var start = absent.get(id);
        if (start == null || now(tick) - start >= PERSONAL || teamExpired(tick)) return false;
        absent.remove(id);
        resume(tick);
        return true;
    }

    void remove(UUID id, int tick) {
        if (absent.remove(id) != null && absent.isEmpty()) resume(tick);
    }

    private void resume(int tick) {
        if (!paused) return;
        skipped += tick - pausedAt;
        pausedAt = 0;
        paused = false;
    }

    void clear() {
        absent.clear();
        paused = false;
        skipped = pausedAt = 0;
    }
}
