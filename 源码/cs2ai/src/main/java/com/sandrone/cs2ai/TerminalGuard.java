package com.sandrone.cs2ai;

import com.tacz.guns.entity.EntityKineticBullet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.projectile.Projectile;

/** One ledger per Terminal run. Neither a player's connection nor the sentry owns the boarding decision. */
final class TerminalGuard {
    enum Response {
        COVER(""),
        STAND_DOWN("码头守军已停止掩护"),
        WARN("码头守军将鸣枪警告 · 再攻击俄军 3 次将禁止全队登船"),
        REFUSE("码头守军拒绝全队撤离");

        final String notice;
        Response(String notice) { this.notice = notice; }
    }

    private static final int STOP_COVER = 5, WARNING = 7, REFUSAL = 10;
    private static final String SHOT = "cs2_terminal_discharge";
    private record Discharge(int tick, int serial) {}
    private final Map<UUID, Discharge> firing = new HashMap<>();
    private final Set<Object> attacks = new HashSet<>();
    private int sequence;
    private int signals, nextSignal;

    // All surviving sentries share a two-shot warning, even after sector re-entry.
    boolean canSignal(int now) {
        return response() == Response.WARN && signals < 2 && (signals == 0 || now - nextSignal >= 0);
    }

    void signalled(int now) {
        signals++;
        nextSignal = now + 10;
    }

    static boolean assigned(String group, String zone, RaidFaction faction) {
        return faction == RaidFaction.RUAF && "Z10".equals(zone) && "garrison7".equals(group);
    }

    int count() { return attacks.size(); }
    boolean covers() { return count() < STOP_COVER; }
    boolean refused() { return count() >= REFUSAL; }
    Response response() {
        if (refused()) return Response.REFUSE;
        if (count() >= WARNING) return Response.WARN;
        return covers() ? Response.COVER : Response.STAND_DOWN;
    }

    // TaCZ raises one GunFireEvent before emitting the pellets from one discharge.
    // Record that discharge on each round at launch, not the tick of its eventual impact.
    void fired(UUID owner, int now) {
        if (!refused()) firing.put(owner, new Discharge(now, ++sequence));
    }

    int discharge(UUID owner, int now) {
        var fire = firing.get(owner);
        return fire != null && now == fire.tick ? fire.serial : 0;
    }

    void launched(UUID owner, Projectile projectile, int now) {
        if (!(projectile instanceof EntityKineticBullet) || refused()) return;
        int serial = discharge(owner, now);
        if (serial != 0) projectile.getPersistentData().putInt(SHOT, serial);
    }

    static Object attack(DamageSource damage) {
        if (damage.getDirectEntity() instanceof Projectile shot) {
            int serial = shot.getPersistentData().getInt(SHOT);
            if (serial != 0) return serial;
            return shot.getUUID();
        }
        // RaidGrenades.blast reuses a single source for all victims of that explosion.
        return damage;
    }

    // Called only after the server accepted positive damage from a live participant.
    boolean record(RaidFaction victim, Object attack) {
        if (victim != RaidFaction.RUAF || refused() || attack == null) return false;
        var previous = response();
        return attacks.add(attack) && previous != response();
    }
}
