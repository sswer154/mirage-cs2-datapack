package com.sandrone.cs2fairplay;

import com.tacz.guns.api.GunProperties;
import com.tacz.guns.api.modifier.CacheValue;
import com.tacz.guns.resource.modifier.AttachmentCacheProperty;
import com.tacz.guns.resource.pojo.data.gun.ExtraDamage.DistanceDamagePair;
import com.tacz.guns.resource.pojo.data.gun.MoveSpeed;
import io.netty.buffer.Unpooled;
import java.io.IOException;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

/** Offline checks against the local TaCZ jar. The live client/server Mixin smoke test remains separate. */
final class ChallengeGunRegression {
    private static void check(boolean result, String name) {
        if (!result) throw new AssertionError(name);
    }

    static void run() throws Exception {
        var zero = ChallengeGunRules.NONE;
        check(new ChallengeGunRules(-1, 4, 99, -2).equals(zero), "bad ranks ignored");
        check(zero.rpm(1800) == 1800 && zero.rateLimit(1200) == 1200 && zero.interval(30) == 30
                && zero.burstSeconds(.4) == .4 && zero.burstInterval(64) == 64
                && zero.serverCooldown(0, 32, false) == 0 && zero.serverCooldown(195, 200, true) == 195,
                "no change to non-challenge timings");
        var buffer = Unpooled.buffer(1);
        try {
            for (int i = 0; i < 256; i++) {
                var rules = new ChallengeGunRules(i & 3, i >> 2 & 3, i >> 4 & 3, i >> 6);
                ChallengeGuns.Update.CODEC.encode(buffer.clear(), new ChallengeGuns.Update(rules));
                check(buffer.readableBytes() == 1 && buffer.getUnsignedByte(0) == i, "one-byte snapshot");
                var received = ChallengeGuns.Update.CODEC.decode(buffer).rules();
                check(received.equals(rules) && !buffer.isReadable(), "owner snapshot round-trip");
                var ranks = new int[]{rules.damage(), rules.piercing(), rules.rate(), rules.reload()};
                int count = 0, sum = 0;
                for (int rank : ranks) {
                    if (rank > 0) count++;
                    sum += rank;
                }
                check(received.fireTier() == (count == 4 || sum >= 6 ? 2 : count >= 2 ? 1 : 0),
                        "synchronized synergy threshold");
                check(received.damage(100) == 100 + new int[]{0, 10, 18, 26}[ranks[0]]
                        + (count == 4 || sum >= 6 ? 8 : 0), "round-trip damage");
                check(received.reloadClock(1000) == 1000 + new int[]{0, 180, 320, 450}[ranks[3]]
                        + (count >= 2 ? 80 : 0), "round-trip reload");
                check(received.pierceBonus() == new int[]{0, 12, 22, 32}[ranks[1]]
                        + (count >= 2 ? 5 : 0), "round-trip piercing");
            }
        } finally {
            buffer.release();
        }
        for (int rank = 0; rank <= 3; rank++) {
            var levels = new ChallengeGunRules(rank, rank, rank, rank);
            int clock = new int[]{1000, 1260, 1400, 1530}[rank];
            check(levels.reloadClock(0) == 0 && levels.reloadClock(-1) == -1 && levels.reloadClock(1000) == clock,
                    "elapsed reload clock");
            check(levels.rpm(1000) == new int[]{1000, 1080, 1150, 1220}[rank], "cache rate");
            check(levels.damage(100) == new int[]{100, 118, 126, 134}[rank], "damage ranks");
            check(Math.abs(levels.armorIgnore(.1f) - new float[]{.1f,.27f,.37f,.47f}[rank]) < .00001f,
                    "armor ignore is additive");
            long group = new long[]{400, 370, 348, 328}[rank];
            check((long) (levels.burstSeconds(.4) * 1000) == group, "burst group prediction");
            check(levels.burstInterval(64) == new long[]{64, 59, 56, 52}[rank], "burst step prediction");
            check(levels.serverCooldown(195, 200, true) == group - 205
                    && levels.serverCooldown(195, 200, false) == 195, "group check on server, no double scaling");
            check(levels.serverCooldown(-1, 0, false) == -1, "unknown item remains unknown");
        }
        var max = new ChallengeGunRules(3, 3, 3, 3);
        check(max.armorIgnore(.8f) == 1 && max.rpm(1400) == 1600 && max.rateLimit(1200) == 1600
                && max.interval(60000 / 1600) == 38 && max.burstInterval(43) == 38,
                "challenge caps including integer millisecond truncation");
        check(max.serverCooldown(0, 37, false) == 1 && max.serverCooldown(0, 38, false) == 0,
                "server tolerance never exceeds the cap");
        var original = new LinkedList<>(List.of(new DistanceDamagePair(0, 20), new DistanceDamagePair(100, 10)));
        var first = cache(original);
        var second = cache(original);
        var restore = ChallengeGunTaCZ.apply(first, max);
        ChallengeGunTaCZ.apply(second, zero);
        var changed = first.getCache(GunProperties.DAMAGE);
        check(changed != original && changed.getFirst() != original.getFirst()
                && changed.getLast().getDistance() == 100 && changed.getFirst().getDamage() == 26.8f
                && changed.getLast().getDamage() == 13.4f, "new copy at each distance");
        check(first.getCache(GunProperties.ARMOR_IGNORE) == 1 && first.getCache(GunProperties.ROUNDS_PER_MINUTE) == 1600,
                "real TaCZ property types");
        check(second.getCache(GunProperties.DAMAGE) == original && original.getFirst().getDamage() == 20
                && second.getCache(GunProperties.ROUNDS_PER_MINUTE) == 1400
                && second.getCache(GunProperties.ARMOR_IGNORE) == .8f, "other player and pack baseline unaffected");
        restore.run();
        check(first.getCache(GunProperties.DAMAGE) == original
                && first.getCache(GunProperties.ROUNDS_PER_MINUTE) == 1400
                && first.getCache(GunProperties.ARMOR_IGNORE) == .8f,
                "clearing with an empty hand still restores the last live cache");
        var partial = cache(original);
        var undo = ChallengeGunTaCZ.apply(partial, new ChallengeGunRules(0, 0, 3, 3));
        check(partial.getCache(GunProperties.DAMAGE).getFirst().getDamage() == 21.6f
                && Math.abs(partial.getCache(GunProperties.ARMOR_IGNORE) - .85f) < .00001f,
                "a two-card six-rank bonus applies even without individual damage or piercing");
        undo.run();
        check(partial.getCache(GunProperties.DAMAGE) == original
                && partial.getCache(GunProperties.ARMOR_IGNORE) == .8f, "synergy-only cache cleanup");
        var refreshed = cache(original);
        ChallengeGunTaCZ.apply(refreshed, max);
        check(refreshed.getCache(GunProperties.DAMAGE).getFirst().getDamage() == 26.8f,
                "rebuilding a cache never stacks upgrades");
        var mobility = cache(original);
        var origSpeed = mobility.getCache(GunProperties.MOVE_SPEED);
        var undoMove = ChallengeGunTaCZ.apply(mobility,
                ChallengeGunRules.fromModifier(new PveGunModifier(0, 0, 0, 0, false, 30)));
        var updatedSpeed = mobility.getCache(GunProperties.MOVE_SPEED);
        check(updatedSpeed != origSpeed && updatedSpeed.getBaseMultiplier() == 0f
                && Math.abs(updatedSpeed.getAimMultiplier() - (-0.2f)) < 1e-4f
                && Math.abs(updatedSpeed.getReloadMultiplier() - 0.30f) < 1e-4f,
                "reload move speed +30% replaces negative reload penalty");
        undoMove.run();
        check(mobility.getCache(GunProperties.MOVE_SPEED) == origSpeed,
                "clearing restores original MoveSpeed instance");
        for (int bonus : new int[]{10, 30}) {
            var external = ChallengeGunRules.fromModifier(new PveGunModifier(0, 0, bonus, 0, false, 30));
            var test = cache(original);
            test.setCache(GunProperties.ROUNDS_PER_MINUTE, 600);
            // An absent MOVE_SPEED entry must not break other modifiers or their undo callback.
            slots(test).remove(GunProperties.MOVE_SPEED.name());
            var reset = ChallengeGunTaCZ.apply(test, external);
            check(external.rate() == 0 && test.getCache(GunProperties.ROUNDS_PER_MINUTE) == 600 + bonus * 6,
                    "external-only upgrades and frenzy change actual RPM");
            reset.run();
            check(test.getCache(GunProperties.ROUNDS_PER_MINUTE) == 600
                    && !slots(test).containsKey(GunProperties.MOVE_SPEED.name()), "optional speed and RPM reset");
        }
        var nullSpeed = cache(original);
        slots(nullSpeed).put(GunProperties.MOVE_SPEED.name(), new CacheValue<MoveSpeed>(null));
        ChallengeGunTaCZ.apply(nullSpeed, ChallengeGunRules.fromModifier(
                new PveGunModifier(0, 0, 0, 0, false, 30))).run();
        check(nullSpeed.getCache(GunProperties.MOVE_SPEED) == null, "explicit null move_speed preserved");
        injectionSites();
    }

    /** No live launch or pack registry. Seed the typed property slots normally filled by TaCZ eval(). */
    @SuppressWarnings("unchecked")
    private static Map<String, CacheValue<?>> slots(AttachmentCacheProperty result) throws Exception {
        var slots = AttachmentCacheProperty.class.getDeclaredField("cacheValues");
        slots.setAccessible(true);
        return (Map<String, CacheValue<?>>) slots.get(result);
    }

    private static AttachmentCacheProperty cache(LinkedList<DistanceDamagePair> original) throws Exception {
        var result = new AttachmentCacheProperty();
        var values = slots(result);
        values.put(GunProperties.DAMAGE.name(), new CacheValue<>(original));
        values.put(GunProperties.ARMOR_IGNORE.name(), new CacheValue<>(.8f));
        values.put(GunProperties.ROUNDS_PER_MINUTE.name(), new CacheValue<>(1400));
        values.put(GunProperties.MOVE_SPEED.name(), new CacheValue<>(new MoveSpeed(0f, -0.2f, -0.25f)));
        return result;
    }

    private static void injectionSites() throws IOException {
        String script = "item/ModernKineticGunScriptAPI";
        String client = "client/gameplay/LocalPlayerShoot";
        String data = "resource/pojo/data/gun/GunData";
        check(method(script, "getReloadTime").desc.equals("()J"), "reload clock target");
        calls(method("item/ModernKineticGunItem", "defaultTickReload"), "getReloadTime", "()J", 1);
        calls(method(script, "shootOnce"), "getBurstShootInterval", "()J", 1);
        calls(method(script, "getShootInterval"), "getMinInterval", "()D", 1);
        calls(method(client, "doShoot"), "getBurstShootInterval", "()J", 1);
        calls(method(client, "getCoolDown"), "getMinInterval", "()D", 1);
        calls(method("client/gameplay/LocalPlayerDraw", "draw"), "postChangeEvent",
                "(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/item/ItemStack;)V", 1);
        calls(method("entity/shooter/LivingEntityDrawGun", "draw"), "postChangeEvent",
                "(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/item/ItemStack;)V", 1);
        var cooldown = method("entity/shooter/LivingEntityShoot", "getShootCoolDown(J)J");
        calls(cooldown, "longValue", "()J", 2);
        check(cooldown.localVariables.stream().anyMatch(local -> local.desc.equals("J") && local.index == 8)
                && cooldown.localVariables.stream().anyMatch(local -> local.desc.endsWith("/FireMode;")),
                "server cooldown locals");
        check(method("util/AttachmentDataUtils",
                "getAmmoCountWithAttachment(Lnet/minecraft/world/item/ItemStack;Lcom/tacz/guns/resource/pojo/data/gun/GunData;)I") != null,
                "AttachmentDataUtils.getAmmoCountWithAttachment target");
        int found = 0;
        for (var insn : method(data, "getShootInterval").instructions) {
            if (insn instanceof IntInsnNode value && value.operand == 1200) found++;
        }
        check(found == 1, "1.1.8 clamp target");
    }

    private static void calls(MethodNode method, String name, String desc, int expected) {
        int count = 0;
        for (var insn : method.instructions) {
            if (insn instanceof MethodInsnNode call && name.equals(call.name) && desc.equals(call.desc)) count++;
        }
        check(count == expected, method.name + " calls " + name + desc);
    }

    private static MethodNode method(String type, String target) throws IOException {
        try (var stream = ChallengeGunRegression.class.getResourceAsStream("/com/tacz/guns/" + type + ".class")) {
            if (stream == null) throw new AssertionError("missing TaCZ class " + type);
            var node = new ClassNode();
            new ClassReader(stream).accept(node, ClassReader.SKIP_FRAMES);
            return node.methods.stream().filter(m -> target.equals(m.name) || target.equals(m.name + m.desc))
                    .findFirst().orElseThrow(() -> new AssertionError(type + "." + target));
        }
    }
}
