package com.sandrone.cs2fairplay;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.WeakHashMap;
import java.util.Map;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.network.PacketDistributor;

public final class RoundBloodDecals {
    private static final String CMAGIC = "com.pltaube.cmagic.";
    private static final ResourceLocation MAP_STORAGE = ResourceLocation.fromNamespaceAndPath("cs2", "map");
    private static final Map<Face, Mark> ROUND = new HashMap<>();
    private static final Map<Face, Mark> PENDING = new HashMap<>();
    private static final Map<MinecraftServer, LinkedHashMap<Face, Mark>> DEATHMATCH = new WeakHashMap<>();
    private static final Map<MinecraftServer, Map<Bucket, LinkedHashMap<Face, Mark>>> PVE = new WeakHashMap<>();
    private static final Map<MinecraftServer, java.util.EnumSet<Bucket>> ACTIVE_PVE = new WeakHashMap<>();
    private static final int FACES_PER_TICK = 16;

    enum Bucket {
        ROUND, DEATHMATCH, CHALLENGE, RAID, RAINPORT, HUNT;

        boolean timed() {
            return this != ROUND;
        }

        boolean pve() {
            return this == CHALLENGE || this == RAID || this == RAINPORT || this == HUNT;
        }
    }

    private RoundBloodDecals() {}

    static Bucket classify(boolean spectator, boolean deathmatch, int phase, boolean formalBomb,
                           boolean bombDimension, boolean raidMember, boolean rainportMember) {
        return classify(spectator, deathmatch, phase, formalBomb, bombDimension, raidMember, rainportMember, false);
    }

    static Bucket classify(boolean spectator, boolean deathmatch, int phase, boolean formalBomb,
                           boolean bombDimension, boolean raidMember, boolean rainportMember, boolean huntMember) {
        if (spectator) return null;
        if (deathmatch) return Bucket.DEATHMATCH;
        if (phase == 9) return Bucket.CHALLENGE;
        if (raidMember) return Bucket.RAID;
        if (rainportMember) return Bucket.RAINPORT;
        if (huntMember) return Bucket.HUNT;
        if ((phase == 3 || phase == 4) && formalBomb && bombDimension) return Bucket.ROUND;
        return null;
    }

    public static Mark before(ServerPlayer player) {
        var server = player.getServer();
        int phase = MatchFairPlay.state(server, "#state", "cs2_state");
        // 只按阶段与维度过滤：观众、解说与非参赛玩家在场上受伤留下的血迹同样要清掉。
        boolean deathmatch = Deathmatch.usesMapDimension(player.serverLevel());
        boolean formalBomb = !deathmatch && (phase == 3 || phase == 4) && MatchFairPlay.formal(server);
        boolean bombDimension = formalBomb && onMapDimension(player);
        Bucket bucket = classify(player.isSpectator(), deathmatch, phase, formalBomb, bombDimension,
                player.getTags().contains("cs2_icebreaker"),
                player.getPersistentData().contains("cs2scorchwing:entry_inventory"),
                player.getTags().contains("cs2_hunt_member")
                        || player.getPersistentData().contains("cs2hunt:entry_inventory"));
        if (bucket == null) return null;
        if (Access.INSTANCE == null) return null;
        var face = new Face(player.serverLevel(), player.getOnPos().immutable());
        try {
            return new Mark(face, Access.INSTANCE.pixels(face), null,
                    server.getTickCount(), bucket, false);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            Access.warn(e);
            return null;
        }
    }

    private static boolean onMapDimension(ServerPlayer player) {
        var map = player.getServer().getCommandStorage().get(MAP_STORAGE);
        var active = map.getCompound("points").getCompound(map.getString("active"));
        var lobbyPoints = map.getCompound("lobby_points");
        String tDimension = spawnDimension(lobbyPoints, active, "spawn_t");
        String ctDimension = spawnDimension(lobbyPoints, active, "spawn_ct");
        String dimension = player.serverLevel().dimension().location().toString();
        return dimension.equals(tDimension) || dimension.equals(ctDimension)
                || (tDimension.isEmpty() && ctDimension.isEmpty());
    }

    private static String spawnDimension(CompoundTag lobbyPoints, CompoundTag active, String point) {
        String override = lobbyPoints.getCompound(point).getString("dimension");
        return override.isEmpty() ? active.getCompound(point).getString("dimension") : override;
    }

    public static void after(Mark before) {
        if (before == null) return;
        try {
            byte[] applied = Access.INSTANCE.pixels(before.face);
            if (applied == null || Arrays.equals(applied, before.original)) return;
            var level = before.face.level();
            if (level == null) return;
            var server = level.getServer();
            var marks = before.bucket == Bucket.DEATHMATCH
                    ? DEATHMATCH.computeIfAbsent(server, s -> new LinkedHashMap<>())
                    : before.bucket.pve()
                        ? PVE.computeIfAbsent(server, s -> new java.util.EnumMap<>(Bucket.class))
                                .computeIfAbsent(before.bucket, b -> new LinkedHashMap<>())
                        : ROUND;
            var previous = marks.get(before.face);
            byte[] original = previous == null ? before.original : originalForNextMark(previous, before.original);
            // A busy spawn should still clear: repeated hits do not postpone the first stain's deadline.
            boolean timed = before.bucket.timed();
            int recordedAt = previous != null && timed ? previous.recordedAt : before.recordedAt;
            boolean finished = previous != null && previous.finished;
            marks.put(before.face, new Mark(before.face, original, applied, recordedAt, before.bucket, finished));
            Cs2FairPlay.debug("cMagic blood marked at {} (bucket={})", before.face.pos, before.bucket);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            Access.warn(e);
        }
    }

    private static byte[] originalForNextMark(Mark previous, byte[] before) {
        if (Arrays.equals(previous.applied, before)) return previous.original;
        if (before == null) return before;
        // Keep any edits made to the face between hits while carrying the prior blood baseline forward.
        return restorePixels(before, previous.applied, previous.original);
    }

    static void clean(MinecraftServer server) {
        if (Access.INSTANCE == null) return;
        boundary(server, "ROUND", server.getPlayerList().getPlayers().stream()
                .filter(MatchFairPlay::participant).toList());
    }

    /** Also called by the optional raid and campaign modules, on the server thread. */
    public static void boundary(MinecraftServer server, String mode, java.util.Collection<ServerPlayer> players) {
        if (Access.INSTANCE == null) return;
        Bucket bucket = Bucket.valueOf(mode);
        Map<Face, Mark> marks;
        if (bucket == Bucket.ROUND) marks = ROUND;
        else if (bucket == Bucket.DEATHMATCH) marks = DEATHMATCH.remove(server);
        else {
            var groups = PVE.get(server);
            marks = groups == null ? null : groups.remove(bucket);
        }
        var scan = new Scan();
        if (marks != null) {
            marks.entrySet().removeIf(entry -> {
                Face face = entry.getKey();
                var level = face.level();
                if (level == null) return true;
                if (level.getServer() != server) return false;
                restoreWhenLoaded(entry.getValue());
                scan.add(level, new ChunkPos(face.pos), 0);
                return true;
            });
        }
        for (var player : players) {
            if (player != null && player.getServer() == server && !player.hasDisconnected())
                scan.add(player.serverLevel(), player.chunkPosition(), 6);
        }
        scan.run();
    }

    static int nearby(ServerLevel level, BlockPos pos) {
        var scan = new Scan();
        scan.add(level, new ChunkPos(pos), 6);
        return scan.run();
    }

    private static final class Scan {
        private final Map<ServerLevel, java.util.Set<ChunkPos>> areas = new HashMap<>();

        void add(ServerLevel level, ChunkPos center, int radius) {
            if (Access.INSTANCE == null) return;
            var positions = areas.computeIfAbsent(level, k -> new java.util.HashSet<>());
            for (int dx = -radius; dx <= radius; dx++)
                for (int dz = -radius; dz <= radius; dz++)
                    if (dx * dx + dz * dz <= radius * radius)
                        positions.add(new ChunkPos(center.x + dx, center.z + dz));
        }

        int run() {
            int removed = 0;
            if (areas.isEmpty()) return 0;
            Access access = Access.INSTANCE;
            try {
                // Resolve the current texture set after resource reloads, without linking cMagic.
                var manager = Class.forName(CMAGIC + "data.render.decal.StaticDecalManager");
                var types = Class.forName(manager.getName() + "$BloodTextures");
                var id = types.getMethod("getId");
                var image = manager.getMethod("getStaticImageBytes", ResourceLocation.class);
                var samples = new java.util.ArrayList<byte[]>();
                for (Object type : types.getEnumConstants()) {
                    var bytes = (byte[]) image.invoke(null, id.invoke(type));
                    if (bytes != null) samples.add(bytes);
                }
                var pos = access.face.getDeclaringClass().getMethod("pos");
                var side = access.face.getDeclaringClass().getMethod("face");
                for (var area : areas.entrySet()) {
                    var level = area.getKey();
                    for (var chunkPos : area.getValue()) {
                        var chunk = level.getChunkSource().getChunkNow(chunkPos.x, chunkPos.z);
                        var holder = access.holder(chunk);
                        if (holder == null) continue;
                        // popLayerAt may remove its key and emits the client update itself.
                        var faces = (Map<?, ?>) access.backing.get(holder);
                        for (var key : faces.keySet().toArray()) {
                            if (side.invoke(key) != Direction.UP) continue;
                            var face = new Face(level, (BlockPos) pos.invoke(key));
                            for (int i = 0; i < 8; i++) {
                                var stack = access.layers(holder, face.pos);
                                if (stack == null || stack.isEmpty()) break;
                                var pixels = (byte[]) access.meta.invoke(stack.peekLast());
                                if (!blood(pixels, samples)) break;
                                int size = stack.size();
                                access.pop(holder, face);
                                if (stack.size() >= size && faces.containsKey(key)) break;
                                removed++;
                            }
                        }
                    }
                }
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                Access.warn(e);
            }
            return removed;
        }
    }

    static boolean blood(byte[] pixels, java.util.List<byte[]> samples) {
        if (pixels == null || pixels.length != 16 * 16 * 4) return false;
        for (byte[] sample : samples) if (Arrays.equals(pixels, sample)) return true;
        int visible = 0, red = 0;
        for (int i = 0; i < pixels.length; i += 4) {
            if (pixels[i + 3] == 0) continue;
            visible++;
            int r = pixels[i] & 255, g = pixels[i + 1] & 255, b = pixels[i + 2] & 255;
            if (r >= 32 && r >= 2 * Math.max(g, b)) red++;
        }
        return visible >= 16 && red * 100 >= visible * 78;
    }

    static void tickDeathmatch(MinecraftServer server) {
        var marks = DEATHMATCH.get(server);
        if (marks == null) return;
        int now = server.getTickCount();
        int remaining = FACES_PER_TICK;
        int duration = Cs2FairPlay.deathmatchBloodTicks();
        var it = marks.values().iterator();
        while (it.hasNext() && remaining > 0) {
            var mark = it.next();
            if (!mark.finished && now - mark.recordedAt < duration) break;
            restoreWhenLoaded(mark);
            it.remove();
            remaining--;
        }
        if (marks.isEmpty()) DEATHMATCH.remove(server);
    }

    static void endDeathmatch(MinecraftServer server) {
        boundary(server, "DEATHMATCH", server.getPlayerList().getPlayers().stream()
                .filter(Deathmatch::hasParticipant).toList());
    }

    static void tickPve(MinecraftServer server) {
        if (Access.INSTANCE == null) return;
        var active = java.util.EnumSet.noneOf(Bucket.class);
        if (MatchFairPlay.state(server, "#state", "cs2_state") == 9) active.add(Bucket.CHALLENGE);
        for (var player : server.getPlayerList().getPlayers()) {
            if (player.getTags().contains("cs2_icebreaker")) active.add(Bucket.RAID);
            if (player.getPersistentData().contains("cs2scorchwing:entry_inventory")) active.add(Bucket.RAINPORT);
            if (player.getTags().contains("cs2_hunt_member")
                    || player.getPersistentData().contains("cs2hunt:entry_inventory")) active.add(Bucket.HUNT);
        }
        var previous = active.isEmpty() ? ACTIVE_PVE.remove(server) : ACTIVE_PVE.put(server, active);
        if (previous != null) {
            for (var bucket : previous) {
                if (!active.contains(bucket)) endPve(server, bucket);
            }
        }
        var buckets = PVE.get(server);
        if (buckets == null) return;
        int now = server.getTickCount();
        int remaining = FACES_PER_TICK;
        int duration = Cs2FairPlay.deathmatchBloodTicks();
        var mapIt = buckets.entrySet().iterator();
        while (mapIt.hasNext() && remaining > 0) {
            var marks = mapIt.next().getValue();
            var it = marks.values().iterator();
            while (it.hasNext() && remaining > 0) {
                var mark = it.next();
                if (!mark.finished && now - mark.recordedAt < duration) break;
                restoreWhenLoaded(mark);
                it.remove();
                remaining--;
            }
            if (marks.isEmpty()) mapIt.remove();
        }
        if (buckets.isEmpty()) PVE.remove(server);
    }

    public static void clearHunt(MinecraftServer server) {
        if (server != null) endPve(server, Bucket.HUNT);
    }

    static void endPve(MinecraftServer server, Bucket bucket) {
        var buckets = PVE.get(server);
        if (buckets == null) return;
        var marks = buckets.get(bucket);
        if (marks == null) return;
        marks.replaceAll((face, mark) -> new Mark(face, mark.original, mark.applied, mark.recordedAt, bucket, true));
    }

    private static void restoreWhenLoaded(Mark mark) {
        var chunk = mark.face.loadedChunk();
        if (chunk == null) PENDING.put(mark.face, mark);
        else restore(chunk, mark);
    }

    static void loaded(LevelChunk chunk, ServerLevel level) {
        if (PENDING.isEmpty()) return;
        PENDING.entrySet().removeIf(entry -> {
            var face = entry.getKey();
            var owner = face.level();
            if (owner == null) return true;
            if (owner != level || !new ChunkPos(face.pos).equals(chunk.getPos())) return false;
            restore(chunk, entry.getValue());
            return true;
        });
    }

    static void stop(MinecraftServer server) {
        clean(server);
        var marks = DEATHMATCH.remove(server);
        if (marks != null) marks.values().forEach(RoundBloodDecals::restoreWhenLoaded);
        var pve = PVE.remove(server);
        if (pve != null) pve.values().forEach(map -> map.values().forEach(RoundBloodDecals::restoreWhenLoaded));
        ACTIVE_PVE.remove(server);
        PENDING.keySet().removeIf(face -> {
            var owner = face.level();
            return owner == null || owner.getServer() == server;
        });
    }

    private static void restore(LevelChunk chunk, Mark mark) {
        var level = mark.face.level();
        if (level == null) return;
        try {
            Access access = Access.INSTANCE;
            Object holder = access.holder(chunk);
            var layers = access.layers(holder, mark.face.pos);
            if (layers == null || layers.isEmpty()) return;
            Object top = layers.peekLast();
            byte[] pixels = (byte[]) access.meta.invoke(top);
            boolean unchanged = Arrays.equals(pixels, mark.applied);
            if (unchanged && mark.original == null) {
                access.pop(holder, mark.face);
            } else {
                // If another effect changed this face, only undo pixels that still match the blood snapshot.
                byte[] restored = unchanged ? mark.original
                        : restorePixels(pixels, mark.applied, mark.original);
                boolean empty = true;
                for (int i = 3; i < restored.length; i += 4) {
                    if (restored[i] != 0) { empty = false; break; }
                }
                if (empty) {
                    access.pop(holder, mark.face);
                    return;
                }
                if (Arrays.equals(restored, pixels)) return;
                System.arraycopy(restored, 0, pixels, 0, pixels.length);
                chunk.setUnsaved(true);
                var packet = (CustomPacketPayload) access.update.newInstance(chunk.getPos(),
                        access.face.newInstance(mark.face.pos, Direction.UP), top);
                PacketDistributor.sendToPlayersTrackingChunk(level, chunk.getPos(), packet);
            }
            Cs2FairPlay.debug("cMagic blood cleared at {} (bucket={})", mark.face.pos, mark.bucket);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            Access.warn(e);
        }
    }

    private static byte[] restorePixels(byte[] current, byte[] applied, byte[] original) {
        if (current.length != applied.length || current.length % 4 != 0
                || original != null && current.length != original.length) return current;
        byte[] restored = current.clone();
        for (int pixel = 0; pixel < current.length; pixel += 4) {
            int end = pixel + 4;
            if (!Arrays.equals(current, pixel, end, applied, pixel, end)) continue;
            if (original == null) Arrays.fill(restored, pixel, end, (byte) 0);
            else System.arraycopy(original, pixel, restored, pixel, 4);
        }
        return restored;
    }

    // Strong level references in the values would keep the weak server keys alive.
    private static final class Face {
        private final java.lang.ref.WeakReference<ServerLevel> owner;
        private final BlockPos pos;
        private final int hash;

        Face(ServerLevel level, BlockPos pos) {
            owner = new java.lang.ref.WeakReference<>(level);
            this.pos = pos;
            hash = 31 * System.identityHashCode(level) + pos.hashCode();
        }

        ServerLevel level() { return owner.get(); }
        @Override public int hashCode() { return hash; }
        @Override public boolean equals(Object other) {
            if (this == other) return true;
            var level = level();
            return other instanceof Face that && level != null && level == that.level() && pos.equals(that.pos);
        }

        LevelChunk loadedChunk() {
            var level = level();
            if (level == null) return null;
            var chunk = new ChunkPos(pos);
            return level.getChunkSource().getChunkNow(chunk.x, chunk.z);
        }
    }

    public record Mark(Face face, byte[] original, byte[] applied, int recordedAt, Bucket bucket, boolean finished) {}

    private record Access(Supplier<AttachmentType<Object>> attachment, Field backing, Constructor<?> face,
                          Method meta, MethodHandle pop, Constructor<?> update) {
        private static final Access INSTANCE = load();
        private static boolean warned;

        @SuppressWarnings("unchecked")
        static Access load() {
            try {
                var mods = net.neoforged.fml.ModList.get();
                if (mods == null || !mods.isLoaded("cmagic")) return null;
                var attachments = Class.forName(CMAGIC + "world.data.CMagicAttachments");
                var attachment = (Supplier<AttachmentType<Object>>) attachments.getField("DECAL_LAYER_HOLDER").get(null);
                var holder = Class.forName(CMAGIC + "data.render.decal.DecalLayerHolder");
                var face = Class.forName(CMAGIC + "data.common.BlockFace");
                var unit = Class.forName(CMAGIC + "data.render.decal.DecalDataUnit");
                var backing = holder.getDeclaredField("backing");
                backing.setAccessible(true);
                return new Access(attachment, backing, face.getConstructor(BlockPos.class, Direction.class),
                        unit.getMethod("meta"), MethodHandles.publicLookup().findVirtual(holder, "popLayerAt",
                                MethodType.methodType(boolean.class, ServerLevel.class, BlockPos.class, Direction.class))
                                .asType(MethodType.methodType(void.class, Object.class, ServerLevel.class, BlockPos.class, Direction.class)),
                        Class.forName(CMAGIC + "data.network.decal.UpdateTopLayerData").getConstructor(ChunkPos.class, face, unit));
            } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
                warn(e);
                return null;
            }
        }

        static void warn(Throwable error) {
            if (!warned) {
                warned = true;
                Cs2FairPlay.LOGGER.warn("Could not clean cMagic match blood", error);
            }
        }

        void pop(Object holder, Face target) throws ReflectiveOperationException {
            try {
                pop.invokeExact(holder, target.level(), target.pos, Direction.UP);
            } catch (Throwable failure) {
                if (failure instanceof Error error) throw error;
                throw new ReflectiveOperationException("cMagic could not remove its decal layer", failure);
            }
        }

        Object holder(LevelChunk chunk) {
            return chunk != null && chunk.hasData(attachment) ? chunk.getData(attachment) : null;
        }

        ArrayDeque<?> layers(Object holder, BlockPos pos) throws ReflectiveOperationException {
            if (holder == null) return null;
            var faces = (Map<?, ?>) backing.get(holder);
            return (ArrayDeque<?>) faces.get(face.newInstance(pos, Direction.UP));
        }

        byte[] pixels(Face face) throws ReflectiveOperationException {
            var layers = layers(holder(face.loadedChunk()), face.pos);
            if (layers == null || layers.isEmpty()) return null;
            return ((byte[]) meta.invoke(layers.peekLast())).clone();
        }
    }
}
