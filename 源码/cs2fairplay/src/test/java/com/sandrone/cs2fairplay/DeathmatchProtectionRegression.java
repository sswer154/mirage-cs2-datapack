package com.sandrone.cs2fairplay;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;

public final class DeathmatchProtectionRegression {
    private static void check(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }

    public static void main(String[] args) throws Exception {
        net.neoforged.fml.loading.LoadingModList.of(List.of(), List.of(), List.of(), new ArrayList<>(), Map.of());
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();

        check("cs2dm_protected".equals(Deathmatch.PROTECTED_TAG), "PROTECTED_TAG must match cross-mod contract");
        check(!Deathmatch.isProtected(null), "null entity is never protected");

        // Protection window timing and wrap-around boundaries
        check(!Deathmatch.protectionActive(0, 0), "default window is inactive");
        check(Deathmatch.protectionActive(120, 0), "active at spawn");
        check(Deathmatch.protectionActive(120, 119), "active 1 tick before expiry");
        check(!Deathmatch.protectionActive(120, 120), "expired at exact deadline");
        check(!Deathmatch.protectionActive(120, 150), "expired after deadline");
        check(Deathmatch.protectionActive(Integer.MIN_VALUE + 5, Integer.MAX_VALUE - 5), "wrap-around active");
        check(!Deathmatch.protectionActive(Integer.MAX_VALUE - 5, Integer.MIN_VALUE + 5), "wrap-around expired");

        // Verify all Deathmatch lifecycle hooks synchronize the cs2dm_protected tag.
        var node = new ClassNode();
        try (var stream = Deathmatch.class.getResourceAsStream("Deathmatch.class")) {
            check(stream != null, "Deathmatch.class must be readable");
            new ClassReader(stream).accept(node, ClassReader.SKIP_FRAMES);
        }
        Set<String> acquire = new HashSet<>(), release = new HashSet<>();
        for (var method : node.methods) {
            for (var op : method.instructions) {
                if (op instanceof MethodInsnNode call) {
                    if ("retainSpawnChunks".equals(call.name)) acquire.add(method.name);
                    if ("releaseSpawnChunks".equals(call.name)) release.add(method.name);
                }
            }
        }
        check(acquire.equals(Set.of("start")) && release.equals(Set.of("finish")),
                "spawn tickets belong to the match, never an individual respawn");
        var spawnMethod = node.methods.stream().filter(m -> m.name.equals("spawn") && m.desc.endsWith("Z)V"))
                .findFirst().orElseThrow();
        int teleport = -1, reset = -1;
        for (int i = 0; i < spawnMethod.instructions.size(); i++) {
            if (spawnMethod.instructions.get(i) instanceof MethodInsnNode call) {
                if (call.name.equals("teleport")) teleport = i;
                if (call.name.equals("resetPosition")) reset = i;
            }
        }
        check(teleport >= 0 && reset > teleport, "connection still compares the first move to the previous spawn");
        var rejoin = node.methods.stream().filter(m -> m.name.equals("respawn")).findFirst().orElseThrow();
        boolean currentEntity = false;
        for (var op : rejoin.instructions) {
            if (op instanceof org.objectweb.asm.tree.FieldInsnNode field && field.name.equals("player")
                    && field.owner.endsWith("/ServerGamePacketListenerImpl")) currentEntity = true;
        }
        check(currentEntity, "zero-delay respawn cannot teleport the old player inside the event");
        var position = node.methods.stream().filter(m -> m.name.equals("respawnPosition")).findFirst().orElseThrow();
        var calls = new HashSet<String>();
        for (var op : position.instructions) if (op instanceof MethodInsnNode call) calls.add(call.name);
        check(calls.containsAll(Set.of("setDimensionTransition", "participant", "isFromEndFight", "finished", "hasChunkAt")),
                "a real death must keep the respawn countdown local to the active arena");
        check(!calls.contains("getChunk") && !calls.contains("spawn") && !calls.contains("setRespawnPosition"),
                "no synchronous loads, early re-entry or bed changes while waiting");
        Set<String> syncedMethods = new HashSet<>();
        for (var method : node.methods) {
            for (var op : method.instructions) {
                if (op instanceof MethodInsnNode call && "syncProtectionTag".equals(call.name)) {
                    syncedMethods.add(method.name);
                }
            }
        }
        for (String required : List.of("spawn", "spawnBot", "recordBotAttack", "botDeath",
                "restore", "cleanupDetachedPlayer", "releaseProtection", "death", "tick", "finish")) {
            check(syncedMethods.contains(required), "Deathmatch." + required + " must call syncProtectionTag");
        }

        System.out.println("DeathmatchProtectionRegression PASSED");
    }
}
