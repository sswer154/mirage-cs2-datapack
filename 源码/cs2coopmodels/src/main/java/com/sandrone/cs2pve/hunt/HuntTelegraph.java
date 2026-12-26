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
