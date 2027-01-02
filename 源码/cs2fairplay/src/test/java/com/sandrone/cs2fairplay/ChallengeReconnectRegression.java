package com.sandrone.cs2fairplay;

import com.sandrone.cs2fairplay.ChallengePerks.Perk;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;

final class ChallengeReconnectRegression {
    private static void check(boolean valid, String reason) {
        if (!valid) throw new AssertionError(reason);
    }

    static void verify() {
        pause();
        var saved = new CompoundTag();
        check(ChallengePerks.updateGlow(saved, false, true), "downed player glows");
        var restart = saved.copy();
        check(!ChallengePerks.updateGlow(restart, true, false), "clean up glow after server restart");
        check(!ChallengePerks.updateGlow(saved, true, false), "clear glow on disconnect");
        check(ChallengePerks.updateGlow(saved, true, true)
                && ChallengePerks.updateGlow(saved, true, false), "preserve external glow");

        var state = new ChallengePerks();
        state.upgrade(Perk.HEALTH);
        for (float health : new float[]{24, 22.5f, 20, 12}) {
            state.disconnect(health);
            float loaded = Math.min(health, 20);
            check(state.rejoinHealth(loaded, 20, 24) == health, "restore clipped health " + health);
            check(state.rejoinHealth(20, 20, 24) == 20, "consume logout health once");
        }
        state.disconnect(24);
        check(state.rejoinHealth(17, 20, 24) == 17, "no healing after damage");
        state.disconnect(24);
        check(state.rejoinHealth(0, 20, 24) == 0, "no revival on login");
        state.until = 610;
        state.helper = UUID.randomUUID();
        state.progress = 40;
        state.disconnect(0);
        check(state.until == 610 && state.helper == null && state.progress == 0, "keep down timer; reset rescue");
        check(state.rejoinHealth(1, 20, 24) == 1, "downed reconnect");
        state.until = 0;

        for (var perk : new Perk[]{Perk.LIFE, Perk.SHIELD, Perk.LAST, Perk.MEDKIT,
                Perk.BARRIER, Perk.FREEZE}) state.upgrade(perk);
        state.resetWave(100, true);
        check(state.shield == 8 && state.last == 1 && state.medkit && state.barrier && state.freeze
                && state.protectedUntil == 0, "full wave grant");
        state.shield += 4;
        state.medkit = false;
        state.downs = 1;
        state.disconnect(22);
        check(state.rejoinHealth(20, 20, 24) == 22 && state.shield == 12 && state.last == 1
                && !state.medkit && state.barrier && state.freeze && state.downs == 1,
                "same wave retains remaining charges only");
        state.disconnect(22);
        state.resetWave(1000, false);
        check(state.shield == 0 && state.last == 0 && !state.medkit && !state.barrier && !state.freeze
                && state.downs == 0 && state.protectedUntil == 1060 && state.revives == 1,
                "late arrival clears old wave grants without losing run perks");
        check(state.rejoinHealth(20, 20, 24) == 20, "discard old wave health");
    }

    private static void pause() {
        var clock = new ReconnectWindow();
        var who = UUID.randomUUID();
        var row = new ChallengeMode.PlayerRun("player");
        check(row.healthAcrossWave(3.5f, 20, 20) == 3.5f, "a missed wave cannot heal a surviving player");
        row.coop.upgrade(Perk.HEALTH);
        row.coop.disconnect(22.5f);
        check(row.healthAcrossWave(20, 20, 24) == 22.5f, "restore only clipped bonus health across a wave");
        row.coop.startDown(10);
        check(row.coop.queuePhaseRecovery(11) && row.healthAcrossWave(1, 20, 24) == 8,
                "a pending recovery must not turn into full health");
        row.coop.startDown(100);
        int until = row.coop.until;
        clock.disconnect(who, 1, until - 1);
        int login = until - 1 + 59 * 20;
        check(clock.paused() && clock.now(login) == until - 1, "solo pause freezes last bleed tick");
        check(clock.reconnect(who, login) && !row.expireDowned(clock.now(login)),
                "59s reconnect keeps original bleed deadline");
        check(row.expireDowned(clock.now(login + 1)) && !row.expireDowned(clock.now(login + 2))
                && row.deaths == 1, "bleed continues and counts one death");
        check(row.healthAcrossWave(1, 20, 24) == 0, "normally dead players still respawn next wave");
        check(clock.serverDeadline(until + 100, login) == login + 101, "shop publishes real server deadline");
        clock.disconnect(who, 2, 2000);
        check(!clock.paused() && clock.expired(4399).isEmpty() && clock.expired(4400).contains(who),
                "personal timeout while another player is online");
        clock.checkRoster(1, 4100);
        check(clock.paused() && clock.reconnect(who, 4400), "last teammate left, personal timeout frozen");
        clock.clear();
        var ally = UUID.randomUUID();
        for (int base : new int[]{1000, Integer.MAX_VALUE - 2100}) {
            clock.disconnect(who, 2, base);
            clock.disconnect(ally, 2, base + 2000);
            check(clock.paused() && clock.expired(base + 2600).isEmpty()
                    && clock.now(base + 2600) == base + 2000
                    && clock.serverDeadline(base + 2400, base + 2600) == base + 3000,
                    "100 s personal + 30 s team pause keeps 20 s of individual time");
            check(clock.reconnect(ally, base + 2600) && !clock.paused()
                    && clock.expired(base + 2999).isEmpty()
                    && clock.expired(base + 3000).equals(java.util.List.of(who))
                    && !clock.reconnect(who, base + 3000), "timeout after exactly 120 active seconds");
            clock.remove(who, base + 3000);
            clock.disconnect(ally, 1, base + 3100);
            clock.remove(ally, base + 3200);
            check(!clock.paused() && clock.now(base + 3201) == base + 2501,
                    "last offline seat removed during a second pause");
            clock.clear();
        }
        clock.disconnect(who, 1, 4800);
        check(clock.reconnect(who, 5000), "first pause");
        clock.disconnect(who, 1, 5100);
        check(clock.reconnect(who, 5500) && clock.now(5500) == 4900, "two outages excluded from rankings");
        clock.disconnect(who, 1, 5501);
        check(!clock.teamExpired(6700) && clock.teamExpired(6701), "timeout after exactly 60 seconds");
        clock.clear();
        check(!clock.reconnect(who, 6702) && clock.now(6702) == 6702, "restart cannot resume a retired match");
    }
}
