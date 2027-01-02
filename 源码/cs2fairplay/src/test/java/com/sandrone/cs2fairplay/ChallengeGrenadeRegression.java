package com.sandrone.cs2fairplay;

import java.util.UUID;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;

/** Called after the vanilla registry bootstrap in ChallengeInventoryRegression. */
final class ChallengeGrenadeRegression {
    private static void check(boolean result, String description) {
        if (!result) throw new AssertionError(description);
    }

    private static void calls(ClassNode handler, String name, String... expected) {
        var method = handler.methods.stream().filter(m -> m.name.equals(name)).findFirst().orElseThrow();
        int index = 0;
        for (var instruction : method.instructions) {
            if (instruction instanceof MethodInsnNode call && call.name.equals(expected[index])
                    && ++index == expected.length) return;
        }
        throw new AssertionError(name + " missing " + expected[index]);
    }

    static void run() throws Exception {
        // Like ChallengeInventoryRegression, inspect compiled handlers that require a real ServerPlayer.
        var handler = new ClassNode();
        try (var stream = ChallengeMode.class.getResourceAsStream("ChallengeMode.class")) {
            new ClassReader(stream).accept(handler, ClassReader.SKIP_FRAMES);
        }
        calls(handler, "damageAttacker", "getEntity", "getDirectEntity");
        calls(handler, "recordDamage", "damageAttacker", "getNewDamage", "containsKey", "computeIfAbsent", "add",
                "isHighExplosiveDamage", "getSource", "getNewDamage", "hit");
        calls(handler, "protectArena", "damageAttacker", "friendlyFire", "setCanceled");
        calls(handler, "drops", "damageAttacker", "creditKill", "awardBounty", "kill");
        var attacker = UUID.randomUUID();
        check(ChallengeMode.friendlyFire(UUID.randomUUID(), attacker), "teammate protected");
        check(!ChallengeMode.friendlyFire(attacker, attacker), "self damage unchanged");
        check(!ChallengeMode.friendlyFire(attacker, null), "environment is not a teammate");
        var reward = new ChallengeMode.WaveReward(3, 2, 500, false, true);
        var player = new ChallengeMode.PlayerRun("thrower");
        int bounty = 0;
        for (int n = 0; n < 3; ++n) {
            var enemy = UUID.randomUUID();
            reward.spawned(enemy, n == 2);
            if (player.creditKill(enemy, reward)) bounty += reward.bounty();
            check(!reward.defeated(enemy), "no second payout for one victim");
        }
        check(player.kills == 3 && bounty == 40, "two original kills plus an unbountied reinforcement");
    }
}
