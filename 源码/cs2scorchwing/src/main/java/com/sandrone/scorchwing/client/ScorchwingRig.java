package com.sandrone.scorchwing.client;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** A rigid, single-weight glTF skin. One reusable pose per renderer, with no per-frame key allocations. */
final class ScorchwingRig {
    static final int QUAD = 3 + 4 * 5; // face normal, four (position, UV) pairs

    static final class Joint {
        final int parent;
        final boolean shield;
        final Vector3f rest;
        final float[] faces;
        final int glowFloats;
        final Matrix4f world = new Matrix4f();
        final Matrix3f normals = new Matrix3f();
        final Vector3f offset = new Vector3f();
        final Quaternionf rotation = new Quaternionf();
        final Vector3f scale = new Vector3f();

        Joint(DataInputStream in, int index, Joint[] previous, boolean named) throws IOException {
            String name = named ? in.readUTF() : "";
            parent = in.readShort();
            if (parent < -1 || parent >= index) throw new IOException("Invalid joint parent");
            shield = name.equals("shield") || (parent >= 0 && previous[parent].shield);
            rest = new Vector3f(in.readFloat(), in.readFloat(), in.readFloat());
            int size = in.readUnsignedShort() * QUAD;
            glowFloats = in.readUnsignedShort() * QUAD;
            if (glowFloats > size) throw new IOException("Invalid emissive count");
            faces = floats(in, size);
        }

        void reset() {
            offset.set(rest);
            rotation.identity();
            scale.set(1);
        }
    }

    private record Track(int bone, int channel, int stride, float[] keys) {
        void sample(Joint joint, float t) {
            // Search by seconds. Clamped nlerp matches the v0.4 flight and hitbox sampler.
            int lo = 0, hi = keys.length / stride - 1;
            while (hi - lo > 1) {
                int mid = (lo + hi) >>> 1;
                if (keys[mid * stride] < t) lo = mid;
                else hi = mid;
            }
            int a = lo * stride, b = hi * stride;
            float u = Math.clamp((t - keys[a]) / (keys[b] - keys[a]), 0f, 1f);
            float x = keys[a + 1] * (1 - u) + keys[b + 1] * u;
            float y = keys[a + 2] * (1 - u) + keys[b + 2] * u;
            float z = keys[a + 3] * (1 - u) + keys[b + 3] * u;
            switch (channel) {
                case 0 -> joint.offset.set(x, y, z);
                case 1 -> joint.rotation.set(x, y, z, keys[a + 4] * (1 - u) + keys[b + 4] * u).normalize();
                case 2 -> joint.scale.set(x, y, z);
            }
        }
    }

    private record Clip(float duration, boolean loop, Track[] tracks) {}

    final Joint[] joints;
    private final Map<String, Clip> clips = new HashMap<>();
    private final Clip rest;

    ScorchwingRig(InputStream stream) throws IOException {
        try (var in = new DataInputStream(new BufferedInputStream(new GZIPInputStream(stream)))) {
            boolean named = switch (in.readInt()) {
                case 0x53435731 -> false; // SCW1, original boss
                case 0x53435732 -> true;  // SCW2, named equipment joints
                default -> throw new IOException("Expected SCW1 or SCW2 asset");
            };
            joints = new Joint[in.readUnsignedShort()];
            for (int i = 0; i < joints.length; i++) joints[i] = new Joint(in, i, joints, named);
            int count = in.readUnsignedShort();
            for (int i = 0; i < count; i++) {
                String name = in.readUTF();
                float duration = in.readFloat();
                boolean loop = in.readBoolean();
                Track[] tracks = new Track[in.readUnsignedShort()];
                for (int k = 0; k < tracks.length; k++) {
                    int bone = in.readUnsignedShort(), channel = in.readUnsignedByte();
                    int size = in.readUnsignedShort();
                    if (bone >= joints.length || channel > 2 || size < 2) throw new IOException("Bad track in " + name);
                    int stride = channel == 1 ? 5 : 4;
                    tracks[k] = new Track(bone, channel, stride, floats(in, size * stride));
                }
                if (!(duration > 0) || clips.put(name, new Clip(duration, loop, tracks)) != null) {
                    throw new IOException("Invalid clip " + name);
                }
            }
            rest = clips.get(named ? "idle" : "hover");
            if (rest == null || in.read() != -1) throw new IOException("Invalid rigid model asset");
        }
    }

    private static float[] floats(DataInputStream in, int count) throws IOException {
        float[] data = new float[count];
        for (int i = 0; i < count; i++) data[i] = in.readFloat();
        return data;
    }

    float duration(String name) { return clips.get(name).duration(); }

    void pose(String name, float elapsed, Matrix4f root) {
        Clip clip = clips.getOrDefault(name, rest);
        float t = Math.max(0, elapsed);
        t = clip.loop ? t % clip.duration : Math.min(t, clip.duration);
        for (Joint joint : joints) joint.reset();
        for (Track track : clip.tracks) track.sample(joints[track.bone], t);
        for (Joint joint : joints) {
            Matrix4f parent = joint.parent < 0 ? root : joints[joint.parent].world;
            joint.world.translationRotateScale(joint.offset, joint.rotation, joint.scale);
            parent.mul(joint.world, joint.world);
            joint.world.normal(joint.normals);
        }
    }
}
