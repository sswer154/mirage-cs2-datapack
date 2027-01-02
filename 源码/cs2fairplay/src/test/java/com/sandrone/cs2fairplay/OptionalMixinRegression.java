package com.sandrone.cs2fairplay;

import java.io.IOException;
import java.util.List;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;

public final class OptionalMixinRegression {
    private static ClassNode read(String name) throws IOException {
        try (var bytes = OptionalMixinRegression.class.getResourceAsStream("/" + name.replace('.', '/') + ".class")) {
            if (bytes == null) throw new AssertionError(name + " unavailable");
            var node = new ClassNode();
            new ClassReader(bytes).accept(node, 0);
            return node;
        }
    }

    private static ClassNode mixin(String name) throws IOException {
        return read("com.sandrone.cs2fairplay.mixin." + name);
    }

    private static void check(boolean expected, ClassNode target, ClassNode hook) {
        var mismatch = OptionalMixinPlugin.mismatch(target, hook);
        if ((mismatch == null) != expected) throw new AssertionError(hook.name + " " + mismatch);
        if (!expected) return;
        int callbacks = 0;
        for (var method : hook.methods) {
            if (method.visibleAnnotations == null) continue;
            for (var annotation : method.visibleAnnotations) {
                var args = annotation.values;
                if (args == null || !args.contains("method")) continue;
                callbacks++;
                int required = args.indexOf("require");
                if (required < 0 || !Integer.valueOf(0).equals(args.get(required + 1)))
                    throw new AssertionError("required optional callback " + method.name);
                var selectors = (List<?>) args.get(args.indexOf("method") + 1);
                if (selectors.stream().anyMatch(selector -> selector.toString().contains("lambda$")))
                    throw new AssertionError("unstable selector " + method.name);
                if (!selectors.contains("*") && target.methods.stream().noneMatch(candidate ->
                        selectors.contains(candidate.name) || selectors.contains(candidate.name + candidate.desc)))
                    throw new AssertionError(hook.name + " missing target " + selectors);
            }
        }
        if (callbacks == 0) throw new AssertionError("no callback " + hook.name);
    }

    public static void main(String[] args) throws Exception {
        var shot = read("com.tacz.guns.client.gameplay.LocalPlayerShoot");
        var flush = mixin("TaCZShotFlushMixin");
        check(true, shot, flush);
        check(false, null, flush);
        shot.fields.removeIf(f -> f.name.equals("player"));
        check(false, shot, flush);
        var stats = mixin("TaCZWeaponStatsMixin");
        var script = read("com.tacz.guns.item.ModernKineticGunScriptAPI");
        check(true, script, stats);
        var copy = new org.objectweb.asm.tree.MethodNode(0, "another", "()Z", null, null);
        for (var method : script.methods) {
            if ((method.access & org.objectweb.asm.Opcodes.ACC_SYNTHETIC) != 0) method.name = "renumbered";
            for (var node : method.instructions) {
                if (node instanceof MethodInsnNode call && call.owner.endsWith("/GunData") && call.name.equals("hasHeatData"))
                    copy.instructions.add(call.clone(null));
            }
        }
        check(true, script, stats);
        script.methods.add(copy);
        check(false, script, stats);
        for (var pair : List.of(
                List.of("client.gameplay.LocalPlayerMelee", "TaCZMeleeCooldownMixin"),
                List.of("client.gameplay.LocalPlayerCrawl", "TaCZProneClientMixin"),
                List.of("client.sound.SoundPlayManager", "SpectatorTaCZSoundMixin"))) {
            check(true, read("com.tacz.guns." + pair.get(0)), mixin(pair.get(1)));
        }
        System.out.println("OptionalMixinRegression passed");
    }
}
