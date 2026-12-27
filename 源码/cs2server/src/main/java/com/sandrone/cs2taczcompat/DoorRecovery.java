package com.sandrone.cs2taczcompat;

import com.mojang.brigadier.arguments.StringArgumentType;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.commands.Commands;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/** One overworld door registry. Broken doors stay down until a match boundary. */
public final class DoorRecovery {
    private static final ResourceLocation JOURNAL = ResourceLocation.fromNamespaceAndPath("cs2", "door_recovery");
    private static final Set<String> broken = new HashSet<>();
    private static final Set<String> pending = new HashSet<>();
    private static String playing = "";
    private static boolean dm;

    private DoorRecovery() {}

    public static void commands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("cs2cover").requires(s -> s.hasPermission(2))
                .then(Commands.literal("finish").executes(ctx -> {
                    finish(ctx.getSource().getServer());
                    return 1;
                }))
                .then(Commands.literal("reset")
                        .executes(ctx -> reset(ctx.getSource().getServer(), null))
                        .then(Commands.argument("map", StringArgumentType.word()).executes(ctx ->
                                reset(ctx.getSource().getServer(), StringArgumentType.getString(ctx, "map"))))));
    }

    private static String key(String map, ArenaDoor door) {
        return map + "/" + door.x() + "/" + door.y() + "/" + door.z();
    }

    private static void persist(MinecraftServer server) {
        var root = new CompoundTag();
        for (var id : broken) root.putBoolean(id, true);
        server.getCommandStorage().set(JOURNAL, root);
    }

    public static void start(MinecraftServer server) {
        playing = "";
        broken.clear();
        pending.clear();
        broken.addAll(server.getCommandStorage().get(JOURNAL).getAllKeys());
        pending.addAll(broken);
        restorePending(server);
    }

    public static void finish(MinecraftServer server) {
        String old = playing;
        playing = "";
        if (!old.isEmpty()) queue(old);
        pending.addAll(broken);
        restorePending(server);
    }

    private static int reset(MinecraftServer server, String expected) {
        var map = Arena.activeMap(server);
        if (expected != null && !map.equals(expected)) return 0;
        if (!playing.isEmpty() && !playing.equals(map)) finish(server);
        queue(map);
        restorePending(server);
        return 1;
    }

    public static void tick(MinecraftServer server) {
        int phase = Arena.phase(server);
        boolean deathmatch = phase == 8;
        boolean match = deathmatch || (phase >= 1 && phase <= 6 && Arena.score(server, "#solo", "cs2_counts") == 0);
        String next = match ? Arena.activeMap(server) : "";
        if (!playing.equals(next) || (match && dm != deathmatch)) {
            if (!playing.isEmpty()) finish(server);
            playing = next;
            dm = deathmatch;
            if (deathmatch) reset(server, next);
        }
        if (!pending.isEmpty() && server.getTickCount() % 10 == 0) restorePending(server);
    }

    private static void queue(String map) {
        for (var door : CoverRules.current().doors().getOrDefault(map, List.of())) pending.add(key(map, door));
    }

    private static void restorePending(MinecraftServer server) {
        if (pending.isEmpty()) return;
        int before = broken.size();
        for (var registry : CoverRules.current().doors().entrySet()) {
            for (var door : registry.getValue()) {
                String id = key(registry.getKey(), door);
                if (pending.contains(id) && door.restore(server.overworld())) {
                    pending.remove(id);
                    broken.remove(id);
                }
            }
        }
        if (broken.size() != before) persist(server);
    }

    public static Arena arm(ServerLevel level, LivingEntity thrower, String effect, boolean raid) {
        if (raid || !"he".equals(effect)) return null;
        var arena = Arena.capture(level, thrower);
        return arena != null && CoverRules.current().doorsFor(arena.map()) ? arena : null;
    }

    public static void blast(ServerLevel level, Vec3 center, Arena armed) {
        if (armed == null || level != level.getServer().overworld() || !CoverRules.current().doorsFor(armed.map())) return;
        var server = level.getServer();
        tick(server);
        if (!armed.map().equals(playing) || dm != armed.deathmatch()
                || !Arena.live(Arena.phase(server), Arena.score(server, "#solo", "cs2_counts"),
                                Arena.score(server, "#paused", "cs2_counts"))
                || (!dm && armed.round() != Arena.score(server, "#round", "cs2_round"))) return;

        // Test both leaves before removing either. One must not expose the other during the same blast.
        var victims = CoverRules.current().doors().getOrDefault(playing, List.of()).stream()
                .filter(door -> armed.contains(level, door.lower()) && door.exposed(level, center)).toList();
        boolean changed = false;
        for (var door : victims) {
            if (!door.destroy(level)) continue;
            var id = key(playing, door);
            pending.remove(id);
            broken.add(id);
            changed = true;
        }
        if (changed) persist(server);
    }
}
