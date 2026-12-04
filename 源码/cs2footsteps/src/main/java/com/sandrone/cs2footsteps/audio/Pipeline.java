package com.sandrone.cs2footsteps.audio;

import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Camera;
import net.minecraft.client.sounds.JOrbisAudioStream;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.openal.AL;
import org.lwjgl.openal.AL10;
import org.lwjgl.openal.ALC10;
import org.lwjgl.openal.ALC;
import org.lwjgl.openal.ALCCapabilities;

/**
 * 自建 OpenAL 管线，独立设备与上下文，不碰原版 SoundEngine。
 * 解码用 Minecraft 自带 JOrbis，滤波用 Biquad，混响用 Reverb。
 * 初始化失败时 available() 返回 false，调用方回退原版播放。
 */
public final class Pipeline {
    private static final Pipeline INSTANCE = new Pipeline();
    private static boolean enabled = Boolean.parseBoolean(System.getProperty("cs2footsteps.pipeline", "true"));

    private static final int MAX_SOURCES = 16;
    private final ConcurrentLinkedQueue<Task> queue = new ConcurrentLinkedQueue<>();
    private final Map<String, float[]> cache = new HashMap<>();
    private final java.util.List<int[]> active = new java.util.ArrayList<>();
    private long device = 0L;
    private long context = 0L;
    private Thread thread;
    private volatile boolean ready;
    private volatile Listener listener;

    private Pipeline() {}

    public static Pipeline get() { return INSTANCE; }

    public static boolean enabled() { return enabled; }
    public static void setEnabled(boolean value) { enabled = value; }

    public boolean available() { return ready; }

    public void start() {
        if (!enabled || thread != null) return;
        thread = new Thread(this::run, "cs2-audio");
        thread.setDaemon(true);
        thread.start();
    }

    public void updateListener(Camera camera) {
        if (!camera.isInitialized()) return;
        var next = new Listener(camera.getPosition(), Vec3.directionFromRotation(camera.getXRot(), camera.getYRot()),
                Vec3.directionFromRotation(camera.getXRot() - 90, camera.getYRot()));
        if (!next.equals(listener)) listener = next;
    }

    public void play(String namespace, String clip, Vec3 position, boolean relative, float gain, float pitch,
                     double occlusion, boolean indoor, boolean throughWall, boolean reverb) {
        if (!ready) return;
        int priority = namespace.equals("cs2") ? 2 : 0;
        queue.add(new Task(namespace, clip, position, relative, gain, pitch, occlusion, indoor, throughWall, reverb, priority));
    }

    private void run() {
        try {
            device = ALC10.alcOpenDevice((ByteBuffer) null);
            if (device == 0L) return;
            context = ALC10.alcCreateContext(device, (int[]) null);
            if (context == 0L) return;
            ALC10.alcMakeContextCurrent(context);
            ALCCapabilities alcCaps = ALC.createCapabilities(device);
            AL.createCapabilities(alcCaps);
            ready = true;
            Listener previous = null;
            while (!Thread.currentThread().isInterrupted()) {
                Listener view = listener;
                if (view != null && view != previous) {
                    Vec3 pos = view.position();
                    Vec3 forward = view.forward();
                    Vec3 up = view.up();
                    AL10.alListener3f(AL10.AL_POSITION, (float) pos.x, (float) pos.y, (float) pos.z);
                    AL10.alListenerfv(AL10.AL_ORIENTATION, new float[] {
                            (float) forward.x, (float) forward.y, (float) forward.z,
                            (float) up.x, (float) up.y, (float) up.z
                    });
                    previous = view;
                }
                reclaim();
                Task task = queue.poll();
                if (task == null) { Thread.sleep(4); continue; }
                if (active.size() >= MAX_SOURCES) {
                    int weakest = weakest();
                    if (weakest < 0 || active.get(weakest)[2] > task.priority) continue;
                    release(weakest);
                }
                render(task);
            }
        } catch (Throwable ignored) {
            ready = false;
        } finally {
            try {
                if (context != 0L) ALC10.alcDestroyContext(context);
                if (device != 0L) ALC10.alcCloseDevice(device);
            } catch (Throwable ignored) {}
            ready = false;
        }
    }

    private void render(Task t) {
        float[] pcm = sample(t.namespace, t.clip);
        if (pcm == null) return;
        float[] out = pcm.clone();
        int rate = 48000;
        double cutoff = OcclusionModel.lowPass(t.occlusion, t.indoor, t.throughWall, false);
        Biquad low = new Biquad(Biquad.Type.LOW_PASS, rate, cutoff, OcclusionModel.Q);
        for (int i = 0; i < out.length; i++) out[i] = low.process(out[i]);
        if (t.reverb) out = Reverb.apply(out, rate, 0.28);
        int buffer = AL10.alGenBuffers();
        AL10.alBufferData(buffer, AL10.AL_FORMAT_MONO16, toShort(out), rate);
        int source = AL10.alGenSources();
        AL10.alSourcei(source, AL10.AL_BUFFER, buffer);
        AL10.alSourcef(source, AL10.AL_GAIN, t.gain);
        AL10.alSourcef(source, AL10.AL_PITCH, t.pitch);
        if (t.relative) {
            AL10.alSourcei(source, AL10.AL_SOURCE_RELATIVE, AL10.AL_TRUE);
            AL10.alSource3f(source, AL10.AL_POSITION, 0f, 0f, 0f);
        } else {
            AL10.alSource3f(source, AL10.AL_POSITION, (float) t.position.x, (float) t.position.y, (float) t.position.z);
        }
        AL10.alSourcef(source, AL10.AL_ROLLOFF_FACTOR, 0f);
        AL10.alSourcePlay(source);
        active.add(new int[]{source, buffer, t.priority});
    }

    private void reclaim() {
        for (int i = active.size() - 1; i >= 0; i--) {
            int source = active.get(i)[0];
            int state = AL10.alGetSourcei(source, AL10.AL_SOURCE_STATE);
            if (state != AL10.AL_PLAYING && state != AL10.AL_PAUSED) release(i);
        }
    }

    private int weakest() {
        int index = -1;
        int priority = Integer.MAX_VALUE;
        for (int i = 0; i < active.size(); i++) {
            if (active.get(i)[2] < priority) { priority = active.get(i)[2]; index = i; }
        }
        return index;
    }

    private void release(int index) {
        int[] entry = active.remove(index);
        AL10.alSourceStop(entry[0]);
        AL10.alDeleteSources(entry[0]);
        AL10.alDeleteBuffers(entry[1]);
    }

    private float[] sample(String clip) { return sample("cs2footsteps", clip); }

    private float[] sample(String namespace, String clip) {
        float[] cached = cache.get(clip);
        if (cached != null) return cached;
        ResourceLocation id = ResourceLocation.fromNamespaceAndPath(namespace, clip);
        try (InputStream in = Minecraft.getInstance().getResourceManager().open(id)) {
            var stream = new JOrbisAudioStream(in);
            var out = new java.util.ArrayList<Float>(16384);
            stream.readChunk(out::add);
            float[] pcm = new float[out.size()];
            for (int i = 0; i < pcm.length; i++) pcm[i] = out.get(i);
            cache.put(clip, pcm);
            return pcm;
        } catch (Exception e) {
            return null;
        }
    }

    private static ByteBuffer toShort(float[] samples) {
        ByteBuffer buffer = ByteBuffer.allocateDirect(samples.length * 2).order(java.nio.ByteOrder.nativeOrder());
        for (float sample : samples) {
            short s = (short) (Math.max(-1f, Math.min(1f, sample)) * 32767f);
            buffer.putShort(s);
        }
        buffer.flip();
        return buffer;
    }

    private record Listener(Vec3 position, Vec3 forward, Vec3 up) {}

    private record Task(String namespace, String clip, Vec3 position, boolean relative, float gain, float pitch, double occlusion,
                        boolean indoor, boolean throughWall, boolean reverb, int priority) {}
}
