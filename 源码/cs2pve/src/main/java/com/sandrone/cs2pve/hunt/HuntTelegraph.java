package com.sandrone.cs2pve.hunt;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;

/** Compact ground telegraph specification shared between server and client renderer. */
public record HuntTelegraph(
        int id,
        Shape shape,
        double x, double y, double z,
        double endX, double endY, double endZ,
        float yawDeg,
        float radius,
        float width,
        float length,
        float angleDeg,
        int totalTicks,
        int remainingTicks,
        boolean lethal,
        int colorRgb) {

    public enum Shape {
        CIRCLE, CONE, RECT, SAFE_ZONE, BEAM;

        public static Shape byOrdinal(int ord) {
            Shape[] vals = values();
            return ord >= 0 && ord < vals.length ? vals[ord] : CIRCLE;
        }
    }

    public boolean visibleOn(HuntDifficulty difficulty) {
        return lethal || difficulty == null || difficulty.showNonLethalTelegraphs;
    }

    /** Bound the renderer's sector loop and reject non-finite vertices from malformed snapshots. */
    boolean validForDraw() {
        return Math.abs(x) <= 30_000_128 && Math.abs(y) <= 8192 && Math.abs(z) <= 30_000_128
                && Math.abs(endX) <= 30_000_128 && Math.abs(endY) <= 8192 && Math.abs(endZ) <= 30_000_128
                && Float.isFinite(yawDeg) && angleDeg >= 0 && angleDeg <= 360 && radius >= 0 && radius <= 160
                && width >= 0 && width <= 256 && length >= 0 && length <= 256
                && totalTicks >= 0 && remainingTicks >= 0 && remainingTicks <= totalTicks;
    }

    /** Minecraft yaw zero faces +Z, yaw 90 faces -X. Used by casting, damage and rendering. */
    public static float yawTo(double dx, double dz) {
        return (float) Math.toDegrees(Math.atan2(-dx, dz));
    }

    public static double forwardX(double yaw) { return -Math.sin(Math.toRadians(yaw)); }
    public static double forwardZ(double yaw) { return Math.cos(Math.toRadians(yaw)); }

    public double forwardDistance(double px, double pz) {
        return (px - x) * forwardX(yawDeg) + (pz - z) * forwardZ(yawDeg);
    }

    public boolean covers(double px, double pz) {
        double dx = px - x, dz = pz - z;
        double distanceSquared = dx * dx + dz * dz;
        return switch (shape) {
            case CIRCLE, SAFE_ZONE -> distanceSquared <= radius * radius + 1e-6;
            case CONE -> distanceSquared <= radius * radius + 1e-6
                    && forwardDistance(px, pz) >= Math.sqrt(distanceSquared)
                            * Math.cos(Math.toRadians(angleDeg * 0.5)) - 1e-6;
            case RECT -> {
                double along = forwardDistance(px, pz);
                double lateral = dx * forwardZ(yawDeg) - dz * forwardX(yawDeg);
                yield along >= -1e-6 && along <= length + 1e-6 && Math.abs(lateral) <= width * 0.5 + 1e-6;
            }
            case BEAM -> false; // Link indicator only, never a damage line.
        };
    }

    public HuntTelegraph withTimeLeft(int ticks) {
        return new HuntTelegraph(id, shape, x, y, z, endX, endY, endZ, yawDeg, radius, width, length,
                angleDeg, totalTicks, Math.clamp(ticks, 0, totalTicks), lethal, colorRgb);
    }

    public float progress() {
        if (totalTicks <= 0) return 1f;
        return Math.clamp(1f - remainingTicks / (float) totalTicks, 0f, 1f);
    }

    public void write(ByteBuf out) {
        ByteBufCodecs.VAR_INT.encode(out, id);
        out.writeByte(shape.ordinal());
        out.writeDouble(x).writeDouble(y).writeDouble(z);
        out.writeDouble(endX).writeDouble(endY).writeDouble(endZ);
        out.writeFloat(yawDeg).writeFloat(radius).writeFloat(width).writeFloat(length).writeFloat(angleDeg);
        ByteBufCodecs.VAR_INT.encode(out, totalTicks);
        ByteBufCodecs.VAR_INT.encode(out, remainingTicks);
        out.writeBoolean(lethal);
        out.writeInt(colorRgb);
    }

    public static HuntTelegraph read(ByteBuf in) {
        return new HuntTelegraph(
                ByteBufCodecs.VAR_INT.decode(in),
                Shape.byOrdinal(in.readUnsignedByte()),
                in.readDouble(), in.readDouble(), in.readDouble(),
                in.readDouble(), in.readDouble(), in.readDouble(),
                in.readFloat(), in.readFloat(), in.readFloat(), in.readFloat(), in.readFloat(),
                ByteBufCodecs.VAR_INT.decode(in),
                ByteBufCodecs.VAR_INT.decode(in),
                in.readBoolean(),
                in.readInt());
    }

    public static HuntTelegraph circle(int id, double x, double y, double z, float radius,
                                       int ticks, boolean lethal, int colorRgb) {
        return new HuntTelegraph(id, Shape.CIRCLE, x, y, z, x, y, z, 0f, radius, 0f, 0f, 360f, ticks, ticks, lethal, colorRgb);
    }

    public static HuntTelegraph cone(int id, double x, double y, double z, float yawDeg, float radius,
                                     float angleDeg, int ticks, boolean lethal, int colorRgb) {
        return new HuntTelegraph(id, Shape.CONE, x, y, z, x, y, z, yawDeg, radius, 0f, radius, angleDeg, ticks, ticks, lethal, colorRgb);
    }

    public static HuntTelegraph rect(int id, double x, double y, double z, float yawDeg, float width,
                                     float length, int ticks, boolean lethal, int colorRgb) {
        return new HuntTelegraph(id, Shape.RECT, x, y, z, x, y, z, yawDeg, 0f, width, length, 0f, ticks, ticks, lethal, colorRgb);
    }

    public static HuntTelegraph safeZone(int id, double x, double y, double z, float radius, int ticks) {
        return new HuntTelegraph(id, Shape.SAFE_ZONE, x, y, z, x, y, z, 0f, radius, 0f, 0f, 360f, ticks, ticks, true, 0x33FF88);
    }

    public static HuntTelegraph beam(int id, double x, double y, double z, double endX, double endY, double endZ,
                                     int ticks, int colorRgb) {
        return new HuntTelegraph(id, Shape.BEAM, x, y, z, endX, endY, endZ, 0f, 0.25f, 0.25f, 0f, 0f, ticks, ticks, true, colorRgb);
    }
}
