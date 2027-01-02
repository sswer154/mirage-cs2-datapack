package com.sandrone.cs2fairplay;

import com.mojang.logging.LogUtils;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

public final class InputAuditClient {
    private record Request(Path file, int tick) {}
    private record Closed(CompletableFuture<Void> drained, int tick) {}
    private static final ArrayDeque<UUID> QUEUE = new ArrayDeque<>();
    private static final Map<UUID, Request> AUTHORIZED = new HashMap<>();
    private static final Map<UUID, Closed> WRITES = new HashMap<>();
    private static final ClientEvidence EVIDENCE = new ClientEvidence();
    private static AuditJournal journal;
    private static AuditWire.Clock clock;
    private static int localTick;
    private static int nextUpload;
    private static int syncTick;
    private static int selected = -1;
    private static Upload sending;

    private static final class Upload {
        final UUID match;
        final byte[] data;
        int offset;

        Upload(UUID match, byte[] data) {
            this.match = match;
            this.data = data;
        }
    }

    private InputAuditClient() {}

    static void evidenceSession(AuditWire.EvidenceSession event) {
        if (!AuditWire.validName(event.name())) return;
        String playerId = AuditCompare.filePlayerId(Minecraft.getInstance().getUser().getName());
        Path file = auditDirectory().resolve(event.name() + "-" + playerId + "-" + event.match() + ".client-evidence.tsv");
        EVIDENCE.sync(event, file, localTick);
    }

    static void evidenceEnd(AuditWire.EvidenceEnd event) {
        EVIDENCE.end(event);
    }

    static void clock(AuditWire.Clock next) {
        if (!AuditWire.validName(next.name())) return;
        if (!next.upload()) {
            closeRecording();
        } else if (journal == null || clock == null || !clock.match().equals(next.match())) {
            closeRecording();
            try {
                Path file = path(next.match(), next.name());
                Path legacy = auditDirectory().resolve(next.name() + "-" + next.match() + ".client.tsv");
                if (!Files.exists(file) && Files.isRegularFile(legacy)) Files.move(legacy, file);
                journal = new AuditJournal(file);
                journal.write(next.tick(), next.round(), "session", "enter");
            } catch (IOException e) {
                LogUtils.getLogger().warn("Could not open local CS2 input audit", e);
            }
            selected = -1;
        }
        clock = next;
        syncTick = localTick;
    }

    static void finish(AuditWire.Finish event) {
        if (!AuditWire.validName(event.name())) return;
        if (clock != null && clock.match().equals(event.match())) closeRecording();
        Path file = path(event.match(), event.name());
        if (!Files.isRegularFile(file)) {
            file = auditDirectory().resolve(event.name() + "-" + event.match() + ".client.tsv");
        }
        if (event.upload() && Files.isRegularFile(file)
                && AUTHORIZED.putIfAbsent(event.match(), new Request(file, localTick)) == null) {
            if (sending == null && QUEUE.isEmpty()) {
                var id = Minecraft.getInstance().getUser().getProfileId();
                nextUpload = localTick + 20 + Math.floorMod(id.hashCode(), 61);
            }
            QUEUE.addLast(event.match());
        }
    }

    static void ack(AuditWire.Ack event) {
        var request = AUTHORIZED.remove(event.match());
        if (request == null) return;
        QUEUE.remove(event.match());
        if (sending != null && sending.match.equals(event.match())) sending = null;
        try {
            Files.deleteIfExists(request.file());
        } catch (IOException e) {
            LogUtils.getLogger().warn("Could not remove acknowledged local CS2 input audit", e);
        }
    }

    private static Path path(UUID id, String name) {
        String playerId = AuditCompare.filePlayerId(Minecraft.getInstance().getUser().getName());
        return auditDirectory().resolve(name + "-" + playerId + "-" + id + ".client.tsv");
    }

    private static Path auditDirectory() {
        return FMLPaths.GAMEDIR.get().resolve("cs2fairplay-audit");
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        localTick++;
        if (localTick % 200 == 0) {
            // An unacknowledged or failed upload retains its local file, but need not keep
            // paths and exception traces in memory after the server's receipt window.
            AUTHORIZED.values().removeIf(request -> localTick - request.tick() >= AuditArchive.WINDOW);
            QUEUE.removeIf(id -> !AUTHORIZED.containsKey(id));
            if (sending != null && !AUTHORIZED.containsKey(sending.match)) sending = null;
            WRITES.entrySet().removeIf(e -> e.getValue().drained().isDone()
                    && (!e.getValue().drained().isCompletedExceptionally()
                    || localTick - e.getValue().tick() >= AuditArchive.WINDOW && !AUTHORIZED.containsKey(e.getKey())));
        }
        var mc = Minecraft.getInstance();
        if (inGame(mc)) {
            if (journal != null && localTick % 5 == 0) recordLegacy("move", InputAuditServer.sample(mc.player));
            int slot = mc.player.getInventory().selected;
            if (selected != slot) {
                selected = slot;
                record("slot", Integer.toString(slot));
            }
        }
        EVIDENCE.tick(mc, localTick);
        if (journal != null && localTick % 40 == 0) journal.flush();
        if (mc.getConnection() != null) sendNext();
    }

    private static void sendNext() {
        if (localTick - nextUpload < 0) return;
        if (sending == null && !QUEUE.isEmpty()) {
            var write = WRITES.get(QUEUE.getFirst());
            if (write != null && !write.drained().isDone()) return;
            if (write != null && write.drained().isCompletedExceptionally()) {
                AUTHORIZED.remove(QUEUE.removeFirst());
                return;
            }
            UUID id = QUEUE.removeFirst();
            try {
                var request = AUTHORIZED.get(id);
                if (request == null) return;
                Path path = request.file();
                if (Files.size(path) <= AuditWire.MAX_FILE) sending = new Upload(id, Files.readAllBytes(path));
            } catch (IOException e) {
                LogUtils.getLogger().warn("Could not read local CS2 input audit", e);
            }
        }
        if (sending == null) return;
        int end = Math.min(sending.offset + 4096, sending.data.length);
        if (end != sending.offset) {
            PacketDistributor.sendToServer(new AuditWire.Part(sending.match, sending.offset, sending.data.length,
                    Arrays.copyOfRange(sending.data, sending.offset, end)));
        }
        nextUpload = localTick + 4;
        sending.offset = end;
        if (end == sending.data.length) sending = null;
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST, receiveCanceled = true)
    public static void keyboard(InputEvent.Key event) {
        var mc = Minecraft.getInstance();
        if (!inGame(mc) || (event.getAction() != GLFW.GLFW_PRESS && event.getAction() != GLFW.GLFW_RELEASE)) return;
        var options = mc.options;
        KeyMapping[] bindings = {options.keyUp, options.keyDown, options.keyLeft, options.keyRight,
                options.keyJump, options.keyShift, options.keySprint, options.keyAttack, options.keyUse};
        String[] actions = {"forward", "back", "left", "right", "jump", "sneak", "sprint", "attack", "use"};
        for (int i = 0; i < bindings.length; i++) {
            if (bindings[i].matches(event.getKey(), event.getScanCode())) {
                record("input", actions[i] + ":" + (event.getAction() == GLFW.GLFW_PRESS ? "down" : "up"));
            }
        }
        String edge = event.getAction() == GLFW.GLFW_PRESS ? ":down" : ":up";
        if (TaCZKeyBindings.RELOAD != null && TaCZKeyBindings.RELOAD.matches(event.getKey(), event.getScanCode())) record("input", "tacz_reload" + edge);
        if (TaCZKeyBindings.FIRE != null && TaCZKeyBindings.FIRE.matches(event.getKey(), event.getScanCode())) record("input", "tacz_fire" + edge);
    }

    @SubscribeEvent
    public static void mouse(InputEvent.MouseButton.Post event) {
        mouse(event.getButton(), event.getAction(), false);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST, receiveCanceled = true)
    public static void mouseEarly(InputEvent.MouseButton.Pre event) {
        mouse(event.getButton(), event.getAction(), true);
    }

    private static void mouse(int button, int action, boolean evidence) {
        var mc = Minecraft.getInstance();
        if (!inGame(mc) || (action != GLFW.GLFW_PRESS && action != GLFW.GLFW_RELEASE)) return;
        String edge = action == GLFW.GLFW_PRESS ? ":down" : ":up";
        if (mc.options.keyAttack.matchesMouse(button)) mouseRecord(evidence, "attack" + edge);
        if (mc.options.keyUse.matchesMouse(button)) mouseRecord(evidence, "use" + edge);
        if (TaCZKeyBindings.RELOAD != null && TaCZKeyBindings.RELOAD.matchesMouse(button)) mouseRecord(evidence, "tacz_reload" + edge);
        if (TaCZKeyBindings.FIRE != null && TaCZKeyBindings.FIRE.matchesMouse(button)) mouseRecord(evidence, "tacz_fire" + edge);
    }

    private static void mouseRecord(boolean evidence, String data) {
        if (evidence) EVIDENCE.record(localTick, "input", data);
        else recordLegacy("input", data);
    }

    private static boolean inGame(Minecraft mc) {
        return (journal != null || EVIDENCE.active()) && mc.isWindowActive() && mc.screen == null
                && mc.player != null && !mc.player.isSpectator() && mc.player.isAlive();
    }

    static void weapon(net.minecraft.world.entity.LivingEntity actor, String kind) {
        Minecraft mc = Minecraft.getInstance();
        if (actor instanceof LocalPlayer && actor == mc.player && inGame(mc)) record(kind, "1");
    }

    private static void record(String kind, String data) {
        EVIDENCE.record(localTick, kind, data);
        recordLegacy(kind, data);
    }

    private static void recordLegacy(String kind, String data) {
        if (journal != null) journal.write(clock.tick() + localTick - syncTick, clock.round(), kind, data);
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        EVIDENCE.close();
        closeRecording();
        QUEUE.clear();
        AUTHORIZED.clear();
        sending = null;
    }

    private static void closeRecording() {
        if (journal != null) {
            // A reconnect can append to the same file before its original writer has closed.
            WRITES.merge(clock.match(), new Closed(journal.drained(), localTick), (previous, current) ->
                    new Closed(CompletableFuture.allOf(previous.drained(), current.drained()), current.tick()));
            journal.close();
        }
        journal = null;
        clock = null;
    }
}
