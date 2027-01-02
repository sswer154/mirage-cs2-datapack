package com.sandrone.cs2pve.fx;

import io.netty.buffer.ByteBuf;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

/** One tick of effects. Deltas are relative to a double-precision origin, including near the world border. */
record PveBatch(List<Cue> cues) implements CustomPacketPayload {
    static final Type<PveBatch> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("cs2pve", "fx_v1"));
    static final StreamCodec<ByteBuf, PveBatch> CODEC = StreamCodec.of(PveBatch::write, PveBatch::read);
    static final int MAX_CUES = 64, MAX_POINTS = 48, SIMPLE_TYPES = 21;
    enum Shape { CLOUD, LINE, RING, DASH, SALVO, BARRAGE, ARC, MASK }
    private static final Shape[] SHAPES = Shape.values();

    PveBatch {
        if (cues.isEmpty() || cues.size() > MAX_CUES) throw new IllegalArgumentException("PvE effect count");
        cues = List.copyOf(cues);
    }

    @Override public Type<PveBatch> type() { return TYPE; }

    @FunctionalInterface
    interface Emitter {
        void add(int ink, boolean force, Vec3 at, int count, float dx, float dy, float dz, float speed);
    }

    // ink is an allow-listed simple particle or packed dust (scale * 64, R, G, B).
    // a,b,c,d are cloud spread/speed, line delta, ring radius/phase, or missile delta/elapsed ticks.
    record Cue(Shape shape, Vec3 at, int ink, int count, float a, float b, float c, float d) {
        Cue {
            boolean valid = finitePosition(at) && count > 0 && count <= MAX_POINTS
                    && Float.isFinite(a) && Float.isFinite(b) && Float.isFinite(c) && Float.isFinite(d);
            boolean dust = (ink >>> 24) >= 1;
            valid &= switch (shape) {
                case CLOUD -> (dust || ink >= 0 && ink < SIMPLE_TYPES) && count <= (ink == Palette.FLASH ? 1 : 16)
                        && a >= 0 && b >= 0 && c >= 0 && a <= 128 && b <= 128 && c <= 128 && d >= 0 && d <= 2;
                case LINE -> dust && lengthOk(a,b,c) && count >= 2;
                case RING, DASH -> dust && a >= 0 && a <= 160 && Math.abs(b) <= 7 && count >= 3;
                case ARC -> dust && a >= 0 && a <= 160 && Math.abs(b) <= 7 && c >= 0 && c <= 6.284f && count >= 2;
                case MASK -> dust && a >= 0 && a <= 160 && Math.abs(b) <= 7 && count == 20
                        && c == (int)c && c >= 1 && c < (1<<20);
                case SALVO, BARRAGE -> lengthOk(a,b,c) && d >= 0 && d <= count;
            };
            if (!valid) throw new IllegalArgumentException("Invalid PvE effect");
        }

        private static boolean lengthOk(float x, float y, float z) {
            return x*x + y*y + z*z <= 256*256;
        }

        private static boolean finitePosition(Vec3 at) {
            return Math.abs(at.x) <= 30_000_128 && Math.abs(at.z) <= 30_000_128 && Math.abs(at.y) <= 8192;
        }

        int samples() {
            return switch (shape) {
                case DASH -> count / 6 * 3 + Math.min(3, count % 6);
                case MASK -> Integer.bitCount((int)c);
                case SALVO -> 12;
                case BARRAGE -> 5;
                default -> count;
            };
        }

        boolean geometry() { return shape != Shape.CLOUD && !trail(); }
        boolean trail() { return shape == Shape.SALVO || shape == Shape.BARRAGE; }

        Vec3 missile() {
            double u = d / count;
            return at.add(a*u, b*u + (shape == Shape.SALVO ? 44 : 20)*u*(1-u), c*u);
        }

        private boolean point() {
            return ink >>> 24 != 0 && count == 1 && a == 0 && b == 0 && c == 0 && d == 0;
        }

        boolean nearby(Vec3 eye) {
            if (shape == Shape.CLOUD) return eye.distanceToSqr(at) < (point() ? 64*64 : 32*32);
            if (trail()) return eye.distanceToSqr(missile()) < 32*32;
            if (shape != Shape.LINE) return eye.distanceToSqr(at) < (64+a)*(64+a);
            Vec3 delta = new Vec3(a,b,c);
            double t = Math.clamp(eye.subtract(at).dot(delta) / Math.max(1e-8,delta.lengthSqr()),0d,1d);
            return eye.distanceToSqr(at.add(delta.scale(t))) < 64*64;
        }

        void emit(int allowance, Emitter out) {
            int n = Math.min(samples(), allowance);
            if (n < 1) return;
            if (shape == Shape.CLOUD) {
                out.add(ink,point(),at,n,a,b,c,d);
            } else if (trail()) {
                Vec3 pos = missile();
                boolean large = shape == Shape.SALVO;
                int flames = Math.min(n,Math.max(1,Math.round(n*(large ? 2f/3 : .6f))));
                float size = large ? .13f : .10f;
                out.add(Palette.FLAME,false,pos,flames,size,size,size,large ? .05f : .02f);
                if (n > flames) {
                    size = large ? .18f : .12f;
                    out.add(Palette.SMOKE,false,pos,n-flames,size,size,size,large ? .025f : .015f);
                }
            } else {
                for (int i=0; i<n; i++) {
                    Vec3 p;
                    if (shape == Shape.LINE) {
                        double t = i / (double)Math.max(1,n-1);
                        p = at.add(a*t, b*t, c*t);
                    } else {
                        double phase = i/(double)n;
                        if (shape == Shape.DASH) {
                            int sample = i*samples()/n;
                            phase = (sample/3*6 + sample%3)/(double)count;
                        } else if (shape == Shape.MASK) {
                            int bits = (int)c;
                            for (int j = i*samples()/n; j > 0; --j) bits &= bits-1;
                            phase = Integer.numberOfTrailingZeros(bits)/(double)count;
                        }
                        double angle = b + (shape == Shape.ARC ? c*i/Math.max(1,n-1) : phase*Math.TAU);
                        p = at.add(Math.cos(angle)*a,0,Math.sin(angle)*a);
                    }
                    out.add(ink,true,p,1,0,0,0,0);
                }
            }
        }

        private void write(ByteBuf buf, Vec3 origin) {
            buf.writeByte(shape.ordinal()).writeByte(count);
            // Visible effects are within 320 blocks of a viewer even for the longest clipped line.
            delta(buf,at.x-origin.x);
            delta(buf,at.y-origin.y);
            delta(buf,at.z-origin.z);
            if (shape == Shape.CLOUD) {
                if (ink >>> 24 == 0) buf.writeByte(ink);
                else buf.writeByte(255).writeInt(ink);
                buf.writeShort(Math.round(a*256)).writeShort(Math.round(b*256)).writeShort(Math.round(c*256));
                buf.writeShort(Math.round(d*8192));
                return;
            }
            if (!trail()) buf.writeInt(ink);
            buf.writeFloat(a).writeFloat(b);
            if (shape != Shape.RING && shape != Shape.DASH) buf.writeFloat(c);
            if (trail()) buf.writeFloat(d);
        }

        private static void delta(ByteBuf out,double offset) {
            long fixed = Math.round(offset*32);
            if (fixed < Short.MIN_VALUE || fixed > Short.MAX_VALUE) throw new IllegalArgumentException("PvE offset");
            out.writeShort((int)fixed);
        }

        static Cue read(ByteBuf buf, Vec3 origin) {
            int id = buf.readUnsignedByte(), n = buf.readUnsignedByte();
            if (id >= SHAPES.length) throw new IllegalArgumentException("Unknown PvE effect");
            Shape shape = SHAPES[id];
            Vec3 point = origin.add(buf.readShort()/32d,buf.readShort()/32d,buf.readShort()/32d);
            if (shape == Shape.CLOUD) {
                int ink = buf.readUnsignedByte();
                if (ink == 255) ink = buf.readInt();
                return new Cue(shape,point,ink,n,buf.readUnsignedShort()/256f,buf.readUnsignedShort()/256f,
                        buf.readUnsignedShort()/256f,buf.readUnsignedShort()/8192f);
            }
            boolean trail = shape == Shape.SALVO || shape == Shape.BARRAGE;
            int ink = trail ? 0 : buf.readInt();
            float a = buf.readFloat(), b = buf.readFloat();
            float c = shape == Shape.RING || shape == Shape.DASH ? 0 : buf.readFloat();
            float d = trail ? buf.readFloat() : 0;
            return new Cue(shape,point,ink,n,a,b,c,d);
        }
    }

    private static void write(ByteBuf out, PveBatch batch) {
        Vec3 origin = batch.cues.getFirst().at;
        out.writeByte(batch.cues.size()).writeDouble(origin.x).writeDouble(origin.y).writeDouble(origin.z);
        for (Cue cue : batch.cues) cue.write(out,origin);
    }

    private static PveBatch read(ByteBuf in) {
        int n = in.readUnsignedByte();
        if (n < 1 || n > MAX_CUES) throw new IllegalArgumentException("PvE effect count");
        Vec3 origin = new Vec3(in.readDouble(),in.readDouble(),in.readDouble());
        if (!Cue.finitePosition(origin)) throw new IllegalArgumentException("PvE effect origin");
        List<Cue> cues = new ArrayList<>(n);
        for (int i=0;i<n;i++) cues.add(Cue.read(in,origin));
        return new PveBatch(cues);
    }
}
