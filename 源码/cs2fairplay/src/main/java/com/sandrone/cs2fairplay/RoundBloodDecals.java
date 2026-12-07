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
    private static final Map<MinecraftServer, LinkedHashMap<Face, Mark>> DEATHMATCH = new HashMap<>();
    private static final int FACES_PER_TICK = 16;

    private RoundBloodDecals() {}

    public static Mark before(ServerPlayer player) {
        var server = player.getServer();
        int phase = MatchFairPlay.state(server, "#state", "cs2_state");
        // 只按阶段与维度过滤：观众、解说与非参赛玩家在场上受伤留下的血迹同样要清掉。
        boolean deathmatch = Deathmatch.usesMapDimension(player.serverLevel());
        if (player.isSpectator() || !deathmatch && ((phase != 3 && phase != 4)
                || !MatchFairPlay.formal(server) || !onMapDimension(player))) return null;
        if (Access.INSTANCE == null) return null;
        var face = new Face(player.serverLevel(), player.getOnPos().immutable());
        try {
            return new Mark(face, Access.INSTANCE.pixels(face), null,
                    server.getTickCount(), deathmatch, false);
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
            var marks = before.deathmatch
                    ? DEATHMATCH.computeIfAbsent(before.face.level.getServer(), server -> new LinkedHashMap<>())
                    : ROUND;
            var previous = marks.remove(before.face);
            marks.put(before.face, new Mark(before.face,
                    previous != null && Arrays.equals(previous.applied, before.original)
                            ? previous.original : before.original, applied, before.recordedAt, before.deathmatch, false));
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            Access.warn(e);
        }
    }

    static void clean(MinecraftServer server) {
        ROUND.entrySet().removeIf(entry -> {
            Face face = entry.getKey();
            if (face.level.getServer() != server) return false;
            restoreWhenLoaded(entry.getValue());
            return true;
        });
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
        var marks = DEATHMATCH.get(server);
        if (marks == null) return;
        marks.replaceAll((face, mark) -> new Mark(face, mark.original, mark.applied, mark.recordedAt, true, true));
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
            if (face.level != level || !new ChunkPos(face.pos).equals(chunk.getPos())) return false;
            restore(chunk, entry.getValue());
            return true;
        });
    }

    static void stop(MinecraftServer server) {
        clean(server);
        var marks = DEATHMATCH.remove(server);
        if (marks != null) marks.values().forEach(RoundBloodDecals::restoreWhenLoaded);
        PENDING.keySet().removeIf(face -> face.level.getServer() == server);
    }

    private static void restore(LevelChunk chunk, Mark mark) {
        try {
            Access access = Access.INSTANCE;
            Object holder = access.holder(chunk);
            var layers = access.layers(holder, mark.face.pos);
            if (layers == null || layers.isEmpty()) return;
            Object top = layers.peekLast();
            byte[] pixels = (byte[]) access.meta.invoke(top);
            // The source mod blends decals into the same bitmap. Preserve a face modified by another effect.
            if (!Arrays.equals(pixels, mark.applied)) return;
            if (mark.original == null) {
                access.pop(holder, mark.face);
            } else {
                System.arraycopy(mark.original, 0, pixels, 0, pixels.length);
                chunk.setUnsaved(true);
                var packet = (CustomPacketPayload) access.update.newInstance(chunk.getPos(),
                        access.face.newInstance(mark.face.pos, Direction.UP), top);
                PacketDistributor.sendToPlayersTrackingChunk(mark.face.level, chunk.getPos(), packet);
            }
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            Access.warn(e);
        }
    }

    private record Face(ServerLevel level, BlockPos pos) {
        LevelChunk loadedChunk() {
            var chunk = new ChunkPos(pos);
            return level.getChunkSource().getChunkNow(chunk.x, chunk.z);
        }
    }

    public record Mark(Face face, byte[] original, byte[] applied, int recordedAt, boolean deathmatch, boolean finished) {}

    private record Access(Supplier<AttachmentType<Object>> attachment, Field backing, Constructor<?> face,
                          Method meta, MethodHandle pop, Constructor<?> update) {
        private static final Access INSTANCE = load();
        private static boolean warned;

        @SuppressWarnings("unchecked")
        static Access load() {
            try {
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
                pop.invokeExact(holder, target.level, target.pos, Direction.UP);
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
