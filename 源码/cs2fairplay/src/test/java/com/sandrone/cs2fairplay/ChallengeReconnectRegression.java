package com.sandrone.cs2fairplay;

import com.sandrone.cs2fairplay.ChallengePerks.Perk;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;

final class ChallengeReconnectRegression {
    private static void check(boolean valid, String reason) {
        if (!valid) throw new AssertionError(reason);
    }

    static void verify() {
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

        for (var perk : new Perk[]{Perk.LIFE, Perk.SHIELD, Perk.LAST, Perk.OPENING, Perk.MEDKIT,
                Perk.BARRIER, Perk.FREEZE}) state.upgrade(perk);
        state.resetWave(100, true);
        check(state.shield == 6 && state.last == 1 && state.medkit && state.barrier && state.freeze
                && state.protectedUntil == 200, "full wave grant");
        state.shield += 4;
        state.medkit = false;
        state.downs = 1;
        state.disconnect(22);
        check(state.rejoinHealth(20, 20, 24) == 22 && state.shield == 10 && state.last == 1
                && !state.medkit && state.barrier && state.freeze && state.downs == 1,
                "same wave retains remaining charges only");
        state.disconnect(22);
        state.resetWave(1000, false);
        check(state.shield == 0 && state.last == 0 && !state.medkit && !state.barrier && !state.freeze
                && state.downs == 0 && state.protectedUntil == 1060 && state.revives == 1,
                "late arrival clears old wave grants without losing run perks");
        check(state.rejoinHealth(20, 20, 24) == 20, "discard old wave health");
    }
}
