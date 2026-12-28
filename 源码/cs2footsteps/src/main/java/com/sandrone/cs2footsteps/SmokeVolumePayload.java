package com.sandrone.cs2footsteps;

import io.netty.buffer.ByteBuf;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** smoke_v1. Age and hole times are relative to ignition, independent of the client clock. */
record SmokeVolumePayload(Action action, int id, ResourceLocation dimension, int age, BlockPos anchor,
                          int life, float radius, int spread, int fade, int tunnels, short[] cells, byte[] masks,
                          List<Hole> holes) implements CustomPacketPayload {
    enum Action { SPAWN, HOLE, REMOVE }
    static final int WIDTH = 13, LAYER = WIDTH * WIDTH, SIZE = LAYER * 9, MAX_CELLS = 240;
    static final int MAX_BULLETS = 12, MAX_BLASTS = 8;
    static final Type<SmokeVolumePayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("cs2grenade", "smoke_v1"));

    static int index(int x, int y, int z) {
        return x < -6 || x > 6 || y < -4 || y > 4 || z < -6 || z > 6
                ? -1 : (y + 4) * LAYER + (z + 6) * WIDTH + x + 6;
    }
    static int x(int i) { return i % WIDTH - 6; }
    static int y(int i) { return i / LAYER - 4; }
    static int z(int i) { return i / WIDTH % WIDTH - 6; }
    static int part(double x, double y, double z) {
        return 1 << (((int)Math.floor(x * 2) & 1) | (((int)Math.floor(y * 2) & 1) << 1)
                | (((int)Math.floor(z * 2) & 1) << 2));
    }

    static int front(double age, int spread, int maxStep) {
        double left = 1 - Math.clamp(age / spread, 0, 1);
        return (int)Math.floor(maxStep * (1 - left * left) + 1e-7);
    }

    // World positions. On the wire only offsets from the block anchor are sent.
    record Hole(boolean bullet, Vec3 a, Vec3 b, float radius, int born, int hold, int recovery) {
        double radiusAt(double age) {
            return age < born ? 0 : radius * Math.clamp(1 - (age - born - hold) / recovery, 0, 1);
        }
        boolean expired(int age) { return age >= born + hold + recovery; }
        double distanceSqr(double x, double y, double z) {
            double dx = b.x - a.x, dy = b.y - a.y, dz = b.z - a.z;
            double len = dx * dx + dy * dy + dz * dz;
            x -= a.x; y -= a.y; z -= a.z;
            if (len > 1e-12) {
                double t = Math.clamp((x * dx + y * dy + z * dz) / len, 0, 1);
                x -= dx * t; y -= dy * t; z -= dz * t;
            }
            return x * x + y * y + z * z;
        }
        boolean clears(double x, double y, double z, double age) {
            double r = radiusAt(age);
            return r > 0 && distanceSqr(x, y, z) < r * r;
        }
    }

    static Hole append(List<Hole> holes, Hole next, int tunnels) {
        int limit = next.bullet ? tunnels : MAX_BLASTS;
        if (limit == 0) return next;
        int count = 0, oldest = -1;
        for (int i = 0; i < holes.size(); i++) {
            if (holes.get(i).bullet != next.bullet) continue;
            if (oldest == -1) oldest = i;
            count++;
        }
        Hole removed = count >= limit ? holes.remove(oldest) : null;
        holes.add(next);
        return removed;
    }

    static SmokeVolumePayload remove(int id, ResourceLocation level) {
        return new SmokeVolumePayload(Action.REMOVE, id, level, 0, BlockPos.ZERO, 0, 0, 0, 0, 0,
                new short[0], new byte[0], List.of());
    }

    private static void writePoint(FriendlyByteBuf b, Vec3 p, BlockPos anchor) {
        b.writeFloat((float)(p.x - anchor.getX()));
        b.writeFloat((float)(p.y - anchor.getY()));
        b.writeFloat((float)(p.z - anchor.getZ()));
    }
    private static Vec3 readPoint(FriendlyByteBuf b, BlockPos anchor) {
        float x = b.readFloat(), y = b.readFloat(), z = b.readFloat();
        if (!(Math.max(Math.max(Math.abs(x), Math.abs(y)), Math.abs(z)) <= 128)) throw invalid();
        return new Vec3(anchor.getX() + (double)x, anchor.getY() + (double)y, anchor.getZ() + (double)z);
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("Invalid smoke_v1"); }

    static final StreamCodec<ByteBuf, SmokeVolumePayload> CODEC = StreamCodec.of((buf, p) -> {
        var b = new FriendlyByteBuf(buf);
        b.writeByte(p.action.ordinal());
        b.writeVarInt(p.id);
        b.writeResourceLocation(p.dimension);
        if (p.action == Action.REMOVE) return;
        b.writeVarInt(p.age);
        b.writeBlockPos(p.anchor);
        if (p.action == Action.SPAWN) {
            b.writeVarInt(p.life);
            b.writeFloat(p.radius);
            b.writeByte(p.spread);
            b.writeVarInt(p.fade);
            b.writeByte(p.tunnels);
            b.writeVarInt(p.cells.length);
            for (int j = 0; j < p.cells.length; j++) {
                // 11 index bits, 4 propagation bits, 1 optional octant mask flag.
                boolean partial = p.masks[j] != -1;
                b.writeShort(p.cells[j] | (partial ? 0x8000 : 0));
                if (partial) b.writeByte(p.masks[j]);
            }
        }
        b.writeVarInt(p.holes.size());
        for (var h : p.holes) {
            b.writeBoolean(h.bullet);
            writePoint(b, h.a, p.anchor);
            if (h.bullet) writePoint(b, h.b, p.anchor);
            b.writeFloat(h.radius);
            b.writeVarInt(h.born);
            b.writeByte(h.hold);
            b.writeByte(h.recovery);
        }
    }, buf -> {
        var b = new FriendlyByteBuf(buf);
        int kind = b.readUnsignedByte();
        if (kind >= Action.values().length) throw invalid();
        Action action = Action.values()[kind];
        int id = b.readVarInt();
        var dim = b.readResourceLocation();
        if (action == Action.REMOVE) return remove(id, dim);
        int age = b.readVarInt();
        if (age < 0 || age > 72000) throw invalid();
        var anchor = b.readBlockPos();
        int life = 0, spread = 0, fade = 0, tunnels = 0, n = 0;
        float radius = 0;
        if (action == Action.SPAWN) {
            life = b.readVarInt();
            radius = b.readFloat();
            spread = b.readUnsignedByte();
            fade = b.readVarInt();
            tunnels = b.readUnsignedByte();
            n = b.readVarInt();
            if (life <= age || life > 72000 || !(radius > 0 && radius <= 6)
                    || spread < 1 || fade < 1 || fade > life || tunnels > MAX_BULLETS || n < 1 || n > MAX_CELLS) throw invalid();
        }
        var cells = new short[n];
        var masks = new byte[n];
        for (int j = 0; j < n; j++) {
            int packed = b.readUnsignedShort();
            if ((packed & 2047) >= SIZE) throw invalid();
            cells[j] = (short)(packed & 0x7fff);
            masks[j] = (packed & 0x8000) != 0 ? b.readByte() : (byte)-1;
            if (masks[j] == 0) throw invalid();
        }
        int count = b.readVarInt();
        if (count < 0 || count > MAX_BULLETS + MAX_BLASTS) throw invalid();
        var holes = new ArrayList<Hole>(count);
        for (int j = 0; j < count; j++) {
            boolean bullet = b.readBoolean();
            Vec3 a = readPoint(b, anchor), end = bullet ? readPoint(b, anchor) : a;
            float r = b.readFloat();
            int born = b.readVarInt(), hold = b.readUnsignedByte(), recovery = b.readUnsignedByte();
            if (!(r > 0 && r <= 64) || born < 0 || born > age || recovery == 0) throw invalid();
            holes.add(new Hole(bullet, a, end, r, born, hold, recovery));
        }
        return new SmokeVolumePayload(action, id, dim, age, anchor, life, radius, spread, fade, tunnels, cells, masks, List.copyOf(holes));
    });

    @Override public Type<SmokeVolumePayload> type() { return TYPE; }

    static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").optional().playToClient(TYPE, CODEC, (p, ctx) -> ctx.enqueueWork(() -> SmokeEffects.accept(p)));
    }
}
